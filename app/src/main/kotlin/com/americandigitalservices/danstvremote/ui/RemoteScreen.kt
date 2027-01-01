package com.americandigitalservices.danstvremote.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import coil.compose.AsyncImage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import java.io.File
import java.util.Base64
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.model.TVCapability
import com.americandigitalservices.danstvremote.model.TVPlatform
import com.americandigitalservices.danstvremote.state.RemoteUiState
import com.americandigitalservices.danstvremote.state.RemoteViewModel
import com.americandigitalservices.danstvremote.storage.AppIconRepository
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentCyan
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentGreen
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentRed
import com.americandigitalservices.danstvremote.ui.theme.RemoteBackground
import com.americandigitalservices.danstvremote.ui.theme.RemoteBorder
import com.americandigitalservices.danstvremote.ui.theme.RemoteSurface
import com.americandigitalservices.danstvremote.ui.theme.RemoteSurfaceElevated
import com.americandigitalservices.danstvremote.ui.theme.RemoteTextPrimary
import com.americandigitalservices.danstvremote.ui.theme.RemoteTextSecondary

private enum class MainTab(val label: String) {
    REMOTE("Remote"),
    TV_CONTROLS("TV"),
    APPS("Apps"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(viewModel: RemoteViewModel) {
    val state by viewModel.uiState.collectAsState()
    val haptics = LocalHapticFeedback.current

    var selectedTab by remember { mutableStateOf(MainTab.REMOTE) }
    var showDevicePicker by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var activeSettingsTab by remember { mutableStateOf<SettingsTab?>(null) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var keyboardText by remember { mutableStateOf("") }
    var appSearch by remember { mutableStateOf("") }

    val hasExtras = TVCapability.EXTENDED_CONTROLS in state.currentCapabilities
    val tabs = remember(hasExtras) {
        if (hasExtras) listOf(MainTab.REMOTE, MainTab.TV_CONTROLS, MainTab.APPS)
        else listOf(MainTab.REMOTE, MainTab.APPS)
    }

    fun fire(action: String) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        viewModel.sendCommand(action)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(RemoteBackground)
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(RemoteSurfaceElevated)
                    .border(1.dp, RemoteBorder, CircleShape)
                    .clickable { showDevicePicker = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.isConnecting || state.isScanning) {
                    CircularProgressIndicator(modifier = Modifier.size(10.dp), strokeWidth = 1.5.dp)
                } else {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (state.connectedDevice != null) RemoteAccentGreen else Color(0xFFFBBF24)),
                    )
                }
                Icon(
                    imageVector = Icons.Default.Tv,
                    contentDescription = null,
                    tint = RemoteAccentCyan,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = state.connectedDevice?.name ?: "Select TV",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RemoteTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.weight(1f))

            // Double-width split Power On | Off pill with clear visual tap flash
            PowerSplitPill(
                isConnected = state.connectedDevice != null,
                onWake = { fire("turn_on") },
                onSleep = { fire("turn_off") },
            )

            Spacer(Modifier.width(8.dp))

            // Overflow menu
            Box {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(RemoteSurfaceElevated)
                        .border(1.dp, RemoteBorder, CircleShape)
                        .clickable { showMenu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreHoriz,
                        contentDescription = "More",
                        tint = RemoteTextPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Wake TV") },
                        onClick = {
                            showMenu = false
                            fire("turn_on")
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Sleep / Power Off TV") },
                        onClick = {
                            showMenu = false
                            fire("turn_off")
                        },
                    )
                    if (TVCapability.INPUT_SOURCE in state.currentCapabilities) {
                        DropdownMenuItem(
                            text = { Text("Switch Input / Source") },
                            onClick = {
                                showMenu = false
                                fire("input_source")
                            },
                        )
                    }
                    if (state.connectedDevice?.platform == TVPlatform.APPLE_TV) {
                        DropdownMenuItem(
                            text = { Text("Start Screensaver") },
                            onClick = {
                                showMenu = false
                                fire("screensaver")
                            },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Settings...") },
                        leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        onClick = {
                            showMenu = false
                            activeSettingsTab = SettingsTab.SETTINGS
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("About Dan's TV Remote") },
                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                        onClick = {
                            showMenu = false
                            activeSettingsTab = SettingsTab.ABOUT
                        },
                    )
                }
            }
        }

        // Adaptive body: 3-column tablet landscape, 2-column tablet portrait, tabbed phone
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val isWideTablet = maxWidth >= 840.dp
            val isMediumTablet = maxWidth >= 600.dp && maxWidth < 840.dp

            when {
                isWideTablet -> {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        DashboardPaneCard(
                            title = "Remote",
                            modifier = Modifier.weight(1.1f).fillMaxHeight(),
                        ) {
                            RemoteTabBody(
                                state = state,
                                showKeyboardBar = showKeyboardBar || state.appleTvKeyboardFocused,
                                keyboardText = keyboardText,
                                onKeyboardTextChange = {
                                    keyboardText = it
                                    if (state.connectedDevice?.platform == TVPlatform.APPLE_TV) {
                                        viewModel.updateLiveText(it)
                                    }
                                },
                                onToggleKeyboard = {
                                    showKeyboardBar = !showKeyboardBar
                                    if (!showKeyboardBar) {
                                        keyboardText = ""
                                        viewModel.resetLiveText()
                                    }
                                },
                                onSendText = {
                                    viewModel.sendText(keyboardText)
                                    keyboardText = ""
                                },
                                onBackspace = viewModel::sendBackspace,
                                onSeek = viewModel::seek,
                                onTouchBegan = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.touchBegan()
                                },
                                onTouchMoved = viewModel::touchMoved,
                                onTouchEnded = viewModel::touchEnded,
                                onEnableAppleTvNowPlaying = viewModel::startAppleTvAirPlayPairing,
                                onCommand = ::fire,
                            )
                        }
                        if (hasExtras) {
                            DashboardPaneCard(
                                title = "TV Controls",
                                modifier = Modifier.weight(0.95f).fillMaxHeight(),
                            ) {
                                ExtendedTvControlsBody(
                                    platform = state.connectedDevice?.platform,
                                    onCommand = ::fire,
                                )
                            }
                        }
                        DashboardPaneCard(
                            title = "Apps",
                            modifier = Modifier.weight(1.05f).fillMaxHeight(),
                        ) {
                            AppsGridBody(
                                apps = state.apps,
                                appIconPaths = state.appIconPaths,
                                searchQuery = appSearch,
                                onSearchChange = { appSearch = it },
                                onLaunch = { app ->
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.launchApp(app)
                                },
                                onPinToTop = viewModel::pinAppToTop,
                                onMoveApp = viewModel::moveApp,
                            )
                        }
                    }
                }
                isMediumTablet -> {
                    var rightTab by remember { mutableStateOf(MainTab.APPS) }
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        DashboardPaneCard(
                            title = "Remote",
                            modifier = Modifier.weight(1.05f).fillMaxHeight(),
                        ) {
                            RemoteTabBody(
                                state = state,
                                showKeyboardBar = showKeyboardBar || state.appleTvKeyboardFocused,
                                keyboardText = keyboardText,
                                onKeyboardTextChange = {
                                    keyboardText = it
                                    if (state.connectedDevice?.platform == TVPlatform.APPLE_TV) {
                                        viewModel.updateLiveText(it)
                                    }
                                },
                                onToggleKeyboard = {
                                    showKeyboardBar = !showKeyboardBar
                                    if (!showKeyboardBar) {
                                        keyboardText = ""
                                        viewModel.resetLiveText()
                                    }
                                },
                                onSendText = {
                                    viewModel.sendText(keyboardText)
                                    keyboardText = ""
                                },
                                onBackspace = viewModel::sendBackspace,
                                onSeek = viewModel::seek,
                                onTouchBegan = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.touchBegan()
                                },
                                onTouchMoved = viewModel::touchMoved,
                                onTouchEnded = viewModel::touchEnded,
                                onEnableAppleTvNowPlaying = viewModel::startAppleTvAirPlayPairing,
                                onCommand = ::fire,
                            )
                        }
                        DashboardPaneCard(
                            title = if (hasExtras) null else "Apps",
                            modifier = Modifier.weight(0.95f).fillMaxHeight(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (hasExtras) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.06f))
                                            .padding(3.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        listOf(MainTab.TV_CONTROLS, MainTab.APPS).forEach { tab ->
                                            val active = rightTab == tab
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(CircleShape)
                                                    .background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                                                    .clickable { rightTab = tab }
                                                    .padding(vertical = 7.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = if (tab == MainTab.TV_CONTROLS) "TV Controls" else "Apps",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (active) Color.White else Color.White.copy(alpha = 0.65f),
                                                )
                                            }
                                        }
                                    }
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    if (hasExtras && rightTab == MainTab.TV_CONTROLS) {
                                        ExtendedTvControlsBody(
                                            platform = state.connectedDevice?.platform,
                                            onCommand = ::fire,
                                        )
                                    } else {
                                        AppsGridBody(
                                            apps = state.apps,
                                            appIconPaths = state.appIconPaths,
                                            searchQuery = appSearch,
                                            onSearchChange = { appSearch = it },
                                            onLaunch = { app ->
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel.launchApp(app)
                                            },
                                            onPinToTop = viewModel::pinAppToTop,
                                            onMoveApp = viewModel::moveApp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Phone tab switcher
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.06f))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            tabs.forEach { tab ->
                                val isSelected = selectedTab == tab
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(CircleShape)
                                        .background(if (isSelected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                                        .clickable { selectedTab = tab }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = tab.label,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.65f),
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            when (selectedTab) {
                                MainTab.REMOTE -> RemoteTabBody(
                                    state = state,
                                    showKeyboardBar = showKeyboardBar || state.appleTvKeyboardFocused,
                                    keyboardText = keyboardText,
                                    onKeyboardTextChange = {
                                        keyboardText = it
                                        if (state.connectedDevice?.platform == TVPlatform.APPLE_TV) {
                                            viewModel.updateLiveText(it)
                                        }
                                    },
                                    onToggleKeyboard = {
                                        showKeyboardBar = !showKeyboardBar
                                        if (!showKeyboardBar) {
                                            keyboardText = ""
                                            viewModel.resetLiveText()
                                        }
                                    },
                                    onSendText = {
                                        viewModel.sendText(keyboardText)
                                        keyboardText = ""
                                    },
                                    onBackspace = viewModel::sendBackspace,
                                    onSeek = viewModel::seek,
                                    onTouchBegan = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.touchBegan()
                                    },
                                    onTouchMoved = viewModel::touchMoved,
                                    onTouchEnded = viewModel::touchEnded,
                                    onEnableAppleTvNowPlaying = viewModel::startAppleTvAirPlayPairing,
                                    onCommand = ::fire,
                                )
                                MainTab.TV_CONTROLS -> ExtendedTvControlsBody(
                                    platform = state.connectedDevice?.platform,
                                    onCommand = ::fire,
                                )
                                MainTab.APPS -> AppsGridBody(
                                    apps = state.apps,
                                    appIconPaths = state.appIconPaths,
                                    searchQuery = appSearch,
                                    onSearchChange = { appSearch = it },
                                    onLaunch = { app ->
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.launchApp(app)
                                        selectedTab = MainTab.REMOTE
                                    },
                                    onPinToTop = viewModel::pinAppToTop,
                                    onMoveApp = viewModel::moveApp,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Error / Status footer
        val footerText = state.errorMessage ?: state.statusMessage
        if (!footerText.isNullOrBlank()) {
            Text(
                text = footerText,
                fontSize = 11.sp,
                color = if (state.errorMessage != null) Color(0xFFF87171) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }

    if (showDevicePicker) {
        ModalBottomSheet(
            onDismissRequest = { showDevicePicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF141822),
            contentColor = RemoteTextPrimary,
        ) {
            DevicePickerSheetContent(
                state = state,
                onScan = viewModel::scanDevices,
                onConnect = viewModel::connect,
                onPair = viewModel::startPairing,
                onDisconnect = viewModel::disconnect,
                onUnpair = viewModel::unpair,
                onToggleAdb = viewModel::toggleFireTvAdbMode,
                onRenameGroup = viewModel::renameDeviceGroup,
                onRenameDevice = viewModel::renameDevice,
                onHideDevice = viewModel::hideDevice,
                onUnhideAll = viewModel::unhideAllDevices,
                onConnectDemo = viewModel::connectDemoTV,
                onDismiss = { showDevicePicker = false },
            )
        }
    }

    val pairingTarget = state.pairingTarget
    val pairingDevice = state.pairingDevice
    if (pairingTarget != null && pairingDevice != null) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.cancelPairing() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF141822),
            contentColor = RemoteTextPrimary,
        ) {
            PairingSheetContent(
                target = pairingTarget,
                deviceName = pairingDevice.name,
                isSubmitting = state.isSubmittingPin,
                errorMessage = state.errorMessage,
                onSubmitPin = viewModel::submitPairingPin,
                onCancel = viewModel::cancelPairing,
            )
        }
    }

    activeSettingsTab?.let { tab ->
        ModalBottomSheet(
            onDismissRequest = { activeSettingsTab = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF141822),
            contentColor = RemoteTextPrimary,
        ) {
            SettingsPanelSheetContent(
                state = state,
                initialTab = tab,
                onConnectDemo = viewModel::connectDemoTV,
                onDisconnect = viewModel::disconnect,
                onUnhideAll = viewModel::unhideAllDevices,
                onToggleHardwareVolumeKeys = viewModel::setHardwareVolumeKeysEnabled,
                onSelectTouchSensitivity = viewModel::setTouchSensitivity,
                onSelectLinkedAudio = viewModel::setLinkedAudioDevice,
                onExportWatchSyncBundle = viewModel::exportWatchSyncBundle,
                onCheckForUpdates = viewModel::checkForUpdates,
                onDismiss = { activeSettingsTab = null },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteTabBody(
    state: RemoteUiState,
    showKeyboardBar: Boolean,
    keyboardText: String,
    onKeyboardTextChange: (String) -> Unit,
    onToggleKeyboard: () -> Unit,
    onSendText: () -> Unit,
    onBackspace: () -> Unit,
    onSeek: (Int) -> Unit,
    onTouchBegan: () -> Unit,
    onTouchMoved: (Float, Float, Float) -> Unit,
    onTouchEnded: () -> Unit,
    onEnableAppleTvNowPlaying: () -> Unit,
    onCommand: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val connectedDev = state.connectedDevice
        val needsAirPlayPair = !state.isDemoMode &&
            connectedDev?.platform == TVPlatform.APPLE_TV &&
            !connectedDev.airplayPaired
        NowPlayingCard(
            nowPlaying = state.nowPlaying,
            appIconPaths = state.appIconPaths,
            showEnableNowPlaying = needsAirPlayPair,
            onEnableNowPlaying = onEnableAppleTvNowPlaying,
            onSeek = onSeek,
        )

        // Siri-style circular clickpad with continuous touch-hold-glide navigation
        Box(
            modifier = Modifier
                .size(236.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF394052), Color(0xFF232836)),
                    )
                )
                .border(1.5.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { onTouchBegan() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onTouchMoved(dragAmount.x, dragAmount.y, size.width.toFloat())
                        },
                        onDragEnd = { onTouchEnded() },
                        onDragCancel = { onTouchEnded() },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            // Directional zones
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
                    .size(56.dp)
                    .clip(CircleShape)
                    .clickable { onCommand("up") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Up", tint = RemoteTextPrimary)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp)
                    .size(56.dp)
                    .clip(CircleShape)
                    .clickable { onCommand("down") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Down", tint = RemoteTextPrimary)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 10.dp)
                    .size(56.dp)
                    .clip(CircleShape)
                    .clickable { onCommand("left") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Left", tint = RemoteTextPrimary)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 10.dp)
                    .size(56.dp)
                    .clip(CircleShape)
                    .clickable { onCommand("right") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Right", tint = RemoteTextPrimary)
            }

            // Center Select dome
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF171C28))
                    .border(2.dp, RemoteAccentCyan.copy(alpha = 0.80f), CircleShape)
                    .clickable { onCommand("select") },
                contentAlignment = Alignment.Center,
            ) {
                Text("OK", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = RemoteTextPrimary)
            }
        }

        // Siri Remote 2-Column Button Matrix (matching macOS & iOS layout)
        val pillHeight = 56.dp
        val vGap = 10.dp
        val hGap = 12.dp
        val rockerHeight = pillHeight * 2 + vGap

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(vGap),
        ) {
            // Row 1: Back (<) | TV / Home (hold = Control Center / Roku *)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(hGap),
            ) {
                SiriPillButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    height = pillHeight,
                    modifier = Modifier.weight(1f),
                    onClick = { onCommand("menu") },
                )
                SiriPillButton(
                    icon = Icons.Default.Tv,
                    contentDescription = if (state.connectedDevice?.platform == TVPlatform.ROKU) "Home (hold = *)" else "Home (hold = Control Center)",
                    height = pillHeight,
                    modifier = Modifier.weight(1f),
                    onClick = { onCommand("home") },
                    onLongClick = { onCommand("home_hold") },
                )
            }

            // Rows 2 & 3: [ Play/Pause over Mute ] | [ Vertical Volume Rocker (+/-) ]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(hGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(vGap),
                ) {
                    SiriPillButton(
                        icon = if (state.nowPlaying?.deviceState == "Playing") Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play / Pause",
                        height = pillHeight,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onCommand("play_pause") },
                    )
                    SiriPillButton(
                        icon = Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = "Mute",
                        height = pillHeight,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onCommand("mute") },
                    )
                }

                // Vertical Volume Rocker (+ over -)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(rockerHeight)
                        .clip(RoundedCornerShape(pillHeight / 2))
                        .background(RemoteSurfaceElevated)
                        .border(1.dp, RemoteBorder, RoundedCornerShape(pillHeight / 2)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clickable { onCommand("volume_up") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Volume Up",
                            tint = RemoteTextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.width(44.dp),
                        thickness = 1.dp,
                        color = RemoteBorder,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clickable { onCommand("volume_down") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Remove,
                            contentDescription = "Volume Down",
                            tint = RemoteTextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }

        if (showKeyboardBar) {
            val isLiveAppleTv = state.connectedDevice?.platform == TVPlatform.APPLE_TV && !state.isDemoMode
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (state.appleTvKeyboardFocused) {
                    Text(
                        text = "TV keyboard active — typing syncs live",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RemoteAccentCyan,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = keyboardText,
                        onValueChange = onKeyboardTextChange,
                        placeholder = {
                            Text(
                                if (isLiveAppleTv) "Type live to Apple TV..." else "Type text for TV...",
                                fontSize = 13.sp,
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(RemoteSurfaceElevated)
                            .border(1.dp, RemoteBorder, RoundedCornerShape(10.dp))
                            .clickable { onBackspace() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Backspace,
                            contentDescription = "Backspace",
                            tint = RemoteTextPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (!isLiveAppleTv) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(RemoteAccentCyan)
                                .clickable { onSendText() }
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                        ) {
                            Text("Send", color = Color(0xFF0A111A), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Utility row: Skip Back | Live Keyboard | Skip Forward (matching macOS & iOS capsule row)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(68.dp)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(RemoteSurfaceElevated)
                    .border(1.dp, RemoteBorder, CircleShape)
                    .clickable { onCommand("skip_backward") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Replay10, contentDescription = "Skip Back", tint = RemoteTextPrimary, modifier = Modifier.size(20.dp))
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(if (showKeyboardBar) RemoteAccentCyan.copy(alpha = 0.28f) else RemoteSurfaceElevated)
                    .border(
                        1.dp,
                        if (showKeyboardBar) RemoteAccentCyan.copy(alpha = 0.80f) else RemoteBorder,
                        CircleShape,
                    )
                    .clickable(onClick = onToggleKeyboard),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Keyboard, contentDescription = null, tint = RemoteTextPrimary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Keyboard", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = RemoteTextPrimary)
                if (state.appleTvKeyboardFocused) {
                    Spacer(Modifier.width(6.dp))
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(RemoteAccentGreen))
                }
            }

            Box(
                modifier = Modifier
                    .width(68.dp)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(RemoteSurfaceElevated)
                    .border(1.dp, RemoteBorder, CircleShape)
                    .clickable { onCommand("skip_forward") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Forward10, contentDescription = "Skip Forward", tint = RemoteTextPrimary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun NowPlayingCard(
    nowPlaying: NowPlayingInfo?,
    appIconPaths: Map<String, String>,
    showEnableNowPlaying: Boolean,
    onEnableNowPlaying: () -> Unit,
    onSeek: (Int) -> Unit,
) {
    val artBitmap = remember(nowPlaying?.artworkBase64) {
        nowPlaying?.artworkBase64?.let { b64 ->
            runCatching {
                val bytes = Base64.getDecoder().decode(b64)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val appIconFile = nowPlaying?.appId?.let { appIconPaths[it] }?.let { File(it) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(RemoteSurface)
            .border(1.dp, RemoteBorder, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(RemoteSurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    artBitmap != null -> Image(
                        bitmap = artBitmap,
                        contentDescription = nowPlaying?.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    appIconFile != null -> AsyncImage(
                        model = appIconFile,
                        contentDescription = nowPlaying?.appName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    !nowPlaying?.appId.isNullOrBlank() || !nowPlaying?.appName.isNullOrBlank() -> {
                        val visual = appFallbackVisual(
                            nowPlaying?.appId.orEmpty(),
                            nowPlaying?.appName.orEmpty(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.linearGradient(visual.colors)),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                visual.label != null -> Text(
                                    text = visual.label,
                                    color = Color.White,
                                    fontSize = if (visual.label.length <= 2) 15.sp else 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                )
                                visual.icon != null -> Icon(
                                    visual.icon,
                                    contentDescription = nowPlaying?.appName,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                    else -> Icon(Icons.Default.Tv, contentDescription = null, tint = RemoteAccentCyan)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = nowPlaying?.title ?: "Nothing Playing",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RemoteTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = when {
                    !nowPlaying?.artist.isNullOrBlank() && nowPlaying?.artist != nowPlaying?.title -> nowPlaying?.artist
                    !nowPlaying?.appName.isNullOrBlank() && nowPlaying?.appName != nowPlaying?.title -> nowPlaying?.appName
                    else -> nowPlaying?.appName ?: "Idle"
                }
                Text(
                    text = subtitle ?: "Idle",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (showEnableNowPlaying) {
                Text(
                    text = "Enable Live",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RemoteAccentCyan,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(RemoteAccentCyan.copy(alpha = 0.18f))
                        .border(1.dp, RemoteAccentCyan.copy(alpha = 0.5f), CircleShape)
                        .clickable(onClick = onEnableNowPlaying)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            } else {
                val stateLabel = nowPlaying?.deviceState ?: "Idle"
                val isPlaying = stateLabel == "Playing"
                val isActive = stateLabel == "Active"
                Text(
                    text = stateLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        isPlaying -> RemoteAccentGreen
                        isActive -> RemoteAccentCyan
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            when {
                                isPlaying -> RemoteAccentGreen.copy(alpha = 0.16f)
                                isActive -> RemoteAccentCyan.copy(alpha = 0.16f)
                                else -> Color.White.copy(alpha = 0.08f)
                            },
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        val total = nowPlaying?.totalTime ?: 0
        if (total > 0) {
            val pos = (nowPlaying?.position ?: 0).coerceIn(0, total)
            Slider(
                value = pos.toFloat(),
                onValueChange = { onSeek(it.toInt()) },
                valueRange = 0f..total.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = RemoteAccentCyan,
                ),
                modifier = Modifier.height(24.dp),
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(formatDuration(pos), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(formatDuration(total), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ExtendedTvControlsBody(platform: TVPlatform?, onCommand: (String) -> Unit) {
    val isRoku = platform == TVPlatform.ROKU
    val isSamsung = platform == TVPlatform.SAMSUNG

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Inputs & Channels", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("HDMI 1" to "hdmi1", "HDMI 2" to "hdmi2", "HDMI 3" to "hdmi3", "HDMI 4" to "hdmi4").forEach { (label, cmd) ->
                PillButton(label = label, modifier = Modifier.weight(1f), onClick = { onCommand(cmd) })
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(label = "Source", modifier = Modifier.weight(1f), onClick = { onCommand("input_source") })
            PillButton(label = "TV", modifier = Modifier.weight(1f), onClick = { onCommand("tv_tuner") })
            PillButton(label = "CH −", modifier = Modifier.weight(1f), onClick = { onCommand("channel_down") })
            PillButton(label = "CH +", modifier = Modifier.weight(1f), onClick = { onCommand("channel_up") })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(label = "Prev CH", modifier = Modifier.weight(1f), onClick = { onCommand("channel_prev") })
            PillButton(label = "Guide", modifier = Modifier.weight(1f), onClick = { onCommand("guide") })
            PillButton(
                label = if (isRoku) "* Options" else "Settings",
                modifier = Modifier.weight(1f),
                onClick = { onCommand(if (isRoku) "info" else "settings_menu") },
            )
            PillButton(label = "CC", modifier = Modifier.weight(1f), onClick = { onCommand("captions") })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                label = if (isRoku) "Replay ↺" else "Search",
                modifier = Modifier.weight(1f),
                onClick = { onCommand(if (isRoku) "instant_replay" else "search") },
            )
            if (isSamsung) {
                PillButton(label = "Tools", modifier = Modifier.weight(1f), onClick = { onCommand("tools") })
            } else if (isRoku) {
                PillButton(label = "Search", modifier = Modifier.weight(1f), onClick = { onCommand("search") })
            }
            PillButton(label = "Info", modifier = Modifier.weight(1f), onClick = { onCommand("info") })
            PillButton(label = "Exit", modifier = Modifier.weight(1f), onClick = { onCommand("exit") })
        }
        if (isSamsung || platform == TVPlatform.LG || platform == TVPlatform.SONY) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(label = "Aspect", modifier = Modifier.weight(1f), onClick = { onCommand("aspect_ratio") })
                if (isSamsung || platform == TVPlatform.SONY) {
                    PillButton(label = "Sleep", modifier = Modifier.weight(1f), onClick = { onCommand("sleep_timer") })
                }
            }
        }

        Text("Playback", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                Icons.Default.FastRewind to "rewind",
                Icons.Default.PlayArrow to "play",
                Icons.Default.Pause to "pause",
                Icons.Default.Stop to "stop",
                Icons.Default.FastForward to "skip_forward",
            ).forEach { (icon, cmd) ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(RemoteSurfaceElevated)
                        .border(1.dp, RemoteBorder, RoundedCornerShape(10.dp))
                        .clickable { onCommand(cmd) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = cmd, tint = RemoteTextPrimary, modifier = Modifier.size(18.dp))
                }
            }
        }

        Text("Color Keys", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Color(0xFFEF4444) to "color_red",
                Color(0xFF22C55E) to "color_green",
                Color(0xFFEAB308) to "color_yellow",
                Color(0xFF3B82F6) to "color_blue",
            ).forEach { (color, cmd) ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(color.copy(alpha = 0.42f))
                        .border(1.5.dp, color.copy(alpha = 0.88f), RoundedCornerShape(10.dp))
                        .clickable { onCommand(cmd) },
                )
            }
        }

        Text("Number Pad", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(if (isRoku) "*" else "−", "0", "↵"),
        )
        rows.forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { label ->
                    val cmd = when (label) {
                        "*" -> "info"
                        "−" -> "num_dash"
                        "↵" -> "select"
                        else -> "num_$label"
                    }
                    PillButton(label = label, modifier = Modifier.weight(1f), onClick = { onCommand(cmd) })
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppsGridBody(
    apps: List<TVApp>,
    appIconPaths: Map<String, String>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onLaunch: (TVApp) -> Unit,
    onPinToTop: (String) -> Unit,
    onMoveApp: (String, Int) -> Unit,
) {
    val filtered = remember(apps, searchQuery) {
        if (searchQuery.isBlank()) apps
        else apps.filter { it.name.contains(searchQuery, ignoreCase = true) }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Search apps... (long-press to reorder)", fontSize = 13.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No apps available", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 86.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { app ->
                    val localIconPath = appIconPaths[app.id]
                    val tileVisual = appFallbackVisual(app.id, app.name)
                    var showOrderMenu by remember(app.id) { mutableStateOf(false) }

                    Box {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(RemoteSurfaceElevated)
                                .border(1.dp, RemoteBorder, RoundedCornerShape(14.dp))
                                .combinedClickable(
                                    onClick = { onLaunch(app) },
                                    onLongClick = { showOrderMenu = true },
                                )
                                .padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Brush.linearGradient(tileVisual.colors)),
                                contentAlignment = Alignment.Center,
                            ) {
                                when {
                                    localIconPath != null -> {
                                        AsyncImage(
                                            model = File(localIconPath),
                                            contentDescription = app.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                    AppIconRepository.isLocalNetworkUrl(app.iconUrl) -> {
                                        AsyncImage(
                                            model = app.iconUrl,
                                            contentDescription = app.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                    tileVisual.label != null -> {
                                        Text(
                                            text = tileVisual.label,
                                            color = Color.White,
                                            fontSize = when {
                                                tileVisual.label.length <= 2 -> 21.sp
                                                tileVisual.label.length <= 3 -> 16.sp
                                                else -> 13.sp
                                            },
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                        )
                                    }
                                    else -> {
                                        Icon(
                                            tileVisual.icon ?: Icons.Default.Apps,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = app.name,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = RemoteTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        DropdownMenu(
                            expanded = showOrderMenu,
                            onDismissRequest = { showOrderMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Move to Top") },
                                onClick = {
                                    showOrderMenu = false
                                    onPinToTop(app.id)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Move Earlier") },
                                onClick = {
                                    showOrderMenu = false
                                    onMoveApp(app.id, -1)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Move Later") },
                                onClick = {
                                    showOrderMenu = false
                                    onMoveApp(app.id, +1)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class AppTileVisual(
    val colors: List<Color>,
    val label: String? = null,
    val icon: ImageVector? = null,
)

private fun appFallbackVisual(appId: String, appName: String): AppTileVisual {
    val idLower = appId.lowercase()
    val nameLower = appName.lowercase()
    val key = "$idLower $nameLower"
    return when {
        idLower == "com.apple.tvsettings" -> AppTileVisual(listOf(Color(0xFF6B7280), Color(0xFF374151)), icon = Icons.Default.Settings)
        idLower == "com.apple.tvappstore" -> AppTileVisual(listOf(Color(0xFF38BDF8), Color(0xFF1D4ED8)), icon = Icons.Default.ShoppingBag)
        idLower == "com.apple.tvsearch" -> AppTileVisual(listOf(Color(0xFF64748B), Color(0xFF334155)), icon = Icons.Default.Search)
        idLower == "com.apple.tvhomesharing" -> AppTileVisual(listOf(Color(0xFFFB923C), Color(0xFFEA580C)), icon = Icons.Default.Computer)
        idLower == "com.apple.sing" -> AppTileVisual(listOf(Color(0xFFF43F5E), Color(0xFFBE123C)), icon = Icons.Default.Mic)
        idLower == "com.apple.tvmusic" || "apple music" in nameLower -> AppTileVisual(listOf(Color(0xFFFA2D48), Color(0xFFBE123C)), icon = Icons.Default.MusicNote)
        idLower == "com.apple.podcasts" || "podcast" in nameLower -> AppTileVisual(listOf(Color(0xFFA855F7), Color(0xFF6D28D9)), icon = Icons.Default.Podcasts)
        idLower == "com.apple.tvphotos" || "photos" in nameLower -> AppTileVisual(listOf(Color(0xFF38BDF8), Color(0xFF0284C7)), icon = Icons.Default.Photo)
        idLower == "com.apple.fitness" || "fitness" in nameLower -> AppTileVisual(listOf(Color(0xFF84CC16), Color(0xFF4D7C0F)), icon = Icons.Default.FitnessCenter)
        idLower == "com.apple.arcade" || "arcade" in nameLower -> AppTileVisual(listOf(Color(0xFFEF4444), Color(0xFF991B1B)), icon = Icons.Default.SportsEsports)
        idLower == "com.apple.facetime" || "facetime" in nameLower -> AppTileVisual(listOf(Color(0xFF22C55E), Color(0xFF15803D)), icon = Icons.Default.Videocam)
        "netflix" in key -> AppTileVisual(listOf(Color(0xFFE50914), Color(0xFF8B0000)), label = "N")
        "youtube tv" in nameLower || "tv.youtube" in idLower -> AppTileVisual(listOf(Color(0xFFDC2626), Color(0xFF7F1D1D)), label = "YTV")
        "youtube" in key -> AppTileVisual(listOf(Color(0xFFFF0000), Color(0xFFB91C1C)), icon = Icons.Default.PlayArrow)
        "tvwatchlist" in idLower || "tv.apple" in idLower || "apple tv" in nameLower -> AppTileVisual(listOf(Color(0xFF27272A), Color(0xFF09090B)), label = "tv")
        "disney" in key -> AppTileVisual(listOf(Color(0xFF1E40AF), Color(0xFF0F172A)), label = "D+")
        "primevideo" in idLower || "prime video" in nameLower || "avod" in idLower -> AppTileVisual(listOf(Color(0xFF0284C7), Color(0xFF075985)), label = "prime")
        "hulu" in key -> AppTileVisual(listOf(Color(0xFF1CE783), Color(0xFF047857)), label = "hulu")
        "hbo" in key || "play.max" in idLower || nameLower == "max" -> AppTileVisual(listOf(Color(0xFF2563EB), Color(0xFF1E1B4B)), label = "max")
        "spotify" in key -> AppTileVisual(listOf(Color(0xFF1DB954), Color(0xFF15803D)), icon = Icons.Default.MusicNote)
        "plex" in key -> AppTileVisual(listOf(Color(0xFFE5A00D), Color(0xFFB45309)), label = "plex")
        "peacock" in key -> AppTileVisual(listOf(Color(0xFF3F3F46), Color(0xFF18181B)), label = "PCK")
        "paramount" in key || "cbs" in idLower -> AppTileVisual(listOf(Color(0xFF0064FF), Color(0xFF1E3A8A)), label = "P+")
        "twitch" in key -> AppTileVisual(listOf(Color(0xFF9146FF), Color(0xFF5B21B6)), icon = Icons.Default.LiveTv)
        "espn" in key -> AppTileVisual(listOf(Color(0xFFDC2626), Color(0xFF991B1B)), label = "ESPN")
        "crunchyroll" in key -> AppTileVisual(listOf(Color(0xFFF97316), Color(0xFFC2410C)), label = "CR")
        "tubi" in key -> AppTileVisual(listOf(Color(0xFF7C3AED), Color(0xFF4C1D95)), label = "tubi")
        "pluto" in key -> AppTileVisual(listOf(Color(0xFFEAB308), Color(0xFFA16207)), label = "pluto")
        "roku" in key -> AppTileVisual(listOf(Color(0xFF7C3AED), Color(0xFF4C1D95)), icon = Icons.Default.Tv)
        else -> {
            val palette = listOf(
                listOf(Color(0xFF2563EB), Color(0xFF1E3A8A)),
                listOf(Color(0xFF0D9488), Color(0xFF115E59)),
                listOf(Color(0xFF7C3AED), Color(0xFF4C1D95)),
                listOf(Color(0xFFEA580C), Color(0xFF9A3412)),
                listOf(Color(0xFFDB2777), Color(0xFF831843)),
                listOf(Color(0xFF0284C7), Color(0xFF0C4A6E)),
            )
            val colors = palette[(appName.hashCode().and(0x7FFFFFFF)) % palette.size]
            val words = appName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val monogram = when {
                words.size >= 2 -> "${words[0].first()}${words[1].first()}".uppercase()
                words.size == 1 && words[0].length >= 2 -> words[0].take(2).uppercase()
                words.size == 1 -> words[0].uppercase()
                else -> null
            }
            AppTileVisual(colors = colors, label = monogram, icon = if (monogram == null) Icons.Default.Apps else null)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SiriPillButton(
    icon: ImageVector,
    contentDescription: String,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .background(RemoteSurfaceElevated)
            .border(1.dp, RemoteBorder, CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = RemoteTextPrimary, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun PowerSplitPill(
    isConnected: Boolean,
    onWake: () -> Unit,
    onSleep: () -> Unit,
) {
    var flashedSide by remember { mutableStateOf<String?>(null) }
    var flashTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(flashTick) {
        if (flashedSide != null) {
            delay(550)
            flashedSide = null
        }
    }

    val borderTint = when (flashedSide) {
        "on" -> RemoteAccentGreen
        "off" -> RemoteAccentRed
        else -> RemoteBorder
    }

    Row(
        modifier = Modifier
            .width(92.dp)
            .height(36.dp)
            .clip(CircleShape)
            .background(RemoteSurfaceElevated)
            .border(if (flashedSide != null) 1.5.dp else 1.dp, borderTint, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(if (flashedSide == "on") RemoteAccentGreen.copy(alpha = 0.50f) else Color.Transparent)
                .clickable {
                    flashedSide = "on"
                    flashTick++
                    onWake()
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.PowerSettingsNew,
                contentDescription = "Power On",
                tint = when {
                    flashedSide == "on" -> Color.White
                    isConnected -> RemoteAccentGreen
                    else -> RemoteTextSecondary
                },
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(2.dp))
            Text(
                text = "On",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    flashedSide == "on" -> Color.White
                    isConnected -> RemoteAccentGreen
                    else -> RemoteTextSecondary
                },
                maxLines = 1,
            )
        }

        Box(
            modifier = Modifier
                .width(1.dp)
                .height(20.dp)
                .background(RemoteBorder),
        )

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(if (flashedSide == "off") RemoteAccentRed.copy(alpha = 0.50f) else Color.Transparent)
                .clickable {
                    flashedSide = "off"
                    flashTick++
                    onSleep()
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.PowerSettingsNew,
                contentDescription = "Power Off",
                tint = when {
                    flashedSide == "off" -> Color.White
                    isConnected -> RemoteAccentRed
                    else -> RemoteTextSecondary
                },
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(2.dp))
            Text(
                text = "Off",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    flashedSide == "off" -> Color.White
                    isConnected -> RemoteAccentRed
                    else -> RemoteTextSecondary
                },
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PillButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(RemoteSurfaceElevated)
            .border(1.dp, RemoteBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = RemoteTextPrimary)
    }
}

@Composable
private fun DashboardPaneCard(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF151923))
            .border(1.dp, RemoteBorder, RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = RemoteTextSecondary,
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
    }
}

private fun formatDuration(totalSeconds: Int): String {
    val s = totalSeconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
