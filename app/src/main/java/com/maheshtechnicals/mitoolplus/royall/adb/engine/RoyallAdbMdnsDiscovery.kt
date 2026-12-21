package com.maheshtechnicals.mitoolplus.royall.adb.engine

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

enum class RoyallAdbEndpointType { PAIRING, CONNECT }

data class RoyallAdbEndpoint(
    val host: String,
    val port: Int,
    val type: RoyallAdbEndpointType,
    val isThisDevice: Boolean,
    val serviceName: String
) {
    val id: String get() = host + ":" + port + ":" + type.name
}

@SuppressLint("NewApi")
class RoyallAdbMdnsDiscovery(
    context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun onEndpointFound(endpoint: RoyallAdbEndpoint)
        fun onEndpointLost(endpoint: RoyallAdbEndpoint)
        fun onDiscoveryError(message: String)
    }

    companion object {
        const val PAIRING_SERVICE = "_adb-tls-pairing._tcp"
        const val CONNECT_SERVICE = "_adb-tls-connect._tcp"
        private const val TAG = "RoyallAdbMdns"
        private const val TIRAMISU_EXTENSION_MIN = 7
    }

    private data class PendingResolution(
        val info: NsdServiceInfo,
        val type: RoyallAdbEndpointType,
        val key: String,
        val generation: Long
    )

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbackExecutor: Executor = Executor { command -> mainHandler.post(command) }
    private val running = AtomicBoolean(false)
    @Volatile
    private var generation: Long = 0L
    private val discoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val serviceCallbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()
    private val knownEndpoints = ConcurrentHashMap<String, RoyallAdbEndpoint>()
    private val pendingResolutions = ConcurrentLinkedQueue<PendingResolution>()
    private val queuedResolutions = ConcurrentHashMap.newKeySet<String>()
    private val resolvingLegacyService = AtomicBoolean(false)
    private val multicastLock: WifiManager.MulticastLock? =
        (appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createMulticastLock(TAG)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val session = ++generation
        try {
            multicastLock?.setReferenceCounted(false)
            if (multicastLock?.isHeld == false) multicastLock?.acquire()
            startDiscovery(PAIRING_SERVICE, RoyallAdbEndpointType.PAIRING, session)
            startDiscovery(CONNECT_SERVICE, RoyallAdbEndpointType.CONNECT, session)
        } catch (error: Exception) {
            stop()
            reportError(error.message ?: "Could not start Wireless Debugging discovery.")
        }
    }

    private fun startDiscovery(
        serviceType: String,
        endpointType: RoyallAdbEndpointType,
        session: Long
    ) {
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                if (!isCurrent(session)) return
                reportError("mDNS discovery failed for $serviceType (error $errorCode).")
                stopDiscovery(this)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                if (isCurrent(session)) {
                    reportError("Could not stop mDNS discovery for $serviceType (error $errorCode).")
                }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!isCurrent(session)) return
                val key = serviceKey(session, endpointType, serviceInfo.serviceName)
                if (hasExtendedNsdSupport()) {
                    registerServiceInfoCallback(key, serviceInfo, endpointType, session)
                } else {
                    enqueueLegacyResolution(serviceInfo, endpointType, key, session)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (!isCurrent(session)) return
                removeKnownEndpoint(serviceKey(session, endpointType, serviceInfo.serviceName), session)
            }
        }

        discoveryListeners += discoveryListener
        nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    @RequiresExtension(extension = Build.VERSION_CODES.TIRAMISU, version = TIRAMISU_EXTENSION_MIN)
    private fun registerServiceInfoCallback(
        key: String,
        serviceInfo: NsdServiceInfo,
        endpointType: RoyallAdbEndpointType,
        session: Long
    ) {
        if (!isCurrent(session) || serviceCallbacks.containsKey(key)) return
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                serviceCallbacks.remove(key, this)
                if (!isCurrent(session)) return
                reportError("Could not resolve " + serviceInfo.serviceName + " (error $errorCode).")
                enqueueLegacyResolution(serviceInfo, endpointType, key, session)
            }

            override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                if (!isCurrent(session)) return
                val address = hostAddress(updatedInfo) ?: return
                publishEndpoint(key, updatedInfo.serviceName, address, updatedInfo.port, endpointType, session)
            }

            override fun onServiceLost() {
                removeKnownEndpoint(key, session)
                serviceCallbacks.remove(key, this)
            }

            override fun onServiceInfoCallbackUnregistered() {
                serviceCallbacks.remove(key, this)
            }
        }

        if (serviceCallbacks.putIfAbsent(key, callback) != null) return
        try {
            nsdManager.registerServiceInfoCallback(serviceInfo, callbackExecutor, callback)
        } catch (error: Exception) {
            serviceCallbacks.remove(key, callback)
            if (isCurrent(session)) {
                reportError(error.message ?: "Could not monitor " + serviceInfo.serviceName + ".")
                enqueueLegacyResolution(serviceInfo, endpointType, key, session)
            }
        }
    }

    private fun enqueueLegacyResolution(
        info: NsdServiceInfo,
        endpointType: RoyallAdbEndpointType,
        key: String,
        session: Long
    ) {
        if (!isCurrent(session) || !queuedResolutions.add(key)) return
        pendingResolutions.add(PendingResolution(info, endpointType, key, session))
        resolveNextLegacyService()
    }

    @Suppress("DEPRECATION")
    private fun resolveNextLegacyService() {
        if (!running.get() || !resolvingLegacyService.compareAndSet(false, true)) return
        val pending = pendingResolutions.poll()
        if (pending == null) {
            resolvingLegacyService.set(false)
            return
        }
        if (!isCurrent(pending.generation)) {
            queuedResolutions.remove(pending.key)
            finishLegacyResolution()
            return
        }

        try {
            nsdManager.resolveService(pending.info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    queuedResolutions.remove(pending.key)
                    if (isCurrent(pending.generation)) {
                        reportError("Could not resolve " + serviceInfo.serviceName + " (error $errorCode).")
                    }
                    finishLegacyResolution()
                }

                override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                    queuedResolutions.remove(pending.key)
                    val address = hostAddress(resolvedInfo)
                    if (isCurrent(pending.generation) && address != null) {
                        publishEndpoint(
                            pending.key,
                            resolvedInfo.serviceName,
                            address,
                            resolvedInfo.port,
                            pending.type,
                            pending.generation
                        )
                    }
                    finishLegacyResolution()
                }
            })
        } catch (error: Exception) {
            queuedResolutions.remove(pending.key)
            if (isCurrent(pending.generation)) {
                reportError(error.message ?: "Could not resolve " + pending.info.serviceName + ".")
            }
            finishLegacyResolution()
        }
    }

    private fun finishLegacyResolution() {
        resolvingLegacyService.set(false)
        resolveNextLegacyService()
    }

    private fun publishEndpoint(
        key: String,
        serviceName: String,
        address: String,
        port: Int,
        endpointType: RoyallAdbEndpointType,
        session: Long
    ) {
        if (!isCurrent(session) || address.isBlank() || port !in 1..65535) return
        val endpoint = RoyallAdbEndpoint(
            host = address,
            port = port,
            type = endpointType,
            isThisDevice = isLocalAddress(address),
            serviceName = serviceName
        )
        knownEndpoints[key] = endpoint
        mainHandler.post {
            if (isCurrent(session)) listener.onEndpointFound(endpoint)
        }
    }

    private fun removeKnownEndpoint(key: String, session: Long) {
        if (!isCurrent(session)) return
        val endpoint = knownEndpoints.remove(key) ?: return
        mainHandler.post {
            if (isCurrent(session)) listener.onEndpointLost(endpoint)
        }
    }

    private fun stopDiscovery(discoveryListener: NsdManager.DiscoveryListener) {
        runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
        discoveryListeners.remove(discoveryListener)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        ++generation
        discoveryListeners.toList().forEach(::stopDiscovery)
        if (hasExtendedNsdSupport()) {
            serviceCallbacks.values.toList().forEach { callback ->
                runCatching { nsdManager.unregisterServiceInfoCallback(callback) }
            }
        }
        serviceCallbacks.clear()
        pendingResolutions.clear()
        queuedResolutions.clear()
        knownEndpoints.clear()
        // Keep legacy resolution serialization intact until any in-flight NSD callback returns.
        multicastLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
    }

    private fun hostAddress(info: NsdServiceInfo): String? {
        if (hasExtendedNsdSupport()) {
            extendedHostAddress(info)?.let { return it }
        }
        @Suppress("DEPRECATION")
        return info.host?.hostAddress?.substringBefore('%')
    }

    @RequiresApi(Build.VERSION_CODES.R)
    @RequiresExtension(extension = Build.VERSION_CODES.TIRAMISU, version = TIRAMISU_EXTENSION_MIN)
    private fun extendedHostAddress(info: NsdServiceInfo): String? =
        bestHostAddress(info.hostAddresses)

    private fun bestHostAddress(addresses: List<java.net.InetAddress>): String? {
        val candidates = addresses.filterNot { it.isLoopbackAddress || it.isAnyLocalAddress }
        return candidates.firstOrNull { it is Inet4Address && !it.isLinkLocalAddress }?.hostAddress
            ?: candidates.firstOrNull { it is Inet4Address }?.hostAddress
            ?: candidates.firstOrNull { !it.isLinkLocalAddress }?.hostAddress
            ?: candidates.firstOrNull()?.hostAddress
    }

    private fun hasExtendedNsdSupport(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= TIRAMISU_EXTENSION_MIN

    private fun serviceKey(session: Long, type: RoyallAdbEndpointType, name: String): String =
        "$session:${type.name}:$name"

    private fun isCurrent(session: Long): Boolean = running.get() && generation == session

    private fun reportError(message: String) {
        mainHandler.post {
            if (running.get()) listener.onDiscoveryError(message)
        }
    }

    private fun isLocalAddress(host: String): Boolean {
        val target = host.substringBefore('%')
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            Collections.list(interfaces)
                .filter { it.isUp }
                .flatMap { Collections.list(it.inetAddresses) }
                .mapNotNull { it.hostAddress?.substringBefore('%') }
                .any { it == target }
        } catch (_: SocketException) {
            false
        }
    }
}
