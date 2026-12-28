package com.clotube.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.clotube.desktop.data.DesktopTmdbKeyManager
import com.clotube.desktop.ui.components.PacedLoadingSpinner
import com.clotube.desktop.ui.components.TmdbGlassPalette
import com.clotube.desktop.ui.components.TmdbPrimaryCobaltButton
import com.clotube.desktop.ui.components.TmdbSecondaryGlassButton
import com.clotube.desktop.ui.components.TmdbStatusPill
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassPill
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.motion.rememberFocusGatedRotation
import com.clotube.desktop.ui.motion.symbolBounce
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopWatchHistorySync
import com.clotube.desktop.media.VideoEngineType
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.update.DesktopUpdateManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SettingsTab(val label: String, val icon: ImageVector) {
    ACCOUNT("Account & Drive", Icons.Rounded.CloudQueue),
    PLAYBACK("Playback Engine", Icons.Rounded.PlayCircle),
    DISPLAY("Display & Power", Icons.Rounded.Monitor),
    AUDIO_SUBS("Audio & Subtitles", Icons.Rounded.Subtitles),
    STORAGE("Storage & Cache", Icons.Rounded.Storage),
    ABOUT("About & Engine", Icons.Rounded.Info)
}

@Composable
fun DesktopSettingsScreen(
    userEmail: String,
    userName: String,
    onSignOut: () -> Unit,
    onRescanLibrary: () -> Unit = {},
    onClearWatchHistory: () -> Unit = {},
    modifier: Modifier = Modifier,
    focusTmdb: Boolean = false,
    focusTmdbTrigger: Int = 0
) {
    var activeTab by remember { mutableStateOf(SettingsTab.ACCOUNT) }
    val scope = rememberCoroutineScope()
    val accountScrollState = rememberScrollState()
    var tmdbCardTopPx by remember { mutableIntStateOf(0) }
    val tmdbPulseGlow = remember { Animatable(0f) }

    LaunchedEffect(focusTmdb, focusTmdbTrigger) {
        if (focusTmdb || focusTmdbTrigger > 0) {
            activeTab = SettingsTab.ACCOUNT
            delay(80L)
            val targetPx = (tmdbCardTopPx - 24).coerceAtLeast(0)
            launch {
                runCatching {
                    accountScrollState.animateScrollTo(
                        value = targetPx,
                        animationSpec = tween(durationMillis = 420, easing = FluidMotionKit.CinemaDecel)
                    )
                }
            }
            tmdbPulseGlow.snapTo(0f)
            repeat(3) {
                tmdbPulseGlow.animateTo(1f, tween(durationMillis = 380, easing = FluidMotionKit.CinemaDecel))
                tmdbPulseGlow.animateTo(0.18f, tween(durationMillis = 420, easing = FastOutLinearInEasing))
            }
            tmdbPulseGlow.animateTo(0f, tween(durationMillis = 320, easing = FastOutLinearInEasing))
        }
    }

    var cacheSizeBytes by remember { mutableLongStateOf(0L) }
    var isCacheClearing by remember { mutableStateOf(false) }
    var isRescanning by remember { mutableStateOf(false) }

    var showSignOutDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showClearCacheDialog by remember { mutableStateOf(false) }

    var toastMessage by remember { mutableStateOf<String?>(null) }
    var toastJob by remember { mutableStateOf<Job?>(null) }

    fun showToast(msg: String) {
        toastJob?.cancel()
        toastMessage = msg
        toastJob = scope.launch {
            delay(2500L)
            toastMessage = null
        }
    }

    LaunchedEffect(userEmail) {
        cacheSizeBytes = DesktopAppSettings.calculateCacheSizeBytes(userEmail)
    }

    val settings = DesktopAppSettings.state

    val rescanAngle = remember { Animatable(0f) }

    LaunchedEffect(isRescanning) {
        if (isRescanning) {
            while (isRescanning) {
                rescanAngle.animateTo(
                    targetValue = rescanAngle.value + 360f,
                    animationSpec = tween(900, easing = LinearEasing)
                )
            }
        } else {
            rescanAngle.snapTo(0f)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(ClotubeStudioTokens.VoidCanvas)
        ) {
            // LEFT SUB-NAV: Categories Pane
            Column(
                modifier = Modifier
                    .width(260.dp)
                    .fillMaxHeight()
                    .background(ClotubeStudioTokens.RecessedChrome)
                    .padding(horizontal = 16.dp, vertical = 24.dp)
            ) {
                Text(
                    text = "SETTINGS",
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                val EmphasizedDecel = remember { CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f) }

                SettingsTab.entries.forEach { tab ->
                    val isSelected = activeTab == tab
                    val tabInteraction = remember { MutableInteractionSource() }
                    val isTabHovered by tabInteraction.collectIsHoveredAsState()

                    val pillHeight by animateDpAsState(
                        targetValue = if (isSelected) 18.dp else 0.dp,
                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 440f),
                        label = "SettingsRailPillHeight"
                    )
                    val containerFill by animateColorAsState(
                        targetValue = when {
                            isSelected -> ClotubeStudioTokens.ElevatedSurface
                            isTabHovered -> ClotubeStudioTokens.ElevatedSurface.copy(alpha = 0.65f)
                            else -> Color.Transparent
                        },
                        animationSpec = tween(200, easing = EmphasizedDecel),
                        label = "SettingsRailFill"
                    )
                    val iconColor by animateColorAsState(
                        targetValue = when {
                            isSelected -> ClotubeStudioTokens.CinemaCobalt
                            isTabHovered -> Color(0xFFCBD5E1)
                            else -> ClotubeStudioTokens.TextMuted
                        },
                        animationSpec = tween(200),
                        label = "SettingsRailIcon"
                    )
                    val textColor by animateColorAsState(
                        targetValue = when {
                            isSelected -> Color.White
                            isTabHovered -> Color(0xFFE2E8F0)
                            else -> ClotubeStudioTokens.TextSecondary
                        },
                        animationSpec = tween(200),
                        label = "SettingsRailText"
                    )

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(
                                interactionSource = tabInteraction,
                                indication = null
                            ) { activeTab = tab }
                            .pointerHoverIcon(PointerIcon.Hand),
                        shape = RoundedCornerShape(8.dp),
                        color = containerFill
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(pillHeight)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(ClotubeStudioTokens.CinemaCobalt)
                            )
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = iconColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = tab.label,
                                color = textColor,
                                fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // Vertical Separator
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(ClotubeStudioTokens.HairlineDivider)
            )

            // RIGHT WORKSPACE: Direction-Aware Animated Page Container
            val rightScrollState = rememberScrollState()
            LaunchedEffect(activeTab) {
                rightScrollState.scrollTo(0)
            }

            AnimatedContent(
                targetState = activeTab,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                transitionSpec = {
                    // DIRECTION-AWARE HORIZON SLIDE & DEPTH CROSS-DISSOLVE
                    // Matches main app navigation (Home <-> Movies <-> Series <-> Watchlist <-> Recents <-> Settings)
                    val isMovingForward = targetState.ordinal > initialState.ordinal
                    val slideOffset = 64 // Subtle 64px offset prevents motion sickness on wide desktop monitors

                    if (isMovingForward) {
                        (slideInHorizontally(
                            initialOffsetX = { slideOffset },
                            animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        ) + fadeIn(
                            animationSpec = tween(280)
                        ) + scaleIn(
                            initialScale = 0.985f,
                            animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        )).togetherWith(
                            slideOutHorizontally(
                                targetOffsetX = { -slideOffset },
                                animationSpec = tween(220, easing = FastOutLinearInEasing)
                            ) + fadeOut(
                                animationSpec = tween(180)
                            ) + scaleOut(
                                targetScale = 0.985f,
                                animationSpec = tween(220)
                            )
                        )
                    } else {
                        (slideInHorizontally(
                            initialOffsetX = { -slideOffset },
                            animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        ) + fadeIn(
                            animationSpec = tween(280)
                        ) + scaleIn(
                            initialScale = 0.985f,
                            animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        )).togetherWith(
                            slideOutHorizontally(
                                targetOffsetX = { slideOffset },
                                animationSpec = tween(220, easing = FastOutLinearInEasing)
                            ) + fadeOut(
                                animationSpec = tween(180)
                            ) + scaleOut(
                                targetScale = 0.985f,
                                animationSpec = tween(220)
                            )
                        )
                    }
                },
                label = "SettingsPageTransition"
            ) { currentTab ->
                val tabScrollState = if (currentTab == SettingsTab.ACCOUNT) accountScrollState else rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(tabScrollState)
                        .padding(horizontal = 36.dp, vertical = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    // Header
                    Text(
                        text = currentTab.label,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp
                    )

                    when (currentTab) {
                    SettingsTab.ACCOUNT -> {
                        SettingsCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = userName.firstOrNull()?.uppercase() ?: "C",
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = userName.ifBlank { "Clotube User" },
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(text = userEmail, color = Color(0xFF94A3B8), fontSize = 12.sp)
                                    }
                                }
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showSignOutDialog = true }
                                        .pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0x1AE11D48),
                                    border = BorderStroke(1.dp, Color(0x33E11D48))
                                ) {
                                    Text(
                                        text = "Sign Out",
                                        color = Color(0xFFFB7185),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }

                        SettingsCard {
                            SettingsToggleRow(
                                title = "Sync Watch History to Cloud",
                                subtitle = "Keep playback timestamps in sync across desktop sessions via Google Drive.",
                                checked = settings.autoSyncHistory,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(autoSyncHistory = it) }
                                    DesktopWatchHistorySync.onAutoSyncToggled(it)
                                    showToast(if (it) "Cloud history sync enabled" else "Cloud history sync paused")
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                    Text("Delta Library Revalidation", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Check Google Drive for newly added movies and series in the background.", color = ClotubeStudioTokens.TextSecondary, fontSize = 11.sp)
                                }
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !isRescanning) {
                                            if (!isRescanning) {
                                                isRescanning = true
                                                onRescanLibrary()
                                                showToast("Google Drive delta scan initiated")
                                                scope.launch {
                                                    delay(2500L)
                                                    isRescanning = false
                                                }
                                            }
                                        }
                                        .pointerHoverIcon(if (!isRescanning) PointerIcon.Hand else PointerIcon.Default),
                                    shape = RoundedCornerShape(8.dp),
                                    color = ClotubeStudioTokens.ElevatedHover
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            tint = Color(0xFF94A3B8),
                                            modifier = Modifier
                                                .size(14.dp)
                                                .then(if (isRescanning) Modifier.rotate(rescanAngle.value) else Modifier)
                                        )
                                        Text(
                                            text = if (isRescanning) "Scanning Drive..." else "Rescan Drive Now",
                                            color = Color(0xFFCBD5E1),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }

                        TmdbApiKeySettingsCard(
                            pulseGlow = tmdbPulseGlow.value,
                            onShowToast = ::showToast,
                            modifier = Modifier.onGloballyPositioned { coords ->
                                tmdbCardTopPx = coords.positionInParent().y.toInt()
                            }
                        )
                    }

                    SettingsTab.PLAYBACK -> {
                        SettingsCard {
                            SettingsToggleRow(
                                title = "Smart Playback Resume",
                                subtitle = "Automatically resume movies and episodes where you previously left off.",
                                checked = settings.resumePlayback,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(resumePlayback = it) }
                                    showToast(if (it) "Playback resume enabled" else "Playback will start from 00:00")
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            SettingsToggleRow(
                                title = "Auto-Play Next Episode",
                                subtitle = "Automatically start the next episode when the current one finishes.",
                                checked = settings.autoPlayNextEpisode,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(autoPlayNextEpisode = it) }
                                    showToast(if (it) "Auto-play enabled" else "Auto-play disabled")
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                    Text("Stream Pre-Buffer Depth", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Higher buffer prevents stutter on high-bitrate 4K files.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                }
                                StudioSegmentedControl(
                                    items = listOf(1500, 3000, 5000),
                                    selectedItem = settings.bufferDepthMs,
                                    onItemSelected = { ms ->
                                        DesktopAppSettings.update { copy(bufferDepthMs = ms) }
                                        val label = when (ms) {
                                            1500 -> "1.5s"
                                            3000 -> "3.0s"
                                            5000 -> "5.0s"
                                            else -> "${ms}ms"
                                        }
                                        showToast("Buffer depth set to $label")
                                    },
                                    labelProvider = { ms ->
                                        when (ms) {
                                            1500 -> "1.5s (Fast)"
                                            3000 -> "3.0s (Normal)"
                                            5000 -> "5.0s (Smooth)"
                                            else -> "${ms}ms"
                                        }
                                    }
                                )
                            }
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                    Text("Video Engine", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Takes effect on next playback. libmpv uses GPU HDR10 tone-mapping (OpenGL) with automatic software fallback; falls back to LibVLC if libmpv-2.dll is absent.",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                }
                                StudioSegmentedControl(
                                    items = listOf(VideoEngineType.LIBVLC, VideoEngineType.LIBMPV),
                                    selectedItem = settings.videoEngine,
                                    onItemSelected = { engine ->
                                        DesktopAppSettings.update { copy(videoEngine = engine) }
                                        val label = if (engine == VideoEngineType.LIBMPV) "libmpv (Preview)" else "LibVLC"
                                        showToast("Video engine set to $label")
                                    },
                                    labelProvider = { engine ->
                                        if (engine == VideoEngineType.LIBMPV) "libmpv (Preview)" else "LibVLC"
                                    }
                                )
                            }
                        }
                    }

                    SettingsTab.DISPLAY -> {
                        SettingsCard {
                            SettingsToggleRow(
                                title = "Hardware Acceleration (Direct3D 11 / NVDEC)",
                                subtitle = "Use GPU hardware decoding (--avcodec-hw=any) to offload video processing from CPU. Takes effect on next media play.",
                                checked = settings.hardwareAcceleration,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(hardwareAcceleration = it) }
                                    showToast(
                                        if (it) "GPU decoding enabled (active on next video)"
                                        else "Software decoding fallback enabled"
                                    )
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            SettingsToggleRow(
                                title = "Cinema Color & Dynamic Range Optimization",
                                subtitle = "Expands 16-235 limited range to 0-255 full PC levels and enriches saturation for 4K HDR and BluRay streams.",
                                checked = settings.cinemaColorEnhancement,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(cinemaColorEnhancement = it) }
                                    showToast(
                                        if (it) "Cinema Color Optimization enabled"
                                        else "Cinema Color Optimization disabled (Flat raw output)"
                                    )
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            SettingsToggleRow(
                                title = "Background Eco Mode",
                                subtitle = "Freeze Compose render cycles and drop GPU usage when the app window is minimized.",
                                checked = settings.backgroundEcoMode,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(backgroundEcoMode = it) }
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            SettingsToggleRow(
                                title = "Global Always-On-Top Miniplayer",
                                subtitle = "When you click the miniplayer button, keep the video floating above other windows even while Clotube is minimized.",
                                checked = settings.globalMiniplayerEnabled,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(globalMiniplayerEnabled = it) }
                                    showToast(
                                        if (it) "Global miniplayer enabled"
                                        else "Global miniplayer disabled (in-app only)"
                                    )
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            SettingsToggleRow(
                                title = "Battery Saver (Cap at 60 FPS)",
                                subtitle = "Restrict Compose UI frame pacing to 60 FPS on high refresh displays (120Hz-165Hz+).",
                                checked = settings.batterySaver60Fps,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(batterySaver60Fps = it) }
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            SettingsToggleRow(
                                title = "Group Movies by Language",
                                subtitle = "Separate movies into OTT-style language shelves (Bengali, Hindi, English) across the Movies catalog.",
                                checked = settings.groupMoviesByLanguage,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(groupMoviesByLanguage = it) }
                                    showToast(
                                        if (it) "Grouping movies by language enabled"
                                        else "Unified movies catalog enabled"
                                    )
                                }
                            )
                        }
                    }

                    SettingsTab.AUDIO_SUBS -> {
                        SettingsCard {
                            SettingsToggleRow(
                                title = "Sticky Volume Persistence",
                                subtitle = "Preserve the master volume across consecutive media items and app restarts.",
                                checked = settings.rememberVolume,
                                onCheckedChange = {
                                    DesktopAppSettings.update { copy(rememberVolume = it) }
                                    showToast(if (it) "Volume persistence enabled" else "Volume resets to 100% on start")
                                }
                            )
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                    Text("Default Subtitles State", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Initial subtitle track selection when starting playback.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                }
                                StudioSegmentedControl(
                                    items = listOf("Off", "English", "Auto-Detect"),
                                    selectedItem = settings.defaultSubtitleState,
                                    onItemSelected = { opt ->
                                        DesktopAppSettings.update { copy(defaultSubtitleState = opt) }
                                        showToast("Default subtitles: $opt")
                                    },
                                    labelProvider = { it }
                                )
                            }
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                    Text(
                                        text = "Subtitle Size",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    val scaleNote = if (settings.subtitleScalePercent !in listOf(50, 100, 150)) {
                                        "Current: ${settings.subtitleScalePercent}% (adjusted via Ctrl + Scroll in player)."
                                    } else {
                                        "Small (50%), Normal (100%), or Large (150%). Fine-tune in player with Ctrl + Scroll."
                                    }
                                    Text(
                                        text = scaleNote,
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                }
                                StudioSegmentedControl(
                                    items = listOf(50, 100, 150),
                                    selectedItem = settings.subtitleScalePercent,
                                    onItemSelected = { percent ->
                                        DesktopAppSettings.update { copy(subtitleScalePercent = percent) }
                                        val label = when (percent) {
                                            50 -> "Small (50%)"
                                            100 -> "Normal (100%)"
                                            150 -> "Large (150%)"
                                            else -> "$percent%"
                                        }
                                        showToast("Subtitle size set to $label")
                                    },
                                    labelProvider = { percent ->
                                        when (percent) {
                                            50 -> "Small"
                                            100 -> "Normal"
                                            150 -> "Large"
                                            else -> "$percent%"
                                        }
                                    }
                                )
                            }
                        }
                    }

                    SettingsTab.STORAGE -> {
                        SettingsCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                    Text("Disk Cache Consumption", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    val mb = "%.2f MB".format(cacheSizeBytes / (1024.0 * 1024.0))
                                    Text(
                                        text = "Local poster thumbnails and series episode data: $mb",
                                        color = ClotubeStudioTokens.TextSecondary,
                                        fontSize = 11.sp,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                                val canClearCache = !isCacheClearing && cacheSizeBytes > 0L
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = canClearCache) {
                                            showClearCacheDialog = true
                                        }
                                        .pointerHoverIcon(if (canClearCache) PointerIcon.Hand else PointerIcon.Default),
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (canClearCache) ClotubeStudioTokens.ElevatedHover else ClotubeStudioTokens.RecessedChrome
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteSweep,
                                            contentDescription = null,
                                            tint = if (canClearCache) Color(0xFF94A3B8) else Color(0xFF475569),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (isCacheClearing) "Purging..." else "Clear Image Cache",
                                            color = if (canClearCache) Color(0xFFCBD5E1) else Color(0xFF64748B),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                    Text("Local Playback History", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Erase local resume marks from this device without affecting Google Drive.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                }
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showClearHistoryDialog = true }
                                        .pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0x1AE11D48),
                                    border = BorderStroke(1.dp, Color(0x33E11D48))
                                ) {
                                    Text(
                                        text = "Clear History",
                                        color = Color(0xFFFB7185),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }

                    SettingsTab.ABOUT -> {
                        SoftwareUpdateSettingsCard()
                        SettingsCard {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Application Version", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                                Text(
                                    text = "Clotube Windows v${DesktopUpdateManager.getCurrentAppVersion()}",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                            }
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 10.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Decoding Engine", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                                val engineText = if (settings.hardwareAcceleration) {
                                    "GPU Hardware Accelerated (D3D11VA / DXVA2)"
                                } else {
                                    "CPU Multi-threaded Software (avcodec)"
                                }
                                Text(
                                    text = engineText,
                                    color = if (settings.hardwareAcceleration) ClotubeStudioTokens.SoftIce else Color(0xFFF59E0B),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 10.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("UI Pipeline", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                                Text("Jetpack Compose Multiplatform (Skia D3D)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 10.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Local Stream Daemon", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                                Text(
                                    text = "127.0.0.1 (LocalStreamServer)",
                                    color = ClotubeStudioTokens.SoftIce,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                            }
                            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, modifier = Modifier.padding(vertical = 12.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ClotubeStudioTokens.RecessedChrome)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Made by",
                                        color = ClotubeStudioTokens.TextSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Angshuman Mondal",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(ClotubeStudioTokens.ElevatedHover)
                                        .clickable {
                                            runCatching {
                                                if (java.awt.Desktop.isDesktopSupported()) {
                                                    java.awt.Desktop.getDesktop().browse(java.net.URI("https://github.com/theagent36"))
                                                }
                                            }
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = "github.com/theagent36",
                                        color = ClotubeStudioTokens.SoftIce,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.OpenInNew,
                                        contentDescription = "Open GitHub Profile",
                                        tint = ClotubeStudioTokens.SoftIce,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

        // FLOATING TOAST NOTIFICATION
        AnimatedVisibility(
            visible = toastMessage != null,
            enter = slideInVertically(
                initialOffsetY = { it + 24 },
                animationSpec = tween(durationMillis = 280, easing = FluidMotionKit.CinemaDecel)
            ) + fadeIn(animationSpec = tween(200, easing = FluidMotionKit.CinemaDecel)) + scaleIn(
                initialScale = 0.92f,
                animationSpec = FluidMotionKit.SilkSpring
            ),
            exit = slideOutVertically(
                targetOffsetY = { it + 24 },
                animationSpec = tween(170, easing = FastOutLinearInEasing)
            ) + fadeOut(animationSpec = tween(140)) + scaleOut(
                targetScale = 0.94f,
                animationSpec = tween(170, easing = FastOutLinearInEasing)
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 24.dp)
                .zIndex(35f)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xE60E131C),
                border = BorderStroke(1.dp, Brush.verticalGradient(listOf(Color(0xFF222B3D), Color(0xFF131824)))),
                modifier = Modifier.shadow(16.dp, RoundedCornerShape(24.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = toastMessage ?: "",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // CONFIRMATION DIALOG: Clear History
        AnimatedSettingsModal(
            visible = showClearHistoryDialog,
            onDismissRequest = { showClearHistoryDialog = false }
        ) {
            DestructiveConfirmationDialog(
                title = "Clear Local Watch History?",
                description = "This will remove all resume progress and timestamps saved locally on this computer. Progress stored on Google Drive will remain untouched.",
                confirmButtonText = "Clear Local History",
                onConfirm = {
                    showClearHistoryDialog = false
                    onClearWatchHistory()
                    showToast("Local watch history cleared")
                },
                onDismiss = { showClearHistoryDialog = false }
            )
        }

        // CONFIRMATION DIALOG: Sign Out
        AnimatedSettingsModal(
            visible = showSignOutDialog,
            onDismissRequest = { showSignOutDialog = false }
        ) {
            DestructiveConfirmationDialog(
                title = "Sign Out of Clotube?",
                description = "You will be signed out of your Google account and returned to the authentication screen. Cached offline media tokens will be cleared.",
                confirmButtonText = "Sign Out",
                onConfirm = {
                    showSignOutDialog = false
                    onSignOut()
                },
                onDismiss = { showSignOutDialog = false }
            )
        }

        // CONFIRMATION DIALOG: Clear Cache
        AnimatedSettingsModal(
            visible = showClearCacheDialog,
            onDismissRequest = { showClearCacheDialog = false }
        ) {
            DestructiveConfirmationDialog(
                title = "Clear Image & Poster Cache?",
                description = "This will delete locally cached movie and TV show artwork (${"%.2f MB".format(cacheSizeBytes / (1024.0 * 1024.0))}). Artwork will be re-downloaded on demand as you browse.",
                confirmButtonText = "Clear Cache",
                onConfirm = {
                    showClearCacheDialog = false
                    scope.launch {
                        isCacheClearing = true
                        val bytesBefore = cacheSizeBytes
                        DesktopAppSettings.clearThumbnailCache(userEmail)
                        cacheSizeBytes = DesktopAppSettings.calculateCacheSizeBytes(userEmail)
                        val freedMb = "%.2f MB".format((bytesBefore - cacheSizeBytes).coerceAtLeast(0L) / (1024.0 * 1024.0))
                        isCacheClearing = false
                        showToast("Thumbnail cache cleared ($freedMb freed)")
                    }
                },
                onDismiss = { showClearCacheDialog = false }
            )
        }
    }
}

@Composable
fun StudioToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
        label = "switch_thumb_offset"
    )

    val trackColor by animateColorAsState(
        targetValue = if (checked) ClotubeStudioTokens.CinemaCobalt else ClotubeStudioTokens.ElevatedHover,
        animationSpec = tween(durationMillis = 200),
        label = "switch_track_color"
    )

    Box(
        modifier = modifier
            .width(44.dp)
            .height(24.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(trackColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) }
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(18.dp)
                .shadow(elevation = 3.dp, shape = CircleShape)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
fun <T> StudioSegmentedControl(
    items: List<T>,
    selectedItem: T,
    onItemSelected: (T) -> Unit,
    labelProvider: (T) -> String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp)),
        shape = RoundedCornerShape(8.dp),
        color = ClotubeStudioTokens.RecessedChrome
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val isSelected = item == selectedItem
                val interactionSource = remember { MutableInteractionSource() }

                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) { onItemSelected(item) }
                        .pointerHoverIcon(PointerIcon.Hand),
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSelected) ClotubeStudioTokens.StudioWhite else ClotubeStudioTokens.ElevatedHover
                ) {
                    Text(
                        text = labelProvider(item),
                        color = if (isSelected) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        style = ClotubeStudioTokens.TabularNumericStyle,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DestructiveConfirmationDialog(
    title: String,
    description: String,
    confirmButtonText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E131E),
        border = BorderStroke(1.dp, Brush.verticalGradient(listOf(Color(0xFF2B1D24), Color(0xFF191217)))),
        modifier = Modifier
            .width(420.dp)
            .shadow(24.dp, RoundedCornerShape(14.dp))
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0x26E11D48)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = Color(0xFFFB7185),
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = description,
                color = Color(0xFF94A3B8),
                fontSize = 12.sp,
                lineHeight = 18.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Text("Cancel", color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onConfirm() }
                        .pointerHoverIcon(PointerIcon.Hand),
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFE11D48),
                    border = BorderStroke(1.dp, Color(0xFFF43F5E))
                ) {
                    Text(
                        text = confirmButtonText,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TmdbApiKeySettingsCard(
    pulseGlow: Float,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val savedCred by DesktopTmdbKeyManager.credentialState.collectAsState()
    val authError by DesktopTmdbKeyManager.authErrorState.collectAsState()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val glassConfig = LocalAmbientGlassConfig.current

    var keyInput by remember { mutableStateOf(savedCred) }
    var lastSyncedSavedCred by remember { mutableStateOf(savedCred) }
    var showKeyText by remember { mutableStateOf(false) }
    var isInputFocused by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackIsSuccess by remember { mutableStateOf(false) }
    var keyBounceTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(savedCred) {
        if (savedCred != lastSyncedSavedCred) {
            keyInput = savedCred
            lastSyncedSavedCred = savedCred
        }
    }

    val sanitizedInput = remember(keyInput) { DesktopTmdbKeyManager.sanitizeCredential(keyInput) }
    val inputIsBearer = remember(sanitizedInput) { DesktopTmdbKeyManager.isBearerToken(sanitizedInput) }
    val testSpinAngle = rememberFocusGatedRotation(active = isTesting, periodMs = 850)

    val cardShape = remember { RoundedCornerShape(14.dp) }
    val borderBrush = when {
        pulseGlow > 0.01f -> Brush.linearGradient(
            colors = listOf(
                TmdbGlassPalette.CobaltStart.copy(alpha = (0.35f + 0.65f * pulseGlow).coerceIn(0f, 1f)),
                TmdbGlassPalette.SoftIce.copy(alpha = (0.28f + 0.62f * pulseGlow).coerceIn(0f, 1f)),
                TmdbGlassPalette.CobaltEnd.copy(alpha = (0.35f + 0.65f * pulseGlow).coerceIn(0f, 1f))
            )
        )
        !authError.isNullOrBlank() -> Brush.linearGradient(
            colors = listOf(
                TmdbGlassPalette.WarningBorder,
                Color.White.copy(alpha = 0.12f * glassConfig.rimIntensity),
                TmdbGlassPalette.WarningBorder.copy(alpha = 0.55f)
            )
        )
        else -> Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.18f * glassConfig.rimIntensity),
                Color.White.copy(alpha = 0.05f * glassConfig.rimIntensity),
                TmdbGlassPalette.SoftIce.copy(alpha = 0.14f * glassConfig.rimIntensity)
            )
        )
    }

    val (statusLabel, statusAccent) = when {
        savedCred.isNotBlank() && authError.isNullOrBlank() -> {
            val modeLabel = if (DesktopTmdbKeyManager.isBearerToken(savedCred)) "Connected (v4)" else "Connected (v3)"
            modeLabel to TmdbGlassPalette.Emerald
        }
        !authError.isNullOrBlank() -> "Key Rejected (401)" to TmdbGlassPalette.WarningAmber
        else -> "Not Set" to ClotubeStudioTokens.TextMuted
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (pulseGlow > 0.01f) {
                    Modifier.shadow(
                        elevation = (10f * pulseGlow).dp,
                        shape = cardShape,
                        ambientColor = TmdbGlassPalette.CobaltStart.copy(alpha = 0.45f * pulseGlow),
                        spotColor = TmdbGlassPalette.CobaltEnd.copy(alpha = 0.55f * pulseGlow)
                    )
                } else {
                    Modifier
                }
            )
            .clip(cardShape)
            .background(TmdbGlassPalette.GlassBase.copy(alpha = glassConfig.glassAlpha.coerceIn(0.84f, 0.94f)))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.05f * glassConfig.rimIntensity),
                        Color.Transparent,
                        TmdbGlassPalette.CobaltEnd.copy(alpha = (0.04f + 0.06f * pulseGlow) * glassConfig.rimIntensity)
                    )
                )
            )
            .border(
                width = (1f + 0.75f * pulseGlow).dp,
                brush = borderBrush,
                shape = cardShape
            )
            .padding(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .symbolBounce(trigger = keyBounceTrigger, peakScale = 1.2f, durationMs = 340)
                            .clip(RoundedCornerShape(11.dp))
                            .background(statusAccent.copy(alpha = 0.14f))
                            .border(1.dp, statusAccent.copy(alpha = 0.34f), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = statusAccent,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "TMDB API Key",
                            color = ClotubeStudioTokens.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Bring your own v3 API Key or v4 Read Access Token",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }
                TmdbStatusPill(label = statusLabel, accentColor = statusAccent)
            }

            // 2. Helper caption
            Text(
                text = "Required for Discover feeds, full global search, ratings, cast portraits, trailers, and recommendations. Stored locally on this PC only (never synced to Drive).",
                color = ClotubeStudioTokens.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            // 3. Auth error callout
            if (!authError.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(TmdbGlassPalette.WarningFill)
                        .border(1.dp, TmdbGlassPalette.WarningBorder, RoundedCornerShape(11.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = TmdbGlassPalette.WarningAmber,
                        modifier = Modifier.padding(top = 1.dp).size(15.dp)
                    )
                    Text(
                        text = authError!!,
                        color = Color(0xFFFDE68A),
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 4. Masked input glass well
            val inputShape = remember { RoundedCornerShape(13.dp) }
            val inputBorderBrush = if (isInputFocused) {
                Brush.linearGradient(
                    colors = listOf(TmdbGlassPalette.CobaltStart, TmdbGlassPalette.SoftIce)
                )
            } else {
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.06f)
                    )
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .background(Color(0xB3070A10))
                    .border(width = 1.dp, brush = inputBorderBrush, shape = inputShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (keyInput.isEmpty()) {
                        Text(
                            text = "Paste TMDB v3 API Key or v4 Bearer Token...",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    BasicTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        singleLine = true,
                        visualTransformation = if (showKeyText) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        textStyle = TextStyle(
                            color = ClotubeStudioTokens.TextPrimary,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        cursorBrush = SolidColor(TmdbGlassPalette.SoftIce),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { state -> isInputFocused = state.isFocused }
                    )
                }

                val eyeInteraction = remember { MutableInteractionSource() }
                val eyeHovered by eyeInteraction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (eyeHovered) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                        .clickable(
                            interactionSource = eyeInteraction,
                            indication = null
                        ) { showKeyText = !showKeyText }
                        .pointerHoverIcon(PointerIcon.Hand),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (showKeyText) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (showKeyText) "Hide credential" else "Show credential",
                        tint = if (eyeHovered) ClotubeStudioTokens.TextPrimary else ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // 5. Live detected format pill
            if (sanitizedInput.isNotBlank()) {
                LiquidGlassPill(cornerRadius = 999.dp) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(TmdbGlassPalette.SoftIce)
                        )
                        Text(
                            text = if (inputIsBearer) "Detected: v4 Bearer Token" else "Detected: v3 API Key",
                            color = TmdbGlassPalette.SoftIce,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // 6. Action buttons row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TmdbPrimaryCobaltButton(
                    label = "Save Key",
                    onClick = {
                        val cleaned = DesktopTmdbKeyManager.sanitizeCredential(keyInput)
                        when {
                            cleaned.isBlank() -> {
                                feedbackIsSuccess = false
                                feedbackMessage = "Enter a TMDB v3 API Key or v4 Bearer Token first."
                            }
                            cleaned.any { it.isWhitespace() } || cleaned.length < 16 -> {
                                feedbackIsSuccess = false
                                feedbackMessage = "Credential looks malformed — remove spaces and check that you copied the full key."
                            }
                            else -> {
                                DesktopTmdbKeyManager.saveCredential(cleaned)
                                keyInput = cleaned
                                lastSyncedSavedCred = cleaned
                                keyBounceTrigger++
                                feedbackIsSuccess = true
                                feedbackMessage = "Saved locally. Discover, Search & Movie Details are refreshing automatically."
                                onShowToast("TMDB API key saved locally")
                            }
                        }
                    }
                )

                TmdbSecondaryGlassButton(
                    label = if (isTesting) "Testing..." else "Test Key",
                    enabled = !isTesting,
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = if (isTesting) TmdbGlassPalette.SoftIce else ClotubeStudioTokens.TextSecondary,
                            modifier = Modifier
                                .size(14.dp)
                                .graphicsLayer { rotationZ = testSpinAngle }
                        )
                    },
                    onClick = {
                        val candidate = sanitizedInput.ifBlank { savedCred }
                        scope.launch {
                            isTesting = true
                            val result = DesktopTmdbKeyManager.testCredential(candidate)
                            isTesting = false
                            feedbackIsSuccess = result.isSuccess
                            feedbackMessage = result.message
                            if (result.isSuccess &&
                                candidate.isNotBlank() &&
                                candidate == savedCred &&
                                authError != null
                            ) {
                                DesktopTmdbKeyManager.clearAuthError()
                            }
                        }
                    }
                )

                if (savedCred.isNotBlank()) {
                    val clearInteraction = remember { MutableInteractionSource() }
                    val clearHovered by clearInteraction.collectIsHoveredAsState()
                    val clearShape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .clip(clearShape)
                            .background(
                                if (clearHovered) Color(0x28E11D48) else TmdbGlassPalette.RoseFill
                            )
                            .border(1.dp, TmdbGlassPalette.RoseBorder, clearShape)
                            .clickable(
                                interactionSource = clearInteraction,
                                indication = null
                            ) {
                                DesktopTmdbKeyManager.clearCredential()
                                keyInput = ""
                                lastSyncedSavedCred = ""
                                feedbackMessage = null
                                keyBounceTrigger++
                                onShowToast("TMDB API key cleared")
                            }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Clear",
                            color = TmdbGlassPalette.RoseText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            // 7. Inline feedback banner
            AnimatedVisibility(
                visible = !feedbackMessage.isNullOrBlank(),
                enter = fadeIn(tween(200, easing = FluidMotionKit.CinemaDecel)),
                exit = fadeOut(tween(150, easing = FastOutLinearInEasing))
            ) {
                val msg = feedbackMessage.orEmpty()
                val bg = if (feedbackIsSuccess) TmdbGlassPalette.EmeraldFill else TmdbGlassPalette.WarningFill
                val border = if (feedbackIsSuccess) TmdbGlassPalette.EmeraldBorder else TmdbGlassPalette.WarningBorder
                val tint = if (feedbackIsSuccess) TmdbGlassPalette.Emerald else TmdbGlassPalette.WarningAmber
                val textColor = if (feedbackIsSuccess) Color(0xFF6EE7B7) else Color(0xFFFDE68A)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(bg)
                        .border(1.dp, border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (feedbackIsSuccess) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = msg,
                        color = textColor,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider)

            // 8. Get key link & guidance
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val tmdbKeyUrl = "https://www.themoviedb.org/settings/api"
                val linkInteraction = remember { MutableInteractionSource() }
                val linkHovered by linkInteraction.collectIsHoveredAsState()
                val linkShape = RoundedCornerShape(9.dp)

                Row(
                    modifier = Modifier
                        .clip(linkShape)
                        .background(if (linkHovered) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.06f))
                        .border(
                            1.dp,
                            if (linkHovered) TmdbGlassPalette.SoftIce.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.12f),
                            linkShape
                        )
                        .clickable(
                            interactionSource = linkInteraction,
                            indication = null
                        ) {
                            val opened = runCatching {
                                if (java.awt.Desktop.isDesktopSupported()) {
                                    java.awt.Desktop.getDesktop().browse(java.net.URI(tmdbKeyUrl))
                                    true
                                } else {
                                    false
                                }
                            }.getOrDefault(false)
                            if (!opened) {
                                runCatching { uriHandler.openUri(tmdbKeyUrl) }
                            }
                        }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Get a free TMDB API Key ↗",
                        color = TmdbGlassPalette.SoftIce,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Text(
                    text = "Free for personal non-commercial use. Verify your TMDB account email before generating a key.",
                    color = ClotubeStudioTokens.TextSecondary,
                    fontSize = 11.5.sp
                )
            }

            // 9. Required TMDB attribution
            Text(
                text = "This product uses the TMDB API but is not endorsed or certified by TMDB.",
                color = ClotubeStudioTokens.TextMuted,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = ClotubeStudioTokens.ElevatedSurface
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            content = content
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(text = title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
        }
        StudioToggleSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
fun SoftwareUpdateSettingsCard() {
    val isChecking by DesktopUpdateManager.isCheckingManually.collectAsState()
    val statusMessage by DesktopUpdateManager.statusBannerMessage.collectAsState()
    val currentVersion = remember { DesktopUpdateManager.getCurrentAppVersion() }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ClotubeStudioTokens.ElevatedSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Software Updates",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Installed version: v$currentVersion • Source: GitHub Releases",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 12.sp,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }

                Button(
                    onClick = { DesktopUpdateManager.checkForUpdatesManually() },
                    enabled = !isChecking,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ClotubeStudioTokens.StudioWhite,
                        contentColor = ClotubeStudioTokens.StudioWhiteInk,
                        disabledContainerColor = Color(0xFF1E293B),
                        disabledContentColor = ClotubeStudioTokens.TextMuted
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                    modifier = Modifier.pointerHoverIcon(if (!isChecking) PointerIcon.Hand else PointerIcon.Default)
                ) {
                    if (isChecking) {
                        PacedLoadingSpinner(
                            color = Color(0xFF60A5FA),
                            strokeWidth = 2.dp,
                            size = 14.dp
                        )
                        Spacer(
                            modifier = Modifier.width(8.dp)
                        )
                        Text(
                            text = "Checking…",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Text(
                            text = "Check for Updates",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                val isError = statusMessage!!.startsWith("Unable")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isError) Color(0x1AE11D48)
                            else Color(0x1410B981)
                        )
                        .border(
                            1.dp,
                            if (isError) Color(0x40FB7185)
                            else Color(0x3310B981),
                            RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = statusMessage!!,
                        color = if (isError) Color(0xFFFDA4AF)
                                else Color(0xFF6EE7B7),
                        fontSize = 12.sp
                    )
                }
            }

            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Release Notes",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = ClotubeStudioTokens.ElevatedHover
                        ) {
                            Text(
                                text = "v$currentVersion",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                style = ClotubeStudioTokens.TabularNumericStyle,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "View new features, performance upgrades, and fixes introduced in recent builds.",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 12.sp
                    )
                }

                val whatsNewInteraction = remember { MutableInteractionSource() }
                val isWhatsNewHovered by whatsNewInteraction.collectIsHoveredAsState()

                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = whatsNewInteraction,
                            indication = null,
                            onClick = { DesktopUpdateManager.openReleaseNotes(currentVersion) }
                        )
                        .pointerHoverIcon(PointerIcon.Hand),
                    shape = RoundedCornerShape(8.dp),
                    color = if (isWhatsNewHovered) Color(0xFF1D2436) else ClotubeStudioTokens.ElevatedHover
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = ClotubeStudioTokens.CinemaCobalt,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "What's New",
                            color = if (isWhatsNewHovered) Color.White else Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedSettingsModal(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit
) {
    var isMounted by remember { mutableStateOf(visible) }
    val scrimAlpha = remember { Animatable(0f) }
    val modalScale = remember { Animatable(0.84f) }
    val modalAlpha = remember { Animatable(0f) }
    val modalTiltX = remember { Animatable(7f) }
    val modalOffsetY = remember { Animatable(20f) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(visible) {
        if (visible) {
            isMounted = true
            scrimAlpha.snapTo(0f)
            modalScale.snapTo(0.84f)
            modalAlpha.snapTo(0f)
            modalTiltX.snapTo(7f)
            modalOffsetY.snapTo(20f)

            launch {
                scrimAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(220, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f))
                )
            }
            launch {
                modalAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(200, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f))
                )
            }
            launch {
                modalTiltX.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = 360f)
                )
            }
            launch {
                modalOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = 360f)
                )
            }
            modalScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f)
            )
            try {
                focusRequester.requestFocus()
            } catch (_: Throwable) {}
        } else if (isMounted) {
            launch {
                scrimAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(170, easing = FastOutLinearInEasing)
                )
            }
            launch {
                modalScale.animateTo(
                    targetValue = 0.90f,
                    animationSpec = tween(170, easing = FastOutLinearInEasing)
                )
            }
            launch {
                modalTiltX.animateTo(
                    targetValue = -4f,
                    animationSpec = tween(170, easing = FastOutLinearInEasing)
                )
            }
            launch {
                modalOffsetY.animateTo(
                    targetValue = 14f,
                    animationSpec = tween(170, easing = FastOutLinearInEasing)
                )
            }
            modalAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(150, easing = FastOutLinearInEasing)
            )
            isMounted = false
        }
    }

    if (!isMounted) return

    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(50f)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismissRequest()
                    true
                } else {
                    false
                }
            }
            .graphicsLayer { alpha = scrimAlpha.value }
            .background(Color(0xC404060A))
            .clickable(
                interactionSource = scrimInteraction,
                indication = null,
                onClick = onDismissRequest
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = modalScale.value
                    scaleY = modalScale.value
                    rotationX = modalTiltX.value
                    translationY = modalOffsetY.value * density
                    cameraDistance = 14f * density
                    alpha = modalAlpha.value
                }
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = { /* Consume clicks on modal card */ }
                )
        ) {
            content()
        }
    }
}

@Composable
private fun AnimatedSettingsPopover(
    expanded: Boolean,
    transformOrigin: TransformOrigin = TransformOrigin(1f, 0f),
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var isMounted by remember { mutableStateOf(expanded) }
    val scaleAnim = remember { Animatable(0.80f) }
    val alphaAnim = remember { Animatable(0f) }
    val offsetYAnim = remember { Animatable(-10f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            isMounted = true
            scaleAnim.snapTo(0.80f)
            alphaAnim.snapTo(0f)
            offsetYAnim.snapTo(-10f)

            launch {
                alphaAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(180, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f))
                )
            }
            launch {
                offsetYAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = 440f)
                )
            }
            scaleAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.74f, stiffness = 460f)
            )
        } else if (isMounted) {
            launch {
                scaleAnim.animateTo(
                    targetValue = 0.88f,
                    animationSpec = tween(130, easing = FastOutLinearInEasing)
                )
            }
            launch {
                offsetYAnim.animateTo(
                    targetValue = -6f,
                    animationSpec = tween(130, easing = FastOutLinearInEasing)
                )
            }
            alphaAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(120, easing = FastOutLinearInEasing)
            )
            isMounted = false
        }
    }

    if (!isMounted) return

    Box(
        modifier = modifier
            .zIndex(45f)
            .graphicsLayer {
                this.transformOrigin = transformOrigin
                scaleX = scaleAnim.value
                scaleY = scaleAnim.value
                translationY = offsetYAnim.value * density
                alpha = alphaAnim.value
            }
    ) {
        content()
    }
}
