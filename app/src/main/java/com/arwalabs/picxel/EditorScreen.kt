package com.arwalabs.picxel

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Healing
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LayersClear
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.min

// ---------------------------------------------------------------------------
// Zoomable painting canvas with normalized coordinate conversion.
// ---------------------------------------------------------------------------

class EditorCanvasState {
    var scale by mutableFloatStateOf(1f)
    var offsetX by mutableFloatStateOf(0f)
    var offsetY by mutableFloatStateOf(0f)

    fun reset() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }
}

/**
 * External crop-mode transform: smooth pinch zoom (1x..6x) plus pan, fully
 * clamped so the photo can never fly off-screen or leave empty gaps inside
 * the crop rect. Owned by the crop tool, applied by the canvas geometry.
 */
class CropTransformState {
    var scale by mutableFloatStateOf(1f)
    var offsetX by mutableFloatStateOf(0f)
    var offsetY by mutableFloatStateOf(0f)

    fun reset() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }

    /** Keep the image over the viewport: no gaps at any zoom level. */
    fun clamp(canvasW: Float, canvasH: Float, dw: Float, dh: Float) {
        if (scale <= 1.001f) {
            offsetX = 0f
            offsetY = 0f
            return
        }
        val maxX = ((dw - canvasW) / 2f).coerceAtLeast(0f)
        val maxY = ((dh - canvasH) / 2f).coerceAtLeast(0f)
        offsetX = offsetX.coerceIn(-maxX, maxX)
        offsetY = offsetY.coerceIn(-maxY, maxY)
    }
}

@Composable
fun EditorCanvas(
    bitmap: Bitmap?,
    state: EditorCanvasState,
    modifier: Modifier = Modifier,
    allowPanZoom: Boolean = true,
    checkerboard: Boolean = false,
    onTap: ((nx: Float, ny: Float) -> Unit)? = null,
    onDragStart: ((nx: Float, ny: Float) -> Unit)? = null,
    onDrag: ((nx: Float, ny: Float) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    overlay: (DrawScope.(toScreen: (Float, Float) -> Offset, toImage: (Float, Float) -> Offset) -> Unit)? = null,
    // Crop-mode extras: when a crop transform + grab callbacks are provided,
    // the canvas runs a unified gesture loop — pinch zoom (1x..6x) + pan
    // anywhere on the photo, while handle hits are handed to the tool via
    // [onGrabDrag] so zooming never fights the crop frame.
    cropTransform: CropTransformState? = null,
    onGrabTest: ((screenX: Float, screenY: Float) -> Boolean)? = null,
    onGrabDrag: ((screenX: Float, screenY: Float) -> Unit)? = null,
    onGrabEnd: (() -> Unit)? = null,
    onViewportChanged: ((Int, Int) -> Unit)? = null,
) {
    var canvasW by remember { mutableIntStateOf(1) }
    var canvasH by remember { mutableIntStateOf(1) }

    val currentGrabTest by rememberUpdatedState(onGrabTest)
    val currentGrabDrag by rememberUpdatedState(onGrabDrag)
    val currentGrabEnd by rememberUpdatedState(onGrabEnd)
    val currentBitmap by rememberUpdatedState(bitmap)
    val cropActive = cropTransform != null && onGrabTest != null && onGrabDrag != null

    fun geometry(bitmap: Bitmap): FloatArray {
        val t = cropTransform
        val zoom = t?.scale ?: state.scale
        val panX = t?.offsetX ?: state.offsetX
        val panY = t?.offsetY ?: state.offsetY
        val s = min(canvasW.toFloat() / bitmap.width, canvasH.toFloat() / bitmap.height) * zoom
        val dw = bitmap.width * s
        val dh = bitmap.height * s
        val ox = (canvasW - dw) / 2f + panX
        val oy = (canvasH - dh) / 2f + panY
        return floatArrayOf(ox, oy, dw, dh)
    }

    val base = modifier
        .fillMaxSize()
        .onSizeChanged {
            canvasW = it.width; canvasH = it.height
            onViewportChanged?.invoke(it.width, it.height)
        }

    var chained = base
    if (cropActive) {
        chained = chained.pointerInput(cropTransform) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val grabbed = currentGrabTest?.invoke(down.position.x, down.position.y) == true
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (grabbed && pressed.size == 1) {
                            // One of the crop handles / edges / inner box owns this gesture.
                            val p = pressed.first().position
                            currentGrabDrag?.invoke(p.x, p.y)
                        } else if (pressed.size >= 2 || (cropTransform != null && cropTransform.scale > 1.01f)) {
                            // Allow 2-finger pinch zoom/pan anytime, and 1-finger pan only when zoomed in.
                            val b = currentBitmap
                            val t = cropTransform
                            if (b != null && t != null) {
                                var panX = 0f
                                var panY = 0f
                                pressed.forEach {
                                    panX += it.position.x - it.previousPosition.x
                                    panY += it.position.y - it.previousPosition.y
                                }
                                panX /= pressed.size
                                panY /= pressed.size
                                var zoom = 1f
                                if (pressed.size >= 2) {
                                    val a = pressed[0]
                                    val c = pressed[1]
                                    val d0 = hypot(
                                        a.previousPosition.x - c.previousPosition.x,
                                        a.previousPosition.y - c.previousPosition.y,
                                    )
                                    val d1 = hypot(
                                        a.position.x - c.position.x,
                                        a.position.y - c.position.y,
                                    )
                                    if (d0 > 1f) zoom = (d1 / d0).coerceIn(0.85f, 1.15f)
                                }
                                var cx = 0f
                                var cy = 0f
                                pressed.forEach { cx += it.position.x; cy += it.position.y }
                                cx /= pressed.size
                                cy /= pressed.size
                                if (zoom != 1f || panX != 0f || panY != 0f) {
                                    val fit = min(canvasW.toFloat() / b.width, canvasH.toFloat() / b.height)
                                    val oldScale = t.scale
                                    val newScale = (oldScale * zoom).coerceIn(1f, 6f)
                                    val ratio = if (oldScale > 0f) newScale / oldScale else 1f
                                    val s = fit * oldScale
                                    val ox = (canvasW - b.width * s) / 2f + t.offsetX
                                    val oy = (canvasH - b.height * s) / 2f + t.offsetY
                                    t.scale = newScale
                                    t.offsetX = cx - (cx - ox) * ratio - (canvasW - b.width * fit * newScale) / 2f + panX
                                    t.offsetY = cy - (cy - oy) * ratio - (canvasH - b.height * fit * newScale) / 2f + panY
                                    t.clamp(
                                        canvasW.toFloat(), canvasH.toFloat(),
                                        b.width * fit * newScale, b.height * fit * newScale,
                                    )
                                }
                            }
                        }
                        event.changes.forEach { it.consume() }
                    }
                } finally {
                    if (grabbed) currentGrabEnd?.invoke()
                }
            }
        }
    } else {
        if (allowPanZoom && onTap == null && onDragStart == null) {
            chained = chained.pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    state.scale = (state.scale * zoom).coerceIn(1f, 8f)
                    state.offsetX += pan.x
                    state.offsetY += pan.y
                }
            }
        }
        if (onTap != null) {
            chained = chained.pointerInput(bitmap, onTap) {
                detectTapGestures { pos ->
                    bitmap ?: return@detectTapGestures
                    val g = geometry(bitmap)
                    onTap(
                        ((pos.x - g[0]) / g[2]).coerceIn(0f, 1f),
                        ((pos.y - g[1]) / g[3]).coerceIn(0f, 1f),
                    )
                }
            }
        }
        if (onDragStart != null && onDrag != null) {
            chained = chained.pointerInput(bitmap, onDragStart, onDrag) {
                detectDragGestures(
                    onDragStart = { pos ->
                        bitmap ?: return@detectDragGestures
                        val g = geometry(bitmap)
                        onDragStart(
                            ((pos.x - g[0]) / g[2]).coerceIn(0f, 1f),
                            ((pos.y - g[1]) / g[3]).coerceIn(0f, 1f),
                        )
                    },
                    onDrag = { change, _ ->
                        bitmap ?: return@detectDragGestures
                        val pos = change.position
                        val g = geometry(bitmap)
                        onDrag(
                            ((pos.x - g[0]) / g[2]).coerceIn(0f, 1f),
                            ((pos.y - g[1]) / g[3]).coerceIn(0f, 1f),
                        )
                    },
                    onDragEnd = { onDragEnd?.invoke() },
                )
            }
        }
    }

    Canvas(modifier = chained) {
        if (bitmap == null || bitmap.isRecycled) return@Canvas
        val g = geometry(bitmap)
        if (checkerboard) {
            val cell = 24f
            var x = 0f
            while (x < size.width) {
                var y = 0f
                while (y < size.height) {
                    val dark = ((x / cell + y / cell).toInt() % 2) == 0
                    drawRect(
                        color = if (dark) Color(0xFF3A3A3A) else Color(0xFF2E2E2E),
                        topLeft = Offset(x, y),
                        size = Size(cell, cell),
                    )
                    y += cell
                }
                x += cell
            }
        }
        drawImage(
            image = bitmap.asImageBitmap(),
            srcOffset = IntOffset(0, 0),
            srcSize = IntSize(bitmap.width, bitmap.height),
            dstOffset = IntOffset(g[0].toInt(), g[1].toInt()),
            dstSize = IntSize(g[2].toInt().coerceAtLeast(1), g[3].toInt().coerceAtLeast(1)),
            filterQuality = FilterQuality.Medium,
        )
        overlay?.invoke(
            this,
            { nx, ny -> Offset(g[0] + nx * g[2], g[1] + ny * g[3]) },
            { sx, sy -> Offset((sx - g[0]) / g[2], (sy - g[1]) / g[3]) },
        )
    }
}

// ---------------------------------------------------------------------------
// Shared small composables
// ---------------------------------------------------------------------------

@Composable
fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String = "%.2f".format(value), onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = PicxelColors.TextSecondary, fontSize = 12.sp)
            Text(valueText, color = PicxelColors.TextPrimary, fontSize = 12.sp)
        }
        Slider(value = value, valueRange = range, onValueChange = onChange)
    }
}

@Composable
fun <T> ChipRow(options: List<T>, selected: T, onSelect: (T) -> Unit, label: (T) -> String = { it.toString() }) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { opt ->
            FilterChip(
                selected = opt == selected,
                onClick = { onSelect(opt) },
                label = { Text(label(opt), fontSize = 12.sp) },
            )
        }
    }
}

@Composable
fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = PicxelColors.Accent,
            contentColor = Color.White,
            disabledContainerColor = PicxelColors.PanelRaised,
            disabledContentColor = PicxelColors.TextSecondary,
        ),
        modifier = Modifier.height(44.dp),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---------------------------------------------------------------------------
// ToolBridge: panels register canvas gesture handlers / overlay painters here.
// ---------------------------------------------------------------------------

typealias OverlayPainter = DrawScope.(toScreen: (Float, Float) -> Offset, toImage: (Float, Float) -> Offset) -> Unit

class ToolBridge {
    val onTap = mutableStateOf<((Float, Float) -> Unit)?>(null)
    val onDragStart = mutableStateOf<((Float, Float) -> Unit)?>(null)
    val onDrag = mutableStateOf<((Float, Float) -> Unit)?>(null)
    val onDragEnd = mutableStateOf<(() -> Unit)?>(null)
    val overlay = mutableStateOf<OverlayPainter?>(null)
    /** Live canvas viewport size in px (screen-space hit testing for crop). */
    val canvasSize = mutableStateOf(IntSize.Zero)
    /** Active crop-mode transform (null unless the crop tool is active). */
    val cropTransform = mutableStateOf<CropTransformState?>(null)
    val onGrabTest = mutableStateOf<((Float, Float) -> Boolean)?>(null)
    val onGrabDrag = mutableStateOf<((Float, Float) -> Unit)?>(null)
    val onGrabEnd = mutableStateOf<(() -> Unit)?>(null)

    fun clear() {
        onTap.value = null
        onDragStart.value = null
        onDrag.value = null
        onDragEnd.value = null
        overlay.value = null
        cropTransform.value = null
        onGrabTest.value = null
        onGrabDrag.value = null
        onGrabEnd.value = null
    }
}

// ---------------------------------------------------------------------------
// iOS-style glass chrome: translucent surfaces, hairline borders, circular
// top-bar buttons and the floating icon+label bottom bar.
// ---------------------------------------------------------------------------

// Matte dark chrome tokens matching Picsart Pro (#0D0D0F / #18181B / #27272A)
val GlassSurfaceColor = Color(0xFF1E1E22)      // raised pill surface
val GlassSurfaceColorDeep = Color(0xF518181B)  // floating sheet surface
val SheetColor = Color(0xFF18181B)             // matte tool sheet
val GlassBorderColor = Color(0xFF27272A)       // hairline border
val GlassActiveTint = Color(0x28E11D8F)        // subtle magenta wash
val GlassActiveBorder = Color(0x99E11D8F)      // crisp accent border

/** 48dp-target clean icon button used across the editor and studio top bars. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = PicxelColors.TextPrimary,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.30f),
            modifier = Modifier.size(22.dp),
        )
    }
}

private data class EditorTabDef(val id: String, val label: String, val icon: ImageVector)

private val EDITOR_TABS = listOf(
    EditorTabDef("tools", "Tools", PicxelIcons.Tools),
    EditorTabDef("effects", "Effects", PicxelIcons.Fx),
    EditorTabDef("retouch", "Retouch", PicxelIcons.Retouch),
    EditorTabDef("removebg", "Remove BG", PicxelIcons.RemoveBg),
    EditorTabDef("sticker", "Sticker", PicxelIcons.Sticker),
    EditorTabDef("cutout", "Cutout", PicxelIcons.Cutout),
    EditorTabDef("text", "Text", PicxelIcons.Text),
)

/** Clean Picsart Pro bottom-bar item: thin 22dp vector icon, 10sp label, subtle magenta active dot. */
@Composable
private fun EditorBottomTab(
    tab: EditorTabDef,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val iconTint by animateColorAsState(
        targetValue = if (selected) PicxelColors.TextPrimary else PicxelColors.TextSecondary,
        label = "tabIcon",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(58.dp)
            .clickable { onClick() }
            .padding(horizontal = 2.dp),
    ) {
        if (selected) {
            Box(
                Modifier
                    .size(width = 48.dp, height = 50.dp)
                    .background(PicxelColors.PanelRaised, RoundedCornerShape(10.dp))
                    .align(Alignment.Center),
            )
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 7.dp, end = 6.dp)
                    .size(7.dp)
                    .background(PicxelColors.AccentSoft, CircleShape),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                tab.icon,
                contentDescription = tab.label,
                tint = iconTint,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                tab.label,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = iconTint,
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Editor screen: glass top bar, canvas, floating glass bottom bar, panels.
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: EditorViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val canvasState = remember { EditorCanvasState() }
    val bridge = remember { ToolBridge() }

    LaunchedEffect(Unit) {
        val picked = PendingImage.consume()
        if (picked != null) {
            vm.load(picked)
        } else if (vm.preview.value == null && vm.statusText.value.isEmpty()) {
            vm.statusText.value = "No photo selected — pick one from the gallery"
        }
    }

    val currentTab = remember { mutableStateOf("tools") }
    val activeTool = remember { mutableStateOf<String?>(null) }
    val showToolsPopover = remember { mutableStateOf(true) }
    val showAiSheet = remember { mutableStateOf(false) }
    val showExportDialog = remember { mutableStateOf(false) }
    val showTextStudio = remember { mutableStateOf(false) }
    val exportBusy = remember { mutableStateOf(false) }
    val savedMsg = remember { mutableStateOf("") }

    // clear gestures whenever the tab or tool changes
    LaunchedEffect(currentTab.value, activeTool.value) { bridge.clear() }

    Box(Modifier.fillMaxSize().background(PicxelColors.Background)) {
        Column(Modifier.fillMaxSize()) {
            // ------------------------------- minimalist icon-only top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(PicxelColors.Background)
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(
                    icon = PicxelIcons.Close,
                    contentDescription = "Close",
                    onClick = onBack,
                )
                Spacer(Modifier.weight(1f))
                GlassIconButton(
                    icon = PicxelIcons.Undo,
                    contentDescription = "Undo",
                    onClick = { vm.undo() },
                    enabled = vm.canUndo.value,
                )
                GlassIconButton(
                    icon = PicxelIcons.Redo,
                    contentDescription = "Redo",
                    onClick = { vm.redo() },
                    enabled = vm.canRedo.value,
                )
                GlassIconButton(
                    icon = PicxelIcons.Download,
                    contentDescription = "Quick Save",
                    enabled = vm.preview.value != null && !vm.busy.value,
                    onClick = {
                        vm.statusText.value = "Saving..."
                        scope.launch {
                            val u = vm.export(AppContext.get(), "jpeg")
                            vm.statusText.value = if (u != null) "Saved to Pictures/Picxel" else "Save failed"
                        }
                    },
                )
                Spacer(Modifier.weight(1f))
                GlassIconButton(
                    icon = PicxelIcons.ArrowNext,
                    contentDescription = "Next / Export",
                    onClick = { showExportDialog.value = true },
                    enabled = vm.preview.value != null,
                )
            }

            // ------------------------------------------------ canvas
            Box(Modifier.weight(1f).fillMaxWidth().background(PicxelColors.Canvas)) {
                EditorCanvas(
                    bitmap = vm.preview.value,
                    state = canvasState,
                    checkerboard = vm.proxy.value?.let { !it.isRecycled && it.hasAlpha() } == true,
                    onTap = bridge.onTap.value,
                    onDragStart = bridge.onDragStart.value,
                    onDrag = bridge.onDrag.value,
                    onDragEnd = bridge.onDragEnd.value,
                    overlay = bridge.overlay.value,
                    cropTransform = bridge.cropTransform.value,
                    onGrabTest = bridge.onGrabTest.value,
                    onGrabDrag = bridge.onGrabDrag.value,
                    onGrabEnd = bridge.onGrabEnd.value,
                    onViewportChanged = { w, h -> bridge.canvasSize.value = IntSize(w, h) },
                )
                if (vm.busy.value) {
                    Box(Modifier.fillMaxSize().zIndex(4f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = PicxelColors.Accent)
                    }
                }
                if (vm.statusText.value.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = PicxelColors.Panel,
                        border = BorderStroke(1.dp, PicxelColors.Divider),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp, start = 16.dp, end = 16.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Filled.Info,
                                contentDescription = null,
                                tint = PicxelColors.AccentSoft,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                vm.statusText.value,
                                color = PicxelColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 2,
                            )
                        }
                    }
                }

                // Left-anchored Picsart Pro 4-column Tools popover floating directly above bottom bar
                if (currentTab.value == "tools" && activeTool.value == null && showToolsPopover.value) {
                    ToolsPopoverGrid(
                        onSelect = { toolId ->
                            activeTool.value = toolId
                            showToolsPopover.value = false
                        },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .zIndex(2f),
                    )
                }

                // Floating "Edit with AI" pill anchored bottom-right matching Picsart screenshot
                if (activeTool.value == null && currentTab.value == "tools") {
                    Surface(
                        onClick = { showAiSheet.value = true },
                        shape = RoundedCornerShape(28.dp),
                        color = PicxelColors.PanelRaised,
                        border = BorderStroke(1.dp, PicxelColors.BorderStrong),
                        shadowElevation = 10.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 10.dp, bottom = 12.dp)
                            .zIndex(3f),
                    ) {
                        Row(
                            Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Edit with AI",
                                color = PicxelColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(PicxelColors.AccentSoft, PicxelColors.Accent),
                                        ),
                                        CircleShape,
                                    ),
                            ) {
                                Icon(
                                    PicxelIcons.AiImageBadge,
                                    contentDescription = "Edit with AI",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            // ------------------------------------------------ panel area
            Box(Modifier.fillMaxWidth().background(PicxelColors.Background)) {
                Column(Modifier.fillMaxWidth().imePadding()) {
                    when (currentTab.value) {
                        "tools" -> if (activeTool.value != null) ToolsPanel(vm, activeTool, bridge)
                        "effects" -> EffectsPanel(vm)
                        "retouch" -> RetouchPanel(vm, bridge)
                        "removebg" -> QuickRemoveBgPanel(vm)
                        "sticker" -> StickerPanel(vm)
                        "cutout" -> CutoutPanel(vm, bridge)
                        "text" -> {
                            Surface(
                                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                                color = PicxelColors.Panel,
                                border = BorderStroke(1.dp, PicxelColors.Divider),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(
                                        "Text Studio: typography, bends, strokes, 3D depth, shadows and saved projects.",
                                        color = PicxelColors.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    ActionButton("Open Text Studio") { showTextStudio.value = true }
                                }
                            }
                        }
                    }
                }
            }

            // ---------------------------------- clean 7-item Picsart bottom bar
            Surface(
                color = PicxelColors.Background,
                border = BorderStroke(0.5.dp, PicxelColors.Divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EDITOR_TABS.forEach { tab ->
                        EditorBottomTab(
                            tab = tab,
                            selected = currentTab.value == tab.id,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (tab.id == "tools" && currentTab.value == "tools") {
                                    if (activeTool.value != null) {
                                        activeTool.value = null
                                        showToolsPopover.value = true
                                    } else {
                                        showToolsPopover.value = !showToolsPopover.value
                                    }
                                } else {
                                    currentTab.value = tab.id
                                    activeTool.value = null
                                    if (tab.id == "tools") showToolsPopover.value = true
                                    if (tab.id == "text") showTextStudio.value = true
                                }
                            },
                        )
                    }
                }
            }
        }

        // ------------------------------------------------- Text Studio overlay
        if (showTextStudio.value) {
            TextStudioScreen(vm = vm, onClose = { showTextStudio.value = false })
        }
    }

    // ----------------------------------------- "Edit with AI" quick-action sheet
    if (showAiSheet.value) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAiSheet.value = false },
            sheetState = sheetState,
            containerColor = PicxelColors.Panel,
            contentColor = PicxelColors.TextPrimary,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(28.dp)
                            .background(
                                Brush.linearGradient(listOf(PicxelColors.AccentSoft, PicxelColors.Accent)),
                                CircleShape,
                            ),
                    ) {
                        Icon(
                            PicxelIcons.Sparkle,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        "Edit with AI",
                        color = PicxelColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(4.dp))
                val actions = listOf(
                    Triple("AI Enhance", "Denoise, sharpen & upscale x2 offline", PicxelIcons.AiEnhance) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "tools"
                        activeTool.value = "ai_enhance"
                    },
                    Triple("Remove BG", "Instant offline subject cutout (U2-Netp)", PicxelIcons.RemoveBg) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "removebg"
                        activeTool.value = null
                    },
                    Triple("AI Object Remove", "Brush over distractions to erase seamlessly", PicxelIcons.AiReplace) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "tools"
                        activeTool.value = "ai_replace"
                    },
                    Triple("AI Expand", "Extend image borders with smart fill", PicxelIcons.AiExpand) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "tools"
                        activeTool.value = "ai_expand"
                    },
                    Triple("Auto Retouch", "Smooth skin & polish portrait tones", PicxelIcons.Retouch) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "retouch"
                        activeTool.value = null
                    },
                )
                actions.forEach { (meta, onTap) ->
                    Surface(
                        onClick = onTap,
                        shape = RoundedCornerShape(14.dp),
                        color = PicxelColors.PanelRaised,
                        border = BorderStroke(1.dp, PicxelColors.Divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                meta.third,
                                contentDescription = meta.first,
                                tint = PicxelColors.AccentSoft,
                                modifier = Modifier.size(22.dp),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(meta.first, color = PicxelColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(meta.second, color = PicxelColors.TextSecondary, fontSize = 11.sp)
                            }
                            Icon(
                                PicxelIcons.ArrowNext,
                                contentDescription = null,
                                tint = PicxelColors.TextSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    if (showExportDialog.value) {
        AlertDialog(
            onDismissRequest = { if (!exportBusy.value) showExportDialog.value = false },
            title = { Text("Export full-resolution") },
            text = {
                Column {
                    if (exportBusy.value) {
                        CircularProgressIndicator()
                        Text("Replaying edits on the untouched original…")
                    } else {
                        Text("Edits are applied to the original photo and saved to Pictures/Picxel.")
                        savedMsg.value.takeIf { it.isNotEmpty() }?.let {
                            Text(it, color = PicxelColors.Ok)
                        }
                    }
                }
            },
            confirmButton = {
                if (!exportBusy.value) {
                    Row {
                        TextButton(onClick = {
                            exportBusy.value = true
                            scope.launch {
                                val u = vm.export(AppContext.get(), "jpeg")
                                exportBusy.value = false
                                savedMsg.value = if (u != null) "Saved JPEG to gallery" else "Save failed"
                            }
                        }) { Text("JPEG 95%") }
                        TextButton(onClick = {
                            exportBusy.value = true
                            scope.launch {
                                val u = vm.export(AppContext.get(), "png")
                                exportBusy.value = false
                                savedMsg.value = if (u != null) "Saved PNG to gallery" else "Save failed"
                            }
                        }) { Text("PNG") }
                    }
                }
            },
            dismissButton = {
                if (!exportBusy.value) TextButton(onClick = { showExportDialog.value = false }) { Text("Close") }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Tab panels
// ---------------------------------------------------------------------------

/** Retouch: spot heal + dodge (tap tools), guided skin smoothing. */
@Composable
fun RetouchPanel(vm: EditorViewModel, bridge: ToolBridge) {
    val radius = remember { mutableFloatStateOf(0.035f) }
    val smooth = remember { mutableFloatStateOf(0.6f) }
    val mode = remember { mutableStateOf("heal") }

    LaunchedEffect(mode.value) {
        if (mode.value == "smooth") {
            bridge.onTap.value = null
            bridge.onDragStart.value = null
            bridge.onDrag.value = null
        } else {
            bridge.onTap.value = { nx, ny ->
                if (mode.value == "heal") {
                    vm.commit(EditOp.SpotHeal(nx, ny, radius.value))
                } else {
                    vm.commit(EditOp.Dodge(nx, ny, radius.value * 2f, 0.75f))
                }
            }
        }
    }

    Column(Modifier.padding(12.dp)) {
        ChipRow(
            options = listOf("heal", "smooth", "brighten"),
            selected = mode.value,
            onSelect = { mode.value = it },
            label = { mapOf("heal" to "Spot Heal", "smooth" to "Smooth Skin", "brighten" to "Brighten")[it] ?: it },
        )
        Spacer(Modifier.height(8.dp))
        if (mode.value == "smooth") {
            SliderRow("Strength", smooth.value, 0.1f..1f) { smooth.value = it }
            ActionButton("Apply smoothing") { vm.commit(EditOp.Smooth(smooth.value)) }
        } else {
            SliderRow("Brush radius", radius.value, 0.01f..0.15f) { radius.value = it }
            Text(
                if (mode.value == "heal") "Tap blemishes — each tap heals instantly (Telea inpainting)."
                else "Tap areas to brighten them.",
                color = PicxelColors.TextSecondary,
                fontSize = 11.sp,
            )
        }
    }
}

/** In-editor quick background removal (full studio lives in the gallery flow). */
@Composable
fun QuickRemoveBgPanel(vm: EditorViewModel) {
    val model = remember { mutableStateOf("bg_fast") }
    val manager = remember { AiModelManager(AppContext.get()) }
    val scope = rememberCoroutineScope()
    val download = remember { ModelDownloadController() }

    Surface(
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = PicxelColors.Panel,
        border = BorderStroke(1.dp, PicxelColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            ChipRow(
                options = listOf("bg_fast", "bg_ultra"),
                selected = model.value,
                onSelect = { model.value = it },
                label = { AiModels.byId(it).displayName },
            )
            Text(
                AiModels.byId(model.value).description,
                color = PicxelColors.TextSecondary,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(8.dp))
            val current = AiModels.byId(model.value)
            val ready = manager.isDownloaded(current)
            ActionButton(
                if (ready) "Remove background" else "Fetch model & remove background",
                enabled = !vm.busy.value,
            ) {
                if (manager.isDownloaded(current)) {
                    vm.commit(EditOp.AiRemoveBg(model.value))
                } else {
                    download.start(current, scope, manager) {
                        vm.commit(EditOp.AiRemoveBg(model.value))
                    }
                }
            }
        }
    }
    ModelDownloadSheet(download)
}

/** Sticker tray: resource name paired with its drawable for visual previews. */
private val STICKER_DEFS = listOf(
    "sticker_heart" to R.drawable.sticker_heart,
    "sticker_star" to R.drawable.sticker_star,
    "sticker_sparkle" to R.drawable.sticker_sparkle,
    "sticker_crown" to R.drawable.sticker_crown,
    "sticker_arrow" to R.drawable.sticker_arrow,
    "sticker_bubble" to R.drawable.sticker_bubble,
    "sticker_glasses" to R.drawable.sticker_glasses,
    "sticker_mustache" to R.drawable.sticker_mustache,
    "sticker_lightning" to R.drawable.sticker_lightning,
    "sticker_flower" to R.drawable.sticker_flower,
)

@Composable
fun StickerPanel(vm: EditorViewModel) {
    Column(Modifier.padding(12.dp)) {
        Text(
            "Tap a sticker to add it; drag it on the canvas with the Text tab handles.",
            color = PicxelColors.TextSecondary,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            STICKER_DEFS.forEach { (name, res) ->
                Surface(
                    onClick = {
                        vm.addOverlay(
                            OverlayItem(
                                id = EditorViewModel.newOverlayId(),
                                kind = "sticker",
                                payload = JSONObject().put("res", name).put("size", 0.22).toString(),
                            )
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = GlassSurfaceColor,
                    border = BorderStroke(1.dp, GlassBorderColor),
                    shadowElevation = 4.dp,
                    modifier = Modifier.size(62.dp),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Image(
                            painter = painterResource(res),
                            contentDescription = name.removePrefix("sticker_"),
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
            }
        }
        if (vm.overlays.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Overlays on canvas: ${vm.overlays.size}", fontSize = 11.sp, color = PicxelColors.TextSecondary)
        }
    }
}

@Composable
fun CutoutPanel(vm: EditorViewModel, bridge: ToolBridge) {
    // manual lasso cutout: drag to draw the polygon, close it by Apply
    val lasso = remember { mutableStateOf(listOf<List<Float>>()) }
    val manager = remember { AiModelManager(AppContext.get()) }
    val scope = rememberCoroutineScope()
    val download = remember { ModelDownloadController() }

    LaunchedEffect(Unit) {
        bridge.onDragStart.value = { nx, ny ->
            lasso.value = listOf(listOf(nx, ny))
        }
        bridge.onDrag.value = { nx, ny ->
            val pts = lasso.value
            if (pts.isEmpty() || (kotlin.math.abs(pts.last()[0] - nx) + kotlin.math.abs(pts.last()[1] - ny)) > 0.015f) {
                lasso.value = pts + listOf(listOf(nx, ny))
            }
        }
        bridge.onDragEnd.value = null
        bridge.overlay.value = { toScreen, _ ->
            val pts = lasso.value
            if (pts.size >= 2) {
                val path = androidx.compose.ui.graphics.Path()
                val first = toScreen(pts[0][0], pts[0][1])
                path.moveTo(first.x, first.y)
                for (i in 1 until pts.size) {
                    val p = toScreen(pts[i][0], pts[i][1])
                    path.lineTo(p.x, p.y)
                }
                drawPath(path, PicxelColors.Accent, style = Stroke(width = 3f))
            }
        }
    }

    Column(Modifier.padding(12.dp)) {
        Text(
            "Auto cutout isolates the subject with the segmentation model. Manual lasso: draw around the subject with your finger, then Apply.",
            color = PicxelColors.TextSecondary,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Auto cutout (AI)") {
                if (manager.isDownloaded(AiModels.BG_FAST)) {
                    vm.commit(EditOp.AiRemoveBg("bg_fast"))
                } else {
                    download.start(AiModels.BG_FAST, scope, manager) {
                        vm.commit(EditOp.AiRemoveBg("bg_fast"))
                    }
                }
            }
            ActionButton("Apply lasso cutout", enabled = lasso.value.size >= 3) {
                vm.commit(EditOp.FreeCrop(lasso.value))
                lasso.value = emptyList()
            }
        }
        if (vm.proxy.value?.let { !it.isRecycled && it.hasAlpha() } == true) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Image has transparency — export as PNG to keep it.",
                color = PicxelColors.Ok,
                fontSize = 11.sp,
            )
        }
    }
    ModelDownloadSheet(download)
}
