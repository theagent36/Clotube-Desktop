package com.clotube.desktop.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.ui.motion.BlockTabBarMinimize
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassMaterializeContainer
import com.clotube.desktop.ui.motion.LiquidGlassPill
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.update.DesktopUpdateManager

private object ReleaseNotesGlassPalette {
    val GlassBase = Color(0xFF101522)
    val HaloDark = Color(0x66000000)
    val HaloSoft = Color(0x33000000)
    val NestedCardFill = Color(0x8A0A0F1A)
    val Divider = Color(0x14FFFFFF)
    val CodePillBg = Color(0x285B9BF8)
}

data class ReleaseSection(
    val heading: String?,
    val bullets: List<String> = emptyList(),
    val paragraphs: List<String> = emptyList()
)

fun cleanMarkdownBody(raw: String): String {
    var text = raw
    val installIdx = text.indexOf("### Installation Instructions", ignoreCase = true)
    if (installIdx >= 0) {
        text = text.substring(0, installIdx)
    }
    val lines = text.lines()
    val dividerIdx = lines.indexOfFirst { line ->
        val trimmed = line.trim()
        trimmed == "---" || trimmed == "___" || trimmed == "***"
    }
    if (dividerIdx >= 0) {
        text = lines.subList(0, dividerIdx).joinToString("\n")
    }
    return text.trim()
}

fun parseReleaseSections(body: String): List<ReleaseSection> {
    val cleaned = cleanMarkdownBody(body)
    val lines = cleaned.lines()
    val sections = mutableListOf<ReleaseSection>()

    var currentHeading: String? = null
    val currentBullets = mutableListOf<String>()
    val currentParagraphs = mutableListOf<String>()

    fun flush() {
        if (currentHeading != null || currentBullets.isNotEmpty() || currentParagraphs.isNotEmpty()) {
            sections.add(
                ReleaseSection(
                    heading = currentHeading,
                    bullets = currentBullets.toList(),
                    paragraphs = currentParagraphs.toList()
                )
            )
            currentBullets.clear()
            currentParagraphs.clear()
        }
    }

    for (rawLine in lines) {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) continue

        // Ignore top-level # or ## headers (e.g. "## What's New in v2.0.3")
        if (trimmed.startsWith("# ") || trimmed.startsWith("## ")) {
            continue
        }

        if (trimmed.startsWith("### ")) {
            flush()
            currentHeading = trimmed.removePrefix("###").trim()
            continue
        }

        if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
            val bulletText = trimmed.substring(2).trim()
            if (bulletText.isNotEmpty()) {
                currentBullets.add(bulletText)
            }
        } else {
            currentParagraphs.add(trimmed)
        }
    }
    flush()
    return sections
}

fun buildAnnotatedMarkdownString(rawText: String): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        val len = rawText.length
        while (i < len) {
            if (i + 1 < len && rawText[i] == '*' && rawText[i + 1] == '*') {
                val end = rawText.indexOf("**", i + 2)
                if (end != -1) {
                    val boldContent = rawText.substring(i + 2, end)
                    withStyle(
                        SpanStyle(
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    ) {
                        append(boldContent)
                    }
                    i = end + 2
                    continue
                }
            } else if (rawText[i] == '`') {
                val end = rawText.indexOf('`', i + 1)
                if (end != -1) {
                    val codeContent = rawText.substring(i + 1, end)
                    withStyle(
                        SpanStyle(
                            color = ClotubeStudioTokens.SoftIce,
                            fontFamily = FontFamily.Monospace,
                            background = ReleaseNotesGlassPalette.CodePillBg
                        )
                    ) {
                        append(" $codeContent ")
                    }
                    i = end + 1
                    continue
                }
            }
            append(rawText[i])
            i++
        }
    }
}

@Composable
fun DesktopReleaseNotesOverlay(
    modifier: Modifier = Modifier
) {
    val state by DesktopUpdateManager.releaseNotesState.collectAsState()
    val isHomeActive by DesktopUpdateManager.isHomeScreenActive.collectAsState()

    val isVisible = state.isVisible && (isHomeActive || !state.isAutomaticPostUpdate)
    BlockTabBarMinimize(active = isVisible)

    // Post-update automatic popup only renders once Home Screen is active; also gated by visibility & non-null release
    if (!isVisible) return
    val release = state.release ?: return

    val glassConfig = LocalAmbientGlassConfig.current
    val rimBoost = glassConfig.rimIntensity
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val modalShape = remember { RoundedCornerShape(18.dp) }
    val rimPath = remember { Path() }
    val modalBorderBrush = remember(rimBoost) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = (0.26f * rimBoost).coerceIn(0f, 1f)),
                Color.White.copy(alpha = (0.09f * rimBoost).coerceIn(0f, 1f)),
                ClotubeStudioTokens.SoftIce.copy(alpha = (0.20f * rimBoost).coerceIn(0f, 1f))
            )
        )
    }
    val modalSheenBrush = remember(rimBoost) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = (0.055f * rimBoost).coerceIn(0f, 1f)),
                Color.Transparent,
                ClotubeStudioTokens.SoftIce.copy(alpha = (0.025f * rimBoost).coerceIn(0f, 1f))
            )
        )
    }

    val sections = remember(release.body) {
        parseReleaseSections(release.body)
    }

    // Fullscreen scrim blocking background interactions and supporting click / Escape dismiss
    Box(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (event.key == Key.Escape && event.type == KeyEventType.KeyUp) {
                    DesktopUpdateManager.dismissReleaseNotes()
                    true
                } else {
                    false
                }
            }
            .background(Color(0xB804060B))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { DesktopUpdateManager.dismissReleaseNotes() }
            ),
        contentAlignment = Alignment.Center
    ) {
        LiquidGlassMaterializeContainer(
            visible = true,
            initialScale = 0.94f,
            riseOffsetDp = 16f,
            animateOnMount = true,
            transformOrigin = TransformOrigin.Center
        ) {
            Box(
                modifier = Modifier
                    .width(620.dp)
                    .heightIn(max = 640.dp)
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
                            color = ReleaseNotesGlassPalette.HaloSoft,
                            style = Stroke(width = 10.dp.toPx())
                        )
                        drawPath(
                            path = rimPath,
                            color = ReleaseNotesGlassPalette.HaloDark,
                            style = Stroke(width = 4.dp.toPx())
                        )
                        drawContent()
                    }
                    .clip(modalShape)
                    .background(
                        ReleaseNotesGlassPalette.GlassBase.copy(
                            alpha = glassConfig.glassAlpha.coerceIn(0.95f, 0.99f)
                        )
                    )
                    .background(modalSheenBrush)
                    .border(width = 1.dp, brush = modalBorderBrush, shape = modalShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { /* Consume clicks within modal */ }
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp)
                ) {
                    // Header Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.14f))
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = 0.28f * rimBoost),
                                                ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.34f)
                                            )
                                        ),
                                        shape = RoundedCornerShape(11.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = ClotubeStudioTokens.CinemaCobalt,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = if (state.isAutomaticPostUpdate) "UPDATED TO LATEST VERSION" else "RELEASE NOTES",
                                    color = ClotubeStudioTokens.SoftIce,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    text = "What's New in Clotube",
                                    color = ClotubeStudioTokens.TextPrimary,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        val closeInteraction = remember { MutableInteractionSource() }
                        val isCloseHovered by closeInteraction.collectIsHoveredAsState()

                        Box(
                            modifier = Modifier
                                .size(32.dp)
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
                                .clickable(
                                    interactionSource = closeInteraction,
                                    indication = null,
                                    onClick = { DesktopUpdateManager.dismissReleaseNotes() }
                                )
                                .pointerHoverIcon(PointerIcon.Hand),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close",
                                tint = if (isCloseHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Release Title & Version Pill
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = release.title.ifBlank {
                                "Release v${release.version}"
                            },
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )

                        LiquidGlassPill(cornerRadius = 999.dp) {
                            Text(
                                text = "v${release.version}",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                style = ClotubeStudioTokens.TabularNumericStyle,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Scrollable Structured Markdown Body
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (sections.isEmpty()) {
                            if (state.isLoading) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(160.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    PacedLoadingSpinner(
                                        color = ClotubeStudioTokens.CinemaCobalt,
                                        strokeWidth = 2.dp,
                                        size = 24.dp
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 24.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No release details available.",
                                        color = ClotubeStudioTokens.TextMuted,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        } else {
                            val sectionShape = remember { RoundedCornerShape(14.dp) }
                            val sectionRim = remember(rimBoost) {
                                Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = (0.14f * rimBoost).coerceIn(0f, 1f)),
                                        Color.White.copy(alpha = (0.04f * rimBoost).coerceIn(0f, 1f)),
                                        ClotubeStudioTokens.SoftIce.copy(alpha = (0.09f * rimBoost).coerceIn(0f, 1f))
                                    )
                                )
                            }
                            val sectionSheen = remember(rimBoost) {
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = (0.04f * rimBoost).coerceIn(0f, 1f)),
                                        Color.Transparent
                                    )
                                )
                            }

                            for (section in sections) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(sectionShape)
                                        .background(ReleaseNotesGlassPalette.NestedCardFill)
                                        .background(sectionSheen)
                                        .border(1.dp, sectionRim, sectionShape)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (!section.heading.isNullOrBlank()) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(width = 3.dp, height = 14.dp)
                                                        .clip(RoundedCornerShape(1.5.dp))
                                                        .background(ClotubeStudioTokens.CinemaCobalt)
                                                )
                                                Text(
                                                    text = section.heading,
                                                    color = Color.White,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                        for (para in section.paragraphs) {
                                            Text(
                                                text = buildAnnotatedMarkdownString(para),
                                                color = Color(0xFFCBD5E1),
                                                fontSize = 12.5.sp,
                                                lineHeight = 19.sp,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        for (bullet in section.bullets) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalAlignment = Alignment.Top
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .padding(top = 7.dp)
                                                        .size(5.dp)
                                                        .clip(CircleShape)
                                                        .background(ClotubeStudioTokens.CinemaCobalt)
                                                )
                                                Text(
                                                    text = buildAnnotatedMarkdownString(bullet),
                                                    color = Color(0xFFCBD5E1),
                                                    fontSize = 12.5.sp,
                                                    lineHeight = 19.sp,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Footer Bar
                    HorizontalDivider(color = ReleaseNotesGlassPalette.Divider)
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Clotube Windows v${state.currentAppVersion}",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 11.sp,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )

                        val closeBtnInteraction = remember { MutableInteractionSource() }
                        val closeBtnHovered by closeBtnInteraction.collectIsHoveredAsState()
                        val closeBtnPressed by closeBtnInteraction.collectIsPressedAsState()
                        val closeBtnScale by animateFloatAsState(
                            targetValue = if (closeBtnPressed) 0.96f else 1f,
                            animationSpec = FluidMotionKit.TactilePress,
                            label = "release_notes_close_scale"
                        )
                        val btnShape = RoundedCornerShape(10.dp)

                        Box(
                            modifier = Modifier
                                .graphicsLayer {
                                    scaleX = closeBtnScale
                                    scaleY = closeBtnScale
                                }
                                .clip(btnShape)
                                .background(
                                    Brush.verticalGradient(
                                        colors = if (closeBtnHovered) {
                                            listOf(Color.White, Color(0xFFE8EEF8))
                                        } else {
                                            listOf(ClotubeStudioTokens.StudioWhite, Color(0xFFE2E8F0))
                                        }
                                    )
                                )
                                .border(
                                    width = 1.dp,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.85f),
                                            ClotubeStudioTokens.SoftIce.copy(alpha = 0.35f)
                                        )
                                    ),
                                    shape = btnShape
                                )
                                .clickable(
                                    interactionSource = closeBtnInteraction,
                                    indication = null,
                                    onClick = { DesktopUpdateManager.dismissReleaseNotes() }
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 22.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (state.isAutomaticPostUpdate) "Got It" else "Close",
                                color = ClotubeStudioTokens.StudioWhiteInk,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
