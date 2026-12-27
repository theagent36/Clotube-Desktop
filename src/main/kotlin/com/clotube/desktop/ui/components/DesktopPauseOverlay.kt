package com.clotube.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.data.PauseScreenMetadata
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.PhasedRevealRow
import java.util.Locale

@Composable
fun DesktopPauseOverlay(
    visible: Boolean,
    metadata: PauseScreenMetadata,
    accessToken: String = "",
    isCompact: Boolean = false,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(420, easing = FluidMotionKit.CinemaDecel)),
        exit = fadeOut(tween(220)),
        modifier = modifier
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Left-heavy horizontal atmospheric scrim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to Color.Black.copy(alpha = 0.90f),
                            0.35f to Color.Black.copy(alpha = 0.62f),
                            1.0f to Color.Black.copy(alpha = 0.15f)
                        )
                    )
            )
            // Subtle top/bottom vignette
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.45f),
                            0.25f to Color.Transparent,
                            0.75f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = 0.55f)
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(if (isCompact) 0.64f else 0.50f)
                    .padding(start = if (isCompact) 28.dp else 56.dp),
                verticalArrangement = Arrangement.spacedBy(if (isCompact) 8.dp else 13.dp)
            ) {
                val logoBitmap = rememberThumbnailBitmap(
                    primaryUrl = metadata.logoUrl,
                    fallbackUrl = metadata.fallbackLogoUrl,
                    accessToken = accessToken
                )
                PhasedRevealRow(visible = visible, phaseIndex = 0) {
                    if (logoBitmap != null) {
                        Image(
                            bitmap = logoBitmap,
                            contentDescription = metadata.title,
                            contentScale = ContentScale.Fit,
                            alignment = Alignment.CenterStart,
                            modifier = Modifier
                                .widthIn(max = if (isCompact) 300.dp else 500.dp)
                                .heightIn(max = if (isCompact) 74.dp else 130.dp)
                        )
                    } else {
                        Text(
                            text = metadata.title.uppercase(Locale.US),
                            color = Color.White,
                            fontSize = if (isCompact) 30.sp else 54.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 2.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (metadata.isSeries && metadata.episodeTitle.isNotBlank()) {
                    PhasedRevealRow(visible = visible, phaseIndex = 1) {
                        Text(
                            text = metadata.episodeTitle,
                            color = Color.White,
                            fontSize = if (isCompact) 19.sp else 28.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val metaFontSize = if (isCompact) 13.sp else 16.sp
                val metadataSegments = buildList<@Composable () -> Unit> {
                    if (metadata.year.isNotBlank()) {
                        add {
                            Text(
                                text = metadata.year,
                                color = Color(0xFFE2E8F0),
                                fontSize = metaFontSize,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    if (metadata.rating > 0.0) {
                        add {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = null,
                                    tint = Color(0xFFF5C518),
                                    modifier = Modifier.size(if (isCompact) 15.dp else 18.dp)
                                )
                                Text(
                                    text = String.format(Locale.US, "%.1f", metadata.rating),
                                    color = Color(0xFFE2E8F0),
                                    fontSize = metaFontSize,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    if (metadata.contentRating.isNotBlank()) {
                        add {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = Color(0x4D000000),
                                border = BorderStroke(1.dp, Color(0x99CBD5E1))
                            ) {
                                Text(
                                    text = metadata.contentRating.uppercase(Locale.US),
                                    color = Color(0xFFE2E8F0),
                                    fontSize = if (isCompact) 11.sp else 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(
                                        horizontal = if (isCompact) 6.dp else 8.dp,
                                        vertical = if (isCompact) 2.dp else 3.dp
                                    )
                                )
                            }
                        }
                    }
                    if (metadata.isSeries && metadata.seasonNumber > 0 && metadata.episodeNumber > 0) {
                        add {
                            Text(
                                text = "S${metadata.seasonNumber} E${metadata.episodeNumber}",
                                color = Color(0xFFE2E8F0),
                                fontSize = metaFontSize,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                if (metadataSegments.isNotEmpty()) {
                    PhasedRevealRow(visible = visible, phaseIndex = 2) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (isCompact) 8.dp else 10.dp)
                        ) {
                            metadataSegments.forEachIndexed { index, renderSegment ->
                                if (index > 0) {
                                    Text(
                                        text = "•",
                                        color = Color(0xFF64748B),
                                        fontSize = metaFontSize
                                    )
                                }
                                renderSegment()
                            }
                        }
                    }
                }

                if (metadata.synopsis.isNotBlank()) {
                    PhasedRevealRow(visible = visible, phaseIndex = 3) {
                        Text(
                            text = metadata.synopsis,
                            color = Color(0xFFCBD5E1),
                            fontSize = if (isCompact) 13.5.sp else 17.sp,
                            lineHeight = if (isCompact) 19.sp else 25.sp,
                            maxLines = if (isCompact) 3 else 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
