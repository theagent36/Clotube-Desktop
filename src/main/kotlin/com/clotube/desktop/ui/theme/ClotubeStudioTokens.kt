package com.clotube.desktop.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/**
 * Clotube Studio Obsidian design tokens for desktop catalog, chrome, and search surfaces.
 */
object ClotubeStudioTokens {
    // Four-step tonal surface hierarchy
    val VoidCanvas = Color(0xFF07090E)
    val RecessedChrome = Color(0xFF0A0D14)
    val ElevatedSurface = Color(0xFF10141E)
    val ElevatedHover = Color(0xFF161C29)
    val HairlineDivider = Color(0xFF141923)

    // Two-color accent system
    val StudioWhite = Color(0xFFF8FAFC)
    val StudioWhiteInk = Color(0xFF090C12)
    val CinemaCobalt = Color(0xFF5B9BF8)
    val SoftIce = Color(0xFF93C5FD)

    // Text hierarchy
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)

    // Tabular numeral style helper
    val TabularNumericStyle = TextStyle(fontFeatureSettings = "tnum")
}

private val FallbackDuotonePalettes: List<List<Color>> = listOf(
    // Midnight Slate
    listOf(Color(0xFF131B2E), Color(0xFF0A0E17)),
    // Deep Burgundy
    listOf(Color(0xFF23131C), Color(0xFF0E090D)),
    // Forest Obsidian
    listOf(Color(0xFF10211E), Color(0xFF080F0E)),
    // Warm Graphite
    listOf(Color(0xFF1E1C1A), Color(0xFF0C0B0A)),
    // Indigo Dusk
    listOf(Color(0xFF19162B), Color(0xFF0B0A13))
)

private val TopEdgeSpecularBrush = Brush.verticalGradient(
    colors = listOf(Color(0x1AFFFFFF), Color.Transparent)
)

@Composable
fun TypographicFallbackPoster(
    title: String,
    year: String?,
    isSeries: Boolean,
    modifier: Modifier = Modifier
) {
    val paletteIndex = remember(title) {
        (abs(title.hashCode().toLong()) % 5L).toInt()
    }
    val gradientBrush = remember(paletteIndex) {
        Brush.verticalGradient(FallbackDuotonePalettes[paletteIndex])
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(gradientBrush)
    ) {
        // Subtle 2.dp top-edge specular highlight
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .align(Alignment.TopCenter)
                .background(TopEdgeSpecularBrush)
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = if (isSeries) "SERIES" else "FILM",
                color = Color(0x99CBD5E1),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
                maxLines = 1
            )

            Text(
                text = title.ifBlank { "Untitled" },
                color = ClotubeStudioTokens.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 18.sp,
                letterSpacing = (-0.2).sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            if (!year.isNullOrBlank()) {
                Text(
                    text = year,
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    style = ClotubeStudioTokens.TabularNumericStyle
                )
            }
        }
    }
}
