package com.clotube.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.media.RenderVideo
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.SharedFanOutBuffer
import com.clotube.desktop.media.WatchPartyMediaMetadata
import com.clotube.desktop.media.WatchPartySyncController
import com.clotube.desktop.model.DesktopMediaItem
import java.awt.Cursor
import java.awt.MouseInfo
import java.awt.Point
import kotlin.math.min
import kotlin.math.roundToInt

enum class PipResizeCorner {
    TOP_START,
    TOP_END,
    BOTTOM_START,
    BOTTOM_END
}

data class SeriesPipMetadata(
    val seriesId: String,
    val seriesTitle: String,
    val episodeId: String,
    val episodeTitle: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val durationMs: Long = 0L,
    val thumbnailUrl: String? = null
)

class WatchPartyCallbackBridge(
    @Volatile var listener: WatchPartySyncController.Listener? = null,
    @Volatile var stateProvider: (() -> WatchPartySyncController.PlaybackSnapshot)? = null,
    @Volatile var onMetadataUpdated: ((WatchPartyMediaMetadata) -> Unit)? = null,
    @Volatile var onHostClosedSession: ((reason: String) -> Unit)? = null,
    @Volatile var onPipMetadataUpdated: ((WatchPartyMediaMetadata) -> Unit)? = null,
    @Volatile var onPipGuestCountChanged: ((Int) -> Unit)? = null,
    @Volatile var openChatListener: WatchPartySyncController.Listener? = null
) : WatchPartySyncController.Listener {
    override fun onJoinState(posMs: Long, isPlaying: Boolean, seq: Long) {
        listener?.onJoinState(posMs, isPlaying, seq)
        openChatListener?.onJoinState(posMs, isPlaying, seq)
    }

    override fun onJoinMediaContext(mediaEpoch: Long, mediaKind: String, metadata: WatchPartyMediaMetadata?) {
        listener?.onJoinMediaContext(mediaEpoch, mediaKind, metadata)
    }

    override fun onMediaSwitch(
        mediaEpoch: Long,
        mediaKind: String,
        metadata: WatchPartyMediaMetadata,
        posMs: Long,
        isPlaying: Boolean,
        seq: Long
    ) {
        listener?.onMediaSwitch(mediaEpoch, mediaKind, metadata, posMs, isPlaying, seq)
    }

    override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
        listener?.onRemotePlay(posMs, seq, origin)
    }

    override fun onRemotePause(posMs: Long, seq: Long, origin: String) {
        listener?.onRemotePause(posMs, seq, origin)
    }

    override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
        listener?.onRemoteSeek(posMs, seq, origin)
    }

    override fun onRemoteBuffering(posMs: Long, seq: Long, origin: String) {
        listener?.onRemoteBuffering(posMs, seq, origin)
    }

    override fun onRemoteReady(posMs: Long, seq: Long, origin: String) {
        listener?.onRemoteReady(posMs, seq, origin)
    }

    override fun onAdjustPlaybackRate(rate: Float) {
        listener?.onAdjustPlaybackRate(rate)
    }

    override fun onDriftCorrection(targetPosMs: Long, hostIsPlaying: Boolean, driftMs: Long) {
        listener?.onDriftCorrection(targetPosMs, hostIsPlaying, driftMs)
    }

    override fun onPeerCountChanged(connectedGuests: Int) {
        onPipGuestCountChanged?.invoke(connectedGuests)
        listener?.onPeerCountChanged(connectedGuests)
    }

    override fun onViewerJoined(viewerName: String, peerId: String) {
        listener?.onViewerJoined(viewerName, peerId)
    }

    override fun onViewerLeft(viewerName: String, peerId: String) {
        listener?.onViewerLeft(viewerName, peerId)
    }

    override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
        listener?.onViewerAction(viewerName, action, posMs, peerId)
    }

    override fun onOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
        openChatListener?.onOpenChatAnnounced(announcement)
    }

    override fun onOpenChatUnannounced(chatSessionId: String) {
        openChatListener?.onOpenChatUnannounced(chatSessionId)
    }

    override fun onOpenChatAnnounceRejected(
        existingAnnouncement: WatchPartySyncController.OpenChatAnnouncement?,
        reason: String
    ) {
        openChatListener?.onOpenChatAnnounceRejected(existingAnnouncement, reason)
    }

    override fun onOpenChatJoinRequest(
        chatSessionId: String,
        reqId: String,
        requesterPeerId: String,
        requesterName: String,
        clientPubKey: String
    ) {
        openChatListener?.onOpenChatJoinRequest(chatSessionId, reqId, requesterPeerId, requesterName, clientPubKey)
    }

    override fun onOpenChatJoinGrant(
        chatSessionId: String,
        reqId: String,
        serverPubKey: String,
        encIv: String,
        encPayload: String,
        error: String
    ) {
        openChatListener?.onOpenChatJoinGrant(chatSessionId, reqId, serverPubKey, encIv, encPayload, error)
    }

    override fun onDisconnected(reason: String) {
        listener?.onDisconnected(reason)
    }
}

data class WatchPartyPipSnapshot(
    val controller: WatchPartySyncController? = null,
    val metadata: WatchPartyMediaMetadata? = null,
    val isHost: Boolean = false,
    val hostShareUrl: String = "",
    val hostSyncUrl: String = "",
    val hostToken: String = "",
    val hostGuestCount: Int = 0,
    val fanOutBuffer: SharedFanOutBuffer? = null,
    val callbackBridge: WatchPartyCallbackBridge? = null
)

data class MoviePipSession(
    val movie: DesktopMediaItem,
    val player: VideoPlayer,
    val seriesMeta: SeriesPipMetadata? = null,
    val guestWatchPartySession: Any? = null,
    val watchPartySyncController: WatchPartySyncController? = null,
    val watchPartyMetadata: WatchPartyMediaMetadata? = null,
    val isWatchPartyHost: Boolean = false,
    val watchPartyHostShareUrl: String = "",
    val watchPartyHostSyncUrl: String = "",
    val watchPartyHostToken: String = "",
    val watchPartyHostGuestCount: Int = 0,
    val watchPartyFanOutBuffer: SharedFanOutBuffer? = null,
    val watchPartyCallbackBridge: WatchPartyCallbackBridge? = null,
    val isManualPip: Boolean = false
) {
    val isSeries: Boolean get() = seriesMeta != null
    val isGuestWatchParty: Boolean get() = guestWatchPartySession != null
    val mediaId: String get() = seriesMeta?.episodeId ?: movie.id
    val compactEpisodeTag: String?
        get() = seriesMeta?.let { "S%02dE%02d".format(it.seasonNumber, it.episodeNumber) }
    val displayTitle: String
        get() {
            val wpTitle = watchPartyMetadata?.title?.takeIf {
                it.isNotBlank() && !WatchPartyMediaMetadata.isPlaceholderWatchPartyTitle(it)
            }
            if (wpTitle != null) return wpTitle
            return seriesMeta?.let { meta ->
                if (meta.episodeTitle.isNotBlank()) "${meta.seriesTitle} · ${meta.episodeTitle}" else meta.seriesTitle
            } ?: movie.title
        }
}

internal fun performPipTogglePlayPause(session: MoviePipSession) {
    val activePlayer = session.player
    val controller = session.watchPartySyncController
    if (controller != null) {
        val curPos = activePlayer.currentTimeMs
        val targetPlay = activePlayer.togglePlayPauseAndReturnTarget(notifyCallback = false)
        controller.sendLocalPlayState(isPlaying = targetPlay, posMs = curPos)
    } else {
        activePlayer.togglePlayPause()
    }
}

internal fun performPipSeek(session: MoviePipSession, fraction: Float) {
    val activePlayer = session.player
    val safeFraction = fraction.coerceIn(0f, 1f)
    val totalMs = activePlayer.totalDurationMs
    if (totalMs > 0L && activePlayer.isFirstFrameRendered) {
        val targetMs = (safeFraction * totalMs).toLong().coerceIn(0L, totalMs)
        activePlayer.seekToTime(targetMs, isUserScrub = true)
        session.watchPartySyncController?.sendSeek(targetMs, isFinal = true)
    } else {
        activePlayer.seekToFraction(safeFraction, isUserScrub = true)
    }
}

@Composable
fun DesktopMoviePipOverlay(
    session: MoviePipSession,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    onDragDelta: (Offset) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onResizeStart: (PipResizeCorner) -> Unit = {},
    onResizeBy: (PipResizeCorner, Offset) -> Unit = { _, _ -> },
    onResizeEnd: () -> Unit = {},
    pipWidth: Dp = 320.dp,
    pipHeight: Dp = 180.dp,
    useScreenSpaceDrag: Boolean = false,
    unreadChatCount: Int = 0,
    onOpenChat: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val currentSession by rememberUpdatedState(session)
    val currentOnOpenChat by rememberUpdatedState(onOpenChat)
    val player = session.player
    val pipShape = RoundedCornerShape(14.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    var activeResizeCorner by remember { mutableStateOf<PipResizeCorner?>(null) }
    val currentOnDragDelta by rememberUpdatedState(onDragDelta)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnResizeStart by rememberUpdatedState(onResizeStart)
    val currentOnResizeBy by rememberUpdatedState(onResizeBy)
    val currentOnResizeEnd by rememberUpdatedState(onResizeEnd)

    val idleBorderBrush = remember {
        Brush.verticalGradient(
            listOf(Color(0x38FFFFFF), Color(0x14FFFFFF))
        )
    }
    val dragBorderBrush = remember {
        Brush.verticalGradient(
            listOf(Color(0x55FFFFFF), Color(0x26FFFFFF))
        )
    }
    val resizeBorderBrush = remember {
        Brush.verticalGradient(
            listOf(Color(0x6660A5FA), Color(0x3360A5FA))
        )
    }
    val isGesturing = isDragging || activeResizeCorner != null
    val borderBrush = when {
        activeResizeCorner != null -> resizeBorderBrush
        isDragging -> dragBorderBrush
        else -> idleBorderBrush
    }
    val progressActiveBrush = remember {
        Brush.horizontalGradient(
            listOf(Color(0xFF1D4ED8), Color(0xFF60A5FA))
        )
    }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    val displayedProgress = (if (isScrubbing) scrubFraction else player.positionFraction).coerceIn(0f, 1f)

    Surface(
        modifier = modifier
            .size(width = pipWidth, height = pipHeight)
            .onGloballyPositioned { rootCoords = it }
            .hoverable(interactionSource)
            .border(width = 1.dp, brush = borderBrush, shape = pipShape),
        shape = pipShape,
        color = Color(0xFF0E131C),
        shadowElevation = if (isGesturing) 28.dp else 20.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(pipShape)
                .background(Color.Black)
        ) {
            session.player.RenderVideo(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)))
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { onExpand() })
                    }
                    .pointerInput(useScreenSpaceDrag) {
                        var lastRootPos: Offset? = null
                        var lastScreenPos: Point? = null
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                isDragging = true
                                if (useScreenSpaceDrag) {
                                    lastScreenPos = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                                } else {
                                    lastRootPos = rootCoords?.localToRoot(startOffset)
                                }
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                if (useScreenSpaceDrag) {
                                    val curr = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return@detectDragGestures
                                    val prev = lastScreenPos
                                    lastScreenPos = curr
                                    if (prev != null && (curr.x != prev.x || curr.y != prev.y)) {
                                        currentOnDragDelta(Offset((curr.x - prev.x).toFloat(), (curr.y - prev.y).toFloat()))
                                    }
                                } else {
                                    val coords = rootCoords ?: return@detectDragGestures
                                    val currRoot = coords.localToRoot(change.position)
                                    val prev = lastRootPos
                                    lastRootPos = currRoot
                                    if (prev != null) {
                                        currentOnDragDelta(currRoot - prev)
                                    }
                                }
                            },
                            onDragEnd = {
                                isDragging = false
                                lastRootPos = null
                                lastScreenPos = null
                                currentOnDragEnd()
                            },
                            onDragCancel = {
                                isDragging = false
                                lastRootPos = null
                                lastScreenPos = null
                                currentOnDragEnd()
                            }
                        )
                    },
                contentScale = ContentScale.Fit,
                applyColorFilter = null
            )

            if (player.isBuffering) {
                PacedBufferingSpinner(
                    modifier = Modifier.align(Alignment.Center),
                    color = Color(0xFF60A5FA),
                    size = 24.dp
                )
            }

            // Minimal thin progress line at the very bottom edge even when not hovered
            if (!isHovered || isGesturing) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(Color(0xFF161E2E))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(displayedProgress)
                            .height(2.dp)
                            .background(progressActiveBrush)
                    )
                }
            }

            AnimatedVisibility(
                visible = isHovered && !isGesturing,
                enter = fadeIn(animationSpec = tween(durationMillis = 150)),
                exit = fadeOut(animationSpec = tween(durationMillis = 150)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Top translucent gradient scrim + title + Expand/Close buttons
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xCC0A0E17), Color.Transparent)
                                )
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val epTag = session.compactEpisodeTag
                        if ((session.isGuestWatchParty || session.isWatchPartyHost) && pipWidth >= 240.dp) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0x335B9BF8))
                                    .border(1.dp, Color(0x555B9BF8), RoundedCornerShape(4.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = if (session.isWatchPartyHost) "LIVE" else "WP",
                                    color = Color(0xFF5B9BF8),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                        } else if (epTag != null && pipWidth >= 250.dp) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0x3338BDF8))
                                    .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = epTag,
                                    color = Color(0xFF60A5FA),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = session.displayTitle.ifBlank { "Now Playing" },
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        if (currentOnOpenChat != null && unreadChatCount > 0 && (session.isWatchPartyHost || session.isGuestWatchParty)) {
                            Box(
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                PipHeaderIconButton(onClick = { currentOnOpenChat?.invoke() }) {
                                    Icon(
                                        imageVector = Icons.Rounded.ChatBubble,
                                        contentDescription = "Open Watch Party Chat",
                                        tint = Color(0xFF5B9BF8),
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF5B9BF8))
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        PipHeaderIconButton(
                            onClick = onExpand
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInFull,
                                contentDescription = "Expand",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        PipHeaderIconButton(
                            onClick = onClose
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    // Center frosted dark-glass Play/Pause disc
                    val playDiscSize = if (pipWidth < 260.dp) 32.dp else 36.dp
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(playDiscSize)
                            .clip(CircleShape)
                            .background(Color(0xD90A0E17))
                            .border(1.dp, Color(0x33FFFFFF), CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { performPipTogglePlayPause(currentSession) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (player.isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Bottom translucent gradient scrim + Mute toggle + interactive progress bar
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color(0xD90A0E17))
                                )
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x660A0E17))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { player.setMuted(!player.isMuted) }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (player.isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                                    contentDescription = if (player.isMuted) "Unmute" else "Mute",
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                            }

                            PipProgressBar(
                                progress = displayedProgress,
                                activeBrush = progressActiveBrush,
                                onScrubStart = { fraction ->
                                    isScrubbing = true
                                    scrubFraction = fraction
                                },
                                onScrubChange = { fraction ->
                                    scrubFraction = fraction
                                },
                                onScrubEnd = { fraction ->
                                    isScrubbing = false
                                    performPipSeek(currentSession, fraction)
                                },
                                onTapSeek = { fraction ->
                                    performPipSeek(currentSession, fraction)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (activeResizeCorner != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xCC0A0E17))
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "${pipWidth.value.roundToInt()} × ${pipHeight.value.roundToInt()}",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // 4 corner resize handles mounted above the hover scrim
            PipCornerResizeHandle(
                corner = PipResizeCorner.TOP_START,
                isPipHovered = isHovered,
                isResizing = activeResizeCorner == PipResizeCorner.TOP_START,
                useScreenSpaceDrag = useScreenSpaceDrag,
                onActiveChanged = { active ->
                    activeResizeCorner = if (active) PipResizeCorner.TOP_START else null
                },
                onResizeStart = { currentOnResizeStart(it) },
                onResizeBy = { c, delta -> currentOnResizeBy(c, delta) },
                onResizeEnd = { currentOnResizeEnd() },
                modifier = Modifier.align(Alignment.TopStart)
            )
            PipCornerResizeHandle(
                corner = PipResizeCorner.TOP_END,
                isPipHovered = isHovered,
                isResizing = activeResizeCorner == PipResizeCorner.TOP_END,
                useScreenSpaceDrag = useScreenSpaceDrag,
                onActiveChanged = { active ->
                    activeResizeCorner = if (active) PipResizeCorner.TOP_END else null
                },
                onResizeStart = { currentOnResizeStart(it) },
                onResizeBy = { c, delta -> currentOnResizeBy(c, delta) },
                onResizeEnd = { currentOnResizeEnd() },
                modifier = Modifier.align(Alignment.TopEnd)
            )
            PipCornerResizeHandle(
                corner = PipResizeCorner.BOTTOM_START,
                isPipHovered = isHovered,
                isResizing = activeResizeCorner == PipResizeCorner.BOTTOM_START,
                useScreenSpaceDrag = useScreenSpaceDrag,
                onActiveChanged = { active ->
                    activeResizeCorner = if (active) PipResizeCorner.BOTTOM_START else null
                },
                onResizeStart = { currentOnResizeStart(it) },
                onResizeBy = { c, delta -> currentOnResizeBy(c, delta) },
                onResizeEnd = { currentOnResizeEnd() },
                modifier = Modifier.align(Alignment.BottomStart)
            )
            PipCornerResizeHandle(
                corner = PipResizeCorner.BOTTOM_END,
                isPipHovered = isHovered,
                isResizing = activeResizeCorner == PipResizeCorner.BOTTOM_END,
                useScreenSpaceDrag = useScreenSpaceDrag,
                onActiveChanged = { active ->
                    activeResizeCorner = if (active) PipResizeCorner.BOTTOM_END else null
                },
                onResizeStart = { currentOnResizeStart(it) },
                onResizeBy = { c, delta -> currentOnResizeBy(c, delta) },
                onResizeEnd = { currentOnResizeEnd() },
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }
}

@Composable
private fun PipCornerResizeHandle(
    corner: PipResizeCorner,
    isPipHovered: Boolean,
    isResizing: Boolean,
    useScreenSpaceDrag: Boolean = false,
    onActiveChanged: (Boolean) -> Unit,
    onResizeStart: (PipResizeCorner) -> Unit,
    onResizeBy: (PipResizeCorner, Offset) -> Unit,
    onResizeEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cornerInteraction = remember { MutableInteractionSource() }
    val isCornerHovered by cornerInteraction.collectIsHoveredAsState()
    var handleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val cursorType = when (corner) {
        PipResizeCorner.TOP_START -> Cursor.NW_RESIZE_CURSOR
        PipResizeCorner.TOP_END -> Cursor.NE_RESIZE_CURSOR
        PipResizeCorner.BOTTOM_START -> Cursor.SW_RESIZE_CURSOR
        PipResizeCorner.BOTTOM_END -> Cursor.SE_RESIZE_CURSOR
    }

    val arcColor = when {
        isCornerHovered || isResizing -> Color(0xFF60A5FA)
        isPipHovered -> Color(0x66FFFFFF)
        else -> Color.Transparent
    }

    Box(
        modifier = modifier
            .size(16.dp)
            .onGloballyPositioned { handleCoords = it }
            .hoverable(cornerInteraction)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(cursorType)))
            .pointerInput(corner, useScreenSpaceDrag) {
                var startRootPos: Offset? = null
                var startScreenPos: Point? = null
                detectDragGestures(
                    onDragStart = { startOffset ->
                        if (useScreenSpaceDrag) {
                            startScreenPos = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                        } else {
                            startRootPos = handleCoords?.localToRoot(startOffset)
                        }
                        onActiveChanged(true)
                        onResizeStart(corner)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        if (useScreenSpaceDrag) {
                            val curr = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return@detectDragGestures
                            val origin = startScreenPos ?: curr.also { startScreenPos = it }
                            onResizeBy(corner, Offset((curr.x - origin.x).toFloat(), (curr.y - origin.y).toFloat()))
                        } else {
                            val coords = handleCoords ?: return@detectDragGestures
                            val currRoot = coords.localToRoot(change.position)
                            val origin = startRootPos ?: currRoot.also { startRootPos = it }
                            onResizeBy(corner, currRoot - origin)
                        }
                    },
                    onDragEnd = {
                        startRootPos = null
                        startScreenPos = null
                        onActiveChanged(false)
                        onResizeEnd()
                    },
                    onDragCancel = {
                        startRootPos = null
                        startScreenPos = null
                        onActiveChanged(false)
                        onResizeEnd()
                    }
                )
            }
    ) {
        if (arcColor != Color.Transparent) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = 2.dp.toPx()
                val inset = 2.5.dp.toPx()
                val arcDiameter = (12.dp.toPx() * 2f)
                val (topLeft, startAngle) = when (corner) {
                    PipResizeCorner.TOP_START -> Offset(inset, inset) to 180f
                    PipResizeCorner.TOP_END -> Offset(size.width - arcDiameter - inset, inset) to 270f
                    PipResizeCorner.BOTTOM_START -> Offset(inset, size.height - arcDiameter - inset) to 90f
                    PipResizeCorner.BOTTOM_END -> Offset(size.width - arcDiameter - inset, size.height - arcDiameter - inset) to 0f
                }
                drawArc(
                    color = arcColor,
                    startAngle = startAngle,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = Size(arcDiameter, arcDiameter),
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
    }
}

@Composable
private fun PipHeaderIconButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(Color(0x800A0E17))
            .border(1.dp, Color(0x26FFFFFF), CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun PipProgressBar(
    progress: Float,
    activeBrush: Brush,
    onScrubStart: (Float) -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onTapSeek: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var barWidthPx by remember { mutableIntStateOf(1) }
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubChange by rememberUpdatedState(onScrubChange)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val currentOnTapSeek by rememberUpdatedState(onTapSeek)

    Box(
        modifier = modifier
            .height(14.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val fraction = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                    currentOnTapSeek(fraction)
                }
            }
            .pointerInput(Unit) {
                var latestFraction = progress
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        latestFraction = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                        currentOnScrubStart(latestFraction)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        latestFraction = (change.position.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                        currentOnScrubChange(latestFraction)
                    },
                    onDragEnd = {
                        currentOnScrubEnd(latestFraction)
                    },
                    onDragCancel = {
                        currentOnScrubEnd(latestFraction)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
        ) {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(
                color = Color(0xFF161E2E),
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = radius
            )
            val fillWidth = (size.width * progress.coerceIn(0f, 1f))
            if (fillWidth > 0f) {
                drawRoundRect(
                    brush = activeBrush,
                    topLeft = Offset.Zero,
                    size = Size(width = fillWidth, height = size.height),
                    cornerRadius = radius
                )
            }
        }
    }
}
