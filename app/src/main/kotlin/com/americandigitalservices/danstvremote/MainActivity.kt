package com.americandigitalservices.danstvremote

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import com.americandigitalservices.danstvremote.state.RemoteViewModel
import com.americandigitalservices.danstvremote.ui.RemoteScreen
import com.americandigitalservices.danstvremote.ui.theme.DansTVRemoteTheme

class MainActivity : ComponentActivity() {
    private val viewModel: RemoteViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge-to-edge without calling deprecated setStatusBarColor / setNavigationBarColor /
        // LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES shims.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            DansTVRemoteTheme {
                RemoteScreen(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.reconnectIfNeeded()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val state = viewModel.uiState.value
        if (state.connectedDevice != null) {
            if (state.hardwareVolumeKeysEnabled) {
                when (keyCode) {
                    KeyEvent.KEYCODE_VOLUME_UP -> {
                        viewModel.sendCommand("volume_up")
                        return true
                    }
                    KeyEvent.KEYCODE_VOLUME_DOWN -> {
                        viewModel.sendCommand("volume_down")
                        return true
                    }
                    KeyEvent.KEYCODE_VOLUME_MUTE -> {
                        viewModel.sendCommand("mute")
                        return true
                    }
                }
            }
            // Route hardware/Bluetooth keyboard media & navigation keys when no text field is active
            if (state.pairingTarget == null) {
                val mapped = when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> "up"
                    KeyEvent.KEYCODE_DPAD_DOWN -> "down"
                    KeyEvent.KEYCODE_DPAD_LEFT -> "left"
                    KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
                    KeyEvent.KEYCODE_DPAD_CENTER -> "select"
                    KeyEvent.KEYCODE_ESCAPE -> "menu"
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "play_pause"
                    KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "skip_forward"
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> "skip_backward"
                    else -> null
                }
                if (mapped != null) {
                    viewModel.sendCommand(mapped)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
