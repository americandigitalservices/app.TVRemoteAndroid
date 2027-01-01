package com.americandigitalservices.danstvremote.wear

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.americandigitalservices.danstvremote.state.RemoteUiState
import com.americandigitalservices.danstvremote.state.RemoteViewModel
import com.americandigitalservices.danstvremote.sync.WearWidgetSnapshot
import com.americandigitalservices.danstvremote.sync.WearWidgetStateStore

class WearMainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_QUICK_ACTION = "extra_quick_action"
        const val EXTRA_DEMO_MODE = "extra_demo_mode"
        const val EXTRA_START_PAGE = "extra_start_page"
    }

    private val viewModel: RemoteViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialPage = intent?.getIntExtra(EXTRA_START_PAGE, 0) ?: 0
        handleIncomingIntent(intent)

        setContent {
            WearRemoteScreen(
                viewModel = viewModel,
                initialPage = initialPage,
                onWidgetStateUpdated = ::persistAndRefreshWearSurfaces,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.reconnectIfNeeded()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_DEMO_MODE, false) && !viewModel.uiState.value.isDemoMode) {
            viewModel.connectDemoTV()
        }
        val quickAction = intent.getStringExtra(EXTRA_QUICK_ACTION)
        if (!quickAction.isNullOrBlank() && quickAction != "open") {
            viewModel.sendCommand(quickAction)
        }
    }

    private fun persistAndRefreshWearSurfaces(state: RemoteUiState) {
        val dev = state.connectedDevice
        val snapshot = WearWidgetSnapshot(
            deviceId = dev?.id,
            deviceName = dev?.name,
            platformName = dev?.platform?.displayName,
            isConnected = dev != null,
            isDemoMode = state.isDemoMode,
            nowPlayingTitle = state.nowPlaying?.title?.ifBlank { null },
            isPlaying = state.nowPlaying?.isPlaying == true,
            linkedAudioName = state.linkedAudioDeviceForConnectedTV?.name,
        )
        WearWidgetStateStore.save(this, snapshot)
        runCatching {
            TileService.getUpdater(this).requestUpdate(WearTileService::class.java)
        }
        runCatching {
            ComplicationDataSourceUpdateRequester.create(
                this,
                ComponentName(this, WearComplicationService::class.java),
            ).requestUpdateAll()
        }
    }
}
