package com.clotube.desktop.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.media.RenderVideo
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Root-layered photo lightbox (smooth 1x–5x zoom & pan) + isolated in-app native clip player
 * (`≤ 10 MB`). Automatically picks the engine NOT currently held by the main player
 * (`libmpv` ↔ `LibVLC`) with clean fallback and deterministic `release()` on close.
 */
@Composable
fun WatchPartyChatMediaViewer(modifier: Modifier = Modifier) {
    val preview = WatchPartyChatManager.activeMediaPreview ?: return
    val scope = rememberCoroutineScope()
    var saveFeedback by remember(preview.attachment.mediaId) { mutableStateOf("") }
    var stickerSaveSeq by remember(preview.attachment.mediaId) { mutableIntStateOf(0) }
    var stickerBaselineNotice by remember(preview.attachment.mediaId) { mutableStateOf("") }
    var stickerChipText by remember(preview.attachment.mediaId) { mutableStateOf("") }
    var stickerChipIsSaved by remember(preview.attachment.mediaId) { mutableStateOf(false) }

    val applyStickerNotice: (String) -> Unit = { notice ->
        when {
            notice.startsWith("Saved", ignoreCase = true) -> {
                stickerChipText = "Saved ✓"
                stickerChipIsSaved = true
            }
            notice.contains("Already", ignoreCase = true) -> {
                stickerChipText = "Already saved"
                stickerChipIsSaved = true
            }
            else -> {
                stickerChipText = notice
                stickerChipIsSaved = false
            }
        }
    }

    val liveNotice = WatchPartyChatManager.dropNoticeText
    LaunchedEffect(stickerSaveSeq, liveNotice) {
        if (stickerSaveSeq > 0 && liveNotice.isNotBlank() && liveNotice != stickerBaselineNotice) {
            applyStickerNotice(liveNotice)
        }
    }
    LaunchedEffect(stickerSaveSeq) {
        if (stickerSaveSeq > 0) {
            delay(650L)
            if (stickerChipText == "Saving...") {
                val latest = WatchPartyChatManager.dropNoticeText
                if (latest.isNotBlank()) applyStickerNotice(latest) else stickerChipText = ""
            }
        }
    }

    val galleryImages = remember(preview.attachment.mediaId, WatchPartyChatManager.messages) {
        val owner = WatchPartyChatManager.messages.firstOrNull { m ->
            m.allAttachments.any { it.mediaId == preview.attachment.mediaId }
        }
        owner?.allAttachments?.filter { it.kind == "image" }.orEmpty()
    }
    val currentGalleryIndex = galleryImages.indexOfFirst { it.mediaId == preview.attachment.mediaId }
    val hasGallery = galleryImages.size > 1 && currentGalleryIndex >= 0

    val navigateGallery: (Int) -> Unit = { delta ->
        if (hasGallery) {
            val nextIdx = (currentGalleryIndex + delta + galleryImages.size) % galleryImages.size
            WatchPartyChatManager.openMediaPreview(galleryImages[nextIdx], preview.senderDisplayName, preview.sentAtMs)
        }
    }

    // Close cleanly on Escape key; navigate multi-image galleries on Left/Right arrows.
    DisposableEffect(preview.attachment.mediaId, hasGallery, currentGalleryIndex, galleryImages.size) {
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val dispatcher = KeyEventDispatcher { e ->
            if (e.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
            when (e.keyCode) {
                KeyEvent.VK_ESCAPE -> {
                    WatchPartyChatManager.closeMediaPreview()
                    true
                }
                KeyEvent.VK_LEFT -> if (hasGallery) {
                    navigateGallery(-1)
                    true
                } else false
                KeyEvent.VK_RIGHT -> if (hasGallery) {
                    navigateGallery(1)
                    true
                } else false
                else -> false
            }
        }
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose {
            kfm.removeKeyEventDispatcher(dispatcher)
        }
    }

    val decodedImage = remember(preview.localFile) {
        val f = preview.localFile
        if (f != null && f.exists() && preview.attachment.kind == "image") {
            val raw = try { f.readBytes() } catch (_: Exception) { null }
            try {
                if (raw != null) SkiaImage.makeFromEncoded(raw).toComposeImageBitmap() else null
            } catch (_: Exception) {
                null
            } finally {
                raw?.fill(0)
            }
        } else null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(56f)
            .background(Color(0xD905070B))
            .clickable { WatchPartyChatManager.closeMediaPreview() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(720.dp)
                .heightIn(max = 600.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF0E131D))
                .border(1.dp, Color(0xFF232C40), RoundedCornerShape(16.dp))
                .clickable(enabled = false) {}
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preview.attachment.fileName,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Sent by ${preview.senderDisplayName} • ${formatChatBytes(preview.attachment.sizeBytes)}",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 10.sp
                    )
                }
                if (hasGallery) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x22FFFFFF))
                            .border(0.5.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${currentGalleryIndex + 1} / ${galleryImages.size}",
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }
                if (preview.attachment.kind == "image" && preview.localFile != null && preview.error == null) {
                    val stkInteraction = remember { MutableInteractionSource() }
                    val stkHovered by stkInteraction.collectIsHoveredAsState()
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    stickerChipIsSaved -> Color(0x2834D399)
                                    stkHovered -> Color(0x2EFFFFFF)
                                    else -> Color(0x1CFFFFFF)
                                }
                            )
                            .border(
                                0.75.dp,
                                if (stickerChipIsSaved) Color(0x6634D399) else Color(0x33FFFFFF),
                                RoundedCornerShape(8.dp)
                            )
                            .hoverable(stkInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = stkInteraction, indication = null) {
                                val file = preview.localFile ?: return@clickable
                                scope.launch {
                                    val bytes = withContext(Dispatchers.IO) {
                                        try {
                                            if (file.isFile) file.readBytes() else null
                                        } catch (_: Exception) {
                                            null
                                        }
                                    }
                                    if (bytes != null && bytes.isNotEmpty()) {
                                        stickerBaselineNotice = WatchPartyChatManager.dropNoticeText
                                        stickerChipText = "Saving..."
                                        stickerChipIsSaved = false
                                        stickerSaveSeq += 1
                                        WatchPartyChatManager.saveBytesAsSticker(
                                            bytes = bytes,
                                            suggestedName = preview.attachment.fileName.substringBeforeLast('.')
                                        )
                                    } else {
                                        stickerChipText = "Unavailable"
                                        stickerChipIsSaved = false
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(
                                imageVector = if (stickerChipIsSaved) Icons.Rounded.Check else Icons.Rounded.AddPhotoAlternate,
                                contentDescription = null,
                                tint = if (stickerChipIsSaved) Color(0xFF6EE7B7) else Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = stickerChipText.ifBlank { "Save as Sticker" },
                                color = if (stickerChipIsSaved) Color(0xFF6EE7B7) else Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(ClotubeStudioTokens.StudioWhite)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            try {
                                val dlg = FileDialog(null as Frame?, "Save Chat Media As", FileDialog.SAVE)
                                dlg.file = preview.attachment.fileName
                                dlg.isVisible = true
                                val dir = dlg.directory
                                val name = dlg.file
                                if (dir != null && name != null) {
                                    WatchPartyChatManager.saveAttachmentAs(preview.attachment, File(dir, name)) { _, msg ->
                                        saveFeedback = msg
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.Download, contentDescription = null, tint = ClotubeStudioTokens.StudioWhiteInk, modifier = Modifier.size(14.dp))
                        Text("Save As", color = ClotubeStudioTokens.StudioWhiteInk, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(0x1FFFFFFF))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { WatchPartyChatManager.closeMediaPreview() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(440.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF07090E)),
                contentAlignment = Alignment.Center
            ) {
                when {
                    preview.isLoading -> {
                        Text("Decrypting & downloading media...", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                    }
                    preview.error != null -> {
                        Text(preview.error, color = Color(0xFFF87171), fontSize = 12.sp)
                    }
                    decodedImage != null -> {
                        ZoomableImageViewport(
                            mediaKey = preview.attachment.mediaId,
                            bitmap = decodedImage,
                            contentDescription = preview.attachment.fileName
                        )
                    }
                    preview.localFile != null && preview.attachment.kind == "video" -> {
                        IsolatedClipVideoViewport(localFile = preview.localFile)
                    }
                    preview.localFile != null -> {
                        Text("Unsupported preview format — use Save As.", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                    }
                }

                if (hasGallery) {
                    GalleryNavButton(
                        isNext = false,
                        onClick = { navigateGallery(-1) },
                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp)
                    )
                    GalleryNavButton(
                        isNext = true,
                        onClick = { navigateGallery(1) },
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp)
                    )
                }
            }

            if (saveFeedback.isNotBlank()) {
                Text(saveFeedback, color = Color(0xFF34D399), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun GalleryNavButton(
    isNext: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (hovered) Color(0xCC161E2E) else Color(0x8A0B0F18))
            .border(0.75.dp, Color(if (hovered) 0x55FFFFFF else 0x2EFFFFFF), CircleShape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isNext) Icons.Rounded.ChevronRight else Icons.Rounded.ChevronLeft,
            contentDescription = if (isNext) "Next image" else "Previous image",
            tint = Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun ZoomableImageViewport(
    mediaKey: String,
    bitmap: androidx.compose.ui.graphics.ImageBitmap,
    contentDescription: String
) {
    var zoom by remember(mediaKey, bitmap) { mutableFloatStateOf(1f) }
    var pan by remember(mediaKey, bitmap) { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    fun clampPan(raw: Offset, z: Float): Offset {
        if (z <= 1.01f || viewportSize.width <= 0 || viewportSize.height <= 0) return Offset.Zero
        val maxX = (viewportSize.width * (z - 1f)) * 0.5f
        val maxY = (viewportSize.height * (z - 1f)) * 0.5f
        return Offset(raw.x.coerceIn(-maxX, maxX), raw.y.coerceIn(-maxY, maxY))
    }

    fun applyZoom(nextZoomRaw: Float, focalPoint: Offset? = null) {
        val nextZ = nextZoomRaw.coerceIn(1f, 5f)
        if (nextZ <= 1.01f) {
            zoom = 1f
            pan = Offset.Zero
            return
        }
        val ratio = nextZ / zoom
        val shifted = if (focalPoint != null && viewportSize.width > 0 && viewportSize.height > 0) {
            val center = Offset(viewportSize.width * 0.5f, viewportSize.height * 0.5f)
            val fromCenter = focalPoint - center
            (pan - fromCenter) * ratio + fromCenter
        } else {
            pan * ratio
        }
        zoom = nextZ
        pan = clampPan(shifted, nextZ)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { viewportSize = it }
            .pointerInput(bitmap) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll) {
                            val change = event.changes.firstOrNull() ?: continue
                            val deltaY = change.scrollDelta.y
                            if (deltaY != 0f) {
                                val factor = if (deltaY < 0f) 1.2f else (1f / 1.2f)
                                applyZoom(zoom * factor, focalPoint = change.position)
                                change.consume()
                            }
                        }
                    }
                }
            }
            .pointerInput(bitmap) {
                detectTapGestures(
                    onDoubleTap = { pos ->
                        if (zoom > 1.2f) applyZoom(1f) else applyZoom(2.5f, focalPoint = pos)
                    }
                )
            }
            .pointerInput(bitmap) {
                detectDragGestures { change, dragAmount ->
                    if (zoom > 1.01f) {
                        change.consume()
                        pan = clampPan(pan + dragAmount, zoom)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = pan.x
                    translationY = pan.y
                }
        )

        // Subtle zoom controls overlay
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xC8101522))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(14.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ZoomPillBtn("−") { applyZoom(zoom - 0.5f) }
            Text(
                text = "${(zoom * 100f).roundToInt()}%",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                style = ClotubeStudioTokens.TabularNumericStyle
            )
            ZoomPillBtn("+") { applyZoom(zoom + 0.5f) }
            if (zoom > 1.01f) {
                ZoomPillBtn("Reset") { applyZoom(1f) }
            }
        }
    }
}

@Composable
private fun ZoomPillBtn(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = ClotubeStudioTokens.SoftIce,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 2.dp)
    )
}

@Composable
private fun IsolatedClipVideoViewport(localFile: File) {
    var clipPlayer by remember(localFile.absolutePath) { mutableStateOf<VideoPlayer?>(null) }
    var engineLabel by remember(localFile.absolutePath) { mutableStateOf("") }
    var initFailed by remember(localFile.absolutePath) { mutableStateOf(false) }
    var scrubberWidthPx by remember { mutableIntStateOf(1) }

    LaunchedEffect(localFile.absolutePath) {
        val created = WatchPartyChatManager.createIsolatedClipPlayer(localFile)
        if (created != null) {
            clipPlayer = created.first
            engineLabel = created.second
            try { created.first.play() } catch (_: Throwable) {}
        } else {
            initFailed = true
        }
    }

    DisposableEffect(localFile.absolutePath) {
        onDispose {
            WatchPartyChatManager.releaseActiveClipPlayer()
            clipPlayer = null
        }
    }

    if (initFailed) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(20.dp)
        ) {
            Text("In-app preview unavailable on this system.", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x2E5B9BF8))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable {
                        try { Desktop.getDesktop().open(localFile) } catch (_: Exception) {}
                    }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text("Open externally", color = ClotubeStudioTokens.SoftIce, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        return
    }

    val active = clipPlayer
    if (active == null) {
        Text("Starting isolated clip player...", color = ClotubeStudioTokens.TextSecondary, fontSize = 11.sp)
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        active.RenderVideo(
            modifier = Modifier
                .fillMaxSize()
                .clickable { active.togglePlayPause() },
            contentScale = ContentScale.Fit,
            applyColorFilter = null
        )

        if (engineLabel.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xAA0E131D))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(engineLabel, color = ClotubeStudioTokens.SoftIce, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Minimal bottom controls (Play/Pause, thin scrubber, independent Mute toggle, duration)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD905070B))))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0x33FFFFFF))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { active.togglePlayPause() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (active.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (active.isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(14.dp)
                    .onSizeChanged { scrubberWidthPx = maxOf(1, it.width) }
                    .pointerHoverIcon(PointerIcon.Hand)
                    .pointerInput(active) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / scrubberWidthPx.toFloat()).coerceIn(0f, 1f)
                            active.seekToFraction(frac, isUserScrub = true)
                        }
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x44FFFFFF))) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(active.positionFraction.coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(ClotubeStudioTokens.CinemaCobalt)
                    )
                }
            }

            Text(
                text = "${formatClipTime(active.currentTimeMs)} / ${formatClipTime(active.totalDurationMs)}",
                color = Color.White,
                fontSize = 10.sp,
                style = ClotubeStudioTokens.TabularNumericStyle
            )

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0x22FFFFFF))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { active.toggleMute() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (active.isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = if (active.isMuted) "Unmute clip" else "Mute clip",
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

private fun formatClipTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val m = totalSec / 60L
    val s = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", m, s)
}
