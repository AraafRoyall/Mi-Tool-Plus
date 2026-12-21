package com.maheshtechnicals.mitoolplus.royall.ui

import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.maheshtechnicals.mitoolplus.data.repository.PersistedSettings
import com.maheshtechnicals.mitoolplus.data.repository.SettingsRepository
import com.maheshtechnicals.mitoolplus.ui.theme.AppThemeMode
import com.maheshtechnicals.mitoolplus.ui.theme.DarkBackground
import com.maheshtechnicals.mitoolplus.ui.theme.LightBackground
import com.maheshtechnicals.mitoolplus.ui.theme.MiToolTheme
import com.maheshtechnicals.mitoolplus.royall.adb.engine.RoyallAdbUsbBridge
import com.maheshtechnicals.mitoolplus.royall.adb.engine.RoyallAdbConnectionManager
import com.maheshtechnicals.mitoolplus.royall.fastboot.RoyallFastbootToolScreen
import com.maheshtechnicals.mitoolplus.royall.edl.RoyallEdlScreen
import com.maheshtechnicals.mitoolplus.royall.heimdall.RoyallHeimdallScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class RoyallAdbActivity : ComponentActivity() {

    private val settingsRepository by lazy { SettingsRepository(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        com.maheshtechnicals.mitoolplus.usb.UsbHub.attachActivity(this)
        RoyallAdbUsbBridge.start(this)

        // Match the activity's first frame to the saved app theme before Compose is drawn.
        lifecycleScope.launch {
            val initialSettings = runCatching {
                settingsRepository.settingsFlow.first()
            }.getOrElse { PersistedSettings() }

            val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) !=
                Configuration.UI_MODE_NIGHT_NO
            val dark = when (initialSettings.themeMode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> systemDark
            }
            window.setBackgroundDrawable(
                ColorDrawable(
                    if (dark) DarkBackground.toArgbColor() else LightBackground.toArgbColor()
                )
            )
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }

            setContent {
                val settings by settingsRepository.settingsFlow.collectAsState(initial = initialSettings)
                MiToolTheme(themeMode = settings.themeMode) {
                    var selectedTool by rememberSaveable { mutableStateOf("home") }
                    BackHandler(enabled = selectedTool != "home") {
                        selectedTool = "home"
                    }
                    when (selectedTool) {
                        "adb" -> RoyallAdbScreen(onBack = { selectedTool = "home" })
                        "fastboot" -> RoyallFastbootToolScreen(onBack = { selectedTool = "home" })
                        "edl" -> RoyallEdlScreen(onBack = { selectedTool = "home" })
                        "heimdall" -> RoyallHeimdallScreen(onBack = { selectedTool = "home" })
                        else -> RoyallToolsHomeScreen(
                            onBack = { finish() },
                            onOpenAdb = { selectedTool = "adb" },
                            onOpenFastboot = { selectedTool = "fastboot" },
                            onOpenEdl = { selectedTool = "edl" },
                            onOpenHeimdall = { selectedTool = "heimdall" }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        com.maheshtechnicals.mitoolplus.usb.UsbHub.attachActivity(this)

        lifecycleScope.launch {
            val manager = RoyallAdbConnectionManager.getInstance(applicationContext)
            val usbConnected = RoyallAdbUsbBridge.deviceFlow.value
                ?.let { it.isConnected && it.isAuthorized } == true
            if (manager.isAutoReconnectEnabled() && !usbConnected && manager.hasSavedSession() && !manager.connected()) {
                manager.reconnectSavedSession()
            }
        }
    }
}

private fun androidx.compose.ui.graphics.Color.toArgbColor(): Int =
    (alpha * 0xFF).toInt().shl(24) or
        (red * 0xFF).toInt().shl(16) or
        (green * 0xFF).toInt().shl(8) or
        (blue * 0xFF).toInt()
