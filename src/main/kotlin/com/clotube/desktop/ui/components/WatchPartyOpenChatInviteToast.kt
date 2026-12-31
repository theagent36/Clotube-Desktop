package com.clotube.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.chat.ChatProtocolConstants
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.theme.ClotubeStudioTokens

/**
 * Interactive root-layered prompt shown to Watch Party participants when another member
 * toggles **Open to Watch Party** on their Chat Server.
 *
 * Uses Option B X25519 key-sealed relay: clicking **Join** requests an ephemeral-key-encrypted
 * invite directly from the chat host through the stream host's sync WebSocket.
 */
@Composable
fun WatchPartyOpenChatInviteToast(
    isInWatchParty: Boolean,
    accountUsername: String,
    nickname: String,
    modifier: Modifier = Modifier
) {
    val offer = WatchPartyChatManager.activeOpenChatOffer
    val connState = WatchPartyChatManager.connectionState
    val shouldShow = isInWatchParty &&
        offer != null &&
        !WatchPartyChatManager.isHosting &&
        !WatchPartyChatManager.isDrawerOpen &&
        connState != WatchPartyChatManager.ConnectionState.CONNECTED &&
        connState != WatchPartyChatManager.ConnectionState.CONNECTING &&
        connState != WatchPartyChatManager.ConnectionState.KNOCKING

    var lastRenderedOffer by remember { mutableStateOf(offer) }
    if (offer != null) {
        lastRenderedOffer = offer
    }

    val activeOffer = lastRenderedOffer
    var showPinPrompt by remember(activeOffer?.chatSessionId) { mutableStateOf(false) }
    var pinDraft by remember(activeOffer?.chatSessionId) { mutableStateOf("") }
    var pinFieldFocused by remember(activeOffer?.chatSessionId) { mutableStateOf(false) }

    DisposableEffect(shouldShow, pinFieldFocused) {
        if (!shouldShow && pinFieldFocused) {
            WatchPartyChatManager.isComposerFocused = false
        }
        onDispose {
            if (pinFieldFocused) {
                WatchPartyChatManager.isComposerFocused = false
            }
        }
    }

    AnimatedVisibility(
        visible = shouldShow && activeOffer != null,
        enter = fadeIn(tween(240, easing = FluidMotionKit.CinemaDecel)) +
            slideInHorizontally(
                animationSpec = tween(260, easing = FluidMotionKit.CinemaDecel),
                initialOffsetX = { fullWidth -> (fullWidth * 0.25f).toInt().coerceAtLeast(36) }
            ) +
            scaleIn(
                initialScale = 0.94f,
                transformOrigin = TransformOrigin(1f, 1f),
                animationSpec = tween(240, easing = FluidMotionKit.CinemaDecel)
            ),
        exit = fadeOut(tween(180)) +
            slideOutHorizontally(
                animationSpec = tween(190),
                targetOffsetX = { fullWidth -> (fullWidth * 0.22f).toInt().coerceAtLeast(32) }
            ) +
            scaleOut(
                targetScale = 0.96f,
                transformOrigin = TransformOrigin(1f, 1f),
                animationSpec = tween(180)
            ),
        modifier = modifier
    ) {
        val currentOffer = activeOffer ?: return@AnimatedVisibility
        val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
        val isJoining = WatchPartyChatManager.isJoiningOpenChat
        val joinError = WatchPartyChatManager.openChatJoinError
        val shape = remember { RoundedCornerShape(16.dp) }

        val submitJoin: () -> Unit = {
            if (!isJoining) {
                if (currentOffer.requirePin && !showPinPrompt) {
                    showPinPrompt = true
                    WatchPartyChatManager.clearOpenChatJoinError()
                } else {
                    WatchPartyChatManager.requestJoinOpenChat(
                        pin = if (currentOffer.requirePin) pinDraft else "",
                        accountUsername = accountUsername,
                        nickname = nickname
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .width(344.dp)
                .shadow(22.dp, shape, ambientColor = Color(0x99000000), spotColor = Color(0xCC000000))
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xF2121826),
                            Color(0xF20B0F1A)
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = (0.28f * rimBoost).coerceIn(0f, 1f)),
                            Color.White.copy(alpha = (0.07f * rimBoost).coerceIn(0f, 1f)),
                            ClotubeStudioTokens.SoftIce.copy(alpha = (0.18f * rimBoost).coerceIn(0f, 1f))
                        )
                    ),
                    shape = shape
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.16f))
                        .border(
                            width = 1.dp,
                            color = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.34f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Forum,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(17.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "PARTY CHAT ACTIVE",
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            maxLines = 1
                        )
                        if (currentOffer.requirePin) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x26FBBF24))
                                    .border(1.dp, Color(0x55FBBF24), RoundedCornerShape(999.dp))
                                    .padding(horizontal = 6.dp, vertical = 1.5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(9.dp)
                                )
                                Text(
                                    text = "PIN",
                                    color = Color(0xFFFBBF24),
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Text(
                        text = "${currentOffer.hostDisplayName} started \"${currentOffer.roomTitle}\"",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Do you want to join the Watch Party chat?",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            AnimatedVisibility(
                visible = currentOffer.requirePin && showPinPrompt,
                enter = fadeIn(tween(180)) + expandVertically(tween(200, easing = FluidMotionKit.CinemaDecel)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(160))
            ) {
                val inputShape = remember { RoundedCornerShape(10.dp) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(inputShape)
                        .background(Color(0xB80A0F1A))
                        .border(
                            width = 1.dp,
                            color = if (pinFieldFocused) ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.72f)
                            else Color.White.copy(alpha = 0.14f * rimBoost),
                            shape = inputShape
                        )
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (pinDraft.isEmpty()) {
                            Text(
                                text = "Enter 4–6 digit Room PIN",
                                color = ClotubeStudioTokens.TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        BasicTextField(
                            value = pinDraft,
                            onValueChange = {
                                pinDraft = ChatProtocolConstants.sanitizePin(it)
                                WatchPartyChatManager.clearOpenChatJoinError()
                            },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum"
                            ),
                            cursorBrush = SolidColor(ClotubeStudioTokens.SoftIce),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { submitJoin() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged {
                                    pinFieldFocused = it.isFocused
                                    WatchPartyChatManager.isComposerFocused = it.isFocused
                                }
                                .onPreviewKeyEvent { keyEvent ->
                                    if (keyEvent.type == KeyEventType.KeyDown &&
                                        (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
                                    ) {
                                        submitJoin()
                                        true
                                    } else {
                                        false
                                    }
                                }
                        )
                    }
                }
            }

            if (joinError.isNotBlank()) {
                Text(
                    text = joinError,
                    color = Color(0xFFF87171),
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                InviteToastButton(
                    label = if (showPinPrompt && currentOffer.requirePin) "Cancel" else "Deny",
                    isPrimary = false,
                    enabled = !isJoining,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (showPinPrompt && currentOffer.requirePin) {
                            showPinPrompt = false
                            pinDraft = ""
                            WatchPartyChatManager.clearOpenChatJoinError()
                        } else {
                            WatchPartyChatManager.dismissOpenChatOffer()
                        }
                    }
                )
                InviteToastButton(
                    label = when {
                        isJoining -> "Joining..."
                        currentOffer.requirePin && showPinPrompt -> "Connect"
                        else -> "Join"
                    },
                    isPrimary = true,
                    enabled = !isJoining,
                    modifier = Modifier.weight(1f),
                    onClick = submitJoin
                )
            }
        }
    }
}

@Composable
private fun InviteToastButton(
    label: String,
    isPrimary: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "open_chat_toast_btn_scale"
    )
    val shape = remember { RoundedCornerShape(10.dp) }

    val bg = when {
        isPrimary && hovered -> Brush.verticalGradient(listOf(Color.White, Color(0xFFE8EEF8)))
        isPrimary -> Brush.verticalGradient(listOf(ClotubeStudioTokens.StudioWhite, Color(0xFFE2E8F0)))
        hovered -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.08f)))
        else -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.09f), Color.White.copy(alpha = 0.045f)))
    }
    val rim = if (isPrimary) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.85f), ClotubeStudioTokens.SoftIce.copy(alpha = 0.35f)))
    } else {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = (if (hovered) 0.28f else 0.16f) * rimBoost),
                Color.White.copy(alpha = 0.05f * rimBoost),
                ClotubeStudioTokens.SoftIce.copy(alpha = (if (hovered) 0.18f else 0.10f) * rimBoost)
            )
        )
    }

    Box(
        modifier = modifier
            .height(34.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.65f
            }
            .clip(shape)
            .background(bg)
            .border(1.dp, rim, shape)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (isPrimary) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.TextPrimary,
            fontSize = 11.5.sp,
            fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
