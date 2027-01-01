package com.americandigitalservices.danstvremote.wear

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SettingsInputHdmi
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.HorizontalPageIndicator
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PageIndicatorState
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.model.TVDevice
import com.americandigitalservices.danstvremote.state.RemoteUiState
import com.americandigitalservices.danstvremote.state.RemoteViewModel
import com.americandigitalservices.danstvremote.sync.LocalWatchSync
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private val WearBg = Color(0xFF070A12)
private val WearSurface = Color(0xFF151C2B)
private val WearElevated = Color(0xFF1F293D)
private val WearBorder = Color(0x26FFFFFF)
private val WearCyan = Color(0xFF38BDF8)
private val WearGreen = Color(0xFF4ADE80)
private val WearRed = Color(0xFFF87171)
private val WearAmber = Color(0xFFFBBF24)
private val WearTextSecondary = Color(0xB3FFFFFF)

private enum class WearPowerFlash { NONE, ON, OFF }

@Composable
fun WearRemoteScreen(
    viewModel: RemoteViewModel,
    initialPage: Int = 0,
    onWidgetStateUpdated: (RemoteUiState) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    val pagerState = rememberPagerState(initialPage = initialPage.coerceIn(0, 2), pageCount = { 3 })
    val crownAccumulator = remember { WearCrownAccumulator(pixelsPerStep = 34f, maxStepsPerEvent = 3) }
    var volumeHudLevel by remember { mutableFloatStateOf(0.5f) }
    var volumeHudText by remember { mutableStateOf<String?>(null) }
    var showPhoneSyncOverlay by remember { mutableStateOf(false) }

    // Keep Wear Tile & Watch Face Complication in sync with connected device & Now Playing
    LaunchedEffect(
        state.connectedDevice?.id,
        state.connectedDevice?.name,
        state.isDemoMode,
        state.nowPlaying?.title,
        state.nowPlaying?.deviceState,
        state.linkedAudioDeviceForConnectedTV?.name,
    ) {
        onWidgetStateUpdated(state)
    }

    // Auto-clear volume HUD after 1.6s
    LaunchedEffect(volumeHudText) {
        if (volumeHudText != null) {
            delay(1_600L)
            volumeHudText = null
        }
    }

    // Auto-clear transient status banner
    LaunchedEffect(state.statusMessage, state.errorMessage) {
        if (state.statusMessage != null || state.errorMessage != null) {
            delay(2_200L)
            viewModel.clearMessages()
        }
    }

    fun triggerHaptic(strong: Boolean = false) {
        view.performHapticFeedback(
            if (strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.CLOCK_TICK
        )
    }

    fun sendVolumeStep(up: Boolean) {
        val action = if (up) "volume_up" else "volume_down"
        viewModel.sendCommand(action)
        volumeHudLevel = (volumeHudLevel + if (up) 0.08f else -0.08f).coerceIn(0.05f, 1f)
        val audioName = state.linkedAudioDeviceForConnectedTV?.name
        val prefix = if (audioName != null) "${audioName.take(8)} " else ""
        volumeHudText = if (up) "${prefix}Vol +" else "${prefix}Vol −"
        triggerHaptic()
    }

    val pageIndicatorState = remember(pagerState) {
        object : PageIndicatorState {
            override val pageOffset: Float get() = pagerState.currentPageOffsetFraction
            override val selectedPage: Int get() = pagerState.currentPage
            override val pageCount: Int get() = pagerState.pageCount
        }
    }

    MaterialTheme {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(WearBg),
            vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
            timeText = {
                if (pagerState.currentPage != 0 && volumeHudText == null && !showPhoneSyncOverlay && state.pairingTarget == null) {
                    TimeText()
                }
            },
            pageIndicator = {
                if (!showPhoneSyncOverlay && state.pairingTarget == null) {
                    HorizontalPageIndicator(
                        pageIndicatorState = pageIndicatorState,
                        modifier = Modifier.padding(bottom = 3.dp),
                        selectedColor = WearCyan,
                        unselectedColor = Color.White.copy(alpha = 0.25f),
                    )
                }
            },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(WearBg),
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    when (page) {
                        0 -> WearCoreRemotePage(
                            state = state,
                            crownAccumulator = crownAccumulator,
                            onOpenDevices = { scope.launch { pagerState.animateScrollToPage(2) } },
                            onSendCommand = { action ->
                                triggerHaptic()
                                viewModel.sendCommand(action)
                            },
                            onVolumeStep = ::sendVolumeStep,
                            onToggleMute = {
                                triggerHaptic(strong = true)
                                viewModel.sendCommand("mute")
                                volumeHudText = "Mute"
                            },
                        )

                        1 -> WearMediaAndPowerPage(
                            state = state,
                            onSendCommand = { action ->
                                triggerHaptic()
                                viewModel.sendCommand(action)
                            },
                            onVolumeStep = ::sendVolumeStep,
                            onToggleMute = {
                                triggerHaptic(strong = true)
                                viewModel.sendCommand("mute")
                                volumeHudText = "Mute"
                            },
                        )

                        2 -> WearDevicesAndAppsPage(
                            state = state,
                            onScan = {
                                triggerHaptic()
                                viewModel.scanDevices()
                            },
                            onOpenPhoneSync = {
                                triggerHaptic()
                                showPhoneSyncOverlay = true
                            },
                            onToggleDemo = {
                                triggerHaptic()
                                if (state.isDemoMode) {
                                    viewModel.disconnect()
                                } else {
                                    viewModel.connectDemoTV()
                                    scope.launch { pagerState.animateScrollToPage(0) }
                                }
                            },
                            onSelectDevice = { device ->
                                triggerHaptic()
                                viewModel.connect(device)
                                if (device.paired) {
                                    scope.launch { pagerState.animateScrollToPage(0) }
                                }
                            },
                            onLaunchApp = { app ->
                                triggerHaptic()
                                viewModel.launchApp(app)
                                scope.launch { pagerState.animateScrollToPage(0) }
                            },
                        )
                    }
                }

                // Curved Outer-Rim Rotary Volume Arc HUD (hugs circular Wear OS bezel)
                AnimatedVisibility(
                    visible = volumeHudText != null,
                    enter = fadeIn(tween(120)),
                    exit = fadeOut(tween(240)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    CurvedRimVolumeArc(
                        progress = volumeHudLevel,
                        label = volumeHudText.orEmpty(),
                    )
                }

                // Subtle floating status toast positioned inside the lower safe chord
                // so it never overlaps TimeText or the top TV switcher pill
                val banner = state.errorMessage ?: state.statusMessage
                var lastBannerText by remember { mutableStateOf("") }
                var lastBannerIsError by remember { mutableStateOf(false) }
                if (!banner.isNullOrBlank()) {
                    lastBannerText = banner
                    lastBannerIsError = state.errorMessage != null
                }
                AnimatedVisibility(
                    visible = volumeHudText == null && !banner.isNullOrBlank() && !showPhoneSyncOverlay,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(200)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 152.dp)
                            .clip(CircleShape)
                            .background(if (lastBannerIsError) WearRed.copy(alpha = 0.92f) else Color(0xF0151C2B))
                            .border(1.dp, WearBorder, CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = lastBannerText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                // Full-screen Circular PIN Keypad when pairing a TV directly on the watch
                val pairingTarget = state.pairingTarget
                if (pairingTarget != null) {
                    WearPinEntryOverlay(
                        title = pairingTarget.title,
                        subtitle = if (pairingTarget.requiresPinInput) "Enter TV PIN" else "Accept on TV screen",
                        requiresPin = pairingTarget.requiresPinInput,
                        isBusy = state.isSubmittingPin,
                        errorText = state.errorMessage,
                        onSubmitPin = { pin -> viewModel.submitPairingPin(pin) },
                        onCancel = { viewModel.cancelPairing() },
                    )
                }

                // Full-screen Local Wi-Fi Phone Sync overlay (zero Google Play Services!)
                if (showPhoneSyncOverlay) {
                    WearLocalPhoneSyncOverlay(
                        onImportBundle = { bundle ->
                            viewModel.importWatchSyncBundle(bundle)
                            showPhoneSyncOverlay = false
                            scope.launch { pagerState.animateScrollToPage(0) }
                        },
                        onDismiss = { showPhoneSyncOverlay = false },
                    )
                }
            }
        }
    }
}

// MARK: - Page 1: Circular Side-by-Side Remote + Rotary Bezel Volume

@Composable
private fun WearCoreRemotePage(
    state: RemoteUiState,
    crownAccumulator: WearCrownAccumulator,
    onOpenDevices: () -> Unit,
    onSendCommand: (String) -> Unit,
    onVolumeStep: (Boolean) -> Unit,
    onToggleMute: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val statusDotColor = when {
        state.isDemoMode -> WearAmber
        state.connectedDevice != null -> WearGreen
        else -> Color.White.copy(alpha = 0.4f)
    }
    val headerLabel = when {
        state.isDemoMode -> "Demo TV"
        state.connectedDevice != null -> state.connectedDevice?.name ?: "TV"
        else -> "Select TV"
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onRotaryScrollEvent { event ->
                val steps = crownAccumulator.consume(event.verticalScrollPixels)
                if (steps != 0) {
                    val up = steps > 0
                    repeat(abs(steps)) { onVolumeStep(up) }
                }
                true
            }
            .focusRequester(focusRequester)
            .focusable(),
    ) {
        val minDim = minOf(maxWidth, maxHeight)
        val padSize: Dp = (minDim * 0.54f).coerceIn(100.dp, 124.dp)
        val sideBtnSize: Dp = (minDim * 0.17f).coerceIn(32.dp, 38.dp)
        val arcInset: Dp = 7.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 10.dp, bottom = 14.dp, start = 10.dp, end = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top-center compact TV switcher pill (tucks cleanly inside top circular arc)
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(WearSurface)
                    .border(1.dp, WearBorder, CircleShape)
                    .clickable(onClick = onOpenDevices)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(statusDotColor),
                )
                Text(
                    text = headerLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Center Band: Large Circular Swipe+Tap D-Pad on Left, 3 Arc-Inset Action Buttons on Right
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularSwipeDpad(
                    size = padSize,
                    onDirection = onSendCommand,
                    onSelect = { onSendCommand("select") },
                )

                // Right column curved to follow the circular bezel
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    WearCircleActionButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        size = sideBtnSize,
                        modifier = Modifier.offset(x = -arcInset),
                        onClick = { onSendCommand("menu") },
                    )
                    WearCircleActionButton(
                        icon = if (state.nowPlaying?.isPlaying == true) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play Pause",
                        size = sideBtnSize,
                        tint = WearCyan,
                        borderColor = WearCyan.copy(alpha = 0.55f),
                        onClick = { onSendCommand("play_pause") },
                    )
                    WearCircleActionButton(
                        icon = Icons.Default.Home,
                        contentDescription = "Home",
                        size = sideBtnSize,
                        modifier = Modifier.offset(x = -arcInset),
                        onClick = { onSendCommand("home") },
                    )
                }
            }

            // Bottom-center compact Mute pill (tucks cleanly inside bottom circular arc above page dots)
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(WearSurface)
                    .border(1.dp, WearBorder, CircleShape)
                    .clickable(onClick = onToggleMute)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeOff,
                    contentDescription = "Mute",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "Mute",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun CircularSwipeDpad(
    size: Dp,
    onDirection: (String) -> Unit,
    onSelect: () -> Unit,
) {
    var dragAccumX by remember { mutableFloatStateOf(0f) }
    var dragAccumY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(WearElevated, WearSurface),
                )
            )
            .border(1.2.dp, WearBorder, CircleShape)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        dragAccumX = 0f
                        dragAccumY = 0f
                    },
                    onDragEnd = {
                        val threshold = 24f
                        if (abs(dragAccumX) > threshold || abs(dragAccumY) > threshold) {
                            if (abs(dragAccumX) > abs(dragAccumY)) {
                                onDirection(if (dragAccumX > 0) "right" else "left")
                            } else {
                                onDirection(if (dragAccumY > 0) "down" else "up")
                            }
                        }
                    },
                    onDrag = { _, dragAmount ->
                        dragAccumX += dragAmount.x
                        dragAccumY += dragAmount.y
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        // Directional tap zones
        DpadChevronButton(
            icon = Icons.Default.KeyboardArrowUp,
            description = "Up",
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 2.dp),
            onClick = { onDirection("up") },
        )
        DpadChevronButton(
            icon = Icons.Default.KeyboardArrowDown,
            description = "Down",
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
            onClick = { onDirection("down") },
        )
        DpadChevronButton(
            icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            description = "Left",
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 2.dp),
            onClick = { onDirection("left") },
        )
        DpadChevronButton(
            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            description = "Right",
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp),
            onClick = { onDirection("right") },
        )

        // Center OK button
        val okSize = size * 0.42f
        Box(
            modifier = Modifier
                .size(okSize)
                .clip(CircleShape)
                .background(WearElevated)
                .border(1.5.dp, WearCyan.copy(alpha = 0.85f), CircleShape)
                .clickable(onClick = onSelect),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "OK",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun DpadChevronButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun WearCircleActionButton(
    icon: ImageVector,
    contentDescription: String,
    size: Dp,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    borderColor: Color = WearBorder,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(WearSurface)
            .border(1.dp, borderColor, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(size * 0.50f),
        )
    }
}

@Composable
private fun CurvedRimVolumeArc(
    progress: Float,
    label: String,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 6.dp.toPx()
            val inset = strokePx / 2f + 2.dp.toPx()
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            val topLeft = Offset(inset, inset)
            // Track along right circular rim
            drawArc(
                color = Color.White.copy(alpha = 0.16f),
                startAngle = -38f,
                sweepAngle = 76f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            // Active fill from bottom of arc upward
            val sweep = (76f * progress.coerceIn(0.05f, 1f))
            drawArc(
                color = WearCyan,
                startAngle = 38f - sweep,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
                .clip(CircleShape)
                .background(Color(0xEB0F172A))
                .border(1.dp, WearCyan.copy(alpha = 0.7f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = WearCyan,
            )
        }
    }
}

// MARK: - Page 2: Now Playing, Media Transport, Explicit Volume & Split On|Off Power

@Composable
private fun WearMediaAndPowerPage(
    state: RemoteUiState,
    onSendCommand: (String) -> Unit,
    onVolumeStep: (Boolean) -> Unit,
    onToggleMute: () -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 1)
    var powerFlash by remember { mutableStateOf(WearPowerFlash.NONE) }

    LaunchedEffect(powerFlash) {
        if (powerFlash != WearPowerFlash.NONE) {
            delay(550L)
            powerFlash = WearPowerFlash.NONE
        }
    }

    ScalingLazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        autoCentering = AutoCenteringParams(itemIndex = 1),
        contentPadding = PaddingValues(top = 34.dp, bottom = 36.dp, start = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Now Playing Card (inset slightly horizontally so rounded corners clear the circular top bezel)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(WearSurface)
                    .border(1.dp, WearBorder, RoundedCornerShape(18.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = state.connectedDevice?.name ?: "No TV Connected",
                        fontSize = 10.sp,
                        color = WearTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val np = state.nowPlaying
                    val npState = np?.deviceState?.ifBlank { null }
                    if (np != null && (np.isPlaying || npState != null)) {
                        Text(
                            text = if (np.isPlaying) "PLAYING" else npState.orEmpty().uppercase(),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (np.isPlaying) WearGreen else WearCyan,
                        )
                    }
                }
                Text(
                    text = state.nowPlaying?.title?.ifBlank { null } ?: "Nothing Playing",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = state.nowPlaying?.artist?.ifBlank { null } ?: state.nowPlaying?.appName
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 10.sp,
                        color = WearTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Media Transport: -10s | Play/Pause | +10s
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WearPillButton(
                    icon = Icons.Default.Replay10,
                    contentDescription = "Back 10s",
                    modifier = Modifier.weight(1f),
                    onClick = { onSendCommand("skip_backward") },
                )
                WearPillButton(
                    icon = if (state.nowPlaying?.isPlaying == true) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play Pause",
                    tint = WearCyan,
                    modifier = Modifier.weight(1f),
                    onClick = { onSendCommand("play_pause") },
                )
                WearPillButton(
                    icon = Icons.Default.Forward10,
                    contentDescription = "Forward 10s",
                    modifier = Modifier.weight(1f),
                    onClick = { onSendCommand("skip_forward") },
                )
            }
        }

        // Explicit Volume Row + Linked Audio Badge
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WearPillButton(
                        icon = Icons.AutoMirrored.Filled.VolumeDown,
                        contentDescription = "Volume Down",
                        modifier = Modifier.weight(1f),
                        onClick = { onVolumeStep(false) },
                    )
                    WearPillButton(
                        icon = Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = "Mute",
                        modifier = Modifier.weight(1f),
                        onClick = onToggleMute,
                    )
                    WearPillButton(
                        icon = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Volume Up",
                        modifier = Modifier.weight(1f),
                        onClick = { onVolumeStep(true) },
                    )
                }
                state.linkedAudioDeviceForConnectedTV?.let { avr ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Speaker,
                            contentDescription = null,
                            tint = WearCyan,
                            modifier = Modifier.size(11.dp),
                        )
                        Text(
                            text = "Audio: ${avr.name}",
                            fontSize = 10.sp,
                            color = WearCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Double-Width Split Power Pill (On | Off) with unmistakable flash feedback
        item {
            val onBg by animateColorAsState(
                targetValue = if (powerFlash == WearPowerFlash.ON) WearGreen.copy(alpha = 0.55f) else WearSurface,
                animationSpec = tween(160),
                label = "wearPowerOnBg",
            )
            val offBg by animateColorAsState(
                targetValue = if (powerFlash == WearPowerFlash.OFF) WearRed.copy(alpha = 0.55f) else WearSurface,
                animationSpec = tween(160),
                label = "wearPowerOffBg",
            )
            val borderColor by animateColorAsState(
                targetValue = when (powerFlash) {
                    WearPowerFlash.ON -> WearGreen
                    WearPowerFlash.OFF -> WearRed
                    WearPowerFlash.NONE -> WearBorder
                },
                animationSpec = tween(160),
                label = "wearPowerBorder",
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .height(38.dp)
                    .clip(CircleShape)
                    .border(1.2.dp, borderColor, CircleShape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .background(onBg)
                        .clickable {
                            powerFlash = WearPowerFlash.ON
                            onSendCommand("turn_on")
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = "Wake TV",
                        tint = if (powerFlash == WearPowerFlash.ON) Color.White else WearGreen,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "On",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (powerFlash == WearPowerFlash.ON) Color.White else WearGreen,
                    )
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(22.dp)
                        .background(WearBorder),
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .background(offBg)
                        .clickable {
                            powerFlash = WearPowerFlash.OFF
                            onSendCommand("turn_off")
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = "Sleep TV",
                        tint = if (powerFlash == WearPowerFlash.OFF) Color.White else WearRed,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Off",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (powerFlash == WearPowerFlash.OFF) Color.White else WearRed,
                    )
                }
            }
        }

        // Extra buttons: Info (*) & HDMI Inputs
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WearLabeledPillButton(
                    icon = Icons.Default.Info,
                    label = "Info / *",
                    modifier = Modifier.weight(1f),
                    onClick = { onSendCommand("info") },
                )
                WearLabeledPillButton(
                    icon = Icons.Default.SettingsInputHdmi,
                    label = "Inputs",
                    modifier = Modifier.weight(1f),
                    onClick = { onSendCommand("input_source") },
                )
            }
        }
    }
}

@Composable
private fun WearPillButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(WearSurface)
            .border(1.dp, WearBorder, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun WearLabeledPillButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(WearSurface)
            .border(1.dp, WearBorder, CircleShape)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
        )
    }
}

// MARK: - Page 3: Curved Devices List, Local Wi-Fi Phone Sync & Quick App Launcher

@Composable
private fun WearDevicesAndAppsPage(
    state: RemoteUiState,
    onScan: () -> Unit,
    onOpenPhoneSync: () -> Unit,
    onToggleDemo: () -> Unit,
    onSelectDevice: (TVDevice) -> Unit,
    onLaunchApp: (TVApp) -> Unit,
) {
    val listState = rememberScalingLazyListState()

    ScalingLazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 28.dp, bottom = 32.dp, start = 12.dp, end = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Text(
                text = "TVs & Quick Apps",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = WearCyan,
            )
        }

        // Scan Wi-Fi TVs
        item {
            Chip(
                onClick = onScan,
                label = {
                    Text(
                        text = if (state.isScanning) "Scanning Wi-Fi..." else "Scan Wi-Fi TVs",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                icon = {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = WearCyan,
                        modifier = Modifier.size(18.dp),
                    )
                },
                colors = ChipDefaults.secondaryChipColors(backgroundColor = WearSurface),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Sync from Phone (zero Google Play Services LAN sync)
        item {
            Chip(
                onClick = onOpenPhoneSync,
                label = { Text("Sync from Phone", maxLines = 1) },
                secondaryLabel = { Text("Wi-Fi PIN transfer", maxLines = 1, fontSize = 10.sp) },
                icon = {
                    Icon(
                        imageVector = Icons.Default.PhonelinkSetup,
                        contentDescription = null,
                        tint = WearGreen,
                        modifier = Modifier.size(18.dp),
                    )
                },
                colors = ChipDefaults.secondaryChipColors(backgroundColor = WearSurface),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Demo TV Mode toggle (great for testing without physical TVs)
        item {
            Chip(
                onClick = onToggleDemo,
                label = { Text(if (state.isDemoMode) "Exit Demo TV" else "Try Demo TV", maxLines = 1) },
                icon = {
                    Icon(
                        imageVector = Icons.Default.Tv,
                        contentDescription = null,
                        tint = WearAmber,
                        modifier = Modifier.size(18.dp),
                    )
                },
                colors = ChipDefaults.secondaryChipColors(
                    backgroundColor = if (state.isDemoMode) WearAmber.copy(alpha = 0.22f) else WearSurface
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (state.devices.isNotEmpty()) {
            item {
                Text(
                    text = "Devices (${state.devices.size})",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WearTextSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            items(state.devices, key = { it.id }) { dev ->
                val isConnected = state.connectedDevice?.id == dev.id
                Chip(
                    onClick = { onSelectDevice(dev) },
                    label = {
                        Text(
                            text = dev.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (isConnected) FontWeight.Bold else FontWeight.Medium,
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = "${dev.platform.displayName}${if (isConnected) " • Active" else ""}",
                            maxLines = 1,
                            fontSize = 10.sp,
                            color = if (isConnected) WearGreen else WearTextSecondary,
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = if (dev.platform.isAudioDevice) Icons.Default.Speaker else Icons.Default.Tv,
                            contentDescription = null,
                            tint = if (isConnected) WearGreen else Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(
                        backgroundColor = if (isConnected) WearGreen.copy(alpha = 0.20f) else WearSurface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (state.apps.isNotEmpty()) {
            item {
                Text(
                    text = "Quick Apps",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WearTextSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            items(state.apps.take(12), key = { it.id }) { app ->
                Chip(
                    onClick = { onLaunchApp(app) },
                    label = {
                        Text(
                            text = app.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Apps,
                            contentDescription = null,
                            tint = WearCyan,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = WearElevated),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

// MARK: - Circular Local Wi-Fi Phone Sync Overlay

@Composable
private fun WearLocalPhoneSyncOverlay(
    onImportBundle: (com.americandigitalservices.danstvremote.storage.WatchSyncBundle) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var discoveredHost by remember { mutableStateOf<LocalWatchSync.DiscoveredSyncHost?>(null) }
    var searching by remember { mutableStateOf(true) }
    var syncing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(searching) {
        if (searching) {
            errorText = null
            val found = LocalWatchSync.discoverSyncHost(timeoutMs = 8_000L)
            discoveredHost = found
            searching = false
            if (found == null) {
                errorText = "Open Settings → Wear OS Sync on phone"
            }
        }
    }

    val host = discoveredHost
    if (host != null) {
        WearPinEntryOverlay(
            title = host.deviceName,
            subtitle = "Enter 6-digit PIN (${host.tvCount} TVs)",
            requiresPin = true,
            isBusy = syncing,
            errorText = errorText,
            onSubmitPin = { pin ->
                syncing = true
                errorText = null
                scope.launch {
                    val result = runCatching { LocalWatchSync.fetchAndDecrypt(host, pin) }
                    syncing = false
                    result.onSuccess { bundle ->
                        onImportBundle(bundle)
                    }.onFailure {
                        errorText = "Wrong PIN or phone closed sync"
                    }
                }
            },
            onCancel = onDismiss,
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(WearBg)
                .padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.PhonelinkSetup,
                    contentDescription = null,
                    tint = WearCyan,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = if (searching) "Looking for Phone..." else "Phone Not Found",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = errorText ?: "On your phone open Settings → Wear OS Watch Sync → Share",
                    fontSize = 10.sp,
                    color = if (errorText != null) WearAmber else WearTextSecondary,
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WearLabeledPillButton(
                        icon = Icons.Default.Close,
                        label = "Close",
                        modifier = Modifier.width(74.dp),
                        onClick = onDismiss,
                    )
                    if (!searching) {
                        WearLabeledPillButton(
                            icon = Icons.Default.Refresh,
                            label = "Retry",
                            modifier = Modifier.width(74.dp),
                            onClick = { searching = true },
                        )
                    }
                }
            }
        }
    }
}

// MARK: - Compact Circular Numeric PIN Keypad Overlay

@Composable
private fun WearPinEntryOverlay(
    title: String,
    subtitle: String,
    requiresPin: Boolean,
    isBusy: Boolean,
    errorText: String?,
    onSubmitPin: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WearBg)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (!requiresPin) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = WearTextSecondary,
                    textAlign = TextAlign.Center,
                )
                WearLabeledPillButton(
                    icon = Icons.Default.Close,
                    label = "Cancel",
                    modifier = Modifier.width(86.dp),
                    onClick = onCancel,
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if (pin.isEmpty()) subtitle else pin.chunked(3).joinToString(" "),
                    fontSize = if (pin.isEmpty()) 10.sp else 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (errorText != null) WearRed else WearCyan,
                    maxLines = 1,
                )
                if (errorText != null) {
                    Text(
                        text = errorText,
                        fontSize = 9.sp,
                        color = WearRed,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                )
                rows.forEach { rowDigits ->
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        rowDigits.forEach { d ->
                            KeypadDigitButton(label = d, enabled = !isBusy) {
                                if (pin.length < 6) pin += d
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(
                        modifier = Modifier
                            .size(width = 40.dp, height = 26.dp)
                            .clip(CircleShape)
                            .background(WearSurface)
                            .clickable(enabled = !isBusy) {
                                if (pin.isNotEmpty()) pin = pin.dropLast(1) else onCancel()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (pin.isNotEmpty()) Icons.AutoMirrored.Filled.Backspace else Icons.Default.Close,
                            contentDescription = "Backspace or Cancel",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    KeypadDigitButton(label = "0", enabled = !isBusy) {
                        if (pin.length < 6) pin += "0"
                    }
                    Box(
                        modifier = Modifier
                            .size(width = 40.dp, height = 26.dp)
                            .clip(CircleShape)
                            .background(if (pin.length >= 4 && !isBusy) WearGreen.copy(alpha = 0.35f) else WearSurface)
                            .border(1.dp, if (pin.length >= 4) WearGreen else WearBorder, CircleShape)
                            .clickable(enabled = pin.length >= 4 && !isBusy) { onSubmitPin(pin) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Submit PIN",
                            tint = if (pin.length >= 4) WearGreen else WearTextSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KeypadDigitButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 40.dp, height = 26.dp)
            .clip(CircleShape)
            .background(WearElevated)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
    }
}
