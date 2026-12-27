package com.clotube.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Card
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.media.ConnectionSpeedSnapshot
import com.clotube.desktop.media.ConnectionSpeedTracker
import com.clotube.desktop.media.ContainerHdrProbe
import com.clotube.desktop.media.DriveFileMetadata
import com.clotube.desktop.media.DriveFileNameResolver
import com.clotube.desktop.media.EnginePlaybackStats
import com.clotube.desktop.media.HdrDetectionState
import com.clotube.desktop.media.HdrInfo
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.VideoStatsFormatter
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.Locale

private val HdrActiveAccent = Color(0xFFF5B841)
private val HdrActiveBackground = Color(0x26F5B841)
private val HdrInactiveBackground = Color(0x1A64748B)
private val StatsCardBackground = Color(0xF20D111A)
private val StatsCardBorder = Color(0x21FFFFFF)
private val StatsDividerColor = Color(0x14FFFFFF)

@Composable
fun VideoPlaybackStatsOverlay(
    visible: Boolean,
    player: VideoPlayer?,
    driveFileId: String,
    accessToken: String,
    viewportSize: IntSize,
    cinemaColorFilterActive: Boolean,
    isGuestWatchParty: Boolean = false,
    fallbackTitle: String = "",
    maxHeight: Dp = 440.dp,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(
            initialScale = 0.90f,
            transformOrigin = TransformOrigin(0.88f, 1.0f),
            animationSpec = tween(durationMillis = 220, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
        ) + fadeIn(animationSpec = tween(durationMillis = 150)),
        exit = scaleOut(
            targetScale = 0.92f,
            transformOrigin = TransformOrigin(0.88f, 1.0f),
            animationSpec = tween(durationMillis = 170, easing = FastOutLinearInEasing)
        ) + fadeOut(animationSpec = tween(durationMillis = 140)),
        modifier = modifier
    ) {
        Card(
            shape = RoundedCornerShape(14.dp),
            backgroundColor = StatsCardBackground,
            border = BorderStroke(1.dp, StatsCardBorder),
            elevation = 16.dp,
            modifier = Modifier
                .width(348.dp)
                .heightIn(max = maxHeight)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* Consume clicks so card stays open */ }
        ) {
            VideoPlaybackStatsContent(
                active = visible,
                player = player,
                driveFileId = driveFileId,
                accessToken = accessToken,
                viewportSize = viewportSize,
                cinemaColorFilterActive = cinemaColorFilterActive,
                isGuestWatchParty = isGuestWatchParty,
                fallbackTitle = fallbackTitle,
                showHeader = true,
                onDismiss = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun VideoPlaybackStatsContent(
    active: Boolean,
    player: VideoPlayer?,
    driveFileId: String,
    accessToken: String,
    viewportSize: IntSize,
    cinemaColorFilterActive: Boolean,
    isGuestWatchParty: Boolean = false,
    fallbackTitle: String = "",
    showHeader: Boolean = false,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val activeStreamUrl = player?.mediaUrl.orEmpty()
    val streamFileId = remember(activeStreamUrl, driveFileId, isGuestWatchParty) {
        ConnectionSpeedTracker.extractStreamFileId(activeStreamUrl)
            ?: if (!isGuestWatchParty) driveFileId.takeIf { it.isNotBlank() } else null
    }

    var engineStats by remember(player, activeStreamUrl) {
        mutableStateOf(EnginePlaybackStats())
    }
    var speedSnapshot by remember(player, activeStreamUrl) {
        mutableStateOf(ConnectionSpeedSnapshot())
    }
    var engineSpeedHistory by remember(player, activeStreamUrl) {
        mutableStateOf<List<Float>>(emptyList())
    }
    var driveMeta by remember(driveFileId, isGuestWatchParty) {
        mutableStateOf(if (!isGuestWatchParty && driveFileId.isNotBlank()) DriveFileNameResolver.getCached(driveFileId) else null)
    }
    var isFetchingDriveMeta by remember(driveFileId, isGuestWatchParty) {
        mutableStateOf(false)
    }
    var probedHdrResult by remember(activeStreamUrl, driveFileId) {
        mutableStateOf<ContainerHdrProbe.ProbeResult?>(null)
    }
    var isProbingHdr by remember(activeStreamUrl, driveFileId) {
        mutableStateOf(false)
    }
    var copiedFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500L)
            copiedFeedback = false
        }
    }

    // Fetch exact Google Drive filename once when stats content becomes active (never in guest mode).
    LaunchedEffect(active, driveFileId, accessToken, isGuestWatchParty) {
        if (!active || isGuestWatchParty || driveFileId.isBlank()) return@LaunchedEffect
        val cached = DriveFileNameResolver.getCached(driveFileId)
        if (cached != null) {
            driveMeta = cached
            isFetchingDriveMeta = false
            return@LaunchedEffect
        }
        isFetchingDriveMeta = true
        val resolved = withContext(Dispatchers.IO) {
            DriveFileNameResolver.resolve(driveFileId, accessToken)
        }
        driveMeta = resolved
        isFetchingDriveMeta = false
    }

    // Poll live engine metrics & connection speed every 500ms strictly while active.
    LaunchedEffect(active, player, streamFileId) {
        if (!active || player == null) return@LaunchedEffect
        while (isActive) {
            val polledEngine = withContext(Dispatchers.IO) {
                player.getPlaybackStats()
            }
            val polledSpeed = if (!streamFileId.isNullOrBlank()) {
                ConnectionSpeedTracker.snapshot(streamFileId)
            } else {
                ConnectionSpeedSnapshot(fromLocalStreamServer = false)
            }
            engineStats = polledEngine
            speedSnapshot = polledSpeed
            if (!polledSpeed.fromLocalStreamServer) {
                val mbps = ((polledEngine.inputBitrateBytesPerSec * 8.0) / 1_000_000.0).toFloat().coerceAtLeast(0f)
                engineSpeedHistory = (engineSpeedHistory + mbps).takeLast(24)
            }
            delay(500L)
        }
    }

    // Probe actual video container header for HDR/bit-depth when engine lacks color telemetry (e.g. LibVLC).
    LaunchedEffect(active, activeStreamUrl, driveFileId, accessToken, engineStats.containerHdrProbeNeeded) {
        if (!active || activeStreamUrl.isBlank() || !engineStats.containerHdrProbeNeeded) return@LaunchedEffect
        if (probedHdrResult != null) return@LaunchedEffect
        isProbingHdr = true
        val result = withContext(Dispatchers.IO) {
            ContainerHdrProbe.probe(
                mediaUrl = activeStreamUrl,
                fileId = if (!isGuestWatchParty) driveFileId else "",
                fallbackToken = accessToken
            )
        }
        probedHdrResult = result
        isProbingHdr = false
    }

    val resolvedBitDepth = when {
        engineStats.bitDepth > 0 -> engineStats.bitDepth
        (probedHdrResult?.bitDepth ?: 0) > 0 -> probedHdrResult!!.bitDepth
        else -> 0
    }
    val resolvedCodecText = if (engineStats.codecRaw.isNotBlank() || engineStats.videoCodec.isNotBlank()) {
        VideoStatsFormatter.formatCodec(
            rawCodec = engineStats.codecRaw.ifBlank { engineStats.videoCodec },
            description = if (engineStats.codecRaw.isBlank()) engineStats.videoCodec else "",
            bitDepth = resolvedBitDepth
        )
    } else {
        "Detecting..."
    }

    val resolvedHdrInfo = when {
        engineStats.hdrInfo.state != HdrDetectionState.UNKNOWN -> engineStats.hdrInfo
        probedHdrResult != null && probedHdrResult!!.hdrInfo.state != HdrDetectionState.UNKNOWN -> probedHdrResult!!.hdrInfo
        isProbingHdr -> HdrInfo(state = HdrDetectionState.DETECTING)
        else -> HdrInfo(state = HdrDetectionState.UNKNOWN)
    }

    val effectiveWidth = engineStats.videoWidth.takeIf { it > 0 } ?: driveMeta?.videoWidth ?: 0
    val effectiveHeight = engineStats.videoHeight.takeIf { it > 0 } ?: driveMeta?.videoHeight ?: 0

    val driveFileLabel = when {
        isGuestWatchParty -> "Hidden (Watch Party)"
        driveMeta != null -> driveMeta!!.fileName
        isFetchingDriveMeta -> "Fetching from Drive..."
        fallbackTitle.isNotBlank() -> "$fallbackTitle (name unavailable)"
        else -> "Unavailable"
    }

    val speedLabel = VideoStatsFormatter.formatConnectionSpeed(
        snapshot = speedSnapshot,
        engineFallbackBytesPerSec = engineStats.inputBitrateBytesPerSec
    )
    val sparklineSamples = if (speedSnapshot.fromLocalStreamServer) {
        speedSnapshot.recentMbpsSamples
    } else {
        engineSpeedHistory
    }

    val viewportLabel = if (viewportSize.width > 0 && viewportSize.height > 0) {
        "${viewportSize.width} × ${viewportSize.height}"
    } else {
        "Measuring..."
    }
    val sourceResolutionLabel = if (effectiveWidth > 0 && effectiveHeight > 0) {
        "Video: $effectiveWidth × $effectiveHeight"
    } else {
        ""
    }
    val fpsLabel = VideoStatsFormatter.formatFps(engineStats.sourceFps, engineStats.renderedFps)
    val droppedLabel = if (engineStats.droppedFrames >= 0L) {
        "${engineStats.droppedFrames} dropped"
    } else {
        ""
    }

    val copyReport = {
        val report = buildClipboardReport(
            driveFile = driveFileLabel,
            driveMeta = driveMeta,
            speed = speedLabel,
            codec = resolvedCodecText,
            decoder = engineStats.decoderMode,
            hdr = resolvedHdrInfo,
            cinemaColorFilterActive = cinemaColorFilterActive,
            viewport = viewportLabel,
            sourceResolution = sourceResolutionLabel,
            fps = fpsLabel,
            dropped = droppedLabel,
            engineName = engineStats.engineName
        )
        runCatching {
            Toolkit.getDefaultToolkit()
                .systemClipboard
                .setContents(StringSelection(report), null)
            copiedFeedback = true
        }
        Unit
    }

    Column(modifier = modifier.then(if (showHeader) Modifier.padding(vertical = 10.dp) else Modifier)) {
        if (showHeader) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "PLAYBACK STATS",
                        color = ClotubeStudioTokens.TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp
                    )
                    if (engineStats.engineName.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x1A5B9BF8)
                        ) {
                            Text(
                                text = engineStats.engineName,
                                color = ClotubeStudioTokens.CinemaCobalt,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = copyReport,
                        modifier = Modifier
                            .size(24.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Icon(
                            imageVector = if (copiedFeedback) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = "Copy stats",
                            tint = if (copiedFeedback) Color(0xFF10B981) else ClotubeStudioTokens.TextMuted,
                            modifier = Modifier.size(13.dp)
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(24.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close stats",
                            tint = ClotubeStudioTokens.TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(StatsDividerColor)
            )
        } else {
            // Compact metadata bar when embedded inside unified settings submenu.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (engineStats.engineName.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0x1A5B9BF8)
                    ) {
                        Text(
                            text = "Engine: ${engineStats.engineName}",
                            color = ClotubeStudioTokens.CinemaCobalt,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { copyReport() }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (copiedFeedback) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = "Copy stats",
                        tint = if (copiedFeedback) Color(0xFF10B981) else ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = if (copiedFeedback) "Copied" else "Copy",
                        color = if (copiedFeedback) Color(0xFF10B981) else ClotubeStudioTokens.TextSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0x0EFFFFFF))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Drive File Name
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatLabel("DRIVE FILE NAME")
                    val sizeText = VideoStatsFormatter.formatFileSize(driveMeta?.sizeBytes ?: -1L)
                    if (sizeText.isNotBlank()) {
                        Text(
                            text = sizeText,
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }
                }
                Text(
                    text = driveFileLabel,
                    color = if (driveMeta != null) ClotubeStudioTokens.TextPrimary else ClotubeStudioTokens.TextSecondary,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 15.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            StatsHairline()

            // 2. Connection Speed + Sparkline
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatLabel("CONNECTION SPEED")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (speedSnapshot.isActivelyTransferring) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF10B981))
                            )
                        }
                        Text(
                            text = speedLabel,
                            color = ClotubeStudioTokens.TextPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }
                }
                ConnectionSpeedSparkline(
                    samplesMbps = sparklineSamples,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                )
            }

            StatsHairline()

            // 3. Video Encoder / Codec
            StatRow(
                label = "VIDEO ENCODER",
                value = resolvedCodecText,
                detail = engineStats.decoderMode.takeIf { it.isNotBlank() }?.let { "Decoder: $it" }.orEmpty()
            )

            StatsHairline()

            // 4. HDR Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    StatLabel("HDR")
                    Text(
                        text = resolvedHdrInfo.detailSummary(cinemaColorFilterActive),
                        color = ClotubeStudioTokens.TextMuted,
                        fontSize = 10.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val (badgeText, badgeBg, badgeFg) = when (resolvedHdrInfo.state) {
                    HdrDetectionState.HDR -> Triple("Active", HdrActiveBackground, HdrActiveAccent)
                    HdrDetectionState.SDR -> Triple("Not Active", HdrInactiveBackground, ClotubeStudioTokens.TextSecondary)
                    HdrDetectionState.DETECTING -> Triple("Checking...", HdrInactiveBackground, ClotubeStudioTokens.SoftIce)
                    HdrDetectionState.UNKNOWN -> Triple("Unknown", HdrInactiveBackground, ClotubeStudioTokens.TextMuted)
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = badgeBg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(badgeFg)
                        )
                        Text(
                            text = badgeText,
                            color = badgeFg,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            StatsHairline()

            // 5. Viewport & Source Resolution
            StatRow(
                label = "VIEWPORT",
                value = viewportLabel,
                detail = sourceResolutionLabel
            )

            StatsHairline()

            // 6. Frame Rate (FPS)
            StatRow(
                label = "FPS",
                value = fpsLabel,
                detail = droppedLabel
            )
        }
    }
}

@Composable
private fun StatLabel(text: String) {
    Text(
        text = text,
        color = ClotubeStudioTokens.TextMuted,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp
    )
}

@Composable
private fun StatsHairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color(0x0EFFFFFF))
    )
}

@Composable
private fun StatRow(
    label: String,
    value: String,
    detail: String = ""
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        StatLabel(label)
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.widthIn(max = 210.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                color = ClotubeStudioTokens.TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = ClotubeStudioTokens.TabularNumericStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 10.sp,
                    style = ClotubeStudioTokens.TabularNumericStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ConnectionSpeedSparkline(
    samplesMbps: List<Float>,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF090D14))
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            if (w <= 2f || h <= 2f) return@Canvas

            val baselineY = h - 2f
            drawLine(
                color = Color(0x14FFFFFF),
                start = Offset(0f, baselineY),
                end = Offset(w, baselineY),
                strokeWidth = 1f
            )

            if (samplesMbps.size < 2) return@Canvas
            val maxVal = (samplesMbps.maxOrNull() ?: 1f).coerceAtLeast(1f) * 1.15f
            val stepX = w / (samplesMbps.size - 1).coerceAtLeast(1)

            val linePath = Path()
            val fillPath = Path()
            samplesMbps.forEachIndexed { idx, mbps ->
                val x = idx * stepX
                val normalized = (mbps / maxVal).coerceIn(0f, 1f)
                val y = (h - 3f) - normalized * (h - 6f)
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w, h)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.28f),
                        Color.Transparent
                    )
                )
            )
            drawPath(
                path = linePath,
                color = ClotubeStudioTokens.CinemaCobalt,
                style = Stroke(
                    width = 1.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}

private fun buildClipboardReport(
    driveFile: String,
    driveMeta: DriveFileMetadata?,
    speed: String,
    codec: String,
    decoder: String,
    hdr: HdrInfo,
    cinemaColorFilterActive: Boolean,
    viewport: String,
    sourceResolution: String,
    fps: String,
    dropped: String,
    engineName: String
): String = buildString {
    appendLine("Clotube Playback Stats (${engineName.ifBlank { "Unknown Engine" }})")
    appendLine("Drive File: $driveFile")
    driveMeta?.sizeBytes?.takeIf { it > 0L }?.let {
        appendLine("File Size: ${VideoStatsFormatter.formatFileSize(it)}")
    }
    appendLine("Connection Speed: $speed")
    appendLine("Video Encoder: $codec" + if (decoder.isNotBlank()) " [$decoder]" else "")
    val hdrStatus = when (hdr.state) {
        HdrDetectionState.HDR -> "Active"
        HdrDetectionState.SDR -> "Not Active"
        HdrDetectionState.DETECTING -> "Checking"
        HdrDetectionState.UNKNOWN -> "Unknown"
    }
    appendLine("HDR: $hdrStatus (${hdr.detailSummary(cinemaColorFilterActive)})")
    appendLine("Viewport: $viewport" + if (sourceResolution.isNotBlank()) " ($sourceResolution)" else "")
    appendLine("FPS: $fps" + if (dropped.isNotBlank()) " ($dropped)" else "")
}.trimEnd()
