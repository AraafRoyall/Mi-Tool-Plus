package com.maheshtechnicals.mitoolplus.royall.adb

import com.maheshtechnicals.mitoolplus.royall.adb.engine.RoyallAdbConnectionManager
import com.maheshtechnicals.mitoolplus.royall.adb.engine.RoyallAdbUsbBridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps a live Wireless ADB session available while the user switches apps.
 * The saved endpoint lets the service restore the transport if Android recreates
 * the service after process pressure or a transient network interruption.
 */
class RoyallAdbSessionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var reconnectJob: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("Maintaining Wireless ADB session"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )
        RoyallAdbUsbBridge.start(applicationContext)
        updateWifiLockIfNeeded(RoyallAdbConnectionManager.getInstance(applicationContext))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        reconnectJob?.cancel()
        reconnectJob = serviceScope.launch {
            val manager = RoyallAdbConnectionManager.getInstance(applicationContext)
            var waitingForSessionMs = 0L
            var sessionEverEstablished = manager.hasSavedSession()
            while (isActive) {
                val usbDevice = RoyallAdbUsbBridge.deviceFlow.value
                val usbConnected = usbDevice?.let { it.isConnected && it.isAuthorized } == true
                if (!manager.hasSavedSession() && !usbConnected) {
                    if (sessionEverEstablished || waitingForSessionMs >= 90000L) {
                        stopSelf()
                        break
                    }
                    delay(1000L)
                    waitingForSessionMs += 1000L
                    continue
                }
                sessionEverEstablished = true
                waitingForSessionMs = 0L

                if (manager.hasSavedSession() && !manager.connected() && !usbConnected) {
                    try {
                        manager.reconnectSavedSession()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                    }
                }

                val wirelessConnected = manager.connected()
                val connected = wirelessConnected || usbConnected
                val endpoint = manager.connectionEndpoint()
                updateWifiLockIfNeeded(manager)
                val message = when {
                    usbConnected -> "USB ADB connected · available while multitasking"
                    wirelessConnected -> "Connected to $endpoint · available while multitasking"
                    endpoint.isNotBlank() -> "Reconnecting to $endpoint"
                    else -> "Maintaining ADB connection"
                }
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(message))
                delay(if (connected) 15000L else 7000L)
            }
        }
        return START_STICKY
    }

    private fun updateWifiLockIfNeeded(manager: RoyallAdbConnectionManager) {
        val endpoint = manager.connectionEndpoint()
        if (endpoint.isBlank()) {
            if (!manager.hasSavedSession()) {
                wifiLock?.let { lock -> if (lock.isHeld) lock.release() }
                wifiLock = null
            }
            return
        }
        val host = endpoint.substringBeforeLast(':', endpoint).removePrefix("[").removeSuffix("]")
        if (host == "127.0.0.1" || host == "::1") {
            wifiLock?.let { lock -> if (lock.isHeld) lock.release() }
            wifiLock = null
            return
        }
        if (wifiLock?.isHeld == true) return

        val wifiManager = getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        @Suppress("DEPRECATION")
        val lock = wifiManager.createWifiLock(
            WifiManager.WIFI_MODE_FULL,
            "MiToolPlus:WirelessADB"
        )
        lock.setReferenceCounted(false)
        if (!lock.isHeld) lock.acquire()
        wifiLock = lock
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ADB connection",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps an active ADB connection available while multitasking."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("Royall ADB session active")
            .setContentText(message)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()

    override fun onDestroy() {
        reconnectJob?.cancel()
        serviceScope.cancel()
        wifiLock?.let { lock ->
            if (lock.isHeld) lock.release()
        }
        wifiLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "royall_adb_session"
        private const val NOTIFICATION_ID = 2407

        fun start(context: Context) {
            val intent = Intent(context, RoyallAdbSessionService::class.java)
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            context.applicationContext.stopService(
                Intent(context, RoyallAdbSessionService::class.java)
            )
        }
    }
}
