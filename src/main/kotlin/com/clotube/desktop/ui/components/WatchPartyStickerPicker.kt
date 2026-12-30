package com.clotube.desktop.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.chat.LocalCustomSticker
import com.clotube.desktop.chat.LocalStickerStore
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.chat.WatchPartyStickerStore
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.ui.utils.NativeDarkFilePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent as AwtKeyEvent
import java.io.File

/**
 * Modular Liquid Glass tabbed `Emojis | Stickers` picker anchored cleanly inside the
 * Watch Party Chat footer `Column` above `Share snapshot`.
 *
 * - Single sliding frosted-glass active pill on confirmed click (`SilkSpring`).
 * - Instant hover highlights (zero lazy hover slide).
 * - Lazily loads bounded `128 px` preview bitmaps off-EDT via [WatchPartyStickerStore].
 * - Reports input focus to keep video player keyboard shortcuts safely suppressed.
 */
@Composable
fun WatchPartyStickerPicker(
    quickEmojis: List<String>,
    isFullscreenOverlay: Boolean,
    onSelectEmoji: (String) -> Unit,
    onClose: () -> Unit,
    onInputFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val glassConfig = LocalAmbientGlassConfig.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Emojis, 1 = Stickers
    var searchQuery by remember { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    var renameFocused by remember { mutableStateOf(false) }
    var renamingSticker by remember { mutableStateOf<LocalCustomSticker?>(null) }
    var renameValue by remember { mutableStateOf(TextFieldValue("")) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }
    var localFeedback by remember { mutableStateOf("") }
    var localFeedbackPositive by remember { mutableStateOf(false) }

    val renameFocusRequester = remember { FocusRequester() }
    val allStickers by WatchPartyStickerStore.stickers.collectAsState()
    val filteredStickers = remember(allStickers, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            allStickers
        } else {
            val prefix = allStickers.filter { it.name.lowercase().startsWith(q) }
            val sub = allStickers.filter { !it.name.lowercase().startsWith(q) && it.name.lowercase().contains(q) }
            prefix + sub
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            WatchPartyStickerStore.ensureLoaded()
        }
    }

    LaunchedEffect(searchFocused, renameFocused, activeTab) {
        onInputFocusChanged(activeTab == 1 && (searchFocused || renameFocused))
    }

    LaunchedEffect(renamingSticker?.id) {
        if (renamingSticker != null) {
            runCatching { renameFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(localFeedback) {
        if (localFeedback.isNotBlank()) {
            delay(3_000L)
            localFeedback = ""
        }
    }

    val latestOnClose by rememberUpdatedState(onClose)
    val latestConfirmDeleteId by rememberUpdatedState(confirmDeleteId)
    val latestRenamingSticker by rememberUpdatedState(renamingSticker)

    // Consume Escape strictly inside the picker (delete confirm -> rename -> close picker).
    DisposableEffect(Unit) {
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val dispatcher = KeyEventDispatcher { e ->
            if (e.id != AwtKeyEvent.KEY_PRESSED || e.keyCode != AwtKeyEvent.VK_ESCAPE) {
                return@KeyEventDispatcher false
            }
            when {
                latestConfirmDeleteId != null -> {
                    confirmDeleteId = null
                    true
                }
                latestRenamingSticker != null -> {
                    renamingSticker = null
                    renameFocused = false
                    true
                }
                else -> {
                    latestOnClose()
                    true
                }
            }
        }
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose {
            kfm.removeKeyEventDispatcher(dispatcher)
            onInputFocusChanged(false)
        }
    }

    val tabProgress by animateFloatAsState(
        targetValue = if (activeTab == 1) 1f else 0f,
        animationSpec = FluidMotionKit.SilkSpring,
        label = "sticker_picker_tab_slide"
    )

    val containerAlpha = if (isFullscreenOverlay) {
        (0.84f * glassConfig.glassAlpha).coerceIn(0.68f, 0.92f)
    } else {
        (0.92f * glassConfig.glassAlpha).coerceIn(0.76f, 0.96f)
    }
    val rimBoost = glassConfig.rimIntensity
    val specularRim = remember(rimBoost) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = (0.30f * rimBoost).coerceIn(0.12f, 0.48f)),
                Color.White.copy(alpha = (0.11f * rimBoost).coerceIn(0.05f, 0.24f)),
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

    val shape = remember { RoundedCornerShape(14.dp) }
    val commitRename: () -> Unit = {
        val target = renamingSticker
        val newName = renameValue.text
        if (target != null) {
            scope.launch {
                val updated = withContext(Dispatchers.IO) {
                    WatchPartyStickerStore.renameSticker(target.id, newName)
                }
                if (updated != null) {
                    localFeedback = "Renamed to \"${updated.name}\""
                    localFeedbackPositive = true
                }
                renamingSticker = null
                renameFocused = false
            }
        }
    }

    Box(
        modifier = modifier
            .drawBehind {
                // Dual outer halo for crisp separation over bright/dark video frames.
                drawRoundRect(
                    color = Color(0x55000000),
                    topLeft = Offset(-2.dp.toPx(), 1.dp.toPx()),
                    size = Size(size.width + 4.dp.toPx(), size.height + 4.dp.toPx()),
                    cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx())
                )
                drawRoundRect(
                    color = Color(0x2B000000),
                    topLeft = Offset(-5.dp.toPx(), 3.dp.toPx()),
                    size = Size(size.width + 10.dp.toPx(), size.height + 8.dp.toPx()),
                    cornerRadius = CornerRadius(19.dp.toPx(), 19.dp.toPx())
                )
            }
            .clip(shape)
            .background(Color(0xFF101522).copy(alpha = containerAlpha))
            .background(innerSheen)
            .border(0.75.dp, specularRim, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top segmented switch (`Emojis | Stickers`) + Close micro-button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0x66070A12))
                        .border(0.5.dp, Color(0x1EFFFFFF), RoundedCornerShape(9.dp))
                        .padding(3.dp)
                ) {
                    val pillWidthPx = with(LocalDensity.current) { (maxWidth / 2f).toPx() }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.5f)
                            .height(24.dp)
                            .graphicsLayer {
                                translationX = tabProgress * pillWidthPx
                            }
                            .clip(RoundedCornerShape(7.dp))
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.20f),
                                        Color.White.copy(alpha = 0.11f)
                                    )
                                )
                            )
                            .border(
                                0.5.dp,
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.34f),
                                        ClotubeStudioTokens.SoftIce.copy(alpha = 0.16f)
                                    )
                                ),
                                RoundedCornerShape(7.dp)
                            )
                    )
                    Row(modifier = Modifier.fillMaxSize()) {
                        PickerTabLabel(
                            label = "Emojis",
                            selected = activeTab == 0,
                            onClick = {
                                activeTab = 0
                                confirmDeleteId = null
                                renamingSticker = null
                                renameFocused = false
                                searchFocused = false
                            },
                            modifier = Modifier.weight(1f).height(24.dp)
                        )
                        PickerTabLabel(
                            label = "Stickers",
                            selected = activeTab == 1,
                            onClick = { activeTab = 1 },
                            modifier = Modifier.weight(1f).height(24.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(0x1AFFFFFF))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onClose() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close picker",
                        tint = ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            if (activeTab == 0) {
                // Existing quick emoji tray preserved cleanly in a 6-column grid.
                val emojiRows = remember(quickEmojis) { quickEmojis.chunked(6) }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    emojiRows.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            row.forEach { emoji ->
                                val eInt = remember { MutableInteractionSource() }
                                val eHover by eInt.collectIsHoveredAsState()
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (eHover) Color(0x24FFFFFF) else Color.Transparent)
                                        .hoverable(eInt)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(interactionSource = eInt, indication = null) {
                                            onSelectEmoji(emoji)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = emoji, fontSize = 18.sp)
                                }
                            }
                            repeat((6 - row.size).coerceAtLeast(0)) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                // Stickers Tab: Search + `X / 120` counter + `+ Add` native Win11 dark dialog button.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x70070A12))
                            .border(
                                0.75.dp,
                                if (searchFocused) ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.72f) else Color(0x20FFFFFF),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = if (searchFocused) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search stickers...",
                                    color = ClotubeStudioTokens.TextMuted,
                                    fontSize = 10.5.sp,
                                    maxLines = 1
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it.take(32) },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 10.5.sp),
                                cursorBrush = SolidColor(ClotubeStudioTokens.CinemaCobalt),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { searchFocused = it.isFocused }
                                    .onPreviewKeyEvent { ev ->
                                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                                            if (searchQuery.isNotEmpty()) {
                                                searchQuery = ""
                                            } else {
                                                onClose()
                                            }
                                            true
                                        } else {
                                            false
                                        }
                                    }
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search",
                                tint = ClotubeStudioTokens.TextMuted,
                                modifier = Modifier
                                    .size(12.dp)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { searchQuery = "" }
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0x18FFFFFF))
                            .border(0.5.dp, Color(0x1CFFFFFF), RoundedCornerShape(7.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${allStickers.size} / ${LocalStickerStore.MAX_CUSTOM_STICKERS}",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }

                    val addInt = remember { MutableInteractionSource() }
                    val addHovered by addInt.collectIsHoveredAsState()
                    Row(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (addHovered) Color(0x475B9BF8) else Color(0x2E5B9BF8))
                            .border(
                                0.75.dp,
                                if (addHovered) ClotubeStudioTokens.SoftIce.copy(alpha = 0.65f) else ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.45f),
                                RoundedCornerShape(8.dp)
                            )
                            .hoverable(addInt)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = addInt, indication = null) {
                                NativeDarkFilePicker.pickFile(
                                    title = "Add Custom Sticker",
                                    filters = listOf(
                                        "Sticker Images (*.png;*.webp;*.jpg;*.jpeg;*.gif)" to "*.png;*.webp;*.jpg;*.jpeg;*.gif",
                                        "All Files (*.*)" to "*.*"
                                    )
                                ) { selectedPath ->
                                    WatchPartyChatManager.importCustomStickers(listOf(File(selectedPath)))
                                }
                            }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = Color(0xFFDBEAFE), modifier = Modifier.size(13.dp))
                        Text("Add", color = Color(0xFFDBEAFE), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Inline Liquid Glass rename bar (Enter save / Esc cancel).
                val renameTarget = renamingSticker
                if (renameTarget != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x99080B14))
                            .border(0.75.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, tint = ClotubeStudioTokens.SoftIce, modifier = Modifier.size(12.dp))
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            BasicTextField(
                                value = renameValue,
                                onValueChange = { next ->
                                    if (next.text.length <= LocalStickerStore.MAX_NAME_LENGTH) {
                                        renameValue = next
                                    }
                                },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 10.5.sp),
                                cursorBrush = SolidColor(ClotubeStudioTokens.CinemaCobalt),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(renameFocusRequester)
                                    .onFocusChanged { renameFocused = it.isFocused }
                                    .onPreviewKeyEvent { ev ->
                                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        when (ev.key) {
                                            Key.Enter -> {
                                                commitRename()
                                                true
                                            }
                                            Key.Escape -> {
                                                renamingSticker = null
                                                renameFocused = false
                                                true
                                            }
                                            else -> false
                                        }
                                    }
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Save name",
                            tint = Color(0xFF34D399),
                            modifier = Modifier
                                .size(14.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { commitRename() }
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel rename",
                            tint = ClotubeStudioTokens.TextMuted,
                            modifier = Modifier
                                .size(14.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    renamingSticker = null
                                    renameFocused = false
                                }
                        )
                    }
                }

                // 4-column scrollable sticker grid or concise empty state.
                if (filteredStickers.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(104.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x40070A12))
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (allStickers.isEmpty()) {
                                "No custom stickers yet. Click + Add or choose Save as Sticker on any chat image."
                            } else {
                                "No stickers match \"$searchQuery\"."
                            },
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 76.dp, max = 204.dp),
                        contentPadding = PaddingValues(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filteredStickers, key = { it.id }) { sticker ->
                            StickerPickerTile(
                                sticker = sticker,
                                confirmingDelete = confirmDeleteId == sticker.id,
                                onSend = {
                                    WatchPartyChatManager.sendSticker(sticker.id)
                                    onClose()
                                },
                                onStartRename = {
                                    confirmDeleteId = null
                                    renamingSticker = sticker
                                    renameValue = TextFieldValue(sticker.name, TextRange(sticker.name.length))
                                },
                                onRequestDelete = {
                                    renamingSticker = null
                                    confirmDeleteId = sticker.id
                                },
                                onCancelDelete = {
                                    confirmDeleteId = null
                                },
                                onConfirmDelete = {
                                    confirmDeleteId = null
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            WatchPartyStickerStore.deleteSticker(sticker.id)
                                        }
                                        if (ok) {
                                            localFeedback = "Deleted \"${sticker.name}\""
                                            localFeedbackPositive = false
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                // Inline non-blocking status feedback line (import / duplicate / limit / rename / delete).
                val statusMessage = localFeedback.ifBlank { WatchPartyChatManager.dropNoticeText }
                if (statusMessage.isNotBlank()) {
                    val statusColor = when {
                        localFeedbackPositive ||
                            statusMessage.startsWith("Saved", ignoreCase = true) ||
                            statusMessage.startsWith("Added", ignoreCase = true) -> Color(0xFF34D399)
                        statusMessage.contains("Already", ignoreCase = true) -> ClotubeStudioTokens.SoftIce
                        else -> Color(0xFFFBBF24)
                    }
                    Text(
                        text = statusMessage,
                        color = statusColor,
                        fontSize = 9.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerTabLabel(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (!selected && hovered) Color(0x12FFFFFF) else Color.Transparent)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = when {
                selected -> Color.White
                hovered -> Color(0xFFDCE4F0)
                else -> ClotubeStudioTokens.TextSecondary
            },
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun StickerPickerTile(
    sticker: LocalCustomSticker,
    confirmingDelete: Boolean,
    onSend: () -> Unit,
    onStartRename: () -> Unit,
    onRequestDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val previewBmp by produceState<ImageBitmap?>(initialValue = null, key1 = sticker.id) {
        value = withContext(Dispatchers.IO) {
            WatchPartyStickerStore.getPreviewBitmap(sticker.id)
        }
    }

    ContextMenuArea(
        items = {
            listOf(
                ContextMenuItem("Rename") { onStartRename() },
                ContextMenuItem("Delete") { onRequestDelete() }
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    when {
                        confirmingDelete -> Color(0x38E11D48)
                        hovered -> Color(0x28FFFFFF)
                        else -> Color(0x14FFFFFF)
                    }
                )
                .drawBehind {
                    val strokeColor = when {
                        confirmingDelete -> Color(0x88FB7185)
                        hovered -> Color(0x45FFFFFF)
                        else -> Color(0x14FFFFFF)
                    }
                    drawRoundRect(
                        color = strokeColor,
                        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                        style = Stroke(width = 0.75.dp.toPx())
                    )
                }
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = interaction, indication = null) {
                    if (!confirmingDelete) onSend()
                },
            contentAlignment = Alignment.Center
        ) {
            if (previewBmp != null) {
                Image(
                    bitmap = previewBmp!!,
                    contentDescription = sticker.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp)
                )
            } else {
                Text(
                    text = sticker.name.take(2),
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (confirmingDelete) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xDA1A0B12))
                        .padding(3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Delete?",
                        color = Color(0xFFFECDD3),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFE11D48))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onConfirmDelete() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = "Confirm delete", tint = Color.White, modifier = Modifier.size(12.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color(0x33FFFFFF))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onCancelDelete() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel delete", tint = Color.White, modifier = Modifier.size(12.dp))
                        }
                    }
                }
            } else if (hovered) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xCC0A0E18))
                        .padding(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(15.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onStartRename() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Rename sticker", tint = Color(0xFFCBD5E1), modifier = Modifier.size(10.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(15.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onRequestDelete() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete sticker", tint = Color(0xFFFCA5A5), modifier = Modifier.size(10.dp))
                    }
                }
            }
        }
    }
}
