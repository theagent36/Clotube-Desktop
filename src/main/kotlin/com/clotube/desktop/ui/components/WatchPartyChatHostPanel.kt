package com.clotube.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PersonOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.chat.ChatProtocolConstants
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassMorphContainer
import com.clotube.desktop.ui.motion.LiquidGlassPill
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.launch
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyEvent as AwtKeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private object ChatGlassPalette {
    val GlassBase = Color(0xFF101522)
    val TrackFill = Color(0xB80A0F1A)
    val NestedCardFill = Color(0x660A0F1A)
    val Divider = Color(0x14FFFFFF)
    val CobaltStart = Color(0xFF3877EE)
    val StatusGreen = Color(0xFF34D399)
    val StatusAmber = Color(0xFFFBBF24)
    val StatusRed = Color(0xFFF87171)
}

private val ChatSlidingSpring = spring<Float>(
    dampingRatio = 0.78f,
    stiffness = 420f
)

private class ChatSlidingBounds {
    val rects = mutableStateMapOf<Int, Rect>()
}

/**
 * Slides a single frosted-glass active pill + specular rim ONLY on confirmed selection change.
 * First frame snaps directly to [selectedIndex] (no fly-in from (0,0)).
 */
private fun Modifier.chatSlidingActiveGlass(
    bounds: ChatSlidingBounds,
    selectedIndex: Int,
    cornerRadius: Dp,
    activeFillTop: Color,
    activeFillBottom: Color,
    activeRimTop: Color,
    activeRimMid: Color,
    activeRimBottom: Color
): Modifier = composed {
    val animX = remember { Animatable(0f) }
    val animY = remember { Animatable(0f) }
    val animW = remember { Animatable(0f) }
    val animH = remember { Animatable(0f) }
    val animAlpha = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }

    val target = if (selectedIndex >= 0) bounds.rects[selectedIndex] else null
    LaunchedEffect(selectedIndex, target) {
        if (selectedIndex < 0) {
            initialized = true
            animAlpha.animateTo(0f, tween(150, easing = FastOutLinearInEasing))
            return@LaunchedEffect
        }
        val r = target ?: return@LaunchedEffect
        if (!initialized || animAlpha.value <= 0.04f) {
            animX.snapTo(r.left)
            animY.snapTo(r.top)
            animW.snapTo(r.width)
            animH.snapTo(r.height)
            if (!initialized) {
                animAlpha.snapTo(1f)
            } else {
                animAlpha.animateTo(1f, tween(170, easing = FluidMotionKit.CinemaDecel))
            }
            initialized = true
        } else {
            launch { animX.animateTo(r.left, ChatSlidingSpring) }
            launch { animY.animateTo(r.top, ChatSlidingSpring) }
            launch { animW.animateTo(r.width, ChatSlidingSpring) }
            launch { animH.animateTo(r.height, ChatSlidingSpring) }
            launch { animAlpha.animateTo(1f, tween(150, easing = FluidMotionKit.CinemaDecel)) }
        }
    }

    this.drawWithContent {
        val alpha = animAlpha.value.coerceIn(0f, 1f)
        if (alpha > 0.005f && animW.value > 1f && animH.value > 1f) {
            val l = animX.value
            val t = animY.value
            val w = animW.value
            val h = animH.value
            val rPx = cornerRadius.toPx().coerceAtMost(minOf(w, h) * 0.5f)
            val corner = CornerRadius(rPx, rPx)
            val topLeft = Offset(l, t)
            val rectSize = Size(w, h)

            drawRoundRect(
                color = Color(0x4D000000).copy(alpha = 0.30f * alpha),
                topLeft = Offset(l, t + 1.5.dp.toPx()),
                size = rectSize,
                cornerRadius = corner,
                style = Stroke(width = 3.dp.toPx())
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        activeFillTop.copy(alpha = activeFillTop.alpha * alpha),
                        activeFillBottom.copy(alpha = activeFillBottom.alpha * alpha)
                    ),
                    startY = t,
                    endY = t + h
                ),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = corner
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.09f * alpha), Color.Transparent),
                    startY = t,
                    endY = t + h * 0.55f
                ),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = corner
            )
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        activeRimTop.copy(alpha = activeRimTop.alpha * alpha),
                        activeRimMid.copy(alpha = activeRimMid.alpha * alpha),
                        activeRimBottom.copy(alpha = activeRimBottom.alpha * alpha)
                    ),
                    start = Offset(l, t),
                    end = Offset(l + w, t + h)
                ),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx())
            )
        }
        drawContent()
    }
}

private enum class ChatButtonVariant {
    STUDIO_WHITE,
    COBALT,
    GLASS,
    DESTRUCTIVE_SOFT,
    EMERALD
}

@Composable
private fun ChatGlassButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ChatButtonVariant = ChatButtonVariant.GLASS,
    height: Dp = 36.dp,
    cornerRadius: Dp = 10.dp,
    horizontalPadding: Dp = 12.dp,
    fontSizeSp: Float = 11.5f,
    leadingContent: (@Composable () -> Unit)? = null
) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "chat_glass_btn_scale"
    )
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }

    val bgBrush = when (variant) {
        ChatButtonVariant.STUDIO_WHITE -> Brush.verticalGradient(
            if (hovered) listOf(Color.White, Color(0xFFE8EEF8))
            else listOf(ClotubeStudioTokens.StudioWhite, Color(0xFFE2E8F0))
        )
        ChatButtonVariant.COBALT -> Brush.linearGradient(
            if (hovered) listOf(Color(0xFF4682F2), Color(0xFF6DA8FA))
            else listOf(ChatGlassPalette.CobaltStart, ClotubeStudioTokens.CinemaCobalt)
        )
        ChatButtonVariant.DESTRUCTIVE_SOFT -> SolidColor(
            if (hovered) Color(0x36F87171) else Color(0x22F87171)
        )
        ChatButtonVariant.EMERALD -> Brush.verticalGradient(
            if (hovered) listOf(Color(0xFF4CE0A8), ChatGlassPalette.StatusGreen)
            else listOf(ChatGlassPalette.StatusGreen, Color(0xFF10B981))
        )
        ChatButtonVariant.GLASS -> Brush.verticalGradient(
            if (hovered) listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.08f))
            else listOf(Color.White.copy(alpha = 0.09f), Color.White.copy(alpha = 0.045f))
        )
    }

    val borderBrush = when (variant) {
        ChatButtonVariant.STUDIO_WHITE -> Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.85f), ClotubeStudioTokens.SoftIce.copy(alpha = 0.35f))
        )
        ChatButtonVariant.COBALT -> Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.38f * rimBoost), ClotubeStudioTokens.SoftIce.copy(alpha = 0.20f * rimBoost))
        )
        ChatButtonVariant.DESTRUCTIVE_SOFT -> Brush.verticalGradient(
            listOf(Color(0xFFFCA5A5).copy(alpha = if (hovered) 0.58f else 0.36f), Color(0x44F87171))
        )
        ChatButtonVariant.EMERALD -> Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.45f), Color(0x8834D399))
        )
        ChatButtonVariant.GLASS -> Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = (if (hovered) 0.30f else 0.18f) * rimBoost),
                Color.White.copy(alpha = 0.05f * rimBoost),
                ClotubeStudioTokens.SoftIce.copy(alpha = (if (hovered) 0.20f else 0.11f) * rimBoost)
            )
        )
    }

    val labelColor = when (variant) {
        ChatButtonVariant.STUDIO_WHITE -> ClotubeStudioTokens.StudioWhiteInk
        ChatButtonVariant.COBALT -> Color.White
        ChatButtonVariant.DESTRUCTIVE_SOFT -> ChatGlassPalette.StatusRed
        ChatButtonVariant.EMERALD -> Color(0xFF041A12)
        ChatButtonVariant.GLASS -> if (hovered) Color.White else ClotubeStudioTokens.TextPrimary
    }

    Row(
        modifier = modifier
            .height(height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgBrush)
            .border(1.dp, borderBrush, shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (leadingContent != null) {
            leadingContent()
            Spacer(modifier = Modifier.width(5.dp))
        }
        Text(
            text = label,
            color = labelColor,
            fontSize = fontSizeSp.sp,
            fontWeight = when (variant) {
                ChatButtonVariant.STUDIO_WHITE,
                ChatButtonVariant.COBALT,
                ChatButtonVariant.EMERALD -> FontWeight.Bold
                else -> FontWeight.SemiBold
            },
            style = ClotubeStudioTokens.TabularNumericStyle,
            maxLines = 1
        )
    }
}

/**
 * Decoupled Watch Party Chat Host & Join overlay (`Stream Host ≠ Chat Host`).
 * Uses Clotube's `LiquidGlassMorphContainer` (dual dark halos, DefaultGlassBase, inner sheen,
 * and specular White -> White -> SoftIce hairline rim).
 */
@Composable
fun WatchPartyChatHostPanel(
    visible: Boolean,
    accountUsername: String,
    nickname: String,
    defaultRoomTitle: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(visible) {
        if (visible) {
            WatchPartyChatManager.refreshInterfaces()
            WatchPartyChatManager.refreshSavedArchives()
        }
    }

    val incomingOffer by WatchPartyChatManager.incomingTransferOffer.collectAsState()
    IncomingTransferConsentModal(
        offer = incomingOffer,
        modifier = modifier.zIndex(52f)
    )

    if (!visible) return

    Box(
        modifier = modifier
            .zIndex(52f)
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        LiquidGlassMorphContainer(
            visible = visible,
            seedSize = 44.dp,
            targetCornerRadius = 18.dp,
            transformOrigin = TransformOrigin(0.5f, 0.5f),
            animateOnMount = true,
            modifier = Modifier
                .width(464.dp)
                .heightIn(max = 656.dp)
                .clickable(enabled = false) {}
        ) {
            ChatHostPanelBody(
                accountUsername = accountUsername,
                nickname = nickname,
                defaultRoomTitle = defaultRoomTitle,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
private fun ChatHostPanelBody(
    accountUsername: String,
    nickname: String,
    defaultRoomTitle: String,
    onDismiss: () -> Unit
) {
    val isHosting = WatchPartyChatManager.isHosting
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    var selectedTab by remember(isHosting, WatchPartyChatManager.chatPanelResetNonce) {
        mutableIntStateOf(if (isHosting) 1 else 0)
    } // 0 = Join, 1 = Host

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header with frosted shield icon badge & circular glass close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.14f))
                    .border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.28f * rimBoost),
                                ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.34f)
                            )
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = ClotubeStudioTokens.CinemaCobalt,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "WATCH PARTY CHAT",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                modifier = Modifier.weight(1f)
            )
            if (isHosting) {
                LiquidGlassPill(cornerRadius = 999.dp) {
                    Text(
                        text = if (WatchPartyChatManager.hostMode == "child-jvm") {
                            "HOST • ${WatchPartyChatManager.heapStats.capMb}MB JVM"
                        } else {
                            "HOST • FALLBACK"
                        },
                        color = ChatGlassPalette.StatusGreen,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = ClotubeStudioTokens.TabularNumericStyle,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            }

            val closeInteraction = remember { MutableInteractionSource() }
            val isCloseHovered by closeInteraction.collectIsHoveredAsState()
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(
                        if (isCloseHovered) Color.White.copy(alpha = 0.14f)
                        else Color.White.copy(alpha = 0.06f)
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (if (isCloseHovered) 0.30f else 0.18f) * rimBoost),
                                Color.White.copy(alpha = 0.06f * rimBoost)
                            )
                        ),
                        shape = CircleShape
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = closeInteraction,
                        indication = null,
                        onClick = onDismiss
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = if (isCloseHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        // Recessed frosted glass segmented control with single sliding active pill (click only) + instant hover
        if (!isHosting) {
            val tabBounds = remember { ChatSlidingBounds() }
            val trackShape = remember { RoundedCornerShape(12.dp) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(trackShape)
                    .background(ChatGlassPalette.TrackFill)
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.13f * rimBoost),
                                Color.White.copy(alpha = 0.04f * rimBoost),
                                ClotubeStudioTokens.SoftIce.copy(alpha = 0.09f * rimBoost)
                            )
                        ),
                        shape = trackShape
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp)
                        .chatSlidingActiveGlass(
                            bounds = tabBounds,
                            selectedIndex = selectedTab,
                            cornerRadius = 9.dp,
                            activeFillTop = Color.White.copy(alpha = 0.18f),
                            activeFillBottom = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.14f),
                            activeRimTop = Color.White.copy(alpha = (0.42f * rimBoost).coerceIn(0f, 1f)),
                            activeRimMid = Color.White.copy(alpha = (0.12f * rimBoost).coerceIn(0f, 1f)),
                            activeRimBottom = ClotubeStudioTokens.SoftIce.copy(alpha = (0.30f * rimBoost).coerceIn(0f, 1f))
                        ),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PanelTabPill(
                        label = "Join Chat",
                        selected = selectedTab == 0,
                        modifier = Modifier
                            .weight(1f)
                            .onGloballyPositioned { coords ->
                                val pos = coords.positionInParent()
                                val sz = coords.size
                                tabBounds.rects[0] = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                            },
                        onClick = { selectedTab = 0 }
                    )
                    PanelTabPill(
                        label = "Host Chat Server",
                        selected = selectedTab == 1,
                        modifier = Modifier
                            .weight(1f)
                            .onGloballyPositioned { coords ->
                                val pos = coords.positionInParent()
                                val sz = coords.size
                                tabBounds.rects[1] = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                            },
                        onClick = { selectedTab = 1 }
                    )
                }
            }
        }

        when {
            !isHosting && selectedTab == 0 -> ChatJoinTabContent(accountUsername, nickname, onDismiss)
            !isHosting && selectedTab == 1 -> ChatHostSetupTabContent(accountUsername, nickname, defaultRoomTitle)
            else -> ChatActiveHostDashboard()
        }
    }
}

@Composable
private fun ChatJoinTabContent(
    accountUsername: String,
    nickname: String,
    onDismiss: () -> Unit
) {
    var inviteInput by remember { mutableStateOf("") }
    var joinPin by remember { mutableStateOf("") }

    Text(
        text = "Connect to any friend's Chat Server — it does not need to be the Stream Host.",
        color = ClotubeStudioTokens.TextSecondary,
        fontSize = 11.sp,
        lineHeight = 16.sp
    )
    PanelInputField(
        label = "CHAT INVITE LINK",
        value = inviteInput,
        placeholder = "http://100.x.x.x:port/chat-join#token",
        onValueChange = { inviteInput = it }
    )
    PanelInputField(
        label = "ROOM PIN (OPTIONAL)",
        value = joinPin,
        placeholder = "4–6 digits if enabled by host",
        onValueChange = { joinPin = ChatProtocolConstants.sanitizePin(it) }
    )

    val connState = WatchPartyChatManager.connectionState
    if (connState == WatchPartyChatManager.ConnectionState.KNOCKING) {
        Text(
            text = "Waiting for the Chat Host to approve your join request...",
            color = ChatGlassPalette.StatusAmber,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    } else if (WatchPartyChatManager.connectionError.isNotBlank()) {
        Text(
            text = WatchPartyChatManager.connectionError,
            color = ChatGlassPalette.StatusRed,
            fontSize = 11.sp
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ChatGlassButton(
            label = if (connState == WatchPartyChatManager.ConnectionState.CONNECTING) "Connecting..." else "Join Chat",
            variant = ChatButtonVariant.STUDIO_WHITE,
            height = 38.dp,
            fontSizeSp = 12f,
            modifier = Modifier.weight(1f),
            onClick = {
                val ok = WatchPartyChatManager.joinWithInvite(
                    inviteInput = inviteInput,
                    pin = joinPin,
                    accountUsername = accountUsername,
                    nickname = nickname
                )
                if (ok) {
                    WatchPartyChatManager.openDrawer()
                    onDismiss()
                }
            }
        )
        if (WatchPartyChatManager.isConnected || connState == WatchPartyChatManager.ConnectionState.KNOCKING) {
            ChatGlassButton(
                label = "Leave",
                variant = ChatButtonVariant.DESTRUCTIVE_SOFT,
                height = 38.dp,
                horizontalPadding = 14.dp,
                fontSizeSp = 12f,
                onClick = { WatchPartyChatManager.leaveChat() }
            )
        }
    }
}

@Composable
private fun ChatHostSetupTabContent(
    accountUsername: String,
    nickname: String,
    defaultRoomTitle: String
) {
    val settings = DesktopAppSettings.state
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    var roomTitle by remember(defaultRoomTitle) { mutableStateOf(defaultRoomTitle.ifBlank { "Watch Party Chat" }) }
    var hostPinDraft by remember(WatchPartyChatManager.hostPin) { mutableStateOf(WatchPartyChatManager.hostPin) }
    var requireApprovalDraft by remember(WatchPartyChatManager.requireApproval) { mutableStateOf(WatchPartyChatManager.requireApproval) }
    var selectedHeapMb by remember(settings.chatHeapCapMb) { mutableIntStateOf(settings.chatHeapCapMb) }
    var selectedQuotaMb by remember(settings.chatMediaQuotaMb) { mutableIntStateOf(settings.chatMediaQuotaMb) }
    var keepHistory by remember(settings.chatKeepHistoryOnExit) { mutableStateOf(settings.chatKeepHistoryOnExit) }
    var keepMedia by remember(settings.chatKeepMediaOnExit) { mutableStateOf(settings.chatKeepMediaOnExit) }
    var backupPassphrase by remember { mutableStateOf("") }
    var rememberKeyWithDpapi by remember { mutableStateOf(WatchPartyChatManager.isDpapiAvailable) }

    PanelInputField(
        label = "ROOM TITLE",
        value = roomTitle,
        placeholder = "Movie Night Chat",
        onValueChange = { roomTitle = it.take(ChatProtocolConstants.MAX_ROOM_TITLE_CHARS) }
    )

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            "BIND ADAPTER (PRIVATE LAN / TAILSCALE)",
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
        val interfaces = WatchPartyChatManager.availableInterfaces
        if (interfaces.isEmpty()) {
            Text(
                "Loopback only (127.0.0.1) — connect Wi-Fi, Ethernet, or Tailscale for friends.",
                color = ChatGlassPalette.StatusAmber,
                fontSize = 11.sp
            )
        } else {
            val adapterBounds = remember { ChatSlidingBounds() }
            val selectedNicIndex = interfaces.indexOfFirst { it.address == WatchPartyChatManager.selectedInterfaceAddress }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .chatSlidingActiveGlass(
                        bounds = adapterBounds,
                        selectedIndex = selectedNicIndex,
                        cornerRadius = 10.dp,
                        activeFillTop = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.22f),
                        activeFillBottom = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.12f),
                        activeRimTop = ClotubeStudioTokens.SoftIce.copy(alpha = (0.55f * rimBoost).coerceIn(0f, 1f)),
                        activeRimMid = ClotubeStudioTokens.CinemaCobalt.copy(alpha = (0.35f * rimBoost).coerceIn(0f, 1f)),
                        activeRimBottom = ClotubeStudioTokens.SoftIce.copy(alpha = (0.38f * rimBoost).coerceIn(0f, 1f))
                    ),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                interfaces.forEachIndexed { idx, nic ->
                    val selected = idx == selectedNicIndex
                    val nicInteraction = remember { MutableInteractionSource() }
                    val nicHovered by nicInteraction.collectIsHoveredAsState()
                    val rowShape = remember { RoundedCornerShape(10.dp) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                val pos = coords.positionInParent()
                                val sz = coords.size
                                adapterBounds.rects[idx] = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                            }
                            .clip(rowShape)
                            .background(
                                when {
                                    selected -> Color.Transparent
                                    nicHovered -> Color.White.copy(alpha = 0.08f)
                                    else -> ChatGlassPalette.NestedCardFill
                                }
                            )
                            .border(
                                width = 1.dp,
                                color = when {
                                    selected -> Color.Transparent
                                    nicHovered -> Color.White.copy(alpha = 0.18f * rimBoost)
                                    else -> Color.White.copy(alpha = 0.08f * rimBoost)
                                },
                                shape = rowShape
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = nicInteraction,
                                indication = null
                            ) { WatchPartyChatManager.selectInterfaceAddress(nic.address) }
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            nic.kind.name,
                            color = if (selected) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            nic.address,
                            color = Color.White,
                            fontSize = 11.sp,
                            style = ClotubeStudioTokens.TabularNumericStyle,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = ClotubeStudioTokens.CinemaCobalt,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    PresetChipRow(
        label = "CHAT SERVER HEAP CAP (SPILLS OLD CHATS TO DISK AT 70%)",
        options = ChatProtocolConstants.HEAP_CAP_PRESETS_MB,
        selectedValue = selectedHeapMb,
        unit = "MB",
        onSelect = {
            selectedHeapMb = it
            DesktopAppSettings.update { copy(chatHeapCapMb = it) }
        }
    )

    PresetChipRow(
        label = "TEMP MEDIA DISK QUOTA (MAX 10 MB PER FILE)",
        options = ChatProtocolConstants.MEDIA_QUOTA_PRESETS_MB,
        selectedValue = selectedQuotaMb,
        unit = "MB",
        onSelect = {
            selectedQuotaMb = it
            DesktopAppSettings.update { copy(chatMediaQuotaMb = it) }
        }
    )

    PanelInputField(
        label = "OPTIONAL ROOM PIN (4–6 DIGITS)",
        value = hostPinDraft,
        placeholder = "Leave blank for token + knock only",
        onValueChange = { hostPinDraft = ChatProtocolConstants.sanitizePin(it) }
    )

    PanelToggleRow(
        label = "Knock-to-Join Approval",
        subtitle = "Require your Approve / Reject click before friends enter",
        checked = requireApprovalDraft,
        onToggle = { requireApprovalDraft = !requireApprovalDraft }
    )
    PanelToggleRow(
        label = "Keep history on exit",
        subtitle = "Save indexed chat segments locally (stores real usernames) so you can resume later",
        checked = keepHistory,
        onToggle = {
            keepHistory = !keepHistory
            DesktopAppSettings.update { copy(chatKeepHistoryOnExit = keepHistory) }
        }
    )
    if (keepHistory) {
        PanelToggleRow(
            label = "Also keep shared media",
            subtitle = "Retain photos/videos in saved archive (uses extra disk space)",
            checked = keepMedia,
            onToggle = {
                keepMedia = !keepMedia
                DesktopAppSettings.update { copy(chatKeepMediaOnExit = keepMedia) }
            }
        )

        val unlockShape = remember { RoundedCornerShape(10.dp) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(unlockShape)
                .background(ChatGlassPalette.NestedCardFill)
                .border(1.dp, Color.White.copy(alpha = 0.10f * rimBoost), unlockShape)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "ARCHIVE UNLOCK",
                color = ClotubeStudioTokens.CinemaCobalt,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            PanelInputField(
                label = "BACKUP PASSPHRASE (OPTIONAL)",
                value = backupPassphrase,
                placeholder = "Optional — required to resume saved chat",
                isPassword = true,
                onValueChange = { backupPassphrase = it }
            )
            if (backupPassphrase.isBlank() && WatchPartyChatManager.isDpapiAvailable) {
                PanelToggleRow(
                    label = "Remember unlock key on this PC (Windows DPAPI)",
                    subtitle = "Seals key to your Windows user profile outside chat-history/. Raw archive files stay encrypted. Turn OFF for strict passphrase/recovery-key-only zero-knowledge mode.",
                    checked = rememberKeyWithDpapi,
                    onToggle = { rememberKeyWithDpapi = !rememberKeyWithDpapi }
                )
            } else if (backupPassphrase.isBlank()) {
                Text(
                    "A copyable Recovery Key will be generated when the server starts — save it to resume this chat later.",
                    color = ChatGlassPalette.StatusAmber,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        }
    }

    if (WatchPartyChatManager.hostError.isNotBlank()) {
        Text(WatchPartyChatManager.hostError, color = ChatGlassPalette.StatusRed, fontSize = 11.sp)
    }

    ChatGlassButton(
        label = if (WatchPartyChatManager.isStartingHost) "Starting Chat Server..." else "Start Chat Server",
        variant = ChatButtonVariant.STUDIO_WHITE,
        height = 40.dp,
        fontSizeSp = 12f,
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            WatchPartyChatManager.startHosting(
                roomTitle = roomTitle,
                accountUsername = accountUsername,
                nickname = nickname,
                pin = hostPinDraft,
                requireApproval = requireApprovalDraft,
                heapCapMb = selectedHeapMb,
                mediaQuotaMb = selectedQuotaMb,
                keepHistoryOnExit = keepHistory,
                keepMediaOnExit = keepMedia,
                backupPassphrase = backupPassphrase,
                rememberKeyWithDpapi = rememberKeyWithDpapi,
                onStartResult = { ok ->
                    if (ok) WatchPartyChatManager.openDrawer()
                }
            )
        }
    )

    ChatSavedArchivesList(accountUsername, nickname, hostPinDraft, requireApprovalDraft, selectedHeapMb, selectedQuotaMb)
}

@Composable
private fun ChatSavedArchivesList(
    accountUsername: String,
    nickname: String,
    hostPinDraft: String,
    requireApprovalDraft: Boolean,
    selectedHeapMb: Int,
    selectedQuotaMb: Int
) {
    val archives = WatchPartyChatManager.savedArchives
    if (archives.isEmpty()) return
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    var unlockingArchiveId by remember { mutableStateOf<String?>(null) }
    var unlockSecretDraft by remember { mutableStateOf("") }
    HorizontalDivider(color = ChatGlassPalette.Divider)
    Text(
        "SAVED CHAT ARCHIVES",
        color = ClotubeStudioTokens.TextMuted,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp
    )
    archives.take(5).forEach { archive ->
        val shape = remember { RoundedCornerShape(10.dp) }
        val isLegacy = archive.isLegacyUnrecoverable
        val canAutoUnlock = !isLegacy && WatchPartyChatManager.canAutoUnlockArchive(archive)
        val isPromptOpen = unlockingArchiveId == archive.roomArchiveId

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (isLegacy) Color(0x18FBBF24) else ChatGlassPalette.NestedCardFill)
                .border(
                    width = 1.dp,
                    brush = if (isLegacy) {
                        SolidColor(Color(0x44FBBF24))
                    } else {
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.13f * rimBoost),
                                Color.White.copy(alpha = 0.04f * rimBoost),
                                ClotubeStudioTokens.SoftIce.copy(alpha = 0.08f * rimBoost)
                            )
                        )
                    },
                    shape = shape
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (isLegacy) Icons.Rounded.Lock else Icons.Rounded.History,
                    contentDescription = null,
                    tint = if (isLegacy) ChatGlassPalette.StatusAmber else ClotubeStudioTokens.CinemaCobalt,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        archive.roomTitle,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${archive.totalMessages} msgs • ${formatChatBytes(archive.diskBytes)}" + when {
                            isLegacy -> " • Legacy"
                            canAutoUnlock -> " • Auto-unlock"
                            archive.keyMode == "PASSPHRASE" -> " • Passphrase"
                            else -> " • Recovery key"
                        },
                        color = if (isLegacy) ChatGlassPalette.StatusAmber else ClotubeStudioTokens.TextMuted,
                        fontSize = 10.sp,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }
                if (!isLegacy) {
                    ChatGlassButton(
                        label = "Resume",
                        variant = ChatButtonVariant.GLASS,
                        height = 26.dp,
                        cornerRadius = 7.dp,
                        horizontalPadding = 8.dp,
                        fontSizeSp = 10f,
                        leadingContent = {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = ClotubeStudioTokens.SoftIce,
                                modifier = Modifier.size(12.dp)
                            )
                        },
                        onClick = {
                            WatchPartyChatManager.clearResumeUnlockError()
                            if (canAutoUnlock) {
                                WatchPartyChatManager.startHosting(
                                    roomTitle = archive.roomTitle,
                                    accountUsername = accountUsername,
                                    nickname = nickname,
                                    pin = hostPinDraft,
                                    requireApproval = requireApprovalDraft,
                                    heapCapMb = selectedHeapMb,
                                    mediaQuotaMb = selectedQuotaMb,
                                    keepHistoryOnExit = true,
                                    keepMediaOnExit = archive.keepMedia,
                                    resumeRoomArchiveId = archive.roomArchiveId,
                                    onStartResult = { ok ->
                                        if (ok) WatchPartyChatManager.openDrawer()
                                    }
                                )
                            } else {
                                unlockingArchiveId = if (isPromptOpen) null else archive.roomArchiveId
                                unlockSecretDraft = ""
                            }
                        }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Delete Archive",
                        tint = ChatGlassPalette.StatusRed,
                        modifier = Modifier
                            .size(16.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                if (isPromptOpen) unlockingArchiveId = null
                                WatchPartyChatManager.deleteSavedArchive(archive.roomArchiveId)
                            }
                    )
                }
            }

            if (isLegacy) {
                Text(
                    "Legacy encrypted archive (original key was wiped on close — cannot be decrypted)",
                    color = ChatGlassPalette.StatusAmber,
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    ChatGlassButton(
                        label = "Start Fresh Room",
                        variant = ChatButtonVariant.GLASS,
                        height = 26.dp,
                        cornerRadius = 7.dp,
                        horizontalPadding = 8.dp,
                        fontSizeSp = 10f,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            WatchPartyChatManager.startHosting(
                                roomTitle = archive.roomTitle,
                                accountUsername = accountUsername,
                                nickname = nickname,
                                pin = hostPinDraft,
                                requireApproval = requireApprovalDraft,
                                heapCapMb = selectedHeapMb,
                                mediaQuotaMb = selectedQuotaMb,
                                keepHistoryOnExit = DesktopAppSettings.state.chatKeepHistoryOnExit,
                                keepMediaOnExit = DesktopAppSettings.state.chatKeepMediaOnExit,
                                rememberKeyWithDpapi = WatchPartyChatManager.isDpapiAvailable,
                                onStartResult = { ok ->
                                    if (ok) WatchPartyChatManager.openDrawer()
                                }
                            )
                        }
                    )
                    ChatGlassButton(
                        label = "Delete Archive",
                        variant = ChatButtonVariant.DESTRUCTIVE_SOFT,
                        height = 26.dp,
                        cornerRadius = 7.dp,
                        horizontalPadding = 8.dp,
                        fontSizeSp = 10f,
                        modifier = Modifier.weight(1f),
                        onClick = { WatchPartyChatManager.deleteSavedArchive(archive.roomArchiveId) }
                    )
                }
            } else if (isPromptOpen) {
                PanelInputField(
                    label = "BACKUP PASSPHRASE / RECOVERY KEY",
                    value = unlockSecretDraft,
                    placeholder = "Enter passphrase or recovery key",
                    isPassword = true,
                    onValueChange = {
                        unlockSecretDraft = it
                        WatchPartyChatManager.clearResumeUnlockError()
                    }
                )
                if (WatchPartyChatManager.resumeUnlockError.isNotBlank()) {
                    Text(
                        WatchPartyChatManager.resumeUnlockError,
                        color = ChatGlassPalette.StatusRed,
                        fontSize = 10.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    ChatGlassButton(
                        label = "Unlock & Resume",
                        variant = ChatButtonVariant.COBALT,
                        height = 28.dp,
                        cornerRadius = 7.dp,
                        horizontalPadding = 10.dp,
                        fontSizeSp = 10f,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            WatchPartyChatManager.startHosting(
                                roomTitle = archive.roomTitle,
                                accountUsername = accountUsername,
                                nickname = nickname,
                                pin = hostPinDraft,
                                requireApproval = requireApprovalDraft,
                                heapCapMb = selectedHeapMb,
                                mediaQuotaMb = selectedQuotaMb,
                                keepHistoryOnExit = true,
                                keepMediaOnExit = archive.keepMedia,
                                resumeRoomArchiveId = archive.roomArchiveId,
                                resumeSecretInput = unlockSecretDraft,
                                onStartResult = { ok ->
                                    if (ok) {
                                        unlockingArchiveId = null
                                        unlockSecretDraft = ""
                                        WatchPartyChatManager.openDrawer()
                                    }
                                }
                            )
                        }
                    )
                    ChatGlassButton(
                        label = "Cancel",
                        variant = ChatButtonVariant.GLASS,
                        height = 28.dp,
                        cornerRadius = 7.dp,
                        horizontalPadding = 10.dp,
                        fontSizeSp = 10f,
                        onClick = {
                            unlockingArchiveId = null
                            unlockSecretDraft = ""
                            WatchPartyChatManager.clearResumeUnlockError()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatActiveHostDashboard() {
    val settings = DesktopAppSettings.state
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    var hostPinDraft by remember(WatchPartyChatManager.hostPin) { mutableStateOf(WatchPartyChatManager.hostPin) }
    var copiedInvite by remember { mutableStateOf(false) }
    val stats = WatchPartyChatManager.heapStats
    val inviteUrl = WatchPartyChatManager.hostInviteUrl
    val cardShape = remember { RoundedCornerShape(12.dp) }
    val cardRim = remember(rimBoost) {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.14f * rimBoost),
                Color.White.copy(alpha = 0.04f * rimBoost),
                ClotubeStudioTokens.SoftIce.copy(alpha = 0.09f * rimBoost)
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(ChatGlassPalette.NestedCardFill)
            .border(1.dp, cardRim, cardShape)
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "CHAT INVITE LINK (SEPARATE FROM VIDEO LINK)",
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.7.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = inviteUrl,
                color = ClotubeStudioTokens.SoftIce,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            ChatGlassButton(
                label = if (copiedInvite) "Copied" else "Copy",
                variant = ChatButtonVariant.STUDIO_WHITE,
                height = 26.dp,
                cornerRadius = 7.dp,
                horizontalPadding = 9.dp,
                fontSizeSp = 10f,
                leadingContent = {
                    Icon(
                        if (copiedInvite) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.StudioWhiteInk,
                        modifier = Modifier.size(12.dp)
                    )
                },
                onClick = {
                    try {
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(inviteUrl), null)
                        copiedInvite = true
                    } catch (_: Exception) {
                    }
                }
            )
        }
    }

    val recoveryKey = WatchPartyChatManager.lastGeneratedRecoveryKey
    if (recoveryKey.isNotBlank()) {
        var copiedRecovery by remember(recoveryKey) { mutableStateOf(false) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(Color(0x18FBBF24))
                .border(1.dp, Color(0x44FBBF24), cardShape)
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                "ARCHIVE RECOVERY KEY (SAVE TO RESUME WITHOUT DPAPI)",
                color = ChatGlassPalette.StatusAmber,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = recoveryKey,
                    color = Color.White,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = ClotubeStudioTokens.TabularNumericStyle,
                    modifier = Modifier.weight(1f)
                )
                ChatGlassButton(
                    label = if (copiedRecovery) "Copied" else "Copy",
                    variant = ChatButtonVariant.GLASS,
                    height = 24.dp,
                    cornerRadius = 6.dp,
                    horizontalPadding = 8.dp,
                    fontSizeSp = 9.5f,
                    onClick = {
                        try {
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(recoveryKey), null)
                            copiedRecovery = true
                        } catch (_: Exception) {}
                    }
                )
            }
        }
    }

    // Drive the progress bar from actual Chat Data Size (not JDK 21's ~15-25 MB baseline process heap).
    val ratio = (stats.hotEstimatedBytes.toFloat() / maxOf(1L, stats.maxBytes).toFloat()).coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(ChatGlassPalette.NestedCardFill)
            .border(1.dp, cardRim, cardShape)
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("CHAT DATA SIZE & SPILLOVER", color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                "${formatChatBytes(stats.hotEstimatedBytes)} / ${stats.capMb} MB",
                color = if (stats.backpressureActive) ChatGlassPalette.StatusAmber else Color.White,
                fontSize = 10.sp,
                style = ClotubeStudioTokens.TabularNumericStyle
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.08f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(ratio)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        when {
                            ratio >= 0.85f -> ChatGlassPalette.StatusRed
                            ratio >= 0.70f -> ChatGlassPalette.StatusAmber
                            else -> ClotubeStudioTokens.CinemaCobalt
                        }
                    )
            )
        }
        Text(
            "JVM Heap: ${formatChatBytes(stats.usedBytes)} • Hot: ${stats.hotRecordCount} msgs • Spilled: ${stats.spilledSegmentCount} seg (${formatChatBytes(stats.spilledDiskBytes)}) • Media: ${formatChatBytes(stats.mediaDiskBytes)} / ${stats.mediaQuotaMb} MB",
            color = ClotubeStudioTokens.TextSecondary,
            fontSize = 10.sp,
            style = ClotubeStudioTokens.TabularNumericStyle
        )
    }

    ChatPendingKnocksSection()

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(modifier = Modifier.weight(1f)) {
            PanelInputField(
                label = "LIVE ROOM PIN",
                value = hostPinDraft,
                placeholder = "Blank = off",
                onValueChange = { hostPinDraft = ChatProtocolConstants.sanitizePin(it) }
            )
        }
        ChatGlassButton(
            label = "Apply",
            variant = ChatButtonVariant.COBALT,
            height = 34.dp,
            cornerRadius = 9.dp,
            horizontalPadding = 12.dp,
            fontSizeSp = 11f,
            modifier = Modifier.padding(top = 14.dp),
            leadingContent = {
                Icon(Icons.Rounded.Lock, contentDescription = "Apply PIN", tint = Color.White, modifier = Modifier.size(13.dp))
            },
            onClick = { WatchPartyChatManager.updateHostPin(hostPinDraft) }
        )
    }
    PanelToggleRow(
        label = "Knock-to-Join Approval",
        subtitle = "Approve new participants before they enter",
        checked = WatchPartyChatManager.requireApproval,
        onToggle = { WatchPartyChatManager.updateRequireApproval(!WatchPartyChatManager.requireApproval) }
    )
    PanelToggleRow(
        label = "Keep history on exit",
        subtitle = "Flush remaining hot messages to disk on close",
        checked = settings.chatKeepHistoryOnExit,
        onToggle = { WatchPartyChatManager.updateKeepHistoryOnExit(!settings.chatKeepHistoryOnExit) }
    )

    ChatParticipantsAndAlertsSection()

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ChatGlassButton(
            label = "Clear Media Cache",
            variant = ChatButtonVariant.GLASS,
            height = 36.dp,
            fontSizeSp = 11f,
            modifier = Modifier.weight(1f),
            onClick = { WatchPartyChatManager.clearHostMedia() }
        )
        ChatGlassButton(
            label = "Stop Chat Server",
            variant = ChatButtonVariant.DESTRUCTIVE_SOFT,
            height = 36.dp,
            fontSizeSp = 11f,
            modifier = Modifier.weight(1f),
            onClick = { WatchPartyChatManager.stopHosting() }
        )
    }
}

@Composable
private fun ChatPendingKnocksSection() {
    val knocks = WatchPartyChatManager.pendingKnocks
    if (knocks.isEmpty()) return
    Text(
        "WAITING TO JOIN (${knocks.size})",
        color = ChatGlassPalette.StatusAmber,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        style = ClotubeStudioTokens.TabularNumericStyle
    )
    knocks.forEach { knock ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x18FBBF24))
                .border(1.dp, Color(0x44FBBF24), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(knock.displayName, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("${knock.accountUsername} • ${knock.remoteIp}", color = ClotubeStudioTokens.TextSecondary, fontSize = 10.sp)
            }
            ChatGlassButton(
                label = "Approve",
                variant = ChatButtonVariant.EMERALD,
                height = 26.dp,
                cornerRadius = 7.dp,
                horizontalPadding = 9.dp,
                fontSizeSp = 10f,
                onClick = { WatchPartyChatManager.approveKnock(knock.knockId) }
            )
            Spacer(modifier = Modifier.width(6.dp))
            ChatGlassButton(
                label = "Reject",
                variant = ChatButtonVariant.DESTRUCTIVE_SOFT,
                height = 26.dp,
                cornerRadius = 7.dp,
                horizontalPadding = 9.dp,
                fontSizeSp = 10f,
                onClick = { WatchPartyChatManager.rejectKnock(knock.knockId) }
            )
        }
    }
}

@Composable
private fun ChatParticipantsAndAlertsSection() {
    val peers = WatchPartyChatManager.participants
    val eligibleIds by WatchPartyChatManager.eligibleTransferPeerIds.collectAsState()
    val transferState by WatchPartyChatManager.activeTransferState.collectAsState()
    val transferBusy by WatchPartyChatManager.isTransferInProgress.collectAsState()
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    var confirmingPeerId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(transferBusy) {
        if (transferBusy) confirmingPeerId = null
    }

    ChatTransferStatusBanner(transferState = transferState, isBusy = transferBusy)

    Text(
        "PARTICIPANTS (${peers.size})",
        color = ClotubeStudioTokens.TextMuted,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        style = ClotubeStudioTokens.TabularNumericStyle
    )
    peers.forEach { p ->
        val rowShape = remember { RoundedCornerShape(10.dp) }
        val isEligible = !p.isHost && p.peerId != WatchPartyChatManager.myPeerId && p.peerId in eligibleIds
        val isConfirming = confirmingPeerId == p.peerId
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .background(ChatGlassPalette.NestedCardFill)
                .border(1.dp, Color.White.copy(alpha = 0.08f * rimBoost), rowShape)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(p.displayName, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        if (p.isHost) {
                            Text("HOST", color = ClotubeStudioTokens.CinemaCobalt, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        if (p.isMuted) {
                            Text("MUTED", color = ChatGlassPalette.StatusAmber, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text("${p.accountUsername} • ${p.remoteIp}", color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp)
                }
                if (isEligible && !transferBusy) {
                    ChatTransferHostPillButton(
                        active = isConfirming,
                        onClick = { confirmingPeerId = if (isConfirming) null else p.peerId }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                if (!p.isHost) {
                    Icon(
                        imageVector = if (p.isMuted) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                        contentDescription = "Mute/Unmute",
                        tint = if (p.isMuted) ChatGlassPalette.StatusAmber else ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(16.dp).pointerHoverIcon(PointerIcon.Hand).clickable {
                            WatchPartyChatManager.toggleMutePeer(p.peerId, p.isMuted)
                        }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Rounded.PersonOff,
                        contentDescription = "Kick",
                        tint = ChatGlassPalette.StatusRed,
                        modifier = Modifier.size(16.dp).pointerHoverIcon(PointerIcon.Hand).clickable {
                            WatchPartyChatManager.kickPeer(p.peerId)
                        }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Rounded.Block,
                        contentDescription = "Ban IP",
                        tint = ChatGlassPalette.StatusRed,
                        modifier = Modifier.size(15.dp).pointerHoverIcon(PointerIcon.Hand).clickable {
                            WatchPartyChatManager.banIp(p.remoteIp)
                        }
                    )
                }
            }
            if (isConfirming && isEligible && !transferBusy) {
                ChatTransferConfirmRow(
                    targetDisplayName = p.displayName.ifBlank { "Member" },
                    onTransferStay = {
                        confirmingPeerId = null
                        WatchPartyChatManager.initiateHostTransfer(p.peerId, leaveAfterTransfer = false)
                    },
                    onTransferAndLeave = {
                        confirmingPeerId = null
                        WatchPartyChatManager.initiateHostTransfer(p.peerId, leaveAfterTransfer = true)
                    },
                    onCancel = { confirmingPeerId = null }
                )
            }
        }
    }

    val alerts = WatchPartyChatManager.securityAlerts
    if (alerts.isNotEmpty()) {
        Text("SECURITY LOG", color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
        val logShape = remember { RoundedCornerShape(10.dp) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(logShape)
                .background(ChatGlassPalette.TrackFill)
                .border(1.dp, Color.White.copy(alpha = 0.08f * rimBoost), logShape)
                .padding(9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            alerts.take(6).forEach { a ->
                val color = when (a.severity) {
                    "BLOCK" -> ChatGlassPalette.StatusRed
                    "WARN" -> ChatGlassPalette.StatusAmber
                    else -> ClotubeStudioTokens.TextSecondary
                }
                Text(
                    "[${fmt.format(Date(a.timestampMs))}] ${a.message}",
                    color = color,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = ClotubeStudioTokens.TabularNumericStyle
                )
            }
        }
    }
}

@Composable
private fun PanelTabPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val shape = remember { RoundedCornerShape(9.dp) }

    Box(
        modifier = modifier
            .height(32.dp)
            .clip(shape)
            // Instant hover highlight (zero animation delay); active glass fill is drawn by chatSlidingActiveGlass
            .background(if (!selected && isHovered) Color.White.copy(alpha = 0.075f) else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (!selected && isHovered) Color.White.copy(alpha = 0.16f * rimBoost) else Color.Transparent,
                shape = shape
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = when {
                selected -> Color.White
                isHovered -> Color(0xFFE2E8F0)
                else -> ClotubeStudioTokens.TextSecondary
            },
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun PanelInputField(
    label: String,
    value: String,
    placeholder: String,
    isPassword: Boolean = false,
    onValueChange: (String) -> Unit
) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    var isFocused by remember { mutableStateOf(false) }
    val focusProgress by animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FluidMotionKit.CinemaDecel),
        label = "chat_input_focus_rim"
    )
    val shape = remember { RoundedCornerShape(10.dp) }
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            lerp(Color.White.copy(alpha = 0.14f * rimBoost), ChatGlassPalette.CobaltStart, focusProgress),
            lerp(Color.White.copy(alpha = 0.06f * rimBoost), ClotubeStudioTokens.CinemaCobalt, focusProgress),
            lerp(ClotubeStudioTokens.SoftIce.copy(alpha = 0.08f * rimBoost), ClotubeStudioTokens.SoftIce, focusProgress)
        )
    )

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(35.dp)
                .clip(shape)
                .background(ChatGlassPalette.TrackFill)
                .border(
                    width = (1f + 0.25f * focusProgress).dp,
                    brush = borderBrush,
                    shape = shape
                )
                .padding(horizontal = 11.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(placeholder, color = ClotubeStudioTokens.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = TextStyle(
                    color = Color.White,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum"
                ),
                cursorBrush = SolidColor(ClotubeStudioTokens.SoftIce),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged {
                        isFocused = it.isFocused
                        WatchPartyChatManager.isComposerFocused = it.isFocused
                    }
            )
        }
    }
}

@Composable
private fun PresetChipRow(
    label: String,
    options: List<Int>,
    selectedValue: Int,
    unit: String,
    onSelect: (Int) -> Unit
) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val bounds = remember { ChatSlidingBounds() }
    val selectedIndex = options.indexOf(selectedValue)
    val trackShape = remember { RoundedCornerShape(10.dp) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(trackShape)
                .background(ChatGlassPalette.TrackFill)
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.12f * rimBoost),
                            Color.White.copy(alpha = 0.04f * rimBoost),
                            ClotubeStudioTokens.SoftIce.copy(alpha = 0.08f * rimBoost)
                        )
                    ),
                    shape = trackShape
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp)
                    .chatSlidingActiveGlass(
                        bounds = bounds,
                        selectedIndex = selectedIndex,
                        cornerRadius = 7.dp,
                        activeFillTop = Color.White.copy(alpha = 0.17f),
                        activeFillBottom = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.14f),
                        activeRimTop = Color.White.copy(alpha = (0.40f * rimBoost).coerceIn(0f, 1f)),
                        activeRimMid = Color.White.copy(alpha = (0.12f * rimBoost).coerceIn(0f, 1f)),
                        activeRimBottom = ClotubeStudioTokens.SoftIce.copy(alpha = (0.28f * rimBoost).coerceIn(0f, 1f))
                    ),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                options.forEachIndexed { idx, value ->
                    val selected = idx == selectedIndex
                    val chipInteraction = remember { MutableInteractionSource() }
                    val isHovered by chipInteraction.collectIsHoveredAsState()
                    val chipShape = remember { RoundedCornerShape(7.dp) }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(27.dp)
                            .onGloballyPositioned { coords ->
                                val pos = coords.positionInParent()
                                val sz = coords.size
                                bounds.rects[idx] = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                            }
                            .clip(chipShape)
                            // Instant hover highlight (no animation trail); active pill slides smoothly on click
                            .background(if (!selected && isHovered) Color.White.copy(alpha = 0.075f) else Color.Transparent)
                            .border(
                                width = 1.dp,
                                color = if (!selected && isHovered) Color.White.copy(alpha = 0.16f * rimBoost) else Color.Transparent,
                                shape = chipShape
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = chipInteraction,
                                indication = null
                            ) { onSelect(value) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "$value$unit",
                            color = when {
                                selected -> Color.White
                                isHovered -> Color(0xFFE2E8F0)
                                else -> ClotubeStudioTokens.TextSecondary
                            },
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            style = ClotubeStudioTokens.TabularNumericStyle,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelToggleRow(label: String, subtitle: String, checked: Boolean, onToggle: () -> Unit) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val shape = remember { RoundedCornerShape(10.dp) }

    val thumbProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "chat_toggle_thumb"
    )
    val thumbScaleX by animateFloatAsState(
        targetValue = if (pressed) 1.16f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "chat_toggle_scale_x"
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.10f),
        animationSpec = tween(180, easing = FluidMotionKit.CinemaDecel),
        label = "chat_toggle_track"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (hovered) Color.White.copy(alpha = 0.065f) else ChatGlassPalette.NestedCardFill)
            .border(
                width = 1.dp,
                color = if (hovered) Color.White.copy(alpha = 0.16f * rimBoost) else Color.White.copy(alpha = 0.08f * rimBoost),
                shape = shape
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onToggle
            )
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = ClotubeStudioTokens.TextMuted, fontSize = 10.sp, lineHeight = 13.sp)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(ChatGlassPalette.GlassBase.copy(alpha = 0.65f))
                .background(trackColor)
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = (if (checked) 0.42f else 0.20f) * rimBoost),
                            if (checked) ClotubeStudioTokens.SoftIce.copy(alpha = 0.30f * rimBoost) else Color.White.copy(alpha = 0.06f * rimBoost)
                        )
                    ),
                    shape = RoundedCornerShape(999.dp)
                ),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.5.dp)
                    .size(15.dp)
                    .graphicsLayer {
                        translationX = thumbProgress * 18.dp.toPx()
                        scaleX = thumbScaleX
                    }
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFE8EEF8))))
            )
        }
    }
}

@Composable
private fun ChatTransferHostPillButton(
    active: Boolean,
    onClick: () -> Unit
) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = remember { RoundedCornerShape(999.dp) }
    val bg = when {
        active -> ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.24f)
        hovered -> Color.White.copy(alpha = 0.14f)
        else -> Color.White.copy(alpha = 0.08f)
    }
    val rim = when {
        active -> ClotubeStudioTokens.CinemaCobalt.copy(alpha = (0.55f * rimBoost).coerceIn(0f, 1f))
        hovered -> ClotubeStudioTokens.SoftIce.copy(alpha = (0.34f * rimBoost).coerceIn(0f, 1f))
        else -> Color.White.copy(alpha = (0.14f * rimBoost).coerceIn(0f, 1f))
    }
    Row(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(0.75.dp, rim, shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.SwapHoriz,
            contentDescription = "Transfer Host",
            tint = if (active) Color(0xFFBFDBFE) else ClotubeStudioTokens.SoftIce,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = "Transfer Host",
            color = if (active) Color.White else ClotubeStudioTokens.SoftIce,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun ChatTransferConfirmRow(
    targetDisplayName: String,
    onTransferStay: () -> Unit,
    onTransferAndLeave: () -> Unit,
    onCancel: () -> Unit
) {
    val shape = remember { RoundedCornerShape(8.dp) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ChatGlassPalette.TrackFill)
            .border(0.75.dp, Color.White.copy(alpha = 0.12f), shape)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Hand off chat server to $targetDisplayName?",
            color = ClotubeStudioTokens.SoftIce,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ChatGlassButton(
                label = "Transfer",
                onClick = onTransferStay,
                variant = ChatButtonVariant.COBALT,
                height = 30.dp,
                fontSizeSp = 10f,
                modifier = Modifier.weight(1f)
            )
            ChatGlassButton(
                label = "Transfer & Leave",
                onClick = onTransferAndLeave,
                variant = ChatButtonVariant.DESTRUCTIVE_SOFT,
                height = 30.dp,
                fontSizeSp = 10f,
                modifier = Modifier.weight(1.25f)
            )
            ChatGlassButton(
                label = "Cancel",
                onClick = onCancel,
                height = 30.dp,
                fontSizeSp = 10f
            )
        }
    }
}

@Composable
private fun ChatTransferStatusBanner(
    transferState: WatchPartyChatManager.ActiveTransferState,
    isBusy: Boolean
) {
    if (transferState.phase == WatchPartyChatManager.TransferPhase.IDLE) return
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val isFailed = transferState.phase == WatchPartyChatManager.TransferPhase.FAILED
    val isDone = transferState.phase == WatchPartyChatManager.TransferPhase.COMPLETED
    val isCancellable = transferState.phase == WatchPartyChatManager.TransferPhase.OFFERING ||
        transferState.phase == WatchPartyChatManager.TransferPhase.SYNCING ||
        transferState.phase == WatchPartyChatManager.TransferPhase.PROBING

    val targetLabel = transferState.targetDisplayName.ifBlank { "Member" }
    val statusText = when (transferState.phase) {
        WatchPartyChatManager.TransferPhase.OFFERING -> "Waiting for $targetLabel..."
        WatchPartyChatManager.TransferPhase.SYNCING -> "Syncing history & media..."
        WatchPartyChatManager.TransferPhase.PROBING -> "Checking reachability..."
        WatchPartyChatManager.TransferPhase.COMMITTING -> "Switching host..."
        WatchPartyChatManager.TransferPhase.COMPLETED -> transferState.progressLabel.ifBlank { "Chat host transferred to $targetLabel" }
        WatchPartyChatManager.TransferPhase.FAILED -> {
            val detail = transferState.errorMessage?.takeIf { it.isNotBlank() }
            if (WatchPartyChatManager.isHosting) {
                detail?.let { "$it — you are still hosting." } ?: "Transfer cancelled — you are still hosting."
            } else {
                detail ?: "Transfer cancelled."
            }
        }
        WatchPartyChatManager.TransferPhase.IDLE -> ""
    }

    val accent = when {
        isFailed -> ChatGlassPalette.StatusAmber
        isDone -> ChatGlassPalette.StatusGreen
        else -> ClotubeStudioTokens.CinemaCobalt
    }
    val shape = remember { RoundedCornerShape(10.dp) }
    val targetProgress = when {
        transferState.totalBytes > 0L && transferState.bytesTransferred > 0L ->
            (transferState.bytesTransferred.toFloat() / transferState.totalBytes.toFloat()).coerceIn(0.08f, 1f)
        transferState.phase == WatchPartyChatManager.TransferPhase.OFFERING -> 0.20f
        transferState.phase == WatchPartyChatManager.TransferPhase.SYNCING -> 0.50f
        transferState.phase == WatchPartyChatManager.TransferPhase.PROBING -> 0.78f
        transferState.phase == WatchPartyChatManager.TransferPhase.COMMITTING -> 0.94f
        isDone -> 1f
        else -> 0f
    }
    val animProgress = remember { Animatable(targetProgress) }
    LaunchedEffect(targetProgress) {
        animProgress.animateTo(targetProgress, tween(durationMillis = 260, easing = FluidMotionKit.CinemaDecel))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(accent.copy(alpha = 0.13f))
            .border(0.75.dp, accent.copy(alpha = (0.36f * rimBoost).coerceIn(0f, 1f)), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.SwapHoriz,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = statusText,
                    color = if (isFailed) Color(0xFFFDE68A) else Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isFailed && transferState.totalBytes > 0L) {
                    Text(
                        text = "${formatChatBytes(transferState.bytesTransferred)} / ${formatChatBytes(transferState.totalBytes)}",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 9.5.sp,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }
            }
            if (isCancellable && isBusy && WatchPartyChatManager.isHosting) {
                ChatGlassButton(
                    label = "Cancel",
                    onClick = { WatchPartyChatManager.cancelOutgoingTransfer("Transfer cancelled") }
                )
            }
        }
        if (!isFailed && !isDone) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.10f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animProgress.value.coerceIn(0f, 1f))
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accent)
                )
            }
        }
    }
}

@Composable
private fun IncomingTransferConsentModal(
    offer: WatchPartyChatManager.IncomingTransferOfferState?,
    modifier: Modifier = Modifier
) {
    var retainedOffer by remember { mutableStateOf<WatchPartyChatManager.IncomingTransferOfferState?>(null) }
    val alphaAnim = remember { Animatable(0f) }
    val scaleAnim = remember { Animatable(0.95f) }

    LaunchedEffect(offer) {
        if (offer != null) {
            retainedOffer = offer
            launch { alphaAnim.animateTo(1f, tween(210, easing = FluidMotionKit.CinemaDecel)) }
            launch { scaleAnim.animateTo(1f, FluidMotionKit.SilkSpring) }
        } else if (retainedOffer != null) {
            launch { alphaAnim.animateTo(0f, tween(160, easing = FastOutLinearInEasing)) }
            scaleAnim.animateTo(0.96f, tween(160, easing = FastOutLinearInEasing))
            retainedOffer = null
        }
    }

    val activeOffer = offer ?: retainedOffer ?: return
    val isVisible = offer != null

    DisposableEffect(isVisible, activeOffer.offerId) {
        if (!isVisible) return@DisposableEffect onDispose {}
        val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val dispatcher = KeyEventDispatcher { evt ->
            if (evt.id == AwtKeyEvent.KEY_PRESSED && evt.keyCode == AwtKeyEvent.VK_ESCAPE) {
                WatchPartyChatManager.declineIncomingTransfer("declined_by_user")
                true
            } else {
                false
            }
        }
        manager.addKeyEventDispatcher(dispatcher)
        onDispose { manager.removeKeyEventDispatcher(dispatcher) }
    }

    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val glassAlpha = LocalAmbientGlassConfig.current.glassAlpha
    val modalShape = remember { RoundedCornerShape(18.dp) }
    var selectedAddress by remember(activeOffer.offerId) {
        mutableStateOf(activeOffer.selectableInterfaces.firstOrNull()?.address.orEmpty())
    }
    val hasValidAdapter = selectedAddress.isNotBlank() &&
        activeOffer.selectableInterfaces.any { it.address == selectedAddress }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = alphaAnim.value }
            .clickable(enabled = isVisible) { WatchPartyChatManager.declineIncomingTransfer("dismissed") },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(440.dp)
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                }
                .shadow(28.dp, modalShape, ambientColor = Color.Black.copy(alpha = 0.65f), spotColor = Color.Black.copy(alpha = 0.65f))
                .clip(modalShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF161C2B).copy(alpha = (0.94f * glassAlpha).coerceIn(0.80f, 0.98f)),
                            Color(0xFF0D111C).copy(alpha = (0.96f * glassAlpha).coerceIn(0.84f, 0.99f))
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = (0.34f * rimBoost).coerceIn(0f, 0.65f)),
                            Color.White.copy(alpha = (0.14f * rimBoost).coerceIn(0f, 0.40f)),
                            ClotubeStudioTokens.SoftIce.copy(alpha = (0.24f * rimBoost).coerceIn(0f, 0.50f))
                        )
                    ),
                    shape = modalShape
                )
                .clickable(enabled = false) {}
                .padding(20.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.18f))
                            .border(0.75.dp, ClotubeStudioTokens.SoftIce.copy(alpha = (0.35f * rimBoost).coerceIn(0f, 0.8f)), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SwapHoriz,
                            contentDescription = null,
                            tint = Color(0xFFBFDBFE),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Accept Chat Host Role?",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${activeOffer.fromDisplayName} wants to transfer the chat server to your PC.",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }

                // Size & quota readout card (tabular numerals)
                val cardShape = remember { RoundedCornerShape(12.dp) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(ChatGlassPalette.NestedCardFill)
                        .border(0.75.dp, Color.White.copy(alpha = (0.09f * rimBoost).coerceIn(0f, 0.35f)), cardShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TransferReadoutRow(
                        label = "Chat Data Size",
                        value = "${activeOffer.messageCount} msgs • ${formatChatBytes(activeOffer.chatDataBytes)}"
                    )
                    TransferReadoutRow(
                        label = "Media Size",
                        value = "${activeOffer.mediaCount} files • ${formatChatBytes(activeOffer.mediaBytes)}"
                    )
                    HorizontalDivider(color = ChatGlassPalette.Divider)
                    TransferReadoutRow(
                        label = "Your Heap Cap",
                        value = "${activeOffer.localHeapCapMb} MB"
                    )
                    TransferReadoutRow(
                        label = "Your Media Quota",
                        value = "${activeOffer.localMediaQuotaMb} MB"
                    )
                }

                if (activeOffer.willDropMediaForQuota && activeOffer.droppedMediaBytes > 0L) {
                    val warnShape = remember { RoundedCornerShape(10.dp) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(warnShape)
                            .background(ChatGlassPalette.StatusAmber.copy(alpha = 0.14f))
                            .border(0.75.dp, ChatGlassPalette.StatusAmber.copy(alpha = 0.42f), warnShape)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = ChatGlassPalette.StatusAmber,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Oldest media (~${formatChatBytes(activeOffer.droppedMediaBytes)}) will be skipped by LRU to fit your ${activeOffer.localMediaQuotaMb} MB quota.",
                            color = Color(0xFFFDE68A),
                            fontSize = 10.sp,
                            lineHeight = 13.5.sp,
                            style = ClotubeStudioTokens.TabularNumericStyle,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                IncomingTransferAdapterPicker(
                    interfaces = activeOffer.selectableInterfaces,
                    selectedAddress = selectedAddress,
                    onSelect = { selectedAddress = it }
                )

                Text(
                    text = "Movie playback & sync stay uninterrupted.",
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 10.5.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChatGlassButton(
                        label = "Decline",
                        onClick = { WatchPartyChatManager.declineIncomingTransfer("declined_by_user") },
                        variant = ChatButtonVariant.DESTRUCTIVE_SOFT,
                        modifier = Modifier.weight(1f)
                    )
                    ChatGlassButton(
                        label = "Accept & Host",
                        onClick = {
                            if (hasValidAdapter) {
                                WatchPartyChatManager.acceptIncomingTransfer(selectedAddress)
                            }
                        },
                        variant = ChatButtonVariant.STUDIO_WHITE,
                        modifier = Modifier
                            .weight(1.25f)
                            .graphicsLayer { alpha = if (hasValidAdapter) 1f else 0.45f }
                    )
                }
            }
        }
    }
}

@Composable
private fun TransferReadoutRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = ClotubeStudioTokens.TextMuted, fontSize = 10.5.sp)
        Text(
            value,
            color = Color.White,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            style = ClotubeStudioTokens.TabularNumericStyle
        )
    }
}

@Composable
private fun IncomingTransferAdapterPicker(
    interfaces: List<com.clotube.desktop.media.LanShareServer.LanInterface>,
    selectedAddress: String,
    onSelect: (String) -> Unit
) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            "BIND ADAPTER (PRIVATE LAN / TAILSCALE)",
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.7.sp
        )
        if (interfaces.isEmpty()) {
            Text(
                "No private LAN or Tailscale adapter detected — connect Wi-Fi, Ethernet, or Tailscale to host.",
                color = ChatGlassPalette.StatusAmber,
                fontSize = 10.5.sp,
                lineHeight = 14.sp
            )
        } else {
            val adapterBounds = remember { ChatSlidingBounds() }
            val selectedIdx = interfaces.indexOfFirst { it.address == selectedAddress }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .chatSlidingActiveGlass(
                        bounds = adapterBounds,
                        selectedIndex = selectedIdx,
                        cornerRadius = 10.dp,
                        activeFillTop = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.22f),
                        activeFillBottom = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.12f),
                        activeRimTop = ClotubeStudioTokens.SoftIce.copy(alpha = (0.55f * rimBoost).coerceIn(0f, 1f)),
                        activeRimMid = ClotubeStudioTokens.CinemaCobalt.copy(alpha = (0.35f * rimBoost).coerceIn(0f, 1f)),
                        activeRimBottom = ClotubeStudioTokens.SoftIce.copy(alpha = (0.38f * rimBoost).coerceIn(0f, 1f))
                    ),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                interfaces.forEachIndexed { idx, nic ->
                    val selected = idx == selectedIdx
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val rowShape = remember { RoundedCornerShape(10.dp) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                val pos = coords.positionInParent()
                                val sz = coords.size
                                adapterBounds.rects[idx] = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                            }
                            .clip(rowShape)
                            .background(
                                when {
                                    selected -> Color.Transparent
                                    hovered -> Color.White.copy(alpha = 0.08f)
                                    else -> ChatGlassPalette.NestedCardFill
                                }
                            )
                            .border(
                                width = 1.dp,
                                color = when {
                                    selected -> Color.Transparent
                                    hovered -> Color.White.copy(alpha = 0.18f * rimBoost)
                                    else -> Color.White.copy(alpha = 0.08f * rimBoost)
                                },
                                shape = rowShape
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = interaction, indication = null) { onSelect(nic.address) }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            nic.kind.name,
                            color = if (selected) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            nic.address,
                            color = Color.White,
                            fontSize = 11.sp,
                            style = ClotubeStudioTokens.TabularNumericStyle,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = ClotubeStudioTokens.CinemaCobalt,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun formatChatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
    }
}
