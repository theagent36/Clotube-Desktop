package com.clotube.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.data.DesktopWatchHistoryManager
import com.clotube.desktop.data.DesktopWatchlistManager
import com.clotube.desktop.data.WatchlistStatus
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.image.rememberCanonicalArtwork
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.ui.theme.TypographicFallbackPoster
import kotlinx.coroutines.launch

private val MediaCardPosterShape = RoundedCornerShape(10.dp)
private val MediaCardHoverSheenBrush = Brush.verticalGradient(
    colors = listOf(Color(0x2EFFFFFF), Color.Transparent)
)

@Composable
fun DesktopFigmaMediaCard(
    item: DesktopMediaItem,
    accessToken: String = "",
    userEmail: String = "",
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSeries: Boolean = item.isSeries
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val coroutineScope = rememberCoroutineScope()

    val clickFlashAlpha = remember { Animatable(0f) }

    val cardScale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.98f
            isHovered -> 1.022f
            else -> 1.0f
        },
        animationSpec = if (isPressed) {
            com.clotube.desktop.ui.motion.FluidMotionKit.TactilePress
        } else {
            com.clotube.desktop.ui.motion.FluidMotionKit.InteractiveSpring
        },
        label = "media_card_scale"
    )

    val canonicalKey = remember(item.id, isSeries) {
        if (isSeries) DesktopCanonicalImageCache.seriesPosterKey(item.id)
        else DesktopCanonicalImageCache.moviePosterKey(item.id)
    }
    val thumbnailBitmap = rememberCanonicalArtwork(
        canonicalKey = canonicalKey,
        candidateUrl = item.thumbnailUrl.orEmpty(),
        accessToken = accessToken,
        fallbackUrl = item.fallbackThumbnailUrl
    )

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val historyRevision = DesktopWatchHistoryManager.historyRevision.intValue

    val isExplicitlyRemoved = remember(item.id, item.title, userEmail, watchlistRevision) {
        DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(userEmail, item.title, item.id)
    }
    val cardWatchlistStatus = remember(item.id, item.title, userEmail, watchlistRevision) {
        if (userEmail.isBlank()) null
        else DesktopWatchlistManager.getStatusForMedia(userEmail, item.title, item.id)
    }
    val isCardHistoryWatched = remember(item.id, item.isSeries, userEmail, historyRevision) {
        !item.isSeries && userEmail.isNotBlank() && DesktopWatchHistoryManager.isEpisodeWatched(userEmail, item.id)
    }
    val showWatchedBadge = cardWatchlistStatus == WatchlistStatus.WATCHED ||
        (cardWatchlistStatus == null && !isExplicitlyRemoved && isCardHistoryWatched)

    val genreSummary = remember(item.genre) {
        item.genre.split("•", ",")
            .map { it.trim() }
            .filter {
                it.isNotBlank() &&
                !it.equals("Movie", ignoreCase = true) &&
                !it.equals("Series", ignoreCase = true) &&
                !it.equals("TV Series", ignoreCase = true)
            }
            .take(2)
            .joinToString(" • ")
    }

    val metadataLine = remember(item.releaseYear, genreSummary, isSeries) {
        val fallbackLabel = if (isSeries) "Series" else "Movie"
        listOfNotNull(
            item.releaseYear.takeIf { it.isNotBlank() },
            genreSummary.ifBlank { fallbackLabel }
        ).joinToString(" • ")
    }

    Column(
        modifier = modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    coroutineScope.launch {
                        clickFlashAlpha.snapTo(0.45f)
                        clickFlashAlpha.animateTo(0f, tween(260))
                    }
                    onClick()
                }
            )
    ) {
        // Borderless 2:3 Full-Bleed Poster Frame
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                    clip = false
                }
                .shadow(
                    elevation = if (isHovered) 14.dp else 0.dp,
                    shape = MediaCardPosterShape,
                    ambientColor = Color(0x99000000),
                    spotColor = Color(0x99000000)
                )
                .clip(MediaCardPosterShape)
                .background(ClotubeStudioTokens.ElevatedSurface)
        ) {
            if (thumbnailBitmap != null) {
                Image(
                    bitmap = thumbnailBitmap,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                TypographicFallbackPoster(
                    title = item.title,
                    year = item.releaseYear.takeIf { it.isNotBlank() },
                    isSeries = isSeries,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Hover Top-Edge Specular Sheen + Bottom-End Frosted Play Disc
            if (isHovered) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.TopCenter)
                        .background(MediaCardHoverSheenBrush)
                )

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0xD9090C12))
                        .border(1.dp, Color(0x2EFFFFFF), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Duration Pill (Top Right)
            if (item.durationMs > 0L) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090D14),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = formatDurationBadge(item.durationMs),
                        color = Color(0xFFCBD5E1),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = ClotubeStudioTokens.TabularNumericStyle,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // Top-Left Watchlist Status Badge (borderless translucent pill)
            if (showWatchedBadge) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090D14),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Watched",
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Watched",
                            color = Color(0xFF6EE7B7),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else if (cardWatchlistStatus == WatchlistStatus.WATCH_LATER) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090D14),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bookmark,
                            contentDescription = "Watch Later",
                            tint = ClotubeStudioTokens.CinemaCobalt,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Watch Later",
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else if (cardWatchlistStatus == WatchlistStatus.REWATCH) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090D14),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = "Rewatch",
                            tint = ClotubeStudioTokens.CinemaCobalt,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Rewatch",
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Flash Ripple Layer Triggered on Click
            if (clickFlashAlpha.value > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White.copy(alpha = clickFlashAlpha.value * 0.4f))
                )
            }
        }

        Spacer(modifier = Modifier.height(9.dp))

        Text(
            text = item.title,
            color = ClotubeStudioTokens.TextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = metadataLine,
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = ClotubeStudioTokens.TabularNumericStyle
        )
    }
}

private fun formatDurationBadge(durationMs: Long): String {
    val totalMinutes = (durationMs / 60000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (hours > 0L) "${hours}h %02dm".format(minutes) else "${minutes}m"
}

