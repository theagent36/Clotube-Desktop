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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddReaction
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PushPin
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.chat.ChatMentionCandidate
import com.clotube.desktop.chat.ChatMentionHelper
import com.clotube.desktop.chat.ChatMessageRecord
import com.clotube.desktop.chat.ChatProtocolConstants
import com.clotube.desktop.chat.WatchPartyChatClient
import com.clotube.desktop.chat.WatchPartyChatEmojiCatalog
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.ChatNotificationMode
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.ui.utils.NativeDarkFilePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.AWTEvent
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent as AwtKeyEvent
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import org.jetbrains.skia.BlendMode as SkiaBlendMode
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.GradientStyle
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Shader as SkiaShader

private val PillSurface = Color(0x8A10141E)
private val FullscreenGlassPill = Color(0x52101522)
private val FullscreenGlassPillHover = Color(0x70101522)
private val HairlineBorder = Color(0x1FFFFFFF)

private const val FULLSCREEN_SCRIM_STOPS = 33
private const val FEATHER_MASK_HALF_STEPS = 8
private const val FEATHER_MASK_STOPS = (FEATHER_MASK_HALF_STEPS + 1) * 2

private fun quinticSmootherstep(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return c * c * c * (c * (c * 6f - 15f) + 10f)
}

// Quintic smootherstep S-curve anchored strictly to VoidCanvas (#07090E) scaled by edgeAlpha
// so both 1st and 2nd derivatives vanish at the edges (zero Mach-band lines).
internal fun buildFullscreenScrimBrush(edgeAlpha: Float): Brush {
    val maxAlpha = edgeAlpha.coerceIn(0.40f, 1.0f)
    val stops = Array(21) { i ->
        val t = i / 20f
        t to ClotubeStudioTokens.VoidCanvas.copy(alpha = maxAlpha * quinticSmootherstep(t))
    }
    return Brush.horizontalGradient(colorStops = stops)
}

private fun buildDitheredHorizontalScrimColors(edgeAlpha: Float): Pair<Array<Color4f>, FloatArray> {
    val maxAlpha = edgeAlpha.coerceIn(0.40f, 1.0f)
    val r = ClotubeStudioTokens.VoidCanvas.red
    val g = ClotubeStudioTokens.VoidCanvas.green
    val b = ClotubeStudioTokens.VoidCanvas.blue
    val positions = FloatArray(FULLSCREEN_SCRIM_STOPS)
    val colors = Array(FULLSCREEN_SCRIM_STOPS) { i ->
        val t = i.toFloat() / (FULLSCREEN_SCRIM_STOPS - 1)
        positions[i] = t
        Color4f(r, g, b, maxAlpha * quinticSmootherstep(t))
    }
    return colors to positions
}

private fun buildDitheredVerticalMaskColors(
    heightPx: Float,
    featherPx: Float
): Pair<Array<Color4f>, FloatArray> {
    val safeHeight = heightPx.coerceAtLeast(1f)
    val safeFeather = featherPx.coerceIn(1f, safeHeight * 0.45f)
    val colors = Array(FEATHER_MASK_STOPS) { Color4f(1f, 1f, 1f, 1f) }
    val positions = FloatArray(FEATHER_MASK_STOPS)
    for (i in 0..FEATHER_MASK_HALF_STEPS) {
        val t = i.toFloat() / FEATHER_MASK_HALF_STEPS
        val c = Color4f(1f, 1f, 1f, quinticSmootherstep(t))
        val posTop = ((t * safeFeather) / safeHeight).coerceIn(0f, 1f)
        colors[i] = c
        positions[i] = posTop
        val mirrorIdx = FEATHER_MASK_STOPS - 1 - i
        colors[mirrorIdx] = c
        positions[mirrorIdx] = (1f - posTop).coerceIn(0f, 1f)
    }
    return colors to positions
}

private val FullscreenComposerFill = Brush.horizontalGradient(
    0.00f to Color(0x0A0B0F18),
    1.00f to Color(0x66101522)
)
private val FullscreenComposerFocusBorder = Brush.horizontalGradient(
    0.00f to Color.Transparent,
    1.00f to ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.35f)
)
private val QuickEmojis = listOf("😂", "🔥", "❤️", "👍", "😮", "😢", "👏", "🎬", "🍿", "💯", "😎", "🤯")

private sealed class ChatTimelineEntry(val key: String) {
    class DateDivider(key: String, val label: String) : ChatTimelineEntry(key)
    class MessageItem(
        key: String,
        val msg: ChatMessageRecord,
        val grouped: Boolean
    ) : ChatTimelineEntry(key)
}

/**
 * Right-side collapsible Watch Party Chat drawer layered cleanly at `.zIndex(40f)`.
 *
 * Rev 5 invariants:
 * - GPU-only slide/alpha via `graphicsLayer` (zero layout re-measurement).
 * - Uses `rememberUpdatedState` for dynamic movie position provider & host-panel callbacks.
 * - Updates `WatchPartyChatManager.isComposerFocused` so typing `Space`/arrows/`F` never
 *   triggers video player shortcuts.
 */
@OptIn(ExperimentalFoundationApi::class)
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

    val settings = DesktopAppSettings.state
    val fullscreenScrimRamp = remember(settings.chatBackdropOpacity) {
        buildDitheredHorizontalScrimColors(settings.chatBackdropOpacity.edgeAlpha)
    }
    var lastActiveNotifMode by remember {
        mutableStateOf(
            settings.chatNotificationMode.takeIf { it != ChatNotificationMode.OFF }
                ?: ChatNotificationMode.ALL_MESSAGES
        )
    }
    LaunchedEffect(settings.chatNotificationMode) {
        if (settings.chatNotificationMode != ChatNotificationMode.OFF) {
            lastActiveNotifMode = settings.chatNotificationMode
        }
    }
    LaunchedEffect(visible, AppLifecycleManager.isAppActive) {
        if (visible && AppLifecycleManager.isAppActive) {
            WatchPartyChatManager.clearUnreadIfViewing()
        }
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
    val drawerDensity = LocalDensity.current.density
    var composerValue by remember { mutableStateOf(TextFieldValue("")) }
    var lastEmojiUndo by remember { mutableStateOf<WatchPartyChatEmojiCatalog.EmojiReplacement?>(null) }
    var dismissedEmojiQuery by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var selectedEmojiIndex by remember { mutableStateOf(0) }
    var pendingMentions by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var dismissedMentionQuery by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var selectedMentionIndex by remember { mutableStateOf(0) }
    var showEmojiPicker by remember { mutableStateOf(false) }
    var showMembersPopover by remember { mutableStateOf(false) }
    var composerInputFocused by remember { mutableStateOf(false) }
    var stickerInputFocused by remember { mutableStateOf(false) }
    var stashedDraft by remember { mutableStateOf<TextFieldValue?>(null) }
    var stashedPendingMentions by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var activeEditMsgId by remember { mutableStateOf<String?>(null) }
    var isShiftHeld by remember { mutableStateOf(false) }
    var pendingDeleteMsg by remember { mutableStateOf<ChatMessageRecord?>(null) }
    val composerFocusRequester = remember { FocusRequester() }
    val deleteModalFocusRequester = remember { FocusRequester() }

    // Read-only Shift key tracker + window deactivation reset (never consumes keystrokes or gets stuck after Alt+Tab).
    DisposableEffect(visible) {
        if (!visible) {
            isShiftHeld = false
            onDispose { isShiftHeld = false }
        } else {
            val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            val dispatcher = KeyEventDispatcher { e ->
                if (e.keyCode == AwtKeyEvent.VK_SHIFT) {
                    when (e.id) {
                        AwtKeyEvent.KEY_PRESSED -> isShiftHeld = true
                        AwtKeyEvent.KEY_RELEASED -> isShiftHeld = false
                    }
                }
                false
            }
            val winListener = AWTEventListener { ev ->
                if (ev.id == WindowEvent.WINDOW_DEACTIVATED || ev.id == WindowEvent.WINDOW_LOST_FOCUS) {
                    isShiftHeld = false
                }
            }
            kfm.addKeyEventDispatcher(dispatcher)
            runCatching { Toolkit.getDefaultToolkit().addAWTEventListener(winListener, AWTEvent.WINDOW_EVENT_MASK) }
            onDispose {
                isShiftHeld = false
                kfm.removeKeyEventDispatcher(dispatcher)
                runCatching { Toolkit.getDefaultToolkit().removeAWTEventListener(winListener) }
            }
        }
    }

    LaunchedEffect(pendingDeleteMsg?.msgId) {
        if (pendingDeleteMsg != null) {
            runCatching { deleteModalFocusRequester.requestFocus() }
        }
    }

    val messages = WatchPartyChatManager.messages
    val participants = WatchPartyChatManager.participants
    val myPeerId = WatchPartyChatManager.myPeerId
    val myDisplayName = WatchPartyChatManager.myDisplayName
    val isSelfHost = WatchPartyChatManager.isSelfChatHost
    val pinnedIds = WatchPartyChatManager.pinnedMsgIds
    val typingPeers = WatchPartyChatManager.typingPeers
    val editingTarget = WatchPartyChatManager.editingTarget
    val replyTarget = WatchPartyChatManager.replyTarget
    val hasMore = WatchPartyChatManager.hasMoreHistory
    val isLoadingHistory = WatchPartyChatManager.isLoadingHistory

    val restoreDraftAfterEdit: () -> Unit = {
        val draft = stashedDraft
        composerValue = if (draft != null) {
            draft.copy(selection = TextRange(draft.text.length))
        } else {
            TextFieldValue("")
        }
        pendingMentions = stashedPendingMentions
        stashedDraft = null
        stashedPendingMentions = emptyMap()
        activeEditMsgId = null
        lastEmojiUndo = null
        dismissedEmojiQuery = null
        dismissedMentionQuery = null
    }

    val cancelEditMode: () -> Unit = {
        WatchPartyChatManager.editingTarget = null
        restoreDraftAfterEdit()
        runCatching { composerFocusRequester.requestFocus() }
    }

    LaunchedEffect(editingTarget?.msgId) {
        if (editingTarget != null) {
            // Preserve the user's original unsent draft when switching directly from editing msg A to msg B.
            if (activeEditMsgId == null) {
                stashedDraft = composerValue
                stashedPendingMentions = pendingMentions
            }
            activeEditMsgId = editingTarget.msgId
            val editText = editingTarget.text.take(2_000)
            composerValue = TextFieldValue(editText, selection = TextRange(editText.length))
            val seededMentions = LinkedHashMap<String, String>()
            if (editingTarget.mentionedPeerIds.isNotEmpty()) {
                val targetIds = editingTarget.mentionedPeerIds.toSet()
                for (p in participants) {
                    if (p.peerId in targetIds) {
                        val cleanName = p.displayName.trim().lowercase(Locale.ROOT)
                        if (cleanName.isNotEmpty() && !cleanName.contains('@')) {
                            seededMentions[cleanName] = p.peerId
                        }
                    }
                }
            }
            pendingMentions = seededMentions
            lastEmojiUndo = null
            dismissedEmojiQuery = null
            dismissedMentionQuery = null
            runCatching { composerFocusRequester.requestFocus() }
        } else if (activeEditMsgId != null) {
            // Target cleared externally (e.g. hard-deleted remotely).
            restoreDraftAfterEdit()
        }
    }

    val participantDisplayNames = remember(participants) {
        participants.mapNotNull { p -> p.displayName.trim().takeIf { it.isNotEmpty() && !it.contains('@') } }
    }
    val rawEmojiQuery = remember(composerValue, WatchPartyChatManager.isConnected) {
        if (!WatchPartyChatManager.isConnected || !composerValue.selection.collapsed) null
        else WatchPartyChatEmojiCatalog.findAutocompleteQuery(composerValue.text, composerValue.selection.end)
    }
    val rawMentionQuery = remember(composerValue, WatchPartyChatManager.isConnected, participantDisplayNames) {
        if (!WatchPartyChatManager.isConnected || !composerValue.selection.collapsed) null
        else ChatMentionHelper.findAutocompleteQuery(composerValue.text, composerValue.selection.end, participantDisplayNames)
    }
    // Mutually exclusive: whichever trigger token sits immediately before the cursor wins.
    val activeMentionQuery = if (rawMentionQuery != null && (rawEmojiQuery == null || rawMentionQuery.startIndex > rawEmojiQuery.startIndex)) {
        rawMentionQuery
    } else null
    val activeEmojiQuery = if (rawEmojiQuery != null && activeMentionQuery == null) {
        rawEmojiQuery
    } else null

    val mentionSuggestions = remember(activeMentionQuery?.prefix, participants) {
        activeMentionQuery?.let { WatchPartyChatManager.getMentionSuggestions(it.prefix, limit = 8) }.orEmpty()
    }
    val emojiSuggestions = remember(activeEmojiQuery?.prefix) {
        activeEmojiQuery?.let { WatchPartyChatEmojiCatalog.search(it.prefix, WatchPartyChatEmojiCatalog.DEFAULT_SEARCH_LIMIT) }
            .orEmpty()
    }
    val activeMentionQueryKey = activeMentionQuery?.let { it.startIndex to it.prefix }
    val activeEmojiQueryKey = activeEmojiQuery?.let { it.startIndex to it.prefix }

    val showMentionAutocomplete = activeMentionQuery != null &&
        mentionSuggestions.isNotEmpty() &&
        dismissedMentionQuery != activeMentionQueryKey
    val showEmojiAutocomplete = !showMentionAutocomplete &&
        activeEmojiQuery != null &&
        emojiSuggestions.isNotEmpty() &&
        dismissedEmojiQuery != activeEmojiQueryKey

    LaunchedEffect(activeMentionQueryKey) {
        selectedMentionIndex = 0
        if (dismissedMentionQuery != null && dismissedMentionQuery != activeMentionQueryKey) {
            dismissedMentionQuery = null
        }
    }
    LaunchedEffect(activeEmojiQueryKey) {
        selectedEmojiIndex = 0
        if (dismissedEmojiQuery != null && dismissedEmojiQuery != activeEmojiQueryKey) {
            dismissedEmojiQuery = null
        }
    }

    val hostPeerIds = remember(participants, isSelfHost, myPeerId) {
        buildSet {
            for (p in participants) {
                if (p.isHost && p.peerId.isNotBlank()) add(p.peerId)
            }
            if (isSelfHost && myPeerId.isNotBlank()) add(myPeerId)
        }
    }
    val undecryptableCount = remember(messages) {
        messages.count { it.text == WatchPartyChatClient.UNDECRYPTABLE_MARKER }
    }
    val timelineEntries = remember(messages) {
        val list = ArrayList<ChatTimelineEntry>(messages.size + 4)
        var prev: ChatMessageRecord? = null
        for (msg in messages) {
            if (msg.text == WatchPartyChatClient.UNDECRYPTABLE_MARKER) continue
            if (prev == null || !sameCalendarDay(prev.sentAtMs, msg.sentAtMs)) {
                list.add(
                    ChatTimelineEntry.DateDivider(
                        key = "date_${msg.msgId}",
                        label = formatChatCalendarDivider(msg.sentAtMs)
                    )
                )
            }
            val sameDay = prev != null && sameCalendarDay(prev.sentAtMs, msg.sentAtMs)
            val grouped = prev != null &&
                sameDay &&
                prev.recordType == "MSG" &&
                msg.recordType == "MSG" &&
                msg.replyToMsgId == null &&
                prev.senderPeerId == msg.senderPeerId &&
                (msg.sentAtMs - prev.sentAtMs) < 300_000L
            list.add(
                ChatTimelineEntry.MessageItem(
                    key = msg.msgId,
                    msg = msg,
                    grouped = grouped
                )
            )
            prev = msg
        }
        list
    }
    val msgLazyIndexMap = remember(timelineEntries, hasMore) {
        val headerOffset = if (hasMore) 1 else 0
        val map = HashMap<String, Int>(timelineEntries.size)
        timelineEntries.forEachIndexed { idx, entry ->
            if (entry is ChatTimelineEntry.MessageItem) {
                map[entry.msg.msgId] = headerOffset + idx
            }
        }
        map
    }
    val lastLazyIndex = (if (hasMore) 1 else 0) + timelineEntries.size // points to trailing bottom_anchor_spacer

    // Auto-scroll to latest when new live message arrives while near bottom (instant on drawer open).
    val isNearBottom by remember {
        derivedStateOf {
            val lastIdx = listState.layoutInfo.totalItemsCount - 1
            if (lastIdx <= 0) true
            else (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= lastIdx - 2
        }
    }
    val canScrollUp by remember { derivedStateOf { listState.canScrollBackward } }
    val canScrollDown by remember { derivedStateOf { listState.canScrollForward } }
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

    LaunchedEffect(messages.lastOrNull()?.msgId, timelineEntries.size, visible, hasMore) {
        if (!visible || timelineEntries.isEmpty()) return@LaunchedEffect
        if (!didInitialScroll) {
            listState.scrollToItem(lastLazyIndex)
            didInitialScroll = true
        } else if (isNearBottom && pendingArrivalIds.containsKey(messages.last().msgId)) {
            listState.animateScrollToItem(lastLazyIndex)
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

    LaunchedEffect(visible) {
        if (!visible) {
            showMembersPopover = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            showMembersPopover = false
            composerInputFocused = false
            stickerInputFocused = false
            WatchPartyChatManager.isComposerFocused = false
            WatchPartyChatManager.isDragOverChatDrawer = false
            WatchPartyChatManager.activeDrawerBoundsInWindow = null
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
        // Dedicated non-interactive fullscreen scrim layer: extends 150.dp past the 340.dp drawer
        // edge to blend seamlessly across the video without stealing clicks or masking foreground UI.
        // Uses Skia dithered linear gradients + quintic smootherstep ramps to eliminate 8-bit
        // quantization banding and Mach-band lines.
        if (!isDocked) {
            Box(
                modifier = Modifier
                    .padding(top = topInset, bottom = bottomInset)
                    .width(490.dp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationX = (1f - slideProgress) * 440f * density
                        alpha = slideProgress
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawBehind {
                        val (hColors, hPositions) = fullscreenScrimRamp
                        val (vColors, vPositions) = buildDitheredVerticalMaskColors(
                            heightPx = size.height,
                            featherPx = 36.dp.toPx()
                        )
                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            SkiaShader.makeLinearGradient(
                                x0 = 0f,
                                y0 = 0f,
                                x1 = size.width,
                                y1 = 0f,
                                colors = hColors,
                                cs = null,
                                positions = hPositions,
                                style = GradientStyle.DEFAULT
                            ).use { hShader ->
                                SkiaPaint().use { paint ->
                                    paint.shader = hShader
                                    paint.isDither = true
                                    nc.drawRect(
                                        org.jetbrains.skia.Rect.makeWH(size.width, size.height),
                                        paint
                                    )
                                }
                            }
                            SkiaShader.makeLinearGradient(
                                x0 = 0f,
                                y0 = 0f,
                                x1 = 0f,
                                y1 = size.height,
                                colors = vColors,
                                cs = null,
                                positions = vPositions,
                                style = GradientStyle.DEFAULT
                            ).use { vShader ->
                                SkiaPaint().use { maskPaint ->
                                    maskPaint.shader = vShader
                                    maskPaint.isDither = true
                                    maskPaint.blendMode = SkiaBlendMode.DST_IN
                                    nc.drawRect(
                                        org.jetbrains.skia.Rect.makeWH(size.width, size.height),
                                        maskPaint
                                    )
                                }
                            }
                        }
                    }
            )
        }

        // Drawer content shell (transparent background in normal/docked mode; strictly bounded
        // to 340.dp in fullscreen so extended scrim bleed never intercepts video playback clicks).
        Box(
            modifier = (if (isDocked) {
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = (1f - slideProgress) * 18f * density
                        alpha = slideProgress
                    }
                    .clip(RoundedCornerShape(16.dp))
            } else {
                Modifier
                    .padding(top = topInset, bottom = bottomInset)
                    .width(340.dp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationX = (1f - slideProgress) * 440f * density
                        alpha = slideProgress
                    }
            })
                .onGloballyPositioned { coords ->
                    val rect = coords.boundsInWindow()
                    val scale = drawerDensity.coerceAtLeast(1f)
                    WatchPartyChatManager.activeDrawerBoundsInWindow = java.awt.Rectangle(
                        (rect.left / scale).toInt(),
                        (rect.top / scale).toInt(),
                        (rect.width / scale).toInt().coerceAtLeast(1),
                        (rect.height / scale).toInt().coerceAtLeast(1)
                    )
                },
            contentAlignment = Alignment.CenterEnd
        ) {
            Column(
                modifier = (if (isDocked) Modifier.fillMaxSize() else Modifier.width(340.dp).fillMaxHeight())
                    .clickable(enabled = false) {}
            ) {
                // Top bar (transparent background in both docked and fullscreen modes)
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = WatchPartyChatManager.activeMediaTitle?.takeIf { it.isNotBlank() }
                                        ?: WatchPartyChatManager.roomTitle.ifBlank { "Watch Party Chat" },
                                    color = Color.White,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (WatchPartyChatManager.hasUnreadMention) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFF59E0B))
                                    )
                                }
                            }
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
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (WatchPartyChatManager.isConnected) {
                                    Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            val opening = !showMembersPopover
                                            showMembersPopover = opening
                                            if (opening) {
                                                showEmojiPicker = false
                                                if (WatchPartyChatManager.isHostPanelOpen) {
                                                    WatchPartyChatManager.isHostPanelOpen = false
                                                }
                                            }
                                        }
                                } else {
                                    Modifier
                                }
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        TooltipArea(
                            delayMillis = 250,
                            tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 22.dp)),
                            tooltip = {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(Color(0xEB0E1320))
                                        .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(7.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "Members (${WatchPartyChatManager.participants.size})",
                                        color = Color(0xFFE2E8F0),
                                        fontSize = 10.sp,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                            }
                        ) {
                            DrawerIconBtn(
                                isFullscreenOverlay = !isDocked,
                                active = showMembersPopover,
                                onClick = {
                                    val opening = !showMembersPopover
                                    showMembersPopover = opening
                                    if (opening) {
                                        showEmojiPicker = false
                                        if (WatchPartyChatManager.isHostPanelOpen) {
                                            WatchPartyChatManager.isHostPanelOpen = false
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Group,
                                    contentDescription = "Members (${WatchPartyChatManager.participants.size})",
                                    tint = if (showMembersPopover) Color(0xFF93C5FD) else ClotubeStudioTokens.TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        val notifMode = settings.chatNotificationMode
                        val notifEnabled = notifMode != ChatNotificationMode.OFF
                        DrawerIconBtn(
                            isFullscreenOverlay = !isDocked,
                            onClick = {
                                DesktopAppSettings.update {
                                    val nextMode = if (chatNotificationMode != ChatNotificationMode.OFF) {
                                        ChatNotificationMode.OFF
                                    } else {
                                        lastActiveNotifMode
                                    }
                                    copy(
                                        chatNotificationMode = nextMode,
                                        chatNotificationsEnabled = nextMode != ChatNotificationMode.OFF
                                    )
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (!notifEnabled) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                                contentDescription = if (!notifEnabled) {
                                    "Unmute chat notifications (${lastActiveNotifMode.label})"
                                } else {
                                    "Mute chat notifications (currently ${notifMode.label})"
                                },
                                tint = if (!notifEnabled) ClotubeStudioTokens.TextMuted else ClotubeStudioTokens.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        ChatControlGearButton(
                            isOpen = WatchPartyChatManager.isHostPanelOpen,
                            isFullscreenOverlay = !isDocked,
                            onClick = {
                                showMembersPopover = false
                                latestOpenHostPanel()
                            }
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        DrawerIconBtn(
                            isFullscreenOverlay = !isDocked,
                            onClick = {
                                showMembersPopover = false
                                latestOnClose()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close chat",
                                tint = ClotubeStudioTokens.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    WatchPartyChatMembersPopover(
                        visible = showMembersPopover,
                        participants = participants,
                        localPeerId = myPeerId,
                        localDisplayName = myDisplayName,
                        isChatHost = isSelfHost,
                        typingPeers = typingPeers,
                        anchorOffset = IntOffset(
                            x = -(12f * drawerDensity).toInt(),
                            y = (50f * drawerDensity).toInt()
                        ),
                        onOpenControlPanel = { latestOpenHostPanel() },
                        onDismiss = { showMembersPopover = false }
                    )
                }

            // Collapsed legacy / unrecoverable archive warning banner (never spams error rows).
            if (undecryptableCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x26F59E0B))
                        .border(0.5.dp, Color(0x55F59E0B), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Security, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(13.dp))
                    Text(
                        text = "$undecryptableCount archived message(s) cannot be decrypted (original key was wiped on close).",
                        color = Color(0xFFFDE68A),
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        modifier = Modifier.weight(1f)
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

            // Empty / disconnected prompt — strictly clipped above footer so messages never overlap Share snapshot.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
            ) {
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
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                if (canScrollUp || canScrollDown) {
                                    val topStop = if (canScrollUp) (14.dp.toPx() / size.height).coerceIn(0.01f, 0.12f) else 0f
                                    val botStop = if (canScrollDown) (1f - 12.dp.toPx() / size.height).coerceIn(0.88f, 0.99f) else 1f
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            0.0f to if (canScrollUp) Color.Transparent else Color.White,
                                            topStop to Color.White,
                                            botStop to Color.White,
                                            1.0f to if (canScrollDown) Color.Transparent else Color.White
                                        ),
                                        blendMode = BlendMode.DstIn
                                    )
                                }
                            },
                        contentPadding = PaddingValues(top = 8.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        if (hasMore) {
                            item(key = "load_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 4.dp)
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

                        items(timelineEntries, key = { it.key }) { entry ->
                            when (entry) {
                                is ChatTimelineEntry.DateDivider -> {
                                    WatchPartyChatDateDivider(label = entry.label)
                                }
                                is ChatTimelineEntry.MessageItem -> {
                                    val msg = entry.msg
                                    val isOwnMessage = msg.senderPeerId == myPeerId ||
                                        (WatchPartyChatManager.myAccountUsername.isNotBlank() &&
                                            msg.senderAccountUsername.equals(WatchPartyChatManager.myAccountUsername, ignoreCase = true))
                                    val isLiveArrival = pendingArrivalIds[msg.msgId] == true
                                    WatchPartyChatMessageRow(
                                        msg = msg,
                                        isOwn = isOwnMessage,
                                        isSenderHost = msg.senderPeerId in hostPeerIds,
                                        isBeingEdited = editingTarget?.msgId == msg.msgId,
                                        grouped = entry.grouped,
                                        participants = participants,
                                        localPeerId = myPeerId,
                                        localDisplayName = myDisplayName,
                                        animateArrival = isLiveArrival,
                                        onArrivalAnimated = { pendingArrivalIds.remove(msg.msgId) },
                                        canPin = isSelfHost,
                                        canDelete = isOwnMessage,
                                        isShiftHeld = isShiftHeld,
                                        displayMode = settings.chatDisplayMode,
                                        groupSpacingDp = settings.chatGroupSpacingDp,
                                        textScalePercent = settings.chatTextScalePercent,
                                        showTimestampBadges = settings.chatShowTimestampBadges,
                                        onReply = {
                                            WatchPartyChatManager.editingTarget = null
                                            WatchPartyChatManager.replyTarget = msg
                                            runCatching { composerFocusRequester.requestFocus() }
                                        },
                                        onEdit = {
                                            WatchPartyChatManager.replyTarget = null
                                            WatchPartyChatManager.editingTarget = msg
                                            runCatching { composerFocusRequester.requestFocus() }
                                        },
                                        onDelete = { skipConfirm ->
                                            if (skipConfirm) {
                                                pendingDeleteMsg = null
                                                WatchPartyChatManager.sendDelete(msg.msgId)
                                            } else {
                                                pendingDeleteMsg = msg
                                            }
                                        },
                                        onPin = { WatchPartyChatManager.togglePin(msg.msgId) },
                                        onReact = { emoji -> WatchPartyChatManager.toggleReaction(msg.msgId, emoji) },
                                        onJumpToMessage = { targetId ->
                                            msgLazyIndexMap[targetId]?.let { idx ->
                                                scope.launch { listState.animateScrollToItem(idx) }
                                            }
                                        },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = null,
                                            fadeOutSpec = tween(durationMillis = 180, easing = FastOutLinearInEasing),
                                            placementSpec = spring(dampingRatio = 0.82f, stiffness = 420f)
                                        )
                                    )
                                }
                            }
                        }

                        // Trailing anchor spacer so auto-scroll always reveals full tall messages, media cards, and reactions.
                        item(key = "bottom_anchor_spacer") {
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                    }

                    if (!isNearBottom && timelineEntries.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 10.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xCC10141E))
                                .border(0.5.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    scope.launch { listState.animateScrollToItem(lastLazyIndex) }
                                }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.ArrowDownward, contentDescription = null, tint = ClotubeStudioTokens.SoftIce, modifier = Modifier.size(12.dp))
                                Text("Latest", color = ClotubeStudioTokens.SoftIce, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // Bottom floating composer zone (transparent background in both docked and fullscreen modes)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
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

            // Upload progress / batch queue status / error
            val isBatchUploading = WatchPartyChatManager.isBatchUploading
            val batchIdx = WatchPartyChatManager.batchUploadIndex
            val batchTotal = WatchPartyChatManager.batchUploadTotal
            if (isBatchUploading && batchTotal > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = WatchPartyChatManager.batchUploadStatusText.ifBlank { "Uploading $batchIdx / $batchTotal..." },
                        color = ClotubeStudioTokens.SoftIce,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = ClotubeStudioTokens.TabularNumericStyle,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Cancel",
                        color = Color(0xFFFCA5A5),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { WatchPartyChatManager.cancelPendingBatchUpload() }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            WatchPartyChatManager.uploadProgress?.let { p ->
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF1F2738))) {
                    Box(modifier = Modifier.fillMaxWidth(p.coerceIn(0f, 1f)).height(3.dp).background(ClotubeStudioTokens.CinemaCobalt))
                }
            }
            // Upload progress / optimization status / drop notice / error
            if (!isBatchUploading && WatchPartyChatManager.uploadStatusText.isNotBlank()) {
                Text(
                    text = WatchPartyChatManager.uploadStatusText,
                    color = ClotubeStudioTokens.SoftIce,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)
                )
            }
            if (WatchPartyChatManager.dropNoticeText.isNotBlank()) {
                val noticeMsg = WatchPartyChatManager.dropNoticeText
                val noticeColor = when {
                    noticeMsg.startsWith("Saved", ignoreCase = true) ||
                        noticeMsg.startsWith("Added", ignoreCase = true) -> Color(0xFF34D399)
                    noticeMsg.contains("Already", ignoreCase = true) -> ClotubeStudioTokens.SoftIce
                    else -> Color(0xFFFBBF24)
                }
                Text(
                    text = noticeMsg,
                    color = noticeColor,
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

            // Staged 1-20 image draft strip directly inside the single footer Column (zero overlap, no opaque card in fullscreen).
            val stagedImages = WatchPartyChatManager.pendingImageAttachments
            if (stagedImages.isNotEmpty() && editingTarget == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .then(
                            if (isDocked) {
                                Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x6610141E))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            } else {
                                Modifier.padding(vertical = 2.dp)
                            }
                        ),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0x2E5B9BF8))
                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = "${stagedImages.size} / ${ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE}",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                style = ClotubeStudioTokens.TabularNumericStyle
                            )
                        }
                        Text(
                            text = "Add a comment or press Enter to send",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 9.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (stagedImages.size >= 2 && !isBatchUploading) {
                            Text(
                                text = "Clear all",
                                color = Color(0xFFFCA5A5),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { WatchPartyChatManager.clearPendingImages() }
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(stagedImages, key = { it.draftId }) { draft ->
                            val tileInteraction = remember(draft.draftId) { MutableInteractionSource() }
                            val tileHovered by tileInteraction.collectIsHoveredAsState()
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF0A0E17))
                                    .border(0.5.dp, Color(0x26FFFFFF), RoundedCornerShape(8.dp))
                                    .hoverable(tileInteraction)
                            ) {
                                Image(
                                    bitmap = draft.previewBitmap,
                                    contentDescription = draft.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (!isBatchUploading && (tileHovered || stagedImages.size == 1)) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(3.dp)
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xD9090D16))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable { WatchPartyChatManager.removePendingImage(draft.draftId) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove image",
                                            tint = Color.White,
                                            modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Reply / Edit context strip inside the vertical footer Column above Share snapshot (zero overlap).
            val ctxBanner = editingTarget ?: replyTarget
            if (ctxBanner != null) {
                val isEditingBanner = editingTarget != null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isDocked) Color(0x6B141B29) else Color(0x47101522))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isEditingBanner) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = ClotubeStudioTokens.CinemaCobalt,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    Text(
                        text = if (isEditingBanner) "Editing message" else "Replying to ${ctxBanner.senderDisplayName}",
                        color = ClotubeStudioTokens.CinemaCobalt,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isEditingBanner) {
                        Text(
                            text = "Esc to cancel • Enter to save",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 9.sp,
                            maxLines = 1
                        )
                    }
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Cancel",
                        tint = ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(14.dp).pointerHoverIcon(PointerIcon.Hand).clickable {
                            if (isEditingBanner) {
                                cancelEditMode()
                            } else {
                                WatchPartyChatManager.replyTarget = null
                            }
                        }
                    )
                }
            }

            // Tabbed Liquid Glass Emoji & Custom Sticker picker
            if (showEmojiPicker) {
                WatchPartyStickerPicker(
                    quickEmojis = QuickEmojis,
                    isFullscreenOverlay = !isDocked,
                    onSelectEmoji = { emoji ->
                        val start = composerValue.selection.min.coerceIn(0, composerValue.text.length)
                        val end = composerValue.selection.max.coerceIn(start, composerValue.text.length)
                        val nextText = (composerValue.text.substring(0, start) + emoji + composerValue.text.substring(end))
                            .take(2_000)
                        val nextCursor = (start + emoji.length).coerceAtMost(nextText.length)
                        composerValue = TextFieldValue(nextText, selection = TextRange(nextCursor))
                        lastEmojiUndo = null
                        WatchPartyChatManager.notifyTyping(nextText.isNotBlank())
                        composerFocusRequester.requestFocus()
                    },
                    onClose = {
                        showEmojiPicker = false
                        stickerInputFocused = false
                        WatchPartyChatManager.isComposerFocused = composerInputFocused
                    },
                    onInputFocusChanged = { focused ->
                        stickerInputFocused = focused
                        WatchPartyChatManager.isComposerFocused = composerInputFocused || focused
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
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
                                val resolvedCaption = if (DesktopAppSettings.state.chatAutoConvertShortcodes) {
                                    WatchPartyChatEmojiCatalog.convertAllShortcodes(composerValue.text)
                                } else {
                                    composerValue.text
                                }
                                WatchPartyChatManager.sendPendingSnapshot(
                                    caption = resolvedCaption,
                                    pendingMentionPeerIds = pendingMentions
                                )
                                composerValue = TextFieldValue("")
                                lastEmojiUndo = null
                                dismissedEmojiQuery = null
                                dismissedMentionQuery = null
                                pendingMentions = emptyMap()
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
                    val snapInteraction = remember { MutableInteractionSource() }
                    val snapHovered by snapInteraction.collectIsHoveredAsState()
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (isDocked) PillSurface
                                else if (snapHovered) FullscreenGlassPillHover
                                else FullscreenGlassPill
                            )
                            .then(
                                if (isDocked) Modifier.border(0.5.dp, HairlineBorder, RoundedCornerShape(16.dp))
                                else Modifier
                            )
                            .hoverable(snapInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = snapInteraction,
                                indication = null,
                                enabled = !capturing
                            ) {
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

            val applyMentionSelection: (ChatMentionCandidate, ChatMentionHelper.MentionQuery) -> Unit = { candidate, query ->
                val inserted = "@${candidate.displayName} "
                val safeStart = query.startIndex.coerceIn(0, composerValue.text.length)
                val safeEnd = query.endIndex.coerceIn(safeStart, composerValue.text.length)
                val nextRaw = composerValue.text.substring(0, safeStart) + inserted + composerValue.text.substring(safeEnd)
                val cappedText = nextRaw.take(2_000)
                val cappedCursor = (safeStart + inserted.length).coerceIn(0, cappedText.length)
                composerValue = TextFieldValue(cappedText, selection = TextRange(cappedCursor))
                if (!candidate.isEveryone) {
                    pendingMentions = pendingMentions + (candidate.displayName.trim().lowercase(Locale.ROOT) to candidate.peerId)
                }
                lastEmojiUndo = null
                dismissedMentionQuery = null
                dismissedEmojiQuery = null
                WatchPartyChatManager.notifyTyping(cappedText.isNotBlank())
                runCatching { composerFocusRequester.requestFocus() }
            }

            // Floating Liquid Glass @mention autocomplete popup (mutually exclusive with :emoji popup)
            if (showMentionAutocomplete && activeMentionQuery != null) {
                val safeMentionIdx = selectedMentionIndex.coerceIn(mentionSuggestions.indices)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, top = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xEB0C101A))
                        .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(14.dp))
                        .padding(vertical = 4.dp)
                ) {
                    mentionSuggestions.forEachIndexed { idx, candidate ->
                        val rowInteraction = remember(candidate.peerId) { MutableInteractionSource() }
                        val rowHovered by rowInteraction.collectIsHoveredAsState()
                        LaunchedEffect(rowHovered, idx) {
                            if (rowHovered) selectedMentionIndex = idx
                        }
                        val isActive = idx == safeMentionIdx
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (isActive) Color(0x385B9BF8) else Color.Transparent)
                                .then(
                                    if (isActive) Modifier.border(0.5.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
                                    else Modifier
                                )
                                .hoverable(rowInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = null
                                ) {
                                    applyMentionSelection(candidate, activeMentionQuery)
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (candidate.isEveryone) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x2EF59E0B))
                                        .border(0.5.dp, Color(0x88F59E0B), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFF59E0B))
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "@everyone",
                                        color = if (isActive) Color.White else Color(0xFFFCD34D),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "Notify everyone in this Watch Party",
                                        color = ClotubeStudioTokens.TextMuted,
                                        fontSize = 9.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                WatchPartyChatInitialAvatar(
                                    displayName = candidate.displayName,
                                    colorKey = candidate.peerId,
                                    size = 22.dp,
                                    fontSize = 8.5.sp
                                )
                                Text(
                                    text = "@${candidate.displayName}",
                                    color = if (isActive) Color.White else ClotubeStudioTokens.SoftIce,
                                    fontSize = 11.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(if (candidate.isHost) Color(0x2E5B9BF8) else Color(0x18FFFFFF))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = candidate.roleLabel,
                                        color = if (candidate.isHost) Color(0xFF93C5FD) else ClotubeStudioTokens.TextMuted,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Floating Liquid Glass :autocomplete popup directly above the composer
            if (showEmojiAutocomplete && activeEmojiQuery != null) {
                val safeSelectedIndex = selectedEmojiIndex.coerceIn(emojiSuggestions.indices)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, top = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xEB0C101A))
                        .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(14.dp))
                        .padding(vertical = 4.dp)
                ) {
                    emojiSuggestions.forEachIndexed { idx, match ->
                        val rowInteraction = remember(match.shortcode) { MutableInteractionSource() }
                        val rowHovered by rowInteraction.collectIsHoveredAsState()
                        LaunchedEffect(rowHovered, idx) {
                            if (rowHovered) selectedEmojiIndex = idx
                        }
                        val isActive = idx == safeSelectedIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (isActive) Color(0x385B9BF8) else Color.Transparent)
                                .then(
                                    if (isActive) Modifier.border(0.5.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
                                    else Modifier
                                )
                                .hoverable(rowInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = null
                                ) {
                                    val replacement = WatchPartyChatEmojiCatalog.replaceQuery(
                                        text = composerValue.text,
                                        query = activeEmojiQuery,
                                        emoji = match.emoji
                                    )
                                    val cappedText = replacement.newText.take(2_000)
                                    val cappedCursor = replacement.newCursorIndex.coerceIn(0, cappedText.length)
                                    composerValue = TextFieldValue(cappedText, selection = TextRange(cappedCursor))
                                    lastEmojiUndo = null
                                    dismissedEmojiQuery = null
                                    WatchPartyChatManager.notifyTyping(cappedText.isNotBlank())
                                    composerFocusRequester.requestFocus()
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = match.emoji,
                                fontSize = 15.sp
                            )
                            Text(
                                text = ":${match.shortcode}:",
                                color = if (isActive) Color.White else ClotubeStudioTokens.SoftIce,
                                fontSize = 11.sp,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            val submitComposer: () -> Unit = {
                val activeEdit = WatchPartyChatManager.editingTarget
                if (activeEdit != null) {
                    val resolvedText = if (DesktopAppSettings.state.chatAutoConvertShortcodes) {
                        WatchPartyChatEmojiCatalog.convertAllShortcodes(composerValue.text)
                    } else {
                        composerValue.text
                    }
                    val trimmed = ChatProtocolConstants.sanitizeMessageText(resolvedText)
                    val origTrimmed = ChatProtocolConstants.sanitizeMessageText(activeEdit.text)
                    when {
                        trimmed.isEmpty() && activeEdit.attachment == null -> Unit
                        trimmed == origTrimmed -> cancelEditMode()
                        else -> {
                            val ok = WatchPartyChatManager.editMessage(
                                targetMsgId = activeEdit.msgId,
                                rawNewText = resolvedText,
                                pendingMentionPeerIds = pendingMentions
                            )
                            if (ok) {
                                WatchPartyChatManager.editingTarget = null
                                restoreDraftAfterEdit()
                            }
                        }
                    }
                } else {
                    val hasStaged = WatchPartyChatManager.pendingImageAttachments.isNotEmpty()
                    val resolvedText = if (DesktopAppSettings.state.chatAutoConvertShortcodes) {
                        WatchPartyChatEmojiCatalog.convertAllShortcodes(composerValue.text)
                    } else {
                        composerValue.text
                    }
                    if (!WatchPartyChatManager.isBatchUploading && (resolvedText.isNotBlank() || hasStaged)) {
                        WatchPartyChatManager.sendDraftMessage(
                            rawText = resolvedText,
                            moviePosMs = latestMoviePos(),
                            pendingMentionPeerIds = pendingMentions,
                            onSuccess = {
                                composerValue = TextFieldValue("")
                                lastEmojiUndo = null
                                dismissedEmojiQuery = null
                                dismissedMentionQuery = null
                                pendingMentions = emptyMap()
                                showEmojiPicker = false
                            }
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
                DrawerIconBtn(
                    isFullscreenOverlay = !isDocked,
                    onClick = {
                        // Send picked files as a normal new message without corrupting active edit state.
                        val isEditingNow = WatchPartyChatManager.editingTarget != null
                        val rawCaptionSnapshot = if (isEditingNow) "" else composerValue.text
                        val captionSnapshot = if (isEditingNow) {
                            ""
                        } else if (DesktopAppSettings.state.chatAutoConvertShortcodes) {
                            WatchPartyChatEmojiCatalog.convertAllShortcodes(rawCaptionSnapshot)
                        } else {
                            rawCaptionSnapshot
                        }
                        val mentionSnapshot = if (isEditingNow) emptyMap() else pendingMentions
                        val moviePosSnapshot = latestMoviePos()
                        NativeDarkFilePicker.pickChatMediaFiles { selectedFiles ->
                            WatchPartyChatManager.handlePickedOrDroppedFiles(
                                files = selectedFiles,
                                caption = captionSnapshot,
                                moviePosMs = moviePosSnapshot,
                                pendingMentionPeerIds = mentionSnapshot,
                                onSingleVideoAccepted = {
                                    if (!isEditingNow && composerValue.text == rawCaptionSnapshot) {
                                        composerValue = TextFieldValue("")
                                        lastEmojiUndo = null
                                        dismissedEmojiQuery = null
                                        dismissedMentionQuery = null
                                        pendingMentions = emptyMap()
                                    }
                                }
                            )
                        }
                    }
                ) {
                    Icon(Icons.Rounded.AttachFile, contentDescription = "Attach photo or video", tint = ClotubeStudioTokens.TextSecondary, modifier = Modifier.size(17.dp))
                }
                DrawerIconBtn(
                    isFullscreenOverlay = !isDocked,
                    onClick = { showEmojiPicker = !showEmojiPicker }
                ) {
                    Icon(Icons.Rounded.AddReaction, contentDescription = "Emoji", tint = ClotubeStudioTokens.TextSecondary, modifier = Modifier.size(17.dp))
                }
                val isComposerFocused = WatchPartyChatManager.isComposerFocused
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 34.dp, max = 96.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .then(
                            if (isDocked) {
                                Modifier
                                    .background(Color(0x8A0A0E17))
                                    .border(0.5.dp, Color(0x26FFFFFF), RoundedCornerShape(18.dp))
                            } else {
                                Modifier
                                    .background(FullscreenComposerFill)
                                    .then(
                                        if (isComposerFocused) {
                                            Modifier.border(0.75.dp, FullscreenComposerFocusBorder, RoundedCornerShape(18.dp))
                                        } else {
                                            Modifier
                                        }
                                    )
                            }
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (composerValue.text.isEmpty()) {
                        Text(
                            text = if (WatchPartyChatManager.isConnected) "Message (max 10 MB media)..." else "Connect to chat",
                            color = if (isDocked) ClotubeStudioTokens.TextMuted else Color(0xFF94A3B8).copy(alpha = 0.78f),
                            fontSize = 11.sp
                        )
                    }
                    BasicTextField(
                        value = composerValue,
                        onValueChange = { incoming ->
                            val prev = composerValue
                            val clampedText = if (incoming.text.length > 2_000) incoming.text.take(2_000) else incoming.text
                            val clampedSelection = TextRange(
                                incoming.selection.start.coerceIn(0, clampedText.length),
                                incoming.selection.end.coerceIn(0, clampedText.length)
                            )
                            var nextValue = incoming.copy(text = clampedText, selection = clampedSelection)
                            val insertedSingleChar = prev.selection.collapsed &&
                                nextValue.selection.collapsed &&
                                nextValue.text.length == prev.text.length + 1 &&
                                nextValue.selection.end in 1..nextValue.text.length
                            val insertedChar = if (insertedSingleChar) nextValue.text[nextValue.selection.end - 1] else null

                            if (insertedChar == ':' && DesktopAppSettings.state.chatAutoConvertShortcodes) {
                                val replacement = WatchPartyChatEmojiCatalog.tryConvertCompletedShortcodeAtCursor(
                                    text = nextValue.text,
                                    cursorIndex = nextValue.selection.end
                                )
                                if (replacement != null) {
                                    val cappedText = replacement.newText.take(2_000)
                                    val cappedCursor = replacement.newCursorIndex.coerceIn(0, cappedText.length)
                                    nextValue = TextFieldValue(
                                        text = cappedText,
                                        selection = TextRange(cappedCursor)
                                    )
                                    lastEmojiUndo = replacement.takeIf { cappedText == replacement.newText }
                                    dismissedEmojiQuery = null
                                } else {
                                    lastEmojiUndo = null
                                }
                            } else if ((insertedChar == ' ' || insertedChar == '\n') && DesktopAppSettings.state.chatAutoConvertShortcodes) {
                                val replacement = WatchPartyChatEmojiCatalog.tryConvertCompletedEmoticonBeforeWhitespace(
                                    text = nextValue.text,
                                    cursorIndex = nextValue.selection.end
                                )
                                if (replacement != null) {
                                    val cappedText = replacement.newText.take(2_000)
                                    val cappedCursor = replacement.newCursorIndex.coerceIn(0, cappedText.length)
                                    nextValue = TextFieldValue(
                                        text = cappedText,
                                        selection = TextRange(cappedCursor)
                                    )
                                    lastEmojiUndo = replacement.takeIf { cappedText == replacement.newText }
                                    dismissedEmojiQuery = null
                                } else {
                                    lastEmojiUndo = null
                                }
                            } else if (nextValue.text != prev.text || nextValue.selection != prev.selection) {
                                lastEmojiUndo = null
                            }

                            composerValue = nextValue
                            WatchPartyChatManager.notifyTyping(nextValue.text.isNotBlank())
                        },
                        enabled = WatchPartyChatManager.isConnected,
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            shadow = if (isDocked) null else Shadow(
                                color = Color(0x99000000),
                                offset = Offset(0f, 1f),
                                blurRadius = 3f
                            )
                        ),
                        cursorBrush = SolidColor(ClotubeStudioTokens.CinemaCobalt),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(composerFocusRequester)
                            .onFocusChanged {
                                composerInputFocused = it.isFocused
                                WatchPartyChatManager.isComposerFocused = it.isFocused || stickerInputFocused
                            }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                if (ev.key == Key.V && ev.isCtrlPressed && !ev.isAltPressed) {
                                    val moviePosSnapshot = latestMoviePos()
                                    val hasClipboardMedia = probeClipboardHasFileListOrImage()
                                    if (hasClipboardMedia == ClipboardProbeResult.BUSY) {
                                        WatchPartyChatManager.postTransientNotice("Clipboard is busy — try pasting again.")
                                        return@onPreviewKeyEvent true
                                    }
                                    if (hasClipboardMedia == ClipboardProbeResult.FILE_LIST ||
                                        hasClipboardMedia == ClipboardProbeResult.IMAGE
                                    ) {
                                        scope.launch(Dispatchers.IO) {
                                            handleClipboardMediaPaste(
                                                preferFileList = hasClipboardMedia == ClipboardProbeResult.FILE_LIST,
                                                capturedAtPosMs = moviePosSnapshot
                                            )
                                        }
                                        return@onPreviewKeyEvent true
                                    }
                                }
                                if (showMentionAutocomplete && activeMentionQuery != null) {
                                    when (ev.key) {
                                        Key.DirectionDown -> {
                                            selectedMentionIndex = (selectedMentionIndex + 1) % mentionSuggestions.size
                                            return@onPreviewKeyEvent true
                                        }
                                        Key.DirectionUp -> {
                                            selectedMentionIndex = (selectedMentionIndex - 1 + mentionSuggestions.size) % mentionSuggestions.size
                                            return@onPreviewKeyEvent true
                                        }
                                        Key.Escape -> {
                                            dismissedMentionQuery = activeMentionQuery.startIndex to activeMentionQuery.prefix
                                            return@onPreviewKeyEvent true
                                        }
                                        Key.Tab -> {
                                            val chosen = mentionSuggestions[selectedMentionIndex.coerceIn(mentionSuggestions.indices)]
                                            applyMentionSelection(chosen, activeMentionQuery)
                                            return@onPreviewKeyEvent true
                                        }
                                        Key.Enter -> if (!ev.isShiftPressed) {
                                            val chosen = mentionSuggestions[selectedMentionIndex.coerceIn(mentionSuggestions.indices)]
                                            applyMentionSelection(chosen, activeMentionQuery)
                                            return@onPreviewKeyEvent true
                                        }
                                        else -> {}
                                    }
                                }
                                if (showEmojiAutocomplete && activeEmojiQuery != null) {
                                    when (ev.key) {
                                        Key.DirectionDown -> {
                                            selectedEmojiIndex = (selectedEmojiIndex + 1) % emojiSuggestions.size
                                            return@onPreviewKeyEvent true
                                        }
                                        Key.DirectionUp -> {
                                            selectedEmojiIndex = (selectedEmojiIndex - 1 + emojiSuggestions.size) % emojiSuggestions.size
                                            return@onPreviewKeyEvent true
                                        }
                                        Key.Escape -> {
                                            dismissedEmojiQuery = activeEmojiQuery.startIndex to activeEmojiQuery.prefix
                                            return@onPreviewKeyEvent true
                                        }
                                        Key.Tab -> {
                                            val chosen = emojiSuggestions[selectedEmojiIndex.coerceIn(emojiSuggestions.indices)]
                                            val replacement = WatchPartyChatEmojiCatalog.replaceQuery(
                                                text = composerValue.text,
                                                query = activeEmojiQuery,
                                                emoji = chosen.emoji
                                            )
                                            val cappedText = replacement.newText.take(2_000)
                                            val cappedCursor = replacement.newCursorIndex.coerceIn(0, cappedText.length)
                                            composerValue = TextFieldValue(cappedText, selection = TextRange(cappedCursor))
                                            lastEmojiUndo = null
                                            dismissedEmojiQuery = null
                                            WatchPartyChatManager.notifyTyping(cappedText.isNotBlank())
                                            return@onPreviewKeyEvent true
                                        }
                                        Key.Enter -> if (!ev.isShiftPressed) {
                                            val chosen = emojiSuggestions[selectedEmojiIndex.coerceIn(emojiSuggestions.indices)]
                                            val replacement = WatchPartyChatEmojiCatalog.replaceQuery(
                                                text = composerValue.text,
                                                query = activeEmojiQuery,
                                                emoji = chosen.emoji
                                            )
                                            val cappedText = replacement.newText.take(2_000)
                                            val cappedCursor = replacement.newCursorIndex.coerceIn(0, cappedText.length)
                                            composerValue = TextFieldValue(cappedText, selection = TextRange(cappedCursor))
                                            lastEmojiUndo = null
                                            dismissedEmojiQuery = null
                                            WatchPartyChatManager.notifyTyping(cappedText.isNotBlank())
                                            return@onPreviewKeyEvent true
                                        }
                                        else -> {}
                                    }
                                }
                                if (ev.key == Key.Escape && editingTarget != null) {
                                    cancelEditMode()
                                    return@onPreviewKeyEvent true
                                }
                                if (ev.key == Key.DirectionUp && editingTarget == null && composerValue.text.isEmpty()) {
                                    val latestEditable = messages.lastOrNull { m ->
                                        !m.deleted &&
                                            m.recordType == ChatProtocolConstants.RECORD_MESSAGE &&
                                            (m.senderPeerId == myPeerId ||
                                                (WatchPartyChatManager.myAccountUsername.isNotBlank() &&
                                                    m.senderAccountUsername.equals(WatchPartyChatManager.myAccountUsername, ignoreCase = true)))
                                    }
                                    if (latestEditable != null) {
                                        WatchPartyChatManager.replyTarget = null
                                        WatchPartyChatManager.editingTarget = latestEditable
                                        msgLazyIndexMap[latestEditable.msgId]?.let { targetIdx ->
                                            val isVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == targetIdx }
                                            if (!isVisible) {
                                                scope.launch { listState.animateScrollToItem(targetIdx) }
                                            }
                                        }
                                        return@onPreviewKeyEvent true
                                    }
                                }
                                if (ev.key == Key.Backspace && !ev.isCtrlPressed && !ev.isShiftPressed) {
                                    val undo = lastEmojiUndo
                                    if (undo != null &&
                                        composerValue.text == undo.newText &&
                                        composerValue.selection.collapsed &&
                                        composerValue.selection.end == undo.newCursorIndex
                                    ) {
                                        val reverted = buildString(undo.newText.length - undo.insertedEmoji.length + undo.originalToken.length) {
                                            append(undo.newText, 0, undo.startIndex)
                                            append(undo.originalToken)
                                            append(undo.newText, undo.startIndex + undo.insertedEmoji.length, undo.newText.length)
                                        }
                                        val revertCursor = (undo.startIndex + undo.originalToken.length).coerceIn(0, reverted.length)
                                        composerValue = TextFieldValue(reverted, selection = TextRange(revertCursor))
                                        lastEmojiUndo = null
                                        WatchPartyChatManager.notifyTyping(reverted.isNotBlank())
                                        return@onPreviewKeyEvent true
                                    }
                                }
                                if (ev.key == Key.Enter && !ev.isShiftPressed) {
                                    submitComposer()
                                    true
                                } else {
                                    false
                                }
                            }
                    )
                }
                val isEditingMode = editingTarget != null
                val hasStagedImages = WatchPartyChatManager.pendingImageAttachments.isNotEmpty()
                val canSend = WatchPartyChatManager.isConnected &&
                    !WatchPartyChatManager.isBatchUploading &&
                    (composerValue.text.isNotBlank() ||
                        (!isEditingMode && hasStagedImages) ||
                        (isEditingMode && editingTarget?.allAttachments?.isNotEmpty() == true))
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
                        .background(
                            when {
                                canSend -> ClotubeStudioTokens.StudioWhite
                                isDocked -> Color(0xFF1F2738)
                                sendHovered -> FullscreenGlassPillHover
                                else -> FullscreenGlassPill
                            }
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = sendInteraction,
                            indication = null,
                            enabled = canSend
                        ) {
                            submitComposer()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isEditingMode) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.Send,
                        contentDescription = if (isEditingMode) "Save edit" else "Send",
                        tint = if (canSend) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            } // end Footer Column
            } // end inner 340.dp Column
        } // end feathered 420.dp Box

        // Studio Obsidian Liquid Glass delete confirmation modal (skipped via Shift+Click or Shift+Delete).
        val confirmTarget = pendingDeleteMsg
        if (confirmTarget != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(60f)
                    .background(Color(0x9905070B))
                    .focusRequester(deleteModalFocusRequester)
                    .focusable()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.Escape -> {
                                pendingDeleteMsg = null
                                runCatching { composerFocusRequester.requestFocus() }
                                true
                            }
                            Key.Enter -> {
                                val id = confirmTarget.msgId
                                pendingDeleteMsg = null
                                WatchPartyChatManager.sendDelete(id)
                                runCatching { composerFocusRequester.requestFocus() }
                                true
                            }
                            else -> false
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        pendingDeleteMsg = null
                        runCatching { composerFocusRequester.requestFocus() }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .width(280.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xF2101522))
                        .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(14.dp))
                        .clickable(enabled = false) {}
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Delete message?",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Removes it permanently for everyone.",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val cancelInteraction = remember { MutableInteractionSource() }
                        val cancelHovered by cancelInteraction.collectIsHoveredAsState()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (cancelHovered) Color(0x28FFFFFF) else Color(0x16FFFFFF))
                                .border(0.5.dp, Color(0x24FFFFFF), RoundedCornerShape(8.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(interactionSource = cancelInteraction, indication = null) {
                                    pendingDeleteMsg = null
                                    runCatching { composerFocusRequester.requestFocus() }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Cancel", color = Color(0xFFE2E8F0), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        val delInteraction = remember { MutableInteractionSource() }
                        val delHovered by delInteraction.collectIsHoveredAsState()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (delHovered) Color(0xFFE11D48) else Color(0xCCBE123C))
                                .border(0.5.dp, Color(0x66FB7185), RoundedCornerShape(8.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(interactionSource = delInteraction, indication = null) {
                                    val id = confirmTarget.msgId
                                    pendingDeleteMsg = null
                                    WatchPartyChatManager.sendDelete(id)
                                    runCatching { composerFocusRequester.requestFocus() }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Delete", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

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
                        text = "Drop up to 20 images or a video",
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
    isFullscreenOverlay: Boolean = false,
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
            .background(
                if (isFullscreenOverlay) {
                    if (isHovered || isOpen) FullscreenGlassPillHover else FullscreenGlassPill
                } else {
                    if (isHovered || isOpen) Color(0x1FFFFFFF) else Color.Transparent
                }
            )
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
private fun DrawerIconBtn(
    isFullscreenOverlay: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(
                if (isFullscreenOverlay) {
                    when {
                        active -> Color(0x365B9BF8)
                        hovered -> FullscreenGlassPillHover
                        else -> FullscreenGlassPill
                    }
                } else {
                    when {
                        active -> Color(0x335B9BF8)
                        hovered -> Color(0x28FFFFFF)
                        else -> Color(0x12FFFFFF)
                    }
                }
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

private fun formatDrawerTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

private enum class ClipboardProbeResult {
    NONE,
    FILE_LIST,
    IMAGE,
    BUSY
}

/**
 * Fast synchronous flavor probe so `onPreviewKeyEvent` can consume `Ctrl+V` before Compose
 * pastes raw File Explorer filenames into the text field. Strict priority: `javaFileListFlavor` first.
 */
private fun probeClipboardHasFileListOrImage(): ClipboardProbeResult {
    return try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        when {
            clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor) -> ClipboardProbeResult.FILE_LIST
            clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor) -> ClipboardProbeResult.IMAGE
            else -> ClipboardProbeResult.NONE
        }
    } catch (_: IllegalStateException) {
        ClipboardProbeResult.BUSY
    } catch (_: Exception) {
        ClipboardProbeResult.NONE
    }
}

/**
 * Extracts Windows Explorer `CF_HDROP` multi-file lists first (with retry on busy clipboard),
 * falling back to single `DataFlavor.imageFlavor` screenshots (`Win+Shift+S`, browser copy).
 * Always runs off-EDT and stages images cleanly (never auto-sending).
 */
private suspend fun handleClipboardMediaPaste(
    preferFileList: Boolean,
    capturedAtPosMs: Long?
) {
    repeat(3) { attempt ->
        try {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            if (preferFileList && clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) {
                @Suppress("UNCHECKED_CAST")
                val rawList = clipboard.getData(DataFlavor.javaFileListFlavor) as? List<*>
                val files = rawList.orEmpty().filterIsInstance<File>()
                if (files.isNotEmpty()) {
                    WatchPartyChatManager.handlePickedOrDroppedFiles(files)
                    return
                }
            }
            if (clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
                val awtImg = clipboard.getData(DataFlavor.imageFlavor) as? java.awt.Image
                if (awtImg != null) {
                    val w = awtImg.getWidth(null)
                    val h = awtImg.getHeight(null)
                    if (w > 0 && h > 0) {
                        val buffered = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
                        try {
                            val g = buffered.createGraphics()
                            try {
                                g.drawImage(awtImg, 0, 0, null)
                            } finally {
                                g.dispose()
                            }
                            val tempFile = File.createTempFile("clotube_paste_", ".png")
                            tempFile.deleteOnExit()
                            ImageIO.write(buffered, "png", tempFile)
                            WatchPartyChatManager.stageImages(
                                files = listOf(tempFile),
                                capturedAtPosMs = capturedAtPosMs,
                                deleteSourceFilesAfterCopy = true
                            )
                        } finally {
                            buffered.flush()
                        }
                    }
                    return
                }
            }
            return
        } catch (_: IllegalStateException) {
            if (attempt < 2) {
                delay(40L)
            } else {
                WatchPartyChatManager.postTransientNotice("Clipboard is busy — try pasting again.")
            }
        } catch (_: Exception) {
            return
        }
    }
}
