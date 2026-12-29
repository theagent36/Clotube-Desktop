package com.clotube.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddReaction
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Reply
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.chat.ChatMessageRecord
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.ui.utils.NativeDarkFilePicker
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs

private val BubbleOwnBg = Color(0xBD16253E)
private val BubbleOtherBg = Color(0xA810141E)
private val PillSurface = Color(0x8A10141E)
private val HairlineBorder = Color(0x1FFFFFFF)
private val DrawerFeatherScrim = Brush.horizontalGradient(
    0.00f to Color(0x0007090E),
    0.16f to Color(0x2907090E),
    0.36f to Color(0x7807090E),
    0.62f to Color(0xC9080B12),
    1.00f to Color(0xED090D16)
)
private val DockedDrawerFeatherScrim = Brush.horizontalGradient(
    0.00f to Color(0x1407090E),
    0.12f to Color(0x5E07090E),
    0.40f to Color(0xA8080B12),
    1.00f to Color(0xE0090D16)
)
private val HeaderTopFade = Brush.verticalGradient(
    0.0f to Color(0x7A07090E),
    1.0f to Color.Transparent
)
private val FooterBottomFade = Brush.verticalGradient(
    0.0f to Color.Transparent,
    0.45f to Color(0x6607090E),
    1.0f to Color(0xB807090E)
)
private val FeedTopEdgeFade = Brush.verticalGradient(
    0.0f to Color(0x6E07090E),
    1.0f to Color.Transparent
)
private val FeedBottomEdgeFade = Brush.verticalGradient(
    0.0f to Color.Transparent,
    1.0f to Color(0x7807090E)
)
private val QuickEmojis = listOf("😂", "🔥", "❤️", "👍", "😮", "😢", "👏", "🎬", "🍿", "💯", "😎", "🤯")
private val SenderColors = listOf(
    Color(0xFF60A5FA),
    Color(0xFF34D399),
    Color(0xFFFBBF24),
    Color(0xFFC084FC),
    Color(0xFFFB7185),
    Color(0xFF38BDF8),
    Color(0xFFFB923C)
)

/**
 * Right-side collapsible Watch Party Chat drawer layered cleanly at `.zIndex(40f)`.
 *
 * Rev 5 invariants:
 * - GPU-only slide/alpha via `graphicsLayer` (zero layout re-measurement).
 * - Uses `rememberUpdatedState` for dynamic movie position provider & host-panel callbacks.
 * - Updates `WatchPartyChatManager.isComposerFocused` so typing `Space`/arrows/`F` never
 *   triggers video player shortcuts.
 */
@Composable
fun WatchPartyChatDrawer(
    visible: Boolean,
    isDocked: Boolean = false,
    showHostClosedModal: Boolean = !isDocked,
    hasActiveVideo: Boolean = false,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    currentMoviePosMsProvider: () -> Long? = { null },
    onOpenHostPanel: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (showHostClosedModal) {
        WatchPartyHostClosedModal(modifier = modifier)
    }

    val slideProgress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible) 260 else 190, easing = FluidMotionKit.CinemaDecel),
        label = "chat_drawer_slide"
    )
    if (!visible && slideProgress <= 0.01f) return

    val latestMoviePos by rememberUpdatedState(currentMoviePosMsProvider)
    val latestOpenHostPanel by rememberUpdatedState(onOpenHostPanel)
    val latestOnClose by rememberUpdatedState(onClose)

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var composerText by remember { mutableStateOf("") }
    var showEmojiPicker by remember { mutableStateOf(false) }

    val messages = WatchPartyChatManager.messages
    val myPeerId = WatchPartyChatManager.myPeerId
    val isSelfHost = WatchPartyChatManager.isSelfChatHost
    val pinnedIds = WatchPartyChatManager.pinnedMsgIds
    val typingPeers = WatchPartyChatManager.typingPeers
    val editingTarget = WatchPartyChatManager.editingTarget
    val replyTarget = WatchPartyChatManager.replyTarget
    val hasMore = WatchPartyChatManager.hasMoreHistory
    val isLoadingHistory = WatchPartyChatManager.isLoadingHistory

    LaunchedEffect(editingTarget?.msgId) {
        if (editingTarget != null) {
            composerText = editingTarget.text
        }
    }

    // Auto-scroll to latest when new live message arrives while near bottom (instant on drawer open).
    val isNearBottom by remember {
        derivedStateOf {
            val lastIdx = listState.layoutInfo.totalItemsCount - 1
            if (lastIdx <= 0) true
            else (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= lastIdx - 2
        }
    }
    var didInitialScroll by remember(visible) { mutableStateOf(false) }

    // Track ONLY newly appended live messages for arrival animation; never animate initial history
    // loads or prepended HISTORY_PAGE pagination batches.
    val knownMsgIds = remember { HashSet<String>() }
    val pendingArrivalIds = remember { mutableStateMapOf<String, Boolean>() }
    var lastTailMsgId by remember { mutableStateOf<String?>(null) }
    var historySeeded by remember { mutableStateOf(false) }

    LaunchedEffect(messages.size, messages.lastOrNull()?.msgId, WatchPartyChatManager.isConnected) {
        if (messages.isEmpty()) {
            knownMsgIds.clear()
            pendingArrivalIds.clear()
            lastTailMsgId = null
            historySeeded = false
            return@LaunchedEffect
        }
        val currentTailId = messages.last().msgId
        if (!historySeeded) {
            knownMsgIds.addAll(messages.map { it.msgId })
            lastTailMsgId = currentTailId
            historySeeded = true
            return@LaunchedEffect
        }
        if (currentTailId != lastTailMsgId) {
            val newlyAppended = ArrayList<String>(4)
            for (i in messages.lastIndex downTo 0) {
                val id = messages[i].msgId
                if (knownMsgIds.contains(id)) break
                newlyAppended.add(id)
                if (newlyAppended.size > 4) break
            }
            if (newlyAppended.size in 1..4) {
                newlyAppended.forEach { pendingArrivalIds[it] = true }
            }
            lastTailMsgId = currentTailId
        }
        // Sync known set for prepended HISTORY_PAGE items (no arrival animation) and prune deleted IDs.
        val currentIds = messages.mapTo(HashSet(messages.size)) { it.msgId }
        knownMsgIds.retainAll(currentIds)
        knownMsgIds.addAll(currentIds)
        pendingArrivalIds.keys.retainAll(currentIds)
    }

    LaunchedEffect(messages.lastOrNull()?.msgId, messages.size, visible) {
        if (!visible || messages.isEmpty()) return@LaunchedEffect
        if (!didInitialScroll) {
            listState.scrollToItem(messages.lastIndex)
            didInitialScroll = true
        } else if (isNearBottom && pendingArrivalIds.containsKey(messages.last().msgId)) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    // Trigger lazy scroll-up pagination when user hits the top edge.
    val atTop by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 40
        }
    }
    LaunchedEffect(atTop, hasMore, isLoadingHistory, messages.size) {
        if (visible && atTop && hasMore && !isLoadingHistory && messages.isNotEmpty()) {
            WatchPartyChatManager.loadOlderMessages()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            WatchPartyChatManager.isComposerFocused = false
            WatchPartyChatManager.isDragOverChatDrawer = false
        }
    }

    val pinnedMessage = remember(messages, pinnedIds) {
        pinnedIds.lastOrNull()?.let { pid -> messages.firstOrNull { it.msgId == pid && !it.deleted } }
    }

    Box(
        modifier = if (isDocked) {
            modifier.fillMaxSize()
        } else {
            modifier.fillMaxSize().zIndex(40f)
        },
        contentAlignment = Alignment.CenterEnd
    ) {
        // Feathered horizontal shadow-gradient backdrop dissolving softly into the video viewport
        // on the left edge (fullscreen/overlay) or filling the right 0.32f column seamlessly when docked.
        // Strictly bounded by topInset/bottomInset in overlay mode so top-right Chat button and bottom
        // scrubber/transport controls stay completely unobstructed and clickable.
        Box(
            modifier = (if (isDocked) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .padding(top = topInset, bottom = bottomInset)
                    .width(420.dp)
                    .fillMaxHeight()
            })
                .graphicsLayer {
                    if (isDocked) {
                        translationY = (1f - slideProgress) * 18f * density
                        alpha = slideProgress
                    } else {
                        translationX = (1f - slideProgress) * 440f * density
                        alpha = slideProgress
                    }
                }
                .clip(if (isDocked) RoundedCornerShape(16.dp) else RoundedCornerShape(0.dp))
                .background(if (isDocked) DockedDrawerFeatherScrim else DrawerFeatherScrim),
            contentAlignment = Alignment.CenterEnd
        ) {
            Column(
                modifier = (if (isDocked) Modifier.fillMaxSize() else Modifier.width(340.dp).fillMaxHeight())
                    .clickable(enabled = false) {}
            ) {
                // Top bar (floats softly over a translucent vertical fade, no solid box fill)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HeaderTopFade)
                        .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = WatchPartyChatManager.activeMediaTitle?.takeIf { it.isNotBlank() }
                            ?: WatchPartyChatManager.roomTitle.ifBlank { "Watch Party Chat" },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when (WatchPartyChatManager.connectionState) {
                        WatchPartyChatManager.ConnectionState.CONNECTED -> "${WatchPartyChatManager.participants.size} online • Encrypted"
                        WatchPartyChatManager.ConnectionState.KNOCKING -> "Waiting for Host approval..."
                        WatchPartyChatManager.ConnectionState.CONNECTING -> "Connecting..."
                        WatchPartyChatManager.ConnectionState.RECONNECTING -> "Reconnecting..."
                        WatchPartyChatManager.ConnectionState.ERROR -> WatchPartyChatManager.connectionError.ifBlank { "Connection error" }
                        WatchPartyChatManager.ConnectionState.DISCONNECTED -> "Not connected"
                    }
                    Text(
                        text = subtitle,
                        color = if (WatchPartyChatManager.isConnected) Color(0xFF34D399) else ClotubeStudioTokens.TextSecondary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val notifEnabled = DesktopAppSettings.state.chatNotificationsEnabled
                DrawerIconBtn(
                    onClick = {
                        DesktopAppSettings.update {
                            val next = !chatNotificationsEnabled
                            copy(chatNotificationsEnabled = next, chatSoundMuted = !next)
                        }
                    }
                ) {
                    Icon(
                        imageVector = if (!notifEnabled) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                        contentDescription = "Toggle chat notifications",
                        tint = if (!notifEnabled) ClotubeStudioTokens.TextMuted else ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                ChatControlGearButton(
                    isOpen = WatchPartyChatManager.isHostPanelOpen,
                    onClick = { latestOpenHostPanel() }
                )
                Spacer(modifier = Modifier.width(4.dp))
                DrawerIconBtn(onClick = { latestOnClose() }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close chat",
                        tint = ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // Pinned message pill (translucent floating capsule)
            if (pinnedMessage != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x66162035))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.PushPin, contentDescription = null, tint = ClotubeStudioTokens.CinemaCobalt, modifier = Modifier.size(12.dp))
                    Text(
                        text = "${pinnedMessage.senderDisplayName}: ${pinnedMessage.text.ifBlank { pinnedMessage.attachment?.fileName.orEmpty() }}",
                        color = ClotubeStudioTokens.SoftIce,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Empty / disconnected prompt
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (!WatchPartyChatManager.isConnected && messages.isEmpty()) {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = ClotubeStudioTokens.CinemaCobalt, modifier = Modifier.size(28.dp))
                        Text(
                            text = if (WatchPartyChatManager.connectionState == WatchPartyChatManager.ConnectionState.KNOCKING)
                                "Waiting for Chat Host to approve your join request."
                            else "Host your own encrypted chat room or paste a friend's invite link.",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(ClotubeStudioTokens.StudioWhite)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { latestOpenHostPanel() }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text("Host / Join Chat", color = ClotubeStudioTokens.StudioWhiteInk, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (hasMore) {
                            item(key = "load_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { WatchPartyChatManager.loadOlderMessages() }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (isLoadingHistory) "Loading older messages..." else "Load older messages",
                                        color = ClotubeStudioTokens.CinemaCobalt,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        itemsIndexed(messages, key = { _, m -> m.msgId }) { idx, msg ->
                            val prev = messages.getOrNull(idx - 1)
                            val grouped = prev != null &&
                                prev.recordType == "MSG" &&
                                msg.recordType == "MSG" &&
                                prev.senderPeerId == msg.senderPeerId &&
                                (msg.sentAtMs - prev.sentAtMs) < 120_000L
                            val isOwnMessage = msg.senderPeerId == myPeerId ||
                                (WatchPartyChatManager.myAccountUsername.isNotBlank() &&
                                    msg.senderAccountUsername.equals(WatchPartyChatManager.myAccountUsername, ignoreCase = true))
                            val isLiveArrival = pendingArrivalIds[msg.msgId] == true
                            ChatMessageRow(
                                msg = msg,
                                isOwn = isOwnMessage,
                                grouped = grouped,
                                animateArrival = isLiveArrival,
                                onArrivalAnimated = { pendingArrivalIds.remove(msg.msgId) },
                                canPin = isSelfHost,
                                canDelete = isOwnMessage,
                                onReply = {
                                    WatchPartyChatManager.editingTarget = null
                                    WatchPartyChatManager.replyTarget = msg
                                },
                                onEdit = {
                                    WatchPartyChatManager.replyTarget = null
                                    WatchPartyChatManager.editingTarget = msg
                                },
                                onDelete = { WatchPartyChatManager.sendDelete(msg.msgId) },
                                onPin = { WatchPartyChatManager.togglePin(msg.msgId) },
                                onReact = { emoji -> WatchPartyChatManager.toggleReaction(msg.msgId, emoji) },
                                modifier = Modifier.animateItem(
                                    fadeInSpec = null,
                                    fadeOutSpec = tween(durationMillis = 180, easing = FastOutLinearInEasing),
                                    placementSpec = spring(dampingRatio = 0.82f, stiffness = 420f)
                                )
                            )
                        }
                    }

                    if (!isNearBottom && messages.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 10.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xCC10141E))
                                .border(0.5.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    scope.launch { listState.animateScrollToItem(messages.lastIndex) }
                                }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.ArrowDownward, contentDescription = null, tint = ClotubeStudioTokens.SoftIce, modifier = Modifier.size(12.dp))
                                Text("Latest", color = ClotubeStudioTokens.SoftIce, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // Soft vertical scroll-edge fade masks (GPU gradients, zero hard horizontal cuts)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(20.dp)
                            .align(Alignment.TopCenter)
                            .background(FeedTopEdgeFade)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                            .align(Alignment.BottomCenter)
                            .background(FeedBottomEdgeFade)
                    )
                }
            }

            // Bottom floating composer zone wrapped in a soft bottom-up shadow fade (no solid rectangle)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(FooterBottomFade)
            ) {

            // Typing indicator with active-window-gated coroutine pulse (zero idle GPU burn)
            val showTyping = AppLifecycleManager.isAppActive && typingPeers.isNotEmpty()
            AnimatedVisibility(
                visible = showTyping,
                enter = fadeIn(tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel)),
                exit = fadeOut(tween(durationMillis = 140))
            ) {
                val typingAlpha = remember { Animatable(0.7f) }
                LaunchedEffect(showTyping, AppLifecycleManager.isAppActive) {
                    if (showTyping && AppLifecycleManager.isAppActive) {
                        while (true) {
                            typingAlpha.animateTo(1f, tween(durationMillis = 650, easing = FluidMotionKit.CinemaDecel))
                            typingAlpha.animateTo(0.45f, tween(durationMillis = 650, easing = FluidMotionKit.CinemaDecel))
                        }
                    } else {
                        typingAlpha.snapTo(0.7f)
                    }
                }
                val names = typingPeers.values.take(3).joinToString(", ")
                Text(
                    text = "$names typing...",
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 10.sp,
                    fontStyle = FontStyle.Italic,
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 2.dp)
                        .graphicsLayer { alpha = typingAlpha.value }
                )
            }

            // Upload progress / error
            WatchPartyChatManager.uploadProgress?.let { p ->
                Box(modifier = Modifier.fillMaxWidth().height(3.dp).background(Color(0xFF1F2738))) {
                    Box(modifier = Modifier.fillMaxWidth(p.coerceIn(0f, 1f)).height(3.dp).background(ClotubeStudioTokens.CinemaCobalt))
                }
            }
            // Upload progress / optimization status / drop notice / error
            if (WatchPartyChatManager.uploadStatusText.isNotBlank()) {
                Text(
                    text = WatchPartyChatManager.uploadStatusText,
                    color = ClotubeStudioTokens.SoftIce,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)
                )
            }
            if (WatchPartyChatManager.dropNoticeText.isNotBlank()) {
                Text(
                    text = WatchPartyChatManager.dropNoticeText,
                    color = Color(0xFFFBBF24),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)
                )
            }
            if (WatchPartyChatManager.uploadError.isNotBlank()) {
                Text(
                    text = WatchPartyChatManager.uploadError,
                    color = Color(0xFFF87171),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)
                )
            }

            // Reply / Edit context pill
            val ctxBanner = editingTarget ?: replyTarget
            if (ctxBanner != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x6B141B29))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (editingTarget != null) "Editing message" else "Replying to ${ctxBanner.senderDisplayName}",
                        color = ClotubeStudioTokens.CinemaCobalt,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Cancel",
                        tint = ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(14.dp).pointerHoverIcon(PointerIcon.Hand).clickable {
                            WatchPartyChatManager.replyTarget = null
                            WatchPartyChatManager.editingTarget = null
                            composerText = ""
                        }
                    )
                }
            }

            // Emoji Picker tray (translucent capsule)
            if (showEmojiPicker) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x7810141E))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    QuickEmojis.forEach { emoji ->
                        Text(
                            text = emoji,
                            fontSize = 16.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { composerText += emoji }
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // Pending snapshot confirmation preview bar (translucent pill, prevents accidental spoiler clicks)
            val snap = WatchPartyChatManager.pendingSnapshot
            if (snap != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x8010141E))
                        .border(0.5.dp, HairlineBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Image(
                        bitmap = snap.previewBitmap,
                        contentDescription = "Snapshot preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 64.dp, height = 36.dp).clip(RoundedCornerShape(6.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Scene snapshot", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = snap.capturedAtPosMs?.let { "at ${formatDrawerTime(it)}" } ?: "${snap.width}x${snap.height}",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 9.sp,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(ClotubeStudioTokens.StudioWhite)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                WatchPartyChatManager.sendPendingSnapshot(composerText)
                                composerText = ""
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Send", color = ClotubeStudioTokens.StudioWhiteInk, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0x28F87171))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { WatchPartyChatManager.discardPendingSnapshot() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("Discard", color = Color(0xFFF87171), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // "Share snapshot" pill directly above the composer typing space when a title is active
            if (hasActiveVideo && WatchPartyChatManager.isConnected && snap == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val capturing = WatchPartyChatManager.isCapturingSnapshot
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(PillSurface)
                            .border(0.5.dp, HairlineBorder, RoundedCornerShape(16.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(enabled = !capturing) {
                                WatchPartyChatManager.captureSceneSnapshot()
                            }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoCamera,
                            contentDescription = "Share snapshot",
                            tint = ClotubeStudioTokens.SoftIce,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (capturing) "Capturing..." else "Share snapshot",
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Composer bar (floating translucent pills, no boxed footer background)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DrawerIconBtn(onClick = {
                    val captionSnapshot = composerText
                    val moviePosSnapshot = latestMoviePos()
                    NativeDarkFilePicker.pickFile(
                        title = "Select Photo or Video (Max 10 MB Video)",
                        filters = listOf(
                            "Supported Media (*.jpg;*.jpeg;*.png;*.webp;*.gif;*.mp4;*.webm;*.mov)" to "*.jpg;*.jpeg;*.png;*.webp;*.gif;*.mp4;*.webm;*.mov",
                            "Images (*.jpg;*.jpeg;*.png;*.webp;*.gif)" to "*.jpg;*.jpeg;*.png;*.webp;*.gif",
                            "Videos (*.mp4;*.webm;*.mov)" to "*.mp4;*.webm;*.mov"
                        )
                    ) { selectedPath ->
                        WatchPartyChatManager.ingestMediaFiles(
                            files = listOf(File(selectedPath)),
                            caption = captionSnapshot,
                            moviePosMs = moviePosSnapshot
                        )
                        if (composerText == captionSnapshot) {
                            composerText = ""
                        }
                    }
                }) {
                    Icon(Icons.Rounded.AttachFile, contentDescription = "Attach photo or video", tint = ClotubeStudioTokens.TextSecondary, modifier = Modifier.size(17.dp))
                }
                DrawerIconBtn(onClick = { showEmojiPicker = !showEmojiPicker }) {
                    Icon(Icons.Rounded.AddReaction, contentDescription = "Emoji", tint = ClotubeStudioTokens.TextSecondary, modifier = Modifier.size(17.dp))
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 34.dp, max = 96.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0x8A0A0E17))
                        .border(0.5.dp, Color(0x26FFFFFF), RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (composerText.isEmpty()) {
                        Text(
                            text = if (WatchPartyChatManager.isConnected) "Message (max 10 MB media)..." else "Connect to chat",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    BasicTextField(
                        value = composerText,
                        onValueChange = {
                            composerText = it.take(2_000)
                            WatchPartyChatManager.notifyTyping(it.isNotBlank())
                        },
                        enabled = WatchPartyChatManager.isConnected,
                        textStyle = TextStyle(color = Color.White, fontSize = 12.sp, lineHeight = 16.sp),
                        cursorBrush = SolidColor(ClotubeStudioTokens.CinemaCobalt),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { WatchPartyChatManager.isComposerFocused = it.isFocused }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.V && ev.isCtrlPressed) {
                                    val pastedFile = tryExtractClipboardImageFile()
                                    if (pastedFile != null) {
                                        WatchPartyChatManager.sendMediaFile(pastedFile, caption = "", moviePosMs = latestMoviePos())
                                        return@onPreviewKeyEvent true
                                    }
                                }
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter && !ev.isShiftPressed) {
                                    if (composerText.isNotBlank()) {
                                        WatchPartyChatManager.sendTextMessage(composerText, moviePosMs = latestMoviePos())
                                        composerText = ""
                                    }
                                    true
                                } else {
                                    false
                                }
                            }
                    )
                }
                val canSend = composerText.isNotBlank() && WatchPartyChatManager.isConnected
                val sendInteraction = remember { MutableInteractionSource() }
                val sendHovered by sendInteraction.collectIsHoveredAsState()
                val sendPressed by sendInteraction.collectIsPressedAsState()
                val sendScale by animateFloatAsState(
                    targetValue = when {
                        sendPressed && canSend -> 0.86f
                        sendHovered && canSend -> 1.08f
                        else -> 1f
                    },
                    animationSpec = if (sendPressed) FluidMotionKit.TactilePress else FluidMotionKit.SilkSpring,
                    label = "chat_send_btn_scale"
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin.Center
                            scaleX = sendScale
                            scaleY = sendScale
                        }
                        .clip(CircleShape)
                        .background(if (canSend) ClotubeStudioTokens.StudioWhite else Color(0xFF1F2738))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = sendInteraction,
                            indication = null,
                            enabled = canSend
                        ) {
                            WatchPartyChatManager.sendTextMessage(composerText, moviePosMs = latestMoviePos())
                            composerText = ""
                            showEmojiPicker = false
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send",
                        tint = if (canSend) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            } // end FooterBottomFade Column
            } // end inner 340.dp Column
        } // end feathered 420.dp Box

        // Studio Obsidian feathered Drag & Drop overlay strictly bounded to the drawer region.
        if (WatchPartyChatManager.isDragOverChatDrawer) {
            Box(
                modifier = (if (isDocked) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .padding(top = topInset, bottom = bottomInset)
                        .width(380.dp)
                        .fillMaxHeight()
                })
                    .clip(if (isDocked) RoundedCornerShape(16.dp) else RoundedCornerShape(0.dp))
                    .background(
                        Brush.horizontalGradient(
                            0.00f to if (isDocked) Color(0x88081020) else Color(0x00081020),
                            0.24f to Color(0xB0081020),
                            1.00f to Color(0xDE0A1224)
                        )
                    ),
                contentAlignment = if (isDocked) Alignment.Center else Alignment.CenterEnd
            ) {
                Column(
                    modifier = (if (isDocked) Modifier.fillMaxWidth() else Modifier.width(340.dp)).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AttachFile,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        text = "Drop image or video to send",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Images auto-optimize • Videos ≤ 10 MB",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 10.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatMessageRow(
    msg: ChatMessageRecord,
    isOwn: Boolean,
    grouped: Boolean,
    animateArrival: Boolean,
    onArrivalAnimated: () -> Unit,
    canPin: Boolean,
    canDelete: Boolean,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onPin: () -> Unit,
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current.density
    val latestOnArrivalAnimated by rememberUpdatedState(onArrivalAnimated)
    val arrivalProgress = remember(msg.msgId) {
        Animatable(if (animateArrival && AppLifecycleManager.isAppActive) 0f else 1f)
    }
    LaunchedEffect(msg.msgId, animateArrival) {
        if (animateArrival && arrivalProgress.value < 1f) {
            if (AppLifecycleManager.isAppActive) {
                arrivalProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = FluidMotionKit.SilkSpring
                )
            } else {
                arrivalProgress.snapTo(1f)
            }
            latestOnArrivalAnimated()
        }
    }

    if (msg.recordType == "SYSTEM") {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = arrivalProgress.value }
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(msg.text, color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp)
        }
        return
    }

    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
    val accentColor = remember(msg.senderPeerId) { SenderColors[abs(msg.senderPeerId.hashCode()) % SenderColors.size] }
    val isMention = remember(msg.text, WatchPartyChatManager.myDisplayName) {
        val myName = WatchPartyChatManager.myDisplayName
        myName.isNotBlank() && msg.text.contains("@$myName", ignoreCase = true)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = arrivalProgress.value
                if (p < 0.999f) {
                    if (isOwn) {
                        transformOrigin = TransformOrigin(1f, 1f)
                        val s = 0.94f + 0.06f * p
                        scaleX = s
                        scaleY = s
                        translationY = (1f - p) * 14f * density
                        alpha = (p * 1.15f).coerceIn(0f, 1f)
                    } else {
                        transformOrigin = TransformOrigin(0f, 1f)
                        translationX = -(1f - p) * 16f * density
                        translationY = (1f - p) * 8f * density
                        alpha = (p * 1.1f).coerceIn(0f, 1f)
                    }
                }
            }
            .hoverable(interaction),
        horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start
    ) {
        if (!grouped) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(
                    text = msg.senderDisplayName, // Public nickname only — real account username stays in disk logs!
                    color = accentColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = timeFmt.format(Date(msg.sentAtMs)),
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 9.sp,
                    style = ClotubeStudioTokens.TabularNumericStyle
                )
                if (msg.editedAtMs != null && !msg.deleted) {
                    Text("(edited)", color = ClotubeStudioTokens.TextMuted, fontSize = 9.sp)
                }
            }
        }

        Box {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isOwn) BubbleOwnBg else BubbleOtherBg)
                    .then(
                        if (isMention) {
                            Modifier.border(0.75.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                        } else {
                            Modifier.border(0.5.dp, Color(0x14FFFFFF), RoundedCornerShape(14.dp))
                        }
                    )
                    .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (msg.replyToMsgId != null) {
                    Text(
                        text = "↩ ${msg.replyToDisplayName.orEmpty()}: ${msg.replyToSnippet.orEmpty()}",
                        color = ClotubeStudioTokens.TextMuted,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (msg.deleted) {
                    Text("Message deleted", color = ClotubeStudioTokens.TextMuted, fontSize = 11.sp, fontStyle = FontStyle.Italic)
                } else {
                    val att = msg.attachment
                    if (att != null) {
                        if (att.kind == "image" && att.hasThumb) {
                            val bmp = WatchPartyChatManager.getThumbnailBitmap(att.mediaId)
                            Box(
                                modifier = Modifier
                                    .width(210.dp)
                                    .heightIn(min = 90.dp, max = 160.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF0A0E17))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { WatchPartyChatManager.openMediaPreview(att, msg.senderDisplayName, msg.sentAtMs) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = att.fileName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp)
                                    )
                                } else {
                                    Text("Loading photo...", color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp)
                                }
                            }
                        } else {
                            // Static video clip card (<= 10 MB) or WebP fallback — never auto-plays!
                            Row(
                                modifier = Modifier
                                    .width(220.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x990A0E17))
                                    .border(0.5.dp, HairlineBorder, RoundedCornerShape(10.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { WatchPartyChatManager.openMediaPreview(att, msg.senderDisplayName, msg.sentAtMs) }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier.size(32.dp).clip(CircleShape).background(Color(0x285B9BF8)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        if (att.kind == "video") Icons.Rounded.PlayArrow else Icons.Rounded.Movie,
                                        contentDescription = null,
                                        tint = ClotubeStudioTokens.CinemaCobalt,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(att.fileName, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${att.kind.uppercase()} • ${formatChatBytes(att.sizeBytes)}", color = ClotubeStudioTokens.TextMuted, fontSize = 9.sp, style = ClotubeStudioTokens.TabularNumericStyle)
                                }
                            }
                        }
                    }

                    if (msg.text.isNotEmpty()) {
                        val firstUrl = remember(msg.text) {
                            Regex("https?://\\S+").find(msg.text)?.value
                        }
                        Text(
                            text = msg.text,
                            color = if (firstUrl != null) ClotubeStudioTokens.SoftIce else Color(0xFFF1F5F9),
                            textDecoration = if (firstUrl != null) TextDecoration.Underline else TextDecoration.None,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = if (firstUrl != null) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable {
                                try { Desktop.getDesktop().browse(URI(firstUrl)) } catch (_: Exception) {}
                            } else Modifier
                        )
                    }
                }
            }

            // Hover action pill
            if (hovered && !msg.deleted) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xD410141E))
                        .border(0.5.dp, HairlineBorder, RoundedCornerShape(10.dp))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    MiniActionIcon(Icons.Rounded.Reply, "Reply", onReply)
                    Text("🔥", fontSize = 11.sp, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { onReact("🔥") }.padding(horizontal = 2.dp))
                    if (msg.text.isNotEmpty()) {
                        MiniActionIcon(Icons.Rounded.ContentCopy, "Copy") {
                            try { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(msg.text), null) } catch (_: Exception) {}
                        }
                    }
                    if (canPin) MiniActionIcon(Icons.Rounded.PushPin, "Pin", onPin)
                    if (isOwn && msg.text.isNotEmpty()) MiniActionIcon(Icons.Rounded.Edit, "Edit", onEdit)
                    if (canDelete) MiniActionIcon(Icons.Rounded.Delete, "Delete", onDelete)
                }
            }
        }

        // Reaction chips
        if (msg.reactions.isNotEmpty() && !msg.deleted) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp)) {
                msg.reactions.forEach { (emoji, peers) ->
                    val reactedByMe = peers.contains(WatchPartyChatManager.myPeerId)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (reactedByMe) Color(0x335B9BF8) else Color(0x18FFFFFF))
                            .border(1.dp, if (reactedByMe) ClotubeStudioTokens.CinemaCobalt else Color.Transparent, RoundedCornerShape(10.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onReact(emoji) }
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(emoji, fontSize = 10.sp)
                        Text("${peers.size}", color = Color.White, fontSize = 9.sp, style = ClotubeStudioTokens.TabularNumericStyle)
                    }
                }
            }
        }
    }
}

@Composable
internal fun WatchPartyHostClosedModal(modifier: Modifier = Modifier) {
    // Always render the Host-closed modal above any screen even after the chat drawer closes.
    AnimatedVisibility(
        visible = WatchPartyChatManager.hostClosedNoticeVisible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(160)),
        modifier = modifier.fillMaxSize().zIndex(65f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xB805070B))
                .clickable(enabled = false) {},
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .animateEnterExit(
                        enter = scaleIn(initialScale = 0.90f, animationSpec = tween(220, easing = FluidMotionKit.CinemaDecel)),
                        exit = scaleOut(targetScale = 0.95f, animationSpec = tween(150))
                    )
                    .width(340.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF101522))
                    .border(1.dp, Color(0xFF232C40), RoundedCornerShape(16.dp))
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = ClotubeStudioTokens.CinemaCobalt,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = "The host closed the chat",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Session keys were wiped from memory. You can host a new chat or join another invite.",
                    color = ClotubeStudioTokens.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ClotubeStudioTokens.StudioWhite)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { WatchPartyChatManager.dismissHostClosedNotice() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "OK / Close",
                        color = ClotubeStudioTokens.StudioWhiteInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatControlGearButton(
    isOpen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.88f
            isHovered -> 1.12f
            else -> 1.0f
        },
        animationSpec = if (isPressed) FluidMotionKit.TactilePress else FluidMotionKit.SilkSpring,
        label = "chat_control_gear_scale"
    )
    val rotation by animateFloatAsState(
        targetValue = when {
            isOpen -> 180f
            isHovered -> 90f
            else -> 0f
        },
        animationSpec = FluidMotionKit.SilkSpring,
        label = "chat_control_gear_rotation"
    )

    // Rotate and scale directly on the Icon inside a fixed-size Box so the pivot stays
    // locked to the exact geometric center with zero bounding-box wobble.
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (isHovered || isOpen) Color(0x1FFFFFFF) else Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Settings,
            contentDescription = if (isOpen) "Close Chat Control Panel" else "Open Chat Control Panel",
            tint = when {
                isOpen -> ClotubeStudioTokens.CinemaCobalt
                isHovered -> Color(0xFFF1F5F9)
                else -> ClotubeStudioTokens.TextSecondary
            },
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin.Center
                    scaleX = scale
                    scaleY = scale
                    rotationZ = rotation
                }
        )
    }
}

@Composable
private fun DrawerIconBtn(onClick: () -> Unit, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (hovered) Color(0x28FFFFFF) else Color(0x12FFFFFF))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun MiniActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Icon(
        imageVector = icon,
        contentDescription = desc,
        tint = ClotubeStudioTokens.TextSecondary,
        modifier = Modifier.size(13.dp).pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick)
    )
}

private fun formatDrawerTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

private fun tryExtractClipboardImageFile(): File? {
    return try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (!clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) return null
        val awtImg = clipboard.getData(DataFlavor.imageFlavor) as? java.awt.Image ?: return null
        val buffered = BufferedImage(awtImg.getWidth(null), awtImg.getHeight(null), BufferedImage.TYPE_INT_ARGB)
        val g = buffered.createGraphics()
        g.drawImage(awtImg, 0, 0, null)
        g.dispose()
        val tempFile = File.createTempFile("clotube_paste_", ".png")
        tempFile.deleteOnExit()
        ImageIO.write(buffered, "png", tempFile)
        tempFile
    } catch (_: Exception) {
        null
    }
}
