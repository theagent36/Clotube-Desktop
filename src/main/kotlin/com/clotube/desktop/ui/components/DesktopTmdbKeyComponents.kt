package com.clotube.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.ui.motion.BlockTabBarMinimize
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassMaterializeContainer
import com.clotube.desktop.ui.motion.LiquidGlassPill
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.motion.symbolBounce
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.delay

internal object TmdbGlassPalette {
    val CobaltStart = Color(0xFF3877EE)
    val CobaltEnd = ClotubeStudioTokens.CinemaCobalt
    val SoftIce = ClotubeStudioTokens.SoftIce
    val WarningAmber = Color(0xFFF59E0B)
    val WarningBorder = Color(0x66F59E0B)
    val WarningFill = Color(0x1AF59E0B)
    val Emerald = Color(0xFF10B981)
    val EmeraldFill = Color(0x1A10B981)
    val EmeraldBorder = Color(0x3D10B981)
    val RoseFill = Color(0x1AE11D48)
    val RoseBorder = Color(0x33E11D48)
    val RoseText = Color(0xFFFB7185)
    val GlassBase = Color(0xFF0C1019)
    val HaloDark = Color(0x66000000)
    val HaloSoft = Color(0x33000000)
}

@Composable
internal fun TmdbStatusPill(
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    LiquidGlassPill(
        modifier = modifier,
        cornerRadius = 999.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier.size(10.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.24f))
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
            Text(
                text = label,
                color = accentColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                style = ClotubeStudioTokens.TabularNumericStyle,
                maxLines = 1
            )
        }
    }
}

@Composable
fun DesktopTmdbKeyPromptDialog(
    visible: Boolean,
    authError: String?,
    onAddKeyInSettings: () -> Unit,
    onContinueAnyway: (dontAskAgain: Boolean) -> Unit
) {
    var dontAskChecked by remember { mutableStateOf(false) }
    var iconBounceTrigger by remember { mutableIntStateOf(0) }
    var isOverlayMounted by remember { mutableStateOf(visible) }
    val scrimAlpha = remember { Animatable(0f) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(visible, authError) {
        if (visible || authError != null) {
            dontAskChecked = false
        }
    }

    LaunchedEffect(visible) {
        if (visible) {
            isOverlayMounted = true
            iconBounceTrigger++
            scrimAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FluidMotionKit.CinemaDecel)
            )
            runCatching { focusRequester.requestFocus() }
        } else if (isOverlayMounted) {
            scrimAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutLinearInEasing)
            )
            delay(20L)
            isOverlayMounted = false
        }
    }

    BlockTabBarMinimize(active = visible)

    if (!isOverlayMounted) return

    val glassConfig = LocalAmbientGlassConfig.current
    val hasAuthError = !authError.isNullOrBlank()
    val cardShape = remember { RoundedCornerShape(18.dp) }
    val rimPath = remember { Path() }
    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(80f)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onContinueAnyway(false)
                    true
                } else {
                    false
                }
            }
            .graphicsLayer { alpha = scrimAlpha.value }
            .background(Color(0xB804060B))
            .clickable(
                interactionSource = scrimInteraction,
                indication = null,
                onClick = { onContinueAnyway(false) }
            ),
        contentAlignment = Alignment.Center
    ) {
        LiquidGlassMaterializeContainer(
            visible = visible,
            initialScale = 0.94f,
            riseOffsetDp = 16f,
            animateOnMount = true,
            transformOrigin = TransformOrigin.Center
        ) {
            Box(
                modifier = Modifier
                    .width(460.dp)
                    .wrapContentHeight()
                    .drawWithContent {
                        val radiusPx = 18.dp.toPx()
                        rimPath.reset()
                        rimPath.addRoundRect(
                            RoundRect(
                                left = 0f,
                                top = 0f,
                                right = size.width,
                                bottom = size.height,
                                cornerRadius = CornerRadius(radiusPx, radiusPx)
                            )
                        )
                        drawPath(
                            path = rimPath,
                            color = TmdbGlassPalette.HaloSoft,
                            style = Stroke(width = 10.dp.toPx())
                        )
                        drawPath(
                            path = rimPath,
                            color = TmdbGlassPalette.HaloDark,
                            style = Stroke(width = 4.dp.toPx())
                        )
                        drawContent()
                    }
                    .clip(cardShape)
                    .background(
                        TmdbGlassPalette.GlassBase.copy(
                            alpha = glassConfig.glassAlpha.coerceIn(0.96f, 0.99f)
                        )
                    )
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.045f * glassConfig.rimIntensity),
                                Color.Transparent,
                                (if (hasAuthError) TmdbGlassPalette.WarningAmber else TmdbGlassPalette.CobaltEnd)
                                    .copy(alpha = 0.045f * glassConfig.rimIntensity)
                            ),
                            start = Offset.Zero,
                            end = Offset.Infinite
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = if (hasAuthError) {
                            Brush.linearGradient(
                                colors = listOf(
                                    TmdbGlassPalette.WarningBorder,
                                    Color.White.copy(alpha = 0.14f * glassConfig.rimIntensity),
                                    TmdbGlassPalette.WarningBorder.copy(alpha = 0.55f)
                                )
                            )
                        } else {
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.28f * glassConfig.rimIntensity),
                                    Color.White.copy(alpha = 0.10f * glassConfig.rimIntensity),
                                    TmdbGlassPalette.SoftIce.copy(alpha = 0.26f * glassConfig.rimIntensity)
                                )
                            )
                        },
                        shape = cardShape
                    )
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        onClick = { /* Consume clicks inside dialog */ }
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header: Key Badge + Title
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val badgeAccent = if (hasAuthError) TmdbGlassPalette.WarningAmber else TmdbGlassPalette.SoftIce
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .symbolBounce(trigger = iconBounceTrigger, peakScale = 1.18f, durationMs = 360)
                                .clip(RoundedCornerShape(12.dp))
                                .background(badgeAccent.copy(alpha = 0.14f))
                                .border(
                                    width = 1.dp,
                                    color = badgeAccent.copy(alpha = 0.36f),
                                    shape = RoundedCornerShape(12.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = null,
                                tint = badgeAccent,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = if (hasAuthError) {
                                    "TMDB Key Needs Attention"
                                } else {
                                    "Add TMDB Key for Full Discovery & Search"
                                },
                                color = ClotubeStudioTokens.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 20.sp
                            )
                            Text(
                                text = if (hasAuthError) {
                                    "Stored credential could not be verified"
                                } else {
                                    "Device-local • Free personal API key"
                                },
                                color = ClotubeStudioTokens.TextMuted,
                                fontSize = 11.5.sp
                            )
                        }
                    }

                    // Body explanation
                    Text(
                        text = "Clotube uses your free personal TMDB key for Discover feeds, accurate global search, ratings, cast portraits, trailers, and recommendations. Without it, only Google Drive plus limited fallback sources (Cinemeta / IMDb Suggestions / TVMaze) are used.",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )

                    // Auth error callout OR Don't remind checkbox
                    if (hasAuthError) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(TmdbGlassPalette.WarningFill)
                                .border(1.dp, TmdbGlassPalette.WarningBorder, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = TmdbGlassPalette.WarningAmber,
                                modifier = Modifier.padding(top = 1.dp).size(16.dp)
                            )
                            Text(
                                text = authError!!,
                                color = Color(0xFFFDE68A),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        val checkInteraction = remember { MutableInteractionSource() }
                        val checkHovered by checkInteraction.collectIsHoveredAsState()
                        val checkBoxShape = RoundedCornerShape(6.dp)

                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(
                                    interactionSource = checkInteraction,
                                    indication = null
                                ) { dontAskChecked = !dontAskChecked }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 2.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(checkBoxShape)
                                    .background(
                                        when {
                                            dontAskChecked -> TmdbGlassPalette.CobaltStart
                                            checkHovered -> Color.White.copy(alpha = 0.12f)
                                            else -> Color.White.copy(alpha = 0.06f)
                                        }
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (dontAskChecked) {
                                            TmdbGlassPalette.SoftIce.copy(alpha = 0.7f)
                                        } else {
                                            Color.White.copy(alpha = 0.22f)
                                        },
                                        shape = checkBoxShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (dontAskChecked) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Don't remind me again",
                                color = ClotubeStudioTokens.TextSecondary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    // Action Buttons
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TmdbSecondaryGlassButton(
                            label = "Continue Anyway",
                            onClick = {
                                onContinueAnyway(if (!hasAuthError) dontAskChecked else false)
                            }
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        TmdbPrimaryCobaltButton(
                            label = "Add Key in Settings",
                            onClick = onAddKeyInSettings
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DesktopTmdbKeyHintBanner(
    message: String,
    isAuthError: Boolean,
    onActionClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    actionLabel: String = if (isAuthError) "Fix Key →" else "Add Key →"
) {
    val glassConfig = LocalAmbientGlassConfig.current
    val bannerShape = remember { RoundedCornerShape(14.dp) }
    val accentColor = if (isAuthError) TmdbGlassPalette.WarningAmber else TmdbGlassPalette.SoftIce
    val borderColor = if (isAuthError) {
        TmdbGlassPalette.WarningBorder
    } else {
        ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.45f)
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(220, easing = FluidMotionKit.CinemaDecel)) +
            expandVertically(animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f)),
        exit = fadeOut(tween(170, easing = FastOutLinearInEasing)) +
            shrinkVertically(animationSpec = tween(190, easing = FastOutLinearInEasing))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(bannerShape)
                .background(TmdbGlassPalette.GlassBase.copy(alpha = 0.78f))
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.06f * glassConfig.rimIntensity),
                            Color.Transparent,
                            accentColor.copy(alpha = 0.06f * glassConfig.rimIntensity)
                        )
                    )
                )
                .border(1.dp, borderColor, bannerShape)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Leading key badge
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.14f))
                    .border(1.dp, accentColor.copy(alpha = 0.34f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(15.dp)
                )
            }

            // Message
            Text(
                text = message,
                color = if (isAuthError) ClotubeStudioTokens.TextPrimary else ClotubeStudioTokens.TextSecondary,
                fontSize = 12.5.sp,
                lineHeight = 16.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            // Action pill
            val actionInteraction = remember { MutableInteractionSource() }
            val actionHovered by actionInteraction.collectIsHoveredAsState()
            val actionPressed by actionInteraction.collectIsPressedAsState()
            val actionScale by animateFloatAsState(
                targetValue = if (actionPressed) 0.96f else 1f,
                animationSpec = FluidMotionKit.TactilePress,
                label = "tmdb_banner_action_scale"
            )
            val pillShape = RoundedCornerShape(999.dp)

            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = actionScale
                        scaleY = actionScale
                    }
                    .clip(pillShape)
                    .background(
                        accentColor.copy(alpha = if (actionHovered) 0.24f else 0.14f)
                    )
                    .border(
                        width = 1.dp,
                        color = accentColor.copy(alpha = if (actionHovered) 0.58f else 0.38f),
                        shape = pillShape
                    )
                    .clickable(
                        interactionSource = actionInteraction,
                        indication = null,
                        onClick = onActionClick
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = actionLabel,
                    color = if (isAuthError) Color(0xFFFDE68A) else ClotubeStudioTokens.TextPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }

            // Dismiss button
            val closeInteraction = remember { MutableInteractionSource() }
            val closeHovered by closeInteraction.collectIsHoveredAsState()
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (closeHovered) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable(
                        interactionSource = closeInteraction,
                        indication = null,
                        onClick = onDismiss
                    )
                    .pointerHoverIcon(PointerIcon.Hand),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss",
                    tint = if (closeHovered) ClotubeStudioTokens.TextPrimary else ClotubeStudioTokens.TextMuted,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
internal fun TmdbPrimaryCobaltButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "tmdb_primary_btn_scale"
    )
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.5f
            }
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = if (hovered && enabled) {
                        listOf(Color(0xFF4682F2), Color(0xFF6DA8FA))
                    } else {
                        listOf(TmdbGlassPalette.CobaltStart, TmdbGlassPalette.CobaltEnd)
                    }
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.36f),
                        Color.White.copy(alpha = 0.08f)
                    )
                ),
                shape = shape
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
internal fun TmdbSecondaryGlassButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "tmdb_secondary_btn_scale"
    )
    val shape = RoundedCornerShape(10.dp)

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.55f
            }
            .clip(shape)
            .background(
                if (hovered && enabled) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.06f)
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (hovered && enabled) 0.28f else 0.18f),
                        Color.White.copy(alpha = 0.06f)
                    )
                ),
                shape = shape
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (leadingContent != null) {
            leadingContent()
        }
        Text(
            text = label,
            color = if (hovered && enabled) Color.White else ClotubeStudioTokens.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
