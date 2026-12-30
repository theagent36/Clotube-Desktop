package com.clotube.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.clotube.desktop.chat.ChatParticipant
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import java.util.Locale

private val MembersBloomEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val OnlineDotGreen = Color(0xFF34D399)

private data class PublicMemberRowItem(
    val peerId: String,
    val displayName: String,
    val isHost: Boolean,
    val isLocal: Boolean,
    val isTyping: Boolean
)

/**
 * Pure-Compose Liquid Glass popover displaying the live public Watch Party Chat roster.
 * - Uses `Popup` (never Material `DropdownMenu`) for crisp rounded corners on Windows Skia.
 * - Displays strictly public fields (`peerId`, `displayName`, role, optional typing indicator) —
 *   NEVER account usernames, emails, IP addresses, PINs, tokens, or moderation controls.
 * - GPU-only bloom-in via `graphicsLayer` with instant hover highlights.
 */
@Composable
internal fun WatchPartyChatMembersPopover(
    visible: Boolean,
    participants: List<ChatParticipant>,
    localPeerId: String,
    localDisplayName: String,
    isChatHost: Boolean,
    typingPeers: Map<String, String>,
    anchorOffset: IntOffset,
    onOpenControlPanel: () -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible) return

    val glassConfig = LocalAmbientGlassConfig.current
    val focusRequester = remember { FocusRequester() }
    val bloom = remember { Animatable(if (AppLifecycleManager.isAppActive) 0f else 1f) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
        if (AppLifecycleManager.isAppActive && bloom.value < 1f) {
            bloom.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = MembersBloomEasing)
            )
        } else {
            bloom.snapTo(1f)
        }
    }

    val sortedMembers = remember(participants, localPeerId, localDisplayName, isChatHost, typingPeers) {
        val rawList = if (participants.isNotEmpty()) {
            participants
                .filter { it.peerId.isNotBlank() }
                .distinctBy { it.peerId }
                .map { p ->
                    val safeName = p.displayName.trim()
                        .takeIf { it.isNotEmpty() && !it.contains('@') }
                        ?: if (p.isHost) "Host" else "Viewer"
                    PublicMemberRowItem(
                        peerId = p.peerId,
                        displayName = safeName,
                        isHost = p.isHost,
                        isLocal = p.peerId == localPeerId,
                        isTyping = typingPeers.containsKey(p.peerId)
                    )
                }
        } else if (localPeerId.isNotBlank()) {
            val safeLocal = localDisplayName.trim()
                .takeIf { it.isNotEmpty() && !it.contains('@') }
                ?: if (isChatHost) "Host" else "Viewer"
            listOf(
                PublicMemberRowItem(
                    peerId = localPeerId,
                    displayName = safeLocal,
                    isHost = isChatHost,
                    isLocal = true,
                    isTyping = false
                )
            )
        } else {
            emptyList()
        }

        rawList.sortedWith(
            compareByDescending<PublicMemberRowItem> { it.isHost }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
        )
    }

    val rimBoost = glassConfig.rimIntensity
    val shape = remember { RoundedCornerShape(12.dp) }
    val specularRim = remember(rimBoost) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = (0.30f * rimBoost).coerceIn(0.12f, 0.48f)),
                Color.White.copy(alpha = (0.10f * rimBoost).coerceIn(0.05f, 0.22f)),
                ClotubeStudioTokens.SoftIce.copy(alpha = (0.18f * rimBoost).coerceIn(0.08f, 0.34f))
            )
        )
    }
    val innerSheen = remember(glassConfig.tintColor) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.09f),
            0.35f to glassConfig.tintColor.copy(alpha = 0.03f),
            1f to Color.Transparent
        )
    }

    Popup(
        alignment = Alignment.TopEnd,
        offset = anchorOffset,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 236.dp, max = 276.dp)
                .heightIn(max = 320.dp)
                .graphicsLayer {
                    val p = bloom.value
                    transformOrigin = TransformOrigin(0.82f, 0f)
                    val s = 0.94f + 0.06f * p
                    scaleX = s
                    scaleY = s
                    alpha = p.coerceIn(0f, 1f)
                }
                .drawBehind {
                    drawRoundRect(
                        color = Color(0x5A000000),
                        topLeft = Offset(-2.dp.toPx(), 2.dp.toPx()),
                        size = Size(size.width + 4.dp.toPx(), size.height + 4.dp.toPx()),
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                    )
                    drawRoundRect(
                        color = Color(0x2E000000),
                        topLeft = Offset(-5.dp.toPx(), 5.dp.toPx()),
                        size = Size(size.width + 10.dp.toPx(), size.height + 9.dp.toPx()),
                        cornerRadius = CornerRadius(17.dp.toPx(), 17.dp.toPx())
                    )
                }
                .clip(shape)
                .background(ClotubeStudioTokens.ElevatedSurface.copy(alpha = (0.94f * glassConfig.glassAlpha).coerceIn(0.82f, 0.97f)))
                .background(innerSheen)
                .border(0.75.dp, specularRim, shape)
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header row: "Members" + crisp tnum count pill
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Members",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x1EFFFFFF))
                            .border(0.5.dp, Color(0x1FFFFFFF), RoundedCornerShape(999.dp))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${sortedMembers.size} online",
                            color = OnlineDotGreen,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(Color(0x16FFFFFF))
                )

                if (sortedMembers.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Waiting for member list...",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 10.5.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = if (isChatHost) 224.dp else 264.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(sortedMembers, key = { it.peerId }) { member ->
                            MemberRosterRow(member = member)
                        }
                    }
                }

                if (isChatHost) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(Color(0x16FFFFFF))
                    )
                    val manageInt = remember { MutableInteractionSource() }
                    val manageHovered by manageInt.collectIsHoveredAsState()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (manageHovered) Color(0x1F5B9BF8) else Color.Transparent)
                            .hoverable(manageInt)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = manageInt, indication = null) {
                                onDismiss()
                                onOpenControlPanel()
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = null,
                            tint = if (manageHovered) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Manage in Control Panel",
                            color = if (manageHovered) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberRosterRow(member: PublicMemberRowItem) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (hovered) Color(0x18FFFFFF) else Color.Transparent)
            .hoverable(interaction)
            .padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(modifier = Modifier.size(28.dp)) {
            WatchPartyChatInitialAvatar(
                displayName = member.displayName,
                colorKey = member.peerId,
                size = 28.dp,
                fontSize = 10.sp
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(ClotubeStudioTokens.ElevatedSurface)
                    .padding(1.5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(OnlineDotGreen)
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = member.displayName,
                    color = Color(0xFFF1F5F9),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (member.isLocal) {
                    Text(
                        text = "(You)",
                        color = ClotubeStudioTokens.TextMuted,
                        fontSize = 9.5.sp,
                        maxLines = 1
                    )
                }
            }
            if (member.isTyping) {
                Text(
                    text = "typing...",
                    color = OnlineDotGreen.copy(alpha = 0.9f),
                    fontSize = 9.sp,
                    fontStyle = FontStyle.Italic,
                    maxLines = 1
                )
            }
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(if (member.isHost) Color(0x2E5B9BF8) else Color(0x1C64748B))
                .border(
                    0.5.dp,
                    if (member.isHost) ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.45f) else Color(0x2B94A3B8),
                    RoundedCornerShape(4.dp)
                )
                .padding(horizontal = 5.dp, vertical = 1.5.dp)
        ) {
            Text(
                text = if (member.isHost) "HOST" else "VIEWER",
                color = if (member.isHost) Color(0xFF93C5FD) else ClotubeStudioTokens.TextSecondary,
                fontSize = 7.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp
            )
        }
    }
}
