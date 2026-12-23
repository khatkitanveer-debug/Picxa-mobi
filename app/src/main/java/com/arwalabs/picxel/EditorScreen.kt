package com.arwalabs.picxel

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import org.json.JSONObject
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
) {
    var canvasW by remember { mutableIntStateOf(1) }
    var canvasH by remember { mutableIntStateOf(1) }

    fun geometry(bitmap: Bitmap): FloatArray {
        val s = min(canvasW.toFloat() / bitmap.width, canvasH.toFloat() / bitmap.height) * state.scale
        val dw = bitmap.width * s
        val dh = bitmap.height * s
        val ox = (canvasW - dw) / 2f + state.offsetX
        val oy = (canvasH - dh) / 2f + state.offsetY
        return floatArrayOf(ox, oy, dw, dh)
    }

    val base = modifier
        .fillMaxSize()
        .onSizeChanged { canvasW = it.width; canvasH = it.height }

    val withZoom = if (allowPanZoom && onTap == null && onDragStart == null) {
        base.pointerInput(bitmap) {
            detectTransformGestures { _, pan, zoom, _ ->
                state.scale = (state.scale * zoom).coerceIn(1f, 8f)
                state.offsetX += pan.x
                state.offsetY += pan.y
            }
        }
    } else {
        base
    }

    val withTap = if (onTap != null) {
        withZoom.pointerInput(bitmap, onTap) {
            detectTapGestures { pos ->
                bitmap ?: return@detectTapGestures
                val g = geometry(bitmap)
                onTap(
                    ((pos.x - g[0]) / g[2]).coerceIn(0f, 1f),
                    ((pos.y - g[1]) / g[3]).coerceIn(0f, 1f),
                )
            }
        }
    } else {
        withZoom
    }

    val withDrag = if (onDragStart != null && onDrag != null) {
        withTap.pointerInput(bitmap, onDragStart, onDrag) {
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
    } else {
        withTap
    }

    Canvas(modifier = withDrag) {
        if (bitmap == null) return@Canvas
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
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.height(40.dp),
    ) {
        Text(text)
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

    fun clear() {
        onTap.value = null
        onDragStart.value = null
        onDrag.value = null
        onDragEnd.value = null
        overlay.value = null
    }
}

// ---------------------------------------------------------------------------
// Editor screen: top bar, canvas, 7-tab bottom bar, per-tab panels.
// ---------------------------------------------------------------------------

@Composable
fun EditorScreen(vm: EditorViewModel, uri: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val canvasState = remember { EditorCanvasState() }
    val bridge = remember { ToolBridge() }

    LaunchedEffect(uri) { vm.load(Uri.parse(uri)) }

    val currentTab = remember { mutableStateOf("tools") }
    val activeTool = remember { mutableStateOf<String?>(null) }
    val showExportDialog = remember { mutableStateOf(false) }
    val exportBusy = remember { mutableStateOf(false) }
    val savedMsg = remember { mutableStateOf("") }

    // clear gestures whenever the tab or tool changes
    LaunchedEffect(currentTab.value, activeTool.value) { bridge.clear() }

    Box(Modifier.fillMaxSize().background(PicxelColors.Background)) {
        Column(Modifier.fillMaxSize()) {
            // ------------------------------------------------ top bar
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = PicxelColors.TextPrimary)
                }
                Text(
                    "Picxel",
                    color = PicxelColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (vm.statusText.value.isNotEmpty()) {
                    Text(vm.statusText.value, color = PicxelColors.TextSecondary, fontSize = 10.sp)
                }
                IconButton(onClick = { vm.undo() }, enabled = vm.canUndo.value) {
                    Icon(Icons.Filled.Undo, contentDescription = "Undo",
                        tint = if (vm.canUndo.value) PicxelColors.TextPrimary else PicxelColors.TextSecondary)
                }
                IconButton(onClick = { vm.redo() }, enabled = vm.canRedo.value) {
                    Icon(Icons.Filled.Redo, contentDescription = "Redo",
                        tint = if (vm.canRedo.value) PicxelColors.TextPrimary else PicxelColors.TextSecondary)
                }
                IconButton(onClick = { showExportDialog.value = true }, enabled = vm.preview.value != null) {
                    Icon(Icons.Filled.Check, contentDescription = "Export", tint = PicxelColors.Ok)
                }
            }

            // ------------------------------------------------ canvas
            Box(Modifier.weight(1f).fillMaxWidth()) {
                EditorCanvas(
                    bitmap = vm.preview.value,
                    state = canvasState,
                    checkerboard = vm.proxy.value?.hasAlpha() == true,
                    onTap = bridge.onTap.value,
                    onDragStart = bridge.onDragStart.value,
                    onDrag = bridge.onDrag.value,
                    onDragEnd = bridge.onDragEnd.value,
                    overlay = bridge.overlay.value,
                )
                if (vm.busy.value) {
                    Box(Modifier.fillMaxSize().zIndex(2f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = PicxelColors.Accent)
                    }
                }
                FloatingActionButton(
                    onClick = {
                        currentTab.value = "tools"
                        activeTool.value = if (activeTool.value == "ai_enhance") null else "ai_enhance"
                    },
                    containerColor = PicxelColors.Accent,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = "AI Enhance")
                }
            }

            // ------------------------------------------------ panel area
            Box(Modifier.fillMaxWidth().background(PicxelColors.Panel)) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                    when (currentTab.value) {
                        "tools" -> ToolsPanel(vm, activeTool, bridge)
                        "effects" -> EffectsPanel(vm)
                        "retouch" -> RetouchPanel(vm, bridge)
                        "removebg" -> QuickRemoveBgPanel(vm)
                        "sticker" -> StickerPanel(vm)
                        "cutout" -> CutoutPanel(vm, bridge)
                        "text" -> TextPanel(vm, bridge)
                    }
                }
            }

            // ------------------------------------------------ bottom tabs
            Row(
                Modifier.fillMaxWidth().background(PicxelColors.Background).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                listOf(
                    "tools" to "Tools",
                    "effects" to "Effects",
                    "retouch" to "Retouch",
                    "removebg" to "Remove BG",
                    "sticker" to "Sticker",
                    "cutout" to "Cutout",
                    "text" to "Text",
                ).forEach { (id, label) ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .background(
                                if (currentTab.value == id) PicxelColors.PanelRaised else Color.Transparent,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { currentTab.value = id }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            label,
                            color = if (currentTab.value == id) PicxelColors.Accent else PicxelColors.TextPrimary,
                            fontSize = 11.sp,
                        )
                    }
                }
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
        ActionButton("Remove background") {
            vm.commit(EditOp.AiRemoveBg(model.value))
        }
    }
}

private val STICKERS = listOf(
    "sticker_heart", "sticker_star", "sticker_sparkle", "sticker_crown",
    "sticker_arrow", "sticker_bubble", "sticker_glasses", "sticker_mustache",
    "sticker_lightning", "sticker_flower",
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
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            STICKERS.forEach { res ->
                FilterChip(
                    selected = false,
                    onClick = {
                        vm.addOverlay(
                            OverlayItem(
                                id = EditorViewModel.newOverlayId(),
                                kind = "sticker",
                                payload = JSONObject().put("res", res).put("size", 0.22).toString(),
                            )
                        )
                    },
                    label = { Text(res.removePrefix("sticker_"), fontSize = 11.sp) },
                    modifier = Modifier.padding(end = 6.dp),
                )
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
                vm.commit(EditOp.AiRemoveBg("bg_fast"))
            }
            ActionButton("Apply lasso cutout", enabled = lasso.value.size >= 3) {
                vm.commit(EditOp.FreeCrop(lasso.value))
                lasso.value = emptyList()
            }
        }
        if (vm.proxy.value?.hasAlpha() == true) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Image has transparency — export as PNG to keep it.",
                color = PicxelColors.Ok,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
fun TextPanel(vm: EditorViewModel, bridge: ToolBridge) {
    val text = remember { mutableStateOf("Picxel") }
    val font = remember { mutableStateOf("sans-serif") }
    val sizeN = remember { mutableFloatStateOf(0.08f) }
    val colorIdx = remember { mutableIntStateOf(0) }
    val stroke = remember { mutableFloatStateOf(0f) }
    val curve = remember { mutableFloatStateOf(0f) }
    val shadow = remember { mutableStateOf(true) }
    val selectedId = remember { mutableStateOf<Long?>(null) }
    val colors = listOf("#FFFFFF", "#E5397E", "#B388FF", "#FFD54F", "#4FC3F7", "#66BB6A", "#000000")

    // tap selects the nearest overlay; drag moves it
    LaunchedEffect(Unit) {
        var dragging: OverlayItem? = null
        var lastX = 0f
        var lastY = 0f
        bridge.onTap.value = { nx, ny -> selectedId.value = vm.selectOverlay(nx, ny)?.id }
        bridge.onDragStart.value = { nx, ny ->
            lastX = nx; lastY = ny
            dragging = vm.selectOverlay(nx, ny)
        }
        bridge.onDrag.value = { nx, ny ->
            val item = dragging
            if (item != null) {
                vm.updateOverlay(item.copy(cx = (item.cx + nx - lastX).coerceIn(-0.2f, 1.2f), cy = (item.cy + ny - lastY).coerceIn(-0.2f, 1.2f)))
            }
            lastX = nx; lastY = ny
        }
    }

    Column(Modifier.padding(12.dp)) {
        OutlinedTextField(
            value = text.value,
            onValueChange = { text.value = it },
            label = { Text("Text") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        ChipRow(
            options = listOf("sans-serif", "sans-serif-light", "sans-serif-black", "serif", "monospace", "cursive"),
            selected = font.value,
            onSelect = { font.value = it },
        )
        Spacer(Modifier.height(6.dp))
        ChipRow(
            options = colors,
            selected = colors[colorIdx.value],
            onSelect = { colorIdx.value = colors.indexOf(it) },
            label = { it },
        )
        SliderRow("Size", sizeN.value, 0.02f..0.25f, valueText = "%.0f%%".format(sizeN.value * 100)) { sizeN.value = it }
        SliderRow("Stroke", stroke.value, 0f..0.03f, valueText = "%.1f".format(stroke.value * 100)) { stroke.value = it }
        SliderRow("Curve", curve.value, -1f..1f, valueText = "%.2f".format(curve.value)) { curve.value = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = shadow.value, onClick = { shadow.value = !shadow.value }, label = { Text("Shadow") })
            Spacer(Modifier.weight(1f))
            ActionButton("Add text") {
                val payload = JSONObject()
                    .put("text", text.value)
                    .put("size", sizeN.value.toDouble())
                    .put("font", font.value)
                    .put("color", colors[colorIdx.value])
                    .put("stroke", stroke.value.toDouble())
                    .put("strokeColor", "#000000")
                    .put("shadow", shadow.value)
                    .put("curve", curve.value.toDouble())
                    .toString()
                vm.addOverlay(OverlayItem(id = EditorViewModel.newOverlayId(), kind = "text", payload = payload))
            }
        }
        if (vm.overlays.any { it.kind == "text" }) {
            TextButton(onClick = {
                vm.overlays.lastOrNull { it.kind == "text" }?.let { vm.removeOverlay(it.id) }
            }) {
                Icon(Icons.Filled.Delete, contentDescription = null, tint = PicxelColors.Danger, modifier = Modifier.size(16.dp))
                Text("Remove last text", color = PicxelColors.Danger)
            }
        }
    }
}
