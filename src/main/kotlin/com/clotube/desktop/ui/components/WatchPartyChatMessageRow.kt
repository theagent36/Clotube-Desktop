package com.clotube.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AddReaction
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Reply
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.chat.ChatMentionHelper
import com.clotube.desktop.chat.ChatMessageRecord
import com.clotube.desktop.chat.ChatParticipant
import com.clotube.desktop.chat.ChatProtocolConstants
import com.clotube.desktop.chat.WatchPartyChatEmojiCatalog
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.ChatDisplayMode
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val RowHairlineBorder = Color(0x1FFFFFFF)
private val MentionPillBg = Color(0x385B9BF8)
private val MentionPillText = Color(0xFFBFDBFE)
internal val TaggedRowBg = Color(0x1DF59E0B)
internal val TaggedRowHoverBg = Color(0x2BF59E0B)
internal val TaggedRowAccentBar = Color(0xFFF59E0B)
private val EditingRowBg = Color(0x1A5B9BF8)
private val EditedLabelSlate = Color(0xFF64748B)
private val NormalRowHoverBg = Color(0x12FFFFFF)
private val ReplyConnectorColor = Color(0x5294A3B8)
private val QuickReactChoices = listOf("😂", "🔥", "❤️", "👍", "😮", "👏")

private val SenderTextColors = listOf(
    Color(0xFF60A5FA),
    Color(0xFF34D399),
    Color(0xFFFBBF24),
    Color(0xFFC084FC),
    Color(0xFFFB7185),
    Color(0xFF38BDF8),
    Color(0xFFFB923C)
)

private val SenderAvatarBgs = listOf(
    Color(0xFF1D3B63),
    Color(0xFF144236),
    Color(0xFF523C11),
    Color(0xFF3E2257),
    Color(0xFF571E2E),
    Color(0xFF153D52),
    Color(0xFF522E16)
)

private val UrlPattern = Regex("https?://\\S+")

internal fun chatAvatarColorIndex(key: String): Int = abs(key.hashCode()) % SenderTextColors.size

internal fun chatAvatarInitials(name: String): String {
    val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].take(2).uppercase(Locale.US)
        else -> "${words[0].first()}${words[1].first()}".uppercase(Locale.US)
    }
}

internal fun chatAvatarBgColor(key: String): Color = SenderAvatarBgs[chatAvatarColorIndex(key)]
internal fun chatSenderNameColor(key: String): Color = SenderTextColors[chatAvatarColorIndex(key)]

internal fun formatChatCalendarDivider(timestampMs: Long): String {
    return SimpleDateFormat("MMMM d, yyyy", Locale.US).format(Date(timestampMs))
}

internal fun sameCalendarDay(aMs: Long, bMs: Long): Boolean {
    val ca = Calendar.getInstance().apply { timeInMillis = aMs }
    val cb = Calendar.getInstance().apply { timeInMillis = bMs }
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
        ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
}

private fun formatMessageHeaderTime(timestampMs: Long): String {
    val now = System.currentTimeMillis()
    val fmt = if (sameCalendarDay(timestampMs, now)) {
        SimpleDateFormat("h:mm a", Locale.US)
    } else {
        SimpleDateFormat("M/d/yyyy h:mm a", Locale.US)
    }
    return fmt.format(Date(timestampMs))
}

private fun formatCompactGutterTime(timestampMs: Long): String {
    return SimpleDateFormat("h:mm", Locale.US).format(Date(timestampMs))
}

private fun formatSnapshotTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

/**
 * Centered muted date divider (`December 30, 2026`) flanked by faint hairline fade lines.
 */
@Composable
internal fun WatchPartyChatDateDivider(
    label: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(0.5.dp)
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color.Transparent,
                        1.0f to Color(0x2EFFFFFF)
                    )
                )
        )
        Text(
            text = label,
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            style = ClotubeStudioTokens.TabularNumericStyle,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(0.5.dp)
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color(0x2EFFFFFF),
                        1.0f to Color.Transparent
                    )
                )
        )
    }
}

/**
 * Circular initial avatar rendered deterministically with zero external network fetches.
 */
@Composable
internal fun WatchPartyChatInitialAvatar(
    displayName: String,
    colorKey: String,
    size: Dp = 32.dp,
    fontSize: TextUnit = 11.sp,
    modifier: Modifier = Modifier
) {
    val bgColor = remember(colorKey) { chatAvatarBgColor(colorKey) }
    val borderColor = remember(colorKey) { chatSenderNameColor(colorKey).copy(alpha = 0.35f) }
    val initials = remember(displayName) { chatAvatarInitials(displayName) }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor)
            .border(0.5.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            color = Color(0xFFF1F5F9),
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

/**
 * Discord-style flush-left chat row used for BOTH outgoing and incoming messages.
 *
 * Invariants:
 * - Zero box borders around individual messages; sits directly on the feathered drawer backdrop.
 * - Instant hover state transitions (no lazy hover slide animations).
 * - Whole-row amber highlight + 3.dp flush-left accent bar drawn via `drawBehind` so avatar and
 *   text gutters align identically with untagged rows.
 * - GPU-only left/bottom arrival animation keyed by `msg.msgId`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WatchPartyChatMessageRow(
    msg: ChatMessageRecord,
    isOwn: Boolean,
    isSenderHost: Boolean,
    isBeingEdited: Boolean = false,
    grouped: Boolean,
    participants: List<ChatParticipant>,
    localPeerId: String,
    localDisplayName: String,
    animateArrival: Boolean,
    onArrivalAnimated: () -> Unit,
    canPin: Boolean,
    canDelete: Boolean,
    isShiftHeld: Boolean = false,
    displayMode: ChatDisplayMode = ChatDisplayMode.DEFAULT,
    groupSpacingDp: Int = 8,
    textScalePercent: Int = 100,
    showTimestampBadges: Boolean = true,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: (skipConfirm: Boolean) -> Unit,
    onPin: () -> Unit,
    onReact: (String) -> Unit,
    onJumpToMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isCompact = displayMode == ChatDisplayMode.COMPACT
    val scale = textScalePercent.coerceIn(20, 200) / 100f
    val clampedGroupGapDp = groupSpacingDp.coerceIn(0, 24).dp
    val bodyFontSize = (14.5f * scale).sp
    val bodyLineHeight = (20f * scale).sp
    val deletedFontSize = (13f * scale).sp
    val replyFontSize = (11f * scale).sp
    val replyLineHeight = (14f * scale).sp
    val senderFontSize = ((if (isCompact) 12.5f else 13.5f) * scale).sp
    val headerTimeFontSize = (10.5f * scale).coerceAtLeast(7.5f).sp
    val gutterTimeFontSize = (9.5f * scale).coerceAtLeast(7f).sp
    val jumboSize = (44f * scale).sp
    val hostBadgeFontSize = (8f * scale).coerceIn(6.5f, 12f).sp
    val editedSuffixFontSize = (10.5f * scale).coerceAtLeast(7.5f).sp
    val replyRowMinHeight = maxOf(18f, 14f * scale + 4f).dp
    val density = LocalDensity.current.density
    val windowInfo = LocalWindowInfo.current
    val latestOnArrivalAnimated by rememberUpdatedState(onArrivalAnimated)
    val latestOnReply by rememberUpdatedState(onReply)
    val latestOnEdit by rememberUpdatedState(onEdit)
    val latestOnDelete by rememberUpdatedState(onDelete)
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
                .padding(horizontal = 14.dp, vertical = 5.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = msg.text,
                color = ClotubeStudioTokens.TextMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
        }
        return
    }

    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var showReactionBar by remember(msg.msgId) { mutableStateOf(false) }

    val isTaggedForMe = remember(msg.msgId, msg.text, msg.mentionedPeerIds, msg.mentionEveryone, msg.deleted, localPeerId, localDisplayName) {
        ChatMentionHelper.isMessageTaggedForMe(
            msg = msg,
            localPeerId = localPeerId,
            localDisplayName = localDisplayName
        )
    }
    val mentionRanges = remember(msg.text, msg.mentionedPeerIds, msg.mentionEveryone, participants, localPeerId, localDisplayName) {
        ChatMentionHelper.findMentionRanges(
            text = msg.text,
            mentionedPeerIds = msg.mentionedPeerIds,
            mentionEveryone = msg.mentionEveryone,
            participants = participants,
            localPeerId = localPeerId,
            localDisplayName = localDisplayName
        )
    }
    val firstUrl = remember(msg.text) { UrlPattern.find(msg.text)?.value }
    val senderColor = remember(msg.senderPeerId) { chatSenderNameColor(msg.senderPeerId) }
    val headerTime = remember(msg.sentAtMs) { formatMessageHeaderTime(msg.sentAtMs) }
    val gutterTime = remember(msg.sentAtMs) { formatCompactGutterTime(msg.sentAtMs) }

    val showHeader = !grouped || msg.replyToMsgId != null
    val rowBgColor = when {
        isBeingEdited -> EditingRowBg
        isTaggedForMe && (hovered || showReactionBar) -> TaggedRowHoverBg
        isTaggedForMe -> TaggedRowBg
        hovered || showReactionBar -> NormalRowHoverBg
        else -> Color.Transparent
    }

    val isInteractiveMessage = msg.recordType == ChatProtocolConstants.RECORD_MESSAGE && !msg.deleted
    val effectiveShiftHeld = isShiftHeld || windowInfo.keyboardModifiers.isShiftPressed
    val canEditOwn = isOwn && isInteractiveMessage
    val canDeleteOwn = canDelete && isOwn && isInteractiveMessage

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = arrivalProgress.value
                if (p < 0.999f) {
                    transformOrigin = TransformOrigin(0f, 1f)
                    translationX = -(1f - p) * 14f * density
                    translationY = (1f - p) * 8f * density
                    alpha = (p * 1.15f).coerceIn(0f, 1f)
                }
            }
            .drawBehind {
                if (rowBgColor.alpha > 0f) {
                    drawRect(color = rowBgColor)
                }
                if (isTaggedForMe) {
                    drawRect(
                        color = TaggedRowAccentBar,
                        topLeft = Offset.Zero,
                        size = Size(width = 3.dp.toPx(), height = size.height)
                    )
                }
            }
            .hoverable(interaction)
            .then(
                if (isInteractiveMessage) {
                    Modifier
                        .semantics { contentDescription = "Double-tap to reply" }
                        .focusable()
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown || WatchPartyChatManager.isComposerFocused) {
                                return@onPreviewKeyEvent false
                            }
                            when (ev.key) {
                                Key.Delete -> if (canDeleteOwn) {
                                    latestOnDelete(ev.isShiftPressed)
                                    true
                                } else false
                                Key.R -> {
                                    latestOnReply()
                                    true
                                }
                                Key.E -> if (canEditOwn) {
                                    latestOnEdit()
                                    true
                                } else false
                                else -> false
                            }
                        }
                        .combinedClickable(
                            interactionSource = interaction,
                            indication = null,
                            onClickLabel = "Double-tap to reply",
                            onDoubleClick = { latestOnReply() },
                            onClick = {}
                        )
                } else {
                    Modifier
                }
            )
            .padding(
                start = 10.dp,
                end = 10.dp,
                top = when {
                    showHeader -> clampedGroupGapDp
                    isCompact -> 1.dp
                    else -> 1.5.dp
                },
                bottom = if (msg.reactions.isNotEmpty() || showReactionBar) 4.dp else if (isCompact) 1.dp else 2.dp
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Reply preview line directly above sender header with L-shaped curved connector (or compact indent).
            val replyId = msg.replyToMsgId
            if (replyId != null && !msg.deleted) {
                val replyName = msg.replyToDisplayName?.takeIf { it.isNotBlank() } ?: "Member"
                val replySnippet = msg.replyToSnippet?.takeIf { it.isNotBlank() } ?: "Original message"
                val replyRanges = remember(replySnippet, participants, localPeerId, localDisplayName) {
                    ChatMentionHelper.findMentionRanges(
                        text = replySnippet,
                        mentionedPeerIds = emptyList(),
                        mentionEveryone = false,
                        participants = participants,
                        localPeerId = localPeerId,
                        localDisplayName = localDisplayName
                    )
                }
                val replyColorKey = remember(replyName, participants) {
                    participants.firstOrNull { it.displayName.equals(replyName, ignoreCase = true) }?.peerId ?: replyName
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = replyRowMinHeight)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onJumpToMessage(replyId) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCompact) {
                        Icon(
                            imageVector = Icons.Rounded.Reply,
                            contentDescription = null,
                            tint = ReplyConnectorColor,
                            modifier = Modifier.padding(start = 2.dp, end = 4.dp).size(12.dp)
                        )
                    } else {
                        Canvas(modifier = Modifier.width(42.dp).height(18.dp)) {
                            val startX = 21.dp.toPx()
                            val startY = size.height
                            val cornerY = 8.dp.toPx()
                            val radius = 6.dp.toPx()
                            val endX = size.width - 3.dp.toPx()
                            val path = Path().apply {
                                moveTo(startX, startY)
                                lineTo(startX, cornerY + radius)
                                quadraticTo(startX, cornerY, startX + radius, cornerY)
                                lineTo(endX, cornerY)
                            }
                            drawPath(
                                path = path,
                                color = ReplyConnectorColor,
                                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.weight(1f).padding(start = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (!isCompact) {
                            WatchPartyChatInitialAvatar(
                                displayName = replyName,
                                colorKey = replyColorKey,
                                size = 14.dp,
                                fontSize = 6.5.sp
                            )
                        }
                        Text(
                            text = "@$replyName",
                            color = chatSenderNameColor(replyColorKey).copy(alpha = 0.92f),
                            fontSize = replyFontSize,
                            lineHeight = replyLineHeight,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        MentionHighlightedText(
                            text = replySnippet,
                            mentionRanges = replyRanges,
                            baseColor = ClotubeStudioTokens.TextMuted,
                            fontSize = replyFontSize,
                            lineHeight = replyLineHeight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
            }

            // Main flush-left Discord row: fixed 42.dp avatar/timestamp gutter in Default mode, tight inline in Compact mode.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                if (!isCompact) {
                    Box(
                        modifier = Modifier.width(42.dp),
                        contentAlignment = if (showHeader) Alignment.TopCenter else Alignment.Center
                    ) {
                        if (showHeader) {
                            WatchPartyChatInitialAvatar(
                                displayName = msg.senderDisplayName,
                                colorKey = msg.senderPeerId,
                                size = 32.dp,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 1.dp)
                            )
                        } else if (hovered || showReactionBar) {
                            Text(
                                text = gutterTime,
                                color = ClotubeStudioTokens.TextMuted.copy(alpha = 0.78f),
                                fontSize = gutterTimeFontSize,
                                style = ClotubeStudioTokens.TabularNumericStyle,
                                maxLines = 1,
                                modifier = Modifier.padding(top = 3.dp)
                            )
                        } else {
                            Spacer(modifier = Modifier.height(14.dp))
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = if (isCompact) 2.dp else 4.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isCompact) 1.5.dp else 3.dp)
                ) {
                    if (showHeader) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (isCompact) 5.dp else 6.dp)
                        ) {
                            if (isCompact) {
                                Text(
                                    text = gutterTime,
                                    color = ClotubeStudioTokens.TextMuted.copy(alpha = 0.78f),
                                    fontSize = gutterTimeFontSize,
                                    style = ClotubeStudioTokens.TabularNumericStyle,
                                    maxLines = 1
                                )
                            }
                            Text(
                                text = msg.senderDisplayName,
                                color = senderColor,
                                fontSize = senderFontSize,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isSenderHost) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0x2E5B9BF8))
                                        .border(0.5.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "HOST",
                                        color = Color(0xFF93C5FD),
                                        fontSize = hostBadgeFontSize,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.4.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (!isCompact) {
                                Text(
                                    text = headerTime,
                                    color = ClotubeStudioTokens.TextMuted,
                                    fontSize = headerTimeFontSize,
                                    style = ClotubeStudioTokens.TabularNumericStyle,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (msg.deleted) {
                        Text(
                            text = "Message deleted",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = deletedFontSize,
                            fontStyle = FontStyle.Italic
                        )
                    } else {
                        val editedAt = msg.editedAtMs
                        val isJumboEmoji = remember(msg.msgId, msg.text, msg.recordType, msg.deleted, msg.isSticker, msg.allAttachments.size) {
                            msg.recordType == ChatProtocolConstants.RECORD_MESSAGE &&
                                !msg.deleted &&
                                !msg.isSticker &&
                                msg.allAttachments.isEmpty() &&
                                WatchPartyChatEmojiCatalog.isSingleEmojiOnly(msg.text)
                        }
                        if (isJumboEmoji) {
                            val jumboLineHeight = jumboSize * 1.22f
                            val jumboContent: @Composable () -> Unit = {
                                Row(
                                    modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = msg.text.trim(),
                                        color = Color(0xFFE5EAF2),
                                        fontSize = jumboSize,
                                        lineHeight = jumboLineHeight,
                                        maxLines = 1
                                    )
                                    if (editedAt != null) {
                                        Text(
                                            text = "(edited)",
                                            color = EditedLabelSlate,
                                            fontSize = 11.5.sp,
                                            modifier = Modifier.padding(bottom = 6.dp)
                                        )
                                    }
                                }
                            }
                            if (editedAt != null) {
                                val editedTip = remember(editedAt) { "Edited ${formatMessageHeaderTime(editedAt)}" }
                                TooltipArea(
                                    delayMillis = 300,
                                    tooltipPlacement = TooltipPlacement.CursorPoint(offset = androidx.compose.ui.unit.DpOffset(0.dp, (-26).dp)),
                                    tooltip = {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(Color(0xEB0E1320))
                                                .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(7.dp))
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = editedTip,
                                                color = Color(0xFFE2E8F0),
                                                fontSize = 10.sp,
                                                style = ClotubeStudioTokens.TabularNumericStyle
                                            )
                                        }
                                    },
                                    content = jumboContent
                                )
                            } else {
                                jumboContent()
                            }
                        } else if (msg.text.isNotEmpty()) {
                            val editedSuffix = if (editedAt != null) " (edited)" else ""
                            val textContent: @Composable () -> Unit = {
                                MentionHighlightedText(
                                    text = msg.text + editedSuffix,
                                    mentionRanges = mentionRanges,
                                    baseColor = if (firstUrl != null) ClotubeStudioTokens.SoftIce else Color(0xFFE5EAF2),
                                    fontSize = bodyFontSize,
                                    lineHeight = bodyLineHeight,
                                    firstUrl = firstUrl,
                                    editedSuffixLength = editedSuffix.length,
                                    editedSuffixFontSize = editedSuffixFontSize,
                                    modifier = if (firstUrl != null) {
                                        Modifier.pointerHoverIcon(PointerIcon.Hand).clickable {
                                            try { Desktop.getDesktop().browse(URI(firstUrl)) } catch (_: Exception) {}
                                        }
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                            if (editedAt != null) {
                                val editedTip = remember(editedAt) { "Edited ${formatMessageHeaderTime(editedAt)}" }
                                TooltipArea(
                                    delayMillis = 300,
                                    tooltipPlacement = TooltipPlacement.CursorPoint(offset = androidx.compose.ui.unit.DpOffset(0.dp, (-26).dp)),
                                    tooltip = {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(Color(0xEB0E1320))
                                                .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(7.dp))
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = editedTip,
                                                color = Color(0xFFE2E8F0),
                                                fontSize = 10.sp,
                                                style = ClotubeStudioTokens.TabularNumericStyle
                                            )
                                        }
                                    },
                                    content = textContent
                                )
                            } else {
                                textContent()
                            }
                        } else if (editedAt != null) {
                            val editedTip = remember(editedAt) { "Edited ${formatMessageHeaderTime(editedAt)}" }
                            TooltipArea(
                                delayMillis = 300,
                                tooltipPlacement = TooltipPlacement.CursorPoint(offset = androidx.compose.ui.unit.DpOffset(0.dp, (-26).dp)),
                                tooltip = {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(Color(0xEB0E1320))
                                            .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(7.dp))
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = editedTip,
                                            color = Color(0xFFE2E8F0),
                                            fontSize = 10.sp,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                }
                            ) {
                                Text(
                                    text = "(edited)",
                                    color = EditedLabelSlate,
                                    fontSize = 10.5.sp
                                )
                            }
                        }

                        val allAtts = msg.allAttachments
                        if (allAtts.isNotEmpty()) {
                            val stampLabel = msg.moviePosMs?.takeIf { it >= 0L }?.let { "at ${formatSnapshotTime(it)}" }
                            val showPassiveStamp = showTimestampBadges &&
                                stampLabel != null &&
                                !msg.text.contains(stampLabel, ignoreCase = true)
                            if (msg.isSticker) {
                                // Borderless custom sticker flush-left using 320px ChatImageCache thumbnail (no frame/box/badge).
                                val stickerAtt = allAtts.first()
                                val bmp = WatchPartyChatManager.getThumbnailBitmap(stickerAtt.mediaId)
                                Box(
                                    modifier = Modifier
                                        .widthIn(min = 64.dp, max = 150.dp)
                                        .heightIn(min = 64.dp, max = 150.dp)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            WatchPartyChatManager.openMediaPreview(stickerAtt, msg.senderDisplayName, msg.sentAtMs)
                                        },
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp,
                                            contentDescription = msg.stickerName ?: stickerAtt.fileName,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.widthIn(max = 150.dp).heightIn(max = 150.dp)
                                        )
                                    } else {
                                        Text(
                                            text = "Loading sticker...",
                                            color = ClotubeStudioTokens.TextMuted,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            } else {
                            val imageThumbAtts = allAtts.filter { it.kind == "image" && it.hasThumb }
                            val otherAtts = allAtts.filterNot { it.kind == "image" && it.hasThumb }

                            if (imageThumbAtts.size == 1) {
                                val att = imageThumbAtts.first()
                                val bmp = WatchPartyChatManager.getThumbnailBitmap(att.mediaId)
                                Box(
                                    modifier = Modifier
                                        .width(210.dp)
                                        .heightIn(min = 90.dp, max = 160.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF0A0E17))
                                        .border(0.5.dp, Color(0x1FFFFFFF), RoundedCornerShape(8.dp))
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
                                    if (showPassiveStamp && stampLabel != null) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(6.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0xB8070A10))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = stampLabel,
                                                color = Color(0xFFE2E8F0),
                                                fontSize = 9.sp,
                                                style = ClotubeStudioTokens.TabularNumericStyle
                                            )
                                        }
                                    }
                                }
                            } else if (imageThumbAtts.size >= 2) {
                                // Responsive Discord-style 2-20 image thumbnail grid strictly using 320px ChatImageCache thumbs.
                                val columns = when (imageThumbAtts.size) {
                                    2, 4 -> 2
                                    else -> 3
                                }
                                val tileHeight = when (columns) {
                                    2 -> 104.dp
                                    else -> 84.dp
                                }
                                val chunkedRows = remember(imageThumbAtts) { imageThumbAtts.chunked(columns) }
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    chunkedRows.forEach { rowItems ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            rowItems.forEach { att ->
                                                val bmp = WatchPartyChatManager.getThumbnailBitmap(att.mediaId)
                                                Box(modifier = Modifier.weight(1f)) {
                                                    ContextMenuArea(
                                                        items = {
                                                            listOf(
                                                                ContextMenuItem("Save as Sticker") {
                                                                    WatchPartyChatManager.saveChatAttachmentAsSticker(
                                                                        mediaId = att.mediaId,
                                                                        suggestedName = att.fileName.substringBeforeLast('.')
                                                                    )
                                                                }
                                                            )
                                                        }
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .height(tileHeight)
                                                                .clip(RoundedCornerShape(8.dp))
                                                                .background(Color(0xFF0A0E17))
                                                                .border(0.5.dp, Color(0x1FFFFFFF), RoundedCornerShape(8.dp))
                                                                .pointerHoverIcon(PointerIcon.Hand)
                                                                .clickable {
                                                                    WatchPartyChatManager.openMediaPreview(att, msg.senderDisplayName, msg.sentAtMs)
                                                                },
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            if (bmp != null) {
                                                                Image(
                                                                    bitmap = bmp,
                                                                    contentDescription = att.fileName,
                                                                    contentScale = ContentScale.Crop,
                                                                    modifier = Modifier.fillMaxWidth().height(tileHeight)
                                                                )
                                                            } else {
                                                                Text("...", color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            val missing = columns - rowItems.size
                                            repeat(missing) {
                                                Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }
                                    if (showPassiveStamp && stampLabel != null) {
                                        Text(
                                            text = stampLabel,
                                            color = ClotubeStudioTokens.TextMuted,
                                            fontSize = 9.sp,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                }
                            }

                            otherAtts.forEach { att ->
                                // Static video clip card (<= 10 MB) or WebP fallback — never auto-plays!
                                Row(
                                    modifier = Modifier
                                        .width(220.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0x990A0E17))
                                        .border(0.5.dp, RowHairlineBorder, RoundedCornerShape(10.dp))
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
                                        Text(
                                            text = att.fileName,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val meta = if (showPassiveStamp && stampLabel != null) {
                                            "${att.kind.uppercase()} • ${formatChatBytes(att.sizeBytes)} • $stampLabel"
                                        } else {
                                            "${att.kind.uppercase()} • ${formatChatBytes(att.sizeBytes)}"
                                        }
                                        Text(
                                            text = meta,
                                            color = ClotubeStudioTokens.TextMuted,
                                            fontSize = 9.sp,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                }
                            }
                            }
                        }

                        // Reactions row + inline '+' trigger on hover.
                        if (msg.reactions.isNotEmpty() || hovered || showReactionBar) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                msg.reactions.forEach { (emoji, peers) ->
                                    val reactedByMe = peers.contains(localPeerId)
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (reactedByMe) Color(0x335B9BF8) else Color(0x16FFFFFF))
                                            .border(
                                                0.75.dp,
                                                if (reactedByMe) ClotubeStudioTokens.CinemaCobalt else Color(0x14FFFFFF),
                                                RoundedCornerShape(8.dp)
                                            )
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable { onReact(emoji) }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(emoji, fontSize = 10.sp)
                                        Text(
                                            text = "${peers.size}",
                                            color = if (reactedByMe) Color(0xFFBFDBFE) else Color(0xFFE2E8F0),
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                }
                                if (msg.reactions.isNotEmpty() && (hovered || showReactionBar)) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color(0x16FFFFFF))
                                            .border(0.5.dp, Color(0x1FFFFFFF), RoundedCornerShape(8.dp))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable { showReactionBar = !showReactionBar }
                                            .padding(horizontal = 5.dp, vertical = 2.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AddReaction,
                                            contentDescription = "Add reaction",
                                            tint = ClotubeStudioTokens.TextSecondary,
                                            modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                                if (showReactionBar) {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(Color(0xEB0E1320))
                                            .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(9.dp))
                                            .padding(horizontal = 5.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        QuickReactChoices.forEach { choice ->
                                            Text(
                                                text = choice,
                                                fontSize = 12.sp,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable {
                                                        onReact(choice)
                                                        showReactionBar = false
                                                    }
                                                    .padding(horizontal = 2.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Instantaneous floating hover action bar (top-right translucent glass micro-bar).
        if ((hovered || showReactionBar) && !msg.deleted) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .zIndex(2f)
                    .graphicsLayer { translationY = -8f * density }
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xE60E1320))
                    .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(9.dp))
                    .padding(horizontal = 5.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                RowActionIcon(Icons.Rounded.AddReaction, "React") { showReactionBar = !showReactionBar }
                RowActionIcon(Icons.Rounded.Reply, "Reply", onClick = onReply)
                val saveableStickerAtt = if (msg.isSticker) {
                    msg.allAttachments.firstOrNull()
                } else {
                    msg.allAttachments.singleOrNull { it.kind == "image" }
                }
                if (saveableStickerAtt != null) {
                    TooltipArea(
                        delayMillis = 250,
                        tooltipPlacement = TooltipPlacement.CursorPoint(offset = androidx.compose.ui.unit.DpOffset(0.dp, (-28).dp)),
                        tooltip = {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color(0xEB0E1320))
                                    .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(7.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text("Save as Sticker", color = Color(0xFFE2E8F0), fontSize = 10.sp)
                            }
                        }
                    ) {
                        RowActionIcon(Icons.Rounded.AddPhotoAlternate, "Save as Sticker") {
                            WatchPartyChatManager.saveChatAttachmentAsSticker(
                                mediaId = saveableStickerAtt.mediaId,
                                suggestedName = msg.stickerName ?: saveableStickerAtt.fileName.substringBeforeLast('.')
                            )
                        }
                    }
                }
                if (msg.text.isNotEmpty()) {
                    RowActionIcon(Icons.Rounded.ContentCopy, "Copy") {
                        try {
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(msg.text), null)
                        } catch (_: Exception) {}
                    }
                }
                if (canPin) RowActionIcon(Icons.Rounded.PushPin, "Pin", onClick = onPin)
                // Strictly sender-only edit & hard delete (never shown on system, deleted, or other peers' messages).
                if (canEditOwn) {
                    RowActionIcon(Icons.Rounded.Edit, "Edit", onClick = { latestOnEdit() })
                }
                if (canDeleteOwn) {
                    val deleteTip = if (effectiveShiftHeld) {
                        "Delete immediately (Shift+Click)"
                    } else {
                        "Delete (Shift+Click to skip confirm)"
                    }
                    TooltipArea(
                        delayMillis = 250,
                        tooltipPlacement = TooltipPlacement.CursorPoint(offset = androidx.compose.ui.unit.DpOffset(0.dp, (-28).dp)),
                        tooltip = {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color(0xEB0E1320))
                                    .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(7.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = deleteTip,
                                    color = if (effectiveShiftHeld) Color(0xFFFDA4AF) else Color(0xFFE2E8F0),
                                    fontSize = 10.sp
                                )
                            }
                        }
                    ) {
                        RowActionIcon(
                            icon = Icons.Rounded.Delete,
                            desc = deleteTip,
                            tint = if (effectiveShiftHeld) Color(0xFFFB7185) else Color(0xFFFCA5A5),
                            forcedBgColor = if (effectiveShiftHeld) Color(0x2EE11D48) else null,
                            onClick = {
                                latestOnDelete(isShiftHeld || windowInfo.keyboardModifiers.isShiftPressed)
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Renders message or reply text with soft rounded cobalt pill backgrounds behind every matched
 * `@mention` token (handles multi-line wrapping cleanly without clipping).
 */
@Composable
private fun MentionHighlightedText(
    text: String,
    mentionRanges: List<ChatMentionHelper.MentionRange>,
    baseColor: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    firstUrl: String? = null,
    editedSuffixLength: Int = 0,
    editedSuffixFontSize: TextUnit = 10.5.sp,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    modifier: Modifier = Modifier
) {
    var layoutResult by remember(text, mentionRanges) { mutableStateOf<TextLayoutResult?>(null) }
    val annotated: AnnotatedString = remember(text, mentionRanges, firstUrl, editedSuffixLength) {
        buildAnnotatedString {
            append(text)
            val mainLen = (text.length - editedSuffixLength).coerceAtLeast(0)
            if (firstUrl != null) {
                val urlStart = text.indexOf(firstUrl)
                if (urlStart >= 0 && urlStart + firstUrl.length <= mainLen) {
                    addStyle(
                        SpanStyle(textDecoration = TextDecoration.Underline, color = ClotubeStudioTokens.SoftIce),
                        start = urlStart,
                        end = urlStart + firstUrl.length
                    )
                }
            }
            for (range in mentionRanges) {
                val s = range.start.coerceIn(0, mainLen)
                val e = range.end.coerceIn(s, mainLen)
                if (e > s) {
                    addStyle(
                        SpanStyle(color = MentionPillText, fontWeight = FontWeight.SemiBold),
                        start = s,
                        end = e
                    )
                }
            }
            if (editedSuffixLength > 0 && mainLen < text.length) {
                addStyle(
                    SpanStyle(color = EditedLabelSlate, fontSize = editedSuffixFontSize),
                    start = mainLen,
                    end = text.length
                )
            }
        }
    }

    Text(
        text = annotated,
        style = TextStyle(color = baseColor, fontSize = fontSize, lineHeight = lineHeight),
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = { layoutResult = it },
        modifier = modifier.drawBehind {
            val lr = layoutResult ?: return@drawBehind
            if (mentionRanges.isEmpty() || text.isEmpty()) return@drawBehind
            val padX = 2.5.dp.toPx()
            val padY = 0.5.dp.toPx()
            val corner = CornerRadius(4.5.dp.toPx(), 4.5.dp.toPx())
            val maxValidOffset = (text.length - 1).coerceAtLeast(0)
            for (range in mentionRanges) {
                val start = range.start.coerceIn(0, maxValidOffset)
                val endInclusive = (range.end - 1).coerceIn(start, maxValidOffset)
                val startLine = lr.getLineForOffset(start)
                val endLine = lr.getLineForOffset(endInclusive)
                for (line in startLine..endLine) {
                    val lineStartOffset = if (line == startLine) start else lr.getLineStart(line)
                    val lineEndExclusive = if (line == endLine) (endInclusive + 1) else lr.getLineEnd(line, visibleEnd = true)
                    val lastCharOffset = (lineEndExclusive - 1).coerceIn(lineStartOffset, maxValidOffset)
                    val startBox = lr.getBoundingBox(lineStartOffset)
                    val endBox = lr.getBoundingBox(lastCharOffset)
                    val left = minOf(startBox.left, endBox.left) - padX
                    val right = maxOf(startBox.right, endBox.right) + padX
                    val top = lr.getLineTop(line) + padY
                    val bottom = lr.getLineBottom(line) - padY
                    if (right > left && bottom > top) {
                        drawRoundRect(
                            color = MentionPillBg,
                            topLeft = Offset(left, top),
                            size = Size(right - left, bottom - top),
                            cornerRadius = corner
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun RowActionIcon(
    icon: ImageVector,
    desc: String,
    tint: Color = ClotubeStudioTokens.TextSecondary,
    forcedBgColor: Color? = null,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                when {
                    forcedBgColor != null -> forcedBgColor
                    hovered -> Color(0x24FFFFFF)
                    else -> Color.Transparent
                }
            )
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (hovered && tint == ClotubeStudioTokens.TextSecondary) Color.White else tint,
            modifier = Modifier.size(13.dp)
        )
    }
}
