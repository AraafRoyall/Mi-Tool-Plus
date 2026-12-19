package com.maheshtechnicals.mitoolplus.royall.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.NetworkInterface
import java.net.SocketException
import java.util.Collections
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

/**
 * Discovers Android Wireless Debugging services on the current LAN.
 * The same discovery works for this phone and for other phones on the Wi-Fi network.
 */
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
    }

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val discoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val multicastLock: WifiManager.MulticastLock? =
        (appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createMulticastLock(TAG)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            // Older Android versions need an explicit multicast lock for reliable mDNS reception.
            if (Build.VERSION.SDK_INT <= 32 && multicastLock?.isHeld == false) {
                multicastLock.acquire()
            }
            startDiscovery(PAIRING_SERVICE, RoyallAdbEndpointType.PAIRING)
            startDiscovery(CONNECT_SERVICE, RoyallAdbEndpointType.CONNECT)
        } catch (error: Exception) {
            stop()
            mainHandler.post {
                listener.onDiscoveryError(error.message ?: "Could not start Wireless Debugging discovery.")
            }
        }
    }

    private fun startDiscovery(serviceType: String, endpointType: RoyallAdbEndpointType) {
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                mainHandler.post {
                    listener.onDiscoveryError("mDNS discovery failed for $serviceType (error $errorCode).")
                }
                stopDiscovery(this)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                try {
                    nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            mainHandler.post {
                                listener.onDiscoveryError("Could not resolve " + info.serviceName + " (error $errorCode).")
                            }
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val address = info.host?.hostAddress ?: return
                            val endpoint = RoyallAdbEndpoint(
                                host = address,
                                port = info.port,
                                type = endpointType,
                                isThisDevice = isLocalAddress(address),
                serviceName = info.serviceName
                            )
                            mainHandler.post { if (running.get()) listener.onEndpointFound(endpoint) }
                        }
                    })
                } catch (error: Exception) {
                    mainHandler.post {
                        listener.onDiscoveryError(error.message ?: "Could not resolve a Wireless Debugging service.")
                    }
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val address = serviceInfo.host?.hostAddress ?: return
                val endpoint = RoyallAdbEndpoint(
                    host = address,
                    port = serviceInfo.port,
                    type = endpointType,
                    isThisDevice = isLocalAddress(address),
                    serviceName = serviceInfo.serviceName
                )
                mainHandler.post { listener.onEndpointLost(endpoint) }
            }
        }

        discoveryListeners += discoveryListener
        nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
    }

    private fun stopDiscovery(discoveryListener: NsdManager.DiscoveryListener) {
        runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
        discoveryListeners.remove(discoveryListener)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        discoveryListeners.toList().forEach(::stopDiscovery)
        val lock = multicastLock
        if (lock?.isHeld == true) runCatching { lock.release() }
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
