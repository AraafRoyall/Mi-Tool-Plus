package com.maheshtechnicals.mitoolplus.royall.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.maheshtechnicals.mitoolplus.ui.theme.MiToolTheme
import com.maheshtechnicals.mitoolplus.viewmodel.MiToolViewModel
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbUsbBridge
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbConnectionManager
import kotlinx.coroutines.launch

class RoyallAdbActivity : ComponentActivity() {

    private val viewModel: MiToolViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        com.maheshtechnicals.mitoolplus.usb.UsbHub.attachActivity(this)
        RoyallAdbUsbBridge.start(this)

        setContent {
            val themeMode by viewModel.themeMode.collectAsState()
            MiToolTheme(themeMode = themeMode) {
                RoyallAdbScreen(onBack = { finish() })
            }
        }
    }
    override fun onResume() {
        super.onResume()
        com.maheshtechnicals.mitoolplus.usb.UsbHub.attachActivity(this)
        RoyallAdbUsbBridge.start(this)

        lifecycleScope.launch {
            val manager = RoyallAdbConnectionManager.getInstance(applicationContext)
            val usbConnected = RoyallAdbUsbBridge.deviceFlow.value
                ?.let { it.isConnected && it.isAuthorized } == true
            if (!usbConnected && manager.hasSavedSession() && !manager.connected()) {
                manager.reconnectSavedSession()
            }
        }
    }

}
