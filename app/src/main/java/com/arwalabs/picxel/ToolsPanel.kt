package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.Lens
import androidx.compose.material.icons.filled.MoveUp
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoSizeSelectLarge
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Texture
import androidx.compose.material.icons.filled.Tonality
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min

// ---------------------------------------------------------------------------
// Tool catalog (18 tools)
// ---------------------------------------------------------------------------

data class ToolDef(val id: String, val name: String, val icon: ImageVector)

val TOOLS = listOf(
    ToolDef("crop", "Crop", Icons.Filled.Crop),
    ToolDef("freecrop", "Free Crop", Icons.Filled.Transform),
    ToolDef("shapecrop", "Shape Crop", Icons.Filled.Lens),
    ToolDef("dispersion", "Dispersion", Icons.Filled.Texture),
    ToolDef("clone", "Clone", Icons.Filled.Brush),
    ToolDef("stretch", "Stretch", Icons.Filled.MoveUp),
    ToolDef("motion", "Motion", Icons.Filled.Transform),
    ToolDef("selection", "Selection", Icons.Filled.Build),
    ToolDef("curves", "Curves", Icons.Filled.Tonality),
    ToolDef("adjust", "Adjust", Icons.Filled.Tune),
    ToolDef("enhance", "Enhance", Icons.Filled.AutoFixHigh),
    ToolDef("tiltshift", "Tilt Shift", Icons.Filled.PhotoSizeSelectLarge),
    ToolDef("perspective", "Perspective", Icons.Filled.Transform),
    ToolDef("resize", "Resize", Icons.Filled.PhotoSizeSelectLarge),
    ToolDef("fliprotate", "Flip/Rotate", Icons.Filled.RotateRight),
    ToolDef("ai_enhance", "AI Enhance", Icons.Filled.AutoAwesome),
    ToolDef("ai_replace", "AI Replace", Icons.Filled.FormatColorFill),
    ToolDef("ai_expand", "AI Expand", Icons.Filled.Palette),
)

// ---------------------------------------------------------------------------
// Shared mask painting (Dispersion / Motion / Selection / AI Replace)
// ---------------------------------------------------------------------------

class MaskPainter {
    var mask: Bitmap? = null
        private set

    fun ensure(w: Int, h: Int) {
        val m = mask
        if (m == null || m.width != w || m.height != h || m.isRecycled) {
            if (m != null && !m.isRecycled) m.recycle()
            mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
    }

    fun paint(nx: Float, ny: Float, radiusN: Float, erase: Boolean, w: Int, h: Int) {
        ensure(w, h)
        val bmp = mask ?: return
        val c = Canvas(bmp)
        val paint = Paint().apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = radiusN * min(w, h) * 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isAntiAlias = true
            if (erase) xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        }
        c.drawPoint(nx * w, ny * h, paint)
    }

    fun copyMask(): Bitmap? = mask?.copy(Bitmap.Config.ARGB_8888, false)

    fun clear() {
        mask?.eraseColor(android.graphics.Color.TRANSPARENT)
    }
}

// ---------------------------------------------------------------------------
// Panel entry
// ---------------------------------------------------------------------------

@Composable
fun ToolsPanel(vm: EditorViewModel, activeTool: MutableState<String?>, bridge: ToolBridge) {
    val tool = activeTool.value
    if (tool == null) {
        ToolGrid(onSelect = { activeTool.value = it })
    } else {
        Column(
            Modifier
                .fillMaxWidth()
                .height(230.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    TOOLS.firstOrNull { it.id == tool }?.name ?: tool,
                    style = MaterialTheme.typography.titleSmall,
                    color = PicxelColors.TextPrimary,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "Back",
                    color = PicxelColors.TextSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .background(PicxelColors.PanelRaised, RoundedCornerShape(12.dp))
                        .clickable { activeTool.value = null }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            when (tool) {
                "crop" -> CropToolPanel(vm, bridge)
                "freecrop" -> FreeCropToolPanel(vm, bridge)
                "shapecrop" -> ShapeCropToolPanel(vm)
                "dispersion" -> MaskEffectToolPanel(vm, bridge, MaskToolKind.DISPERSION)
                "clone" -> CloneToolPanel(vm, bridge)
                "stretch" -> StretchToolPanel(vm, bridge)
                "motion" -> MaskEffectToolPanel(vm, bridge, MaskToolKind.MOTION)
                "selection" -> MaskEffectToolPanel(vm, bridge, MaskToolKind.SELECTION)
                "curves" -> CurvesToolPanel(vm)
                "adjust" -> AdjustToolPanel(vm)
                "enhance" -> EnhanceToolPanel(vm)
                "tiltshift" -> TiltShiftToolPanel(vm)
                "perspective" -> PerspectiveToolPanel(vm, bridge)
                "resize" -> ResizeToolPanel(vm)
                "fliprotate" -> FlipRotateToolPanel(vm)
                "ai_enhance" -> AiEnhanceToolPanel(vm)
                "ai_replace" -> MaskEffectToolPanel(vm, bridge, MaskToolKind.AI_REPLACE)
                "ai_expand" -> AiExpandToolPanel(vm)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Grid
// ---------------------------------------------------------------------------

@Composable
private fun ToolGrid(onSelect: (String) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = Modifier.fillMaxWidth().height(186.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(TOOLS) { tool ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .background(PicxelColors.PanelRaised, RoundedCornerShape(14.dp))
                    .border(1.dp, GlassBorderColor, RoundedCornerShape(14.dp))
                    .clickable { onSelect(tool.id) }
                    .padding(vertical = 12.dp, horizontal = 2.dp),
            ) {
                Icon(tool.icon, contentDescription = tool.name, tint = PicxelColors.TextPrimary, modifier = Modifier.size(26.dp))
                Spacer(Modifier.height(6.dp))
                Text(tool.name, fontSize = 11.sp, color = PicxelColors.TextSecondary, maxLines = 1)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Individual tools
// ---------------------------------------------------------------------------

/** Crop: draggable rectangle with aspect presets. */
@Composable
private fun CropToolPanel(vm: EditorViewModel, bridge: ToolBridge) {
    val rect = remember { mutableStateOf(floatArrayOf(0.08f, 0.08f, 0.84f, 0.84f)) } // x,y,w,h
    val aspect = remember { mutableStateOf("free") }
    var dragMode by remember { mutableStateOf("move") }

    fun applyAspect(a: String) {
        aspect.value = a
        if (a == "free") return
        val bmp = vm.proxy.value ?: return
        val imgAspect = bmp.width.toFloat() / bmp.height
        val target = when (a) {
            "1:1" -> 1f
            "4:5" -> 4f / 5f
            "9:16" -> 9f / 16f
            "16:9" -> 16f / 9f
            "A4" -> 210f / 297f
            else -> return
        }
        val r = rect.value
        var w = r[2]
        var h = w * imgAspect / target
        if (h > 0.95f) {
            h = 0.95f
            w = h * target / imgAspect
        }
        rect.value = floatArrayOf(r[0], r[1], w, h)
    }

    LaunchedEffect(Unit) {
        bridge.onDragStart.value = { nx, ny ->
            val r = rect.value
            val corners = listOf(
                floatArrayOf(r[0], r[1]),
                floatArrayOf(r[0] + r[2], r[1]),
                floatArrayOf(r[0] + r[2], r[1] + r[3]),
                floatArrayOf(r[0], r[1] + r[3]),
            )
            val near = corners.any { abs(it[0] - nx) < 0.09f && abs(it[1] - ny) < 0.09f }
            dragMode = if (near) "resize" else "move"
        }
        bridge.onDrag.value = { nx, ny ->
            val r = rect.value
            if (dragMode == "move") {
                rect.value = floatArrayOf(
                    (nx - r[2] / 2).coerceIn(0f, 1f - r[2]),
                    (ny - r[3] / 2).coerceIn(0f, 1f - r[3]),
                    r[2], r[3],
                )
            } else {
                val x0 = min(r[0], nx)
                val y0 = min(r[1], ny)
                val w = abs(nx - r[0]).coerceIn(0.05f, 1f - x0)
                val h = abs(ny - r[1]).coerceIn(0.05f, 1f - y0)
                rect.value = floatArrayOf(x0, y0, w, h)
            }
        }
        bridge.overlay.value = { toScreen, _ ->
            val r = rect.value
            val tl = toScreen(r[0], r[1])
            val br = toScreen(r[0] + r[2], r[1] + r[3])
            fun shade(x: Float, y: Float, w: Float, h: Float) = drawRect(
                Color.Black.copy(alpha = 0.45f),
                topLeft = Offset(x, y),
                size = Size(w, h),
            )
            shade(0f, 0f, size.width, tl.y.coerceAtLeast(0f))
            shade(0f, br.y, size.width, (size.height - br.y).coerceAtLeast(0f))
            shade(0f, tl.y, tl.x.coerceAtLeast(0f), br.y - tl.y)
            shade(br.x, tl.y, (size.width - br.x).coerceAtLeast(0f), br.y - tl.y)
            drawRect(
                PicxelColors.Accent,
                topLeft = tl,
                size = Size(br.x - tl.x, br.y - tl.y),
                style = Stroke(3f),
            )
            listOf(tl, br, Offset(tl.x, br.y), Offset(br.x, tl.y)).forEach { c ->
                drawCircle(PicxelColors.Accent, radius = 14f, center = c)
            }
        }
    }

    Column {
        ChipRow(listOf("free", "1:1", "4:5", "9:16", "16:9", "A4"), aspect.value, onSelect = { applyAspect(it) })
        Spacer(Modifier.height(6.dp))
        ActionButton("Apply crop") {
            val r = rect.value
            vm.commit(EditOp.Crop(r[0], r[1], r[2], r[3]))
        }
    }
}

/** Free-hand polygon crop. */
@Composable
private fun FreeCropToolPanel(vm: EditorViewModel, bridge: ToolBridge) {
    val lasso = remember { mutableStateOf(listOf<List<Float>>()) }

    LaunchedEffect(Unit) {
        bridge.onDragStart.value = { nx, ny -> lasso.value = listOf(listOf(nx, ny)) }
        bridge.onDrag.value = { nx, ny ->
            val pts = lasso.value
            if (pts.isEmpty() || (abs(pts.last()[0] - nx) + abs(pts.last()[1] - ny)) > 0.02f) {
                lasso.value = pts + listOf(listOf(nx, ny))
            }
        }
        bridge.overlay.value = { toScreen, _ ->
            val pts = lasso.value
            if (pts.size >= 2) {
                val path = Path()
                val first = toScreen(pts[0][0], pts[0][1])
                path.moveTo(first.x, first.y)
                pts.drop(1).forEach { p ->
                    val s = toScreen(p[0], p[1])
                    path.lineTo(s.x, s.y)
                }
                drawPath(path, PicxelColors.Accent, style = Stroke(3f))
            }
        }
    }

    Column {
        Text("Drag to draw a shape around the area you want to keep.", color = PicxelColors.TextSecondary, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        ActionButton("Apply free crop", enabled = lasso.value.size >= 3) {
            vm.commit(EditOp.FreeCrop(lasso.value))
            lasso.value = emptyList()
        }
    }
}

/** Shape crop: circle / square / rounded / triangle / heart / star with border. */
@Composable
private fun ShapeCropToolPanel(vm: EditorViewModel) {
    val shape = remember { mutableStateOf("circle") }
    val border = remember { mutableFloatStateOf(0f) }
    val colorIdx = remember { mutableStateOf(0) }
    val colors = listOf("#FFFFFF", "#000000", "#E5397E", "#FFD54F", "#4FC3F7")

    Column {
        ChipRow(listOf("circle", "square", "rounded", "triangle", "heart", "star"), shape.value, onSelect = { shape.value = it })
        ChipRow(colors, colors[colorIdx.value], onSelect = { colorIdx.value = colors.indexOf(it) }, label = { "Border $it" })
        SliderRow("Border width", border.value, 0f..0.06f, valueText = "%.0fpx".format(border.value * 600)) { border.value = it }
        ActionButton("Apply shape crop") {
            val c = android.graphics.Color.parseColor(colors[colorIdx.value])
            val json = JSONObject()
                .put("cx", 0.5).put("cy", 0.5)
                .put("rx", 0.45).put("ry", 0.45)
                .put("rotation", 0.0)
                .put("border", border.value.toDouble())
                .put("border_color", JSONArray().put(c shr 16 and 0xFF).put(c shr 8 and 0xFF).put(c and 0xFF))
                .toString()
            vm.commit(EditOp.ShapeCrop(shape.value, json))
        }
    }
}

enum class MaskToolKind { DISPERSION, MOTION, SELECTION, AI_REPLACE }

/** Mask-driven tools: Dispersion, Motion trail, Selection, AI Replace. */
@Composable
private fun MaskEffectToolPanel(vm: EditorViewModel, bridge: ToolBridge, kind: MaskToolKind) {
    val painter = remember { MaskPainter() }
    val brush = remember { mutableFloatStateOf(0.06f) }
    val erasing = remember { mutableStateOf(false) }
    val angle = remember { mutableFloatStateOf(20f) }
    val strength = remember { mutableStateOf(0.7f) }
    val density = remember { mutableStateOf(0.65f) }
    val working = remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.proxy.value?.let { painter.ensure(it.width, it.height) }
        bridge.onDragStart.value = { nx, ny ->
            val b = vm.proxy.value
            if (b != null) painter.paint(nx, ny, brush.value, erasing.value, b.width, b.height)
        }
        bridge.onDrag.value = { nx, ny ->
            val b = vm.proxy.value
            if (b != null) painter.paint(nx, ny, brush.value, erasing.value, b.width, b.height)
        }
        bridge.overlay.value = { toScreen, _ ->
            painter.mask?.let { m ->
                val p0 = toScreen(0f, 0f)
                val p1 = toScreen(1f, 1f)
                drawImage(
                    m.asImageBitmap(),
                    srcOffset = IntOffset(0, 0),
                    srcSize = IntSize(m.width, m.height),
                    dstOffset = IntOffset(p0.x.toInt(), p0.y.toInt()),
                    dstSize = IntSize((p1.x - p0.x).toInt().coerceAtLeast(1), (p1.y - p0.y).toInt().coerceAtLeast(1)),
                    alpha = 0.55f,
                )
            }
        }
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !erasing.value, onClick = { erasing.value = false }, label = { Text("Brush") })
            FilterChip(selected = erasing.value, onClick = { erasing.value = true }, label = { Text("Erase") })
            FilterChip(selected = false, onClick = { painter.clear() }, label = { Text("Clear") })
        }
        SliderRow("Brush size", brush.value, 0.01f..0.2f) { brush.value = it }

        when (kind) {
            MaskToolKind.DISPERSION -> {
                SliderRow("Direction", angle.value, -180f..180f, valueText = "%.0f°".format(angle.value)) { angle.value = it }
                SliderRow("Scatter distance", strength.value, 0.05f..1f) { strength.value = it }
                SliderRow("Particle density", density.value, 0.1f..1f) { density.value = it }
                ActionButton("Apply dispersion", enabled = !working.value) {
                    val mask = painter.copyMask() ?: return@ActionButton
                    working.value = true
                    val idx = vm.putAsset(mask)
                    val json = JSONObject()
                        .put("angle", angle.value.toDouble())
                        .put("distance", strength.value.toDouble())
                        .put("density", density.value.toDouble())
                        .put("fade", 0.85)
                        .put("seed", (System.currentTimeMillis() and 0xFFFF).toInt())
                        .toString()
                    vm.commit(EditOp.Dispersion(idx, json))
                    working.value = false
                }
            }
            MaskToolKind.MOTION -> {
                SliderRow("Direction", angle.value, -180f..180f, valueText = "%.0f°".format(angle.value)) { angle.value = it }
                SliderRow("Trail length", strength.value, 0.1f..1.5f) { strength.value = it }
                ActionButton("Apply motion trail", enabled = !working.value) {
                    val mask = painter.copyMask() ?: return@ActionButton
                    working.value = true
                    val idx = vm.putAsset(mask)
                    val json = JSONObject()
                        .put("angle", angle.value.toDouble())
                        .put("steps", 10)
                        .put("strength", strength.value.toDouble())
                        .toString()
                    vm.commit(EditOp.MotionTrail(idx, json))
                    working.value = false
                }
            }
            MaskToolKind.SELECTION -> {
                Text("Paint a region, then choose an action:", color = PicxelColors.TextSecondary, fontSize = 11.sp)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Remove (Instant)") {
                        val mask = painter.copyMask() ?: return@ActionButton
                        val idx = vm.putAsset(mask)
                        vm.commit(EditOp.InpaintMask(idx, 10))
                    }
                    ActionButton("AI Remove", enabled = !working.value) {
                        val mask = painter.copyMask() ?: return@ActionButton
                        working.value = true
                        val idx = vm.putAsset(mask)
                        vm.commit(EditOp.AiRemoveObject(idx, useAi = true))
                        working.value = false
                    }
                }
            }
            MaskToolKind.AI_REPLACE -> {
                Text(
                    "Paint over the object to remove, then tap Replace. Uses LaMa when downloaded, Telea otherwise.",
                    color = PicxelColors.TextSecondary,
                    fontSize = 11.sp,
                )
                ActionButton("Replace / Remove object", enabled = !working.value) {
                    val mask = painter.copyMask() ?: return@ActionButton
                    working.value = true
                    val idx = vm.putAsset(mask)
                    vm.commit(EditOp.AiRemoveObject(idx, useAi = true))
                    working.value = false
                }
            }
        }
    }
}

/** Clone stamp: tap source, then paint target dabs. */
@Composable
private fun CloneToolPanel(vm: EditorViewModel, bridge: ToolBridge) {
    val source = remember { mutableStateOf<Pair<Float, Float>?>(null) }
    val dabs = remember { mutableStateOf(listOf<List<Float>>()) }
    val radius = remember { mutableFloatStateOf(0.05f) }

    LaunchedEffect(Unit) {
        bridge.onTap.value = { nx, ny -> source.value = nx to ny }
        bridge.onDragStart.value = { nx, ny ->
            val src = source.value
            if (src != null) dabs.value = dabs.value + listOf(listOf(src.first, src.second, nx, ny))
        }
        bridge.onDrag.value = { nx, ny ->
            val src = source.value
            if (src != null) dabs.value = dabs.value + listOf(listOf(src.first, src.second, nx, ny))
        }
        bridge.overlay.value = { toScreen, _ ->
            source.value?.let { s ->
                val p = toScreen(s.first, s.second)
                drawCircle(Color.White, radius = 10f, center = p, style = Stroke(3f))
                drawCircle(PicxelColors.Accent, radius = 4f, center = p)
            }
            dabs.value.forEach { dab ->
                val p = toScreen(dab[2], dab[3])
                drawCircle(Color.White.copy(alpha = 0.7f), radius = 6f, center = p, style = Stroke(2f))
            }
        }
    }

    Column {
        Text(
            "1. Tap the texture source (crosshair).\n2. Paint over the target area.\n3. Apply to stamp the cloned texture.",
            color = PicxelColors.TextSecondary,
            fontSize = 11.sp,
        )
        SliderRow("Brush radius", radius.value, 0.02f..0.15f) { radius.value = it }
        ActionButton("Apply clone", enabled = dabs.value.isNotEmpty()) {
            val arr = JSONArray()
            dabs.value.forEach { dab ->
                arr.put(
                    JSONObject()
                        .put("sx", dab[0].toDouble()).put("sy", dab[1].toDouble())
                        .put("tx", dab[2].toDouble()).put("ty", dab[3].toDouble())
                        .put("radius", radius.value.toDouble())
                        .put("hardness", 0.55),
                )
            }
            vm.commit(EditOp.CloneStamp(JSONObject().put("dabs", arr).toString()))
            dabs.value = emptyList()
        }
    }
}

/** Stretch / liquify: push, grow, shrink, twirl strokes. */
@Composable
private fun StretchToolPanel(vm: EditorViewModel, bridge: ToolBridge) {
    val strokes = remember { mutableStateOf(listOf<List<Float>>()) }
    val mode = remember { mutableStateOf("push") }
    val strength = remember { mutableFloatStateOf(0.8f) }
    val radius = remember { mutableFloatStateOf(0.18f) }
    var start by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    LaunchedEffect(Unit) {
        bridge.onDragStart.value = { nx, ny -> start = nx to ny }
        bridge.onDrag.value = { nx, ny ->
            val s = start
            if (s != null) {
                val list = strokes.value.toMutableList()
                val stroke = listOf(s.first, s.second, nx - s.first, ny - s.second)
                if (list.isNotEmpty() && list.last()[0] == s.first && list.last()[1] == s.second) {
                    list[list.size - 1] = stroke
                } else {
                    list.add(stroke)
                }
                strokes.value = list
            }
        }
        bridge.overlay.value = { toScreen, _ ->
            strokes.value.forEach { s ->
                val a = toScreen(s[0], s[1])
                val b = toScreen(s[0] + s[2], s[1] + s[3])
                drawLine(PicxelColors.Accent, a, b, strokeWidth = 4f)
                drawCircle(PicxelColors.Accent, radius = 8f, center = a)
            }
        }
    }

    Column {
        ChipRow(listOf("push", "grow", "shrink", "twirl_cw", "twirl_ccw"), mode.value, onSelect = { mode.value = it })
        SliderRow("Strength", strength.value, 0.1f..2f) { strength.value = it }
        SliderRow("Falloff radius", radius.value, 0.05f..0.5f) { radius.value = it }
        ActionButton("Apply stretch", enabled = strokes.value.isNotEmpty()) {
            val arr = JSONArray()
            strokes.value.forEach { s ->
                arr.put(
                    JSONObject()
                        .put("cx", s[0].toDouble()).put("cy", s[1].toDouble())
                        .put("dx", s[2].toDouble()).put("dy", s[3].toDouble())
                        .put("radius", radius.value.toDouble())
                        .put("strength", strength.value.toDouble())
                        .put("mode", mode.value),
                )
            }
            vm.commit(EditOp.Warp(JSONObject().put("strokes", arr).toString()))
            strokes.value = emptyList()
        }
    }
}

/** Interactive tone curves: master + R/G/B, PCHIP evaluated in Rust. */
@Composable
private fun CurvesToolPanel(vm: EditorViewModel) {
    val channel = remember { mutableStateOf("master") }
    val pointsByChannel = remember {
        mutableStateOf(
            mapOf(
                "master" to listOf(listOf(0f, 0f), listOf(255f, 255f)),
                "r" to listOf(listOf(0f, 0f), listOf(255f, 255f)),
                "g" to listOf(listOf(0f, 0f), listOf(255f, 255f)),
                "b" to listOf(listOf(0f, 0f), listOf(255f, 255f)),
            ),
        )
    }
    val colors = mapOf(
        "master" to Color.White,
        "r" to Color(0xFFEF5350),
        "g" to Color(0xFF66BB6A),
        "b" to Color(0xFF42A5F5),
    )
    var dragIdx by remember { mutableStateOf(-1) }

    Column {
        ChipRow(listOf("master", "r", "g", "b"), channel.value, onSelect = { channel.value = it })
        Box(
            Modifier
                .fillMaxWidth()
                .height(170.dp)
                .background(PicxelColors.Canvas, RoundedCornerShape(12.dp))
                .pointerInput(channel.value) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            val ch = channel.value
                            val pts = (pointsByChannel.value[ch] ?: emptyList()).sortedBy { it[0] }.toMutableList()
                            val nx = (pos.x / size.width * 255f).coerceIn(0f, 255f)
                            val ny = ((1f - pos.y / size.height) * 255f).coerceIn(0f, 255f)
                            var idx = pts.indexOfFirst { abs(it[0] - nx) < 24f && abs(it[1] - ny) < 34f }
                            if (idx < 0) {
                                pts.add(listOf(nx, ny))
                                pts.sortBy { it[0] }
                                idx = pts.indexOfFirst { it[0] == nx && it[1] == ny }
                            }
                            pointsByChannel.value = pointsByChannel.value + (ch to pts)
                            dragIdx = idx
                        },
                        onDrag = { change, _ ->
                            val ch = channel.value
                            val pts = (pointsByChannel.value[ch] ?: emptyList()).toMutableList()
                            if (dragIdx in pts.indices) {
                                val nx = (change.position.x / size.width * 255f).coerceIn(0f, 255f)
                                val ny = ((1f - change.position.y / size.height) * 255f).coerceIn(0f, 255f)
                                pts[dragIdx] = listOf(nx, ny)
                                pts.sortBy { it[0] }
                                dragIdx = pts.indexOfFirst { it[0] == nx && it[1] == ny }
                                pointsByChannel.value = pointsByChannel.value + (ch to pts)
                            }
                        },
                    )
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val pts = pointsByChannel.value[channel.value] ?: return@Canvas
                for (i in 1..3) {
                    val f = i / 4f
                    drawLine(Color(0xFF3C3C3C), Offset(f * size.width, 0f), Offset(f * size.width, size.height))
                    drawLine(Color(0xFF3C3C3C), Offset(0f, f * size.height), Offset(size.width, f * size.height))
                }
                drawLine(Color(0xFF555555), Offset(0f, size.height), Offset(size.width, 0f))
                if (pts.size >= 2) {
                    val path = Path()
                    pts.sortedBy { it[0] }.forEachIndexed { i, p ->
                        val s = Offset(p[0] / 255f * size.width, (1f - p[1] / 255f) * size.height)
                        if (i == 0) path.moveTo(s.x, s.y) else path.lineTo(s.x, s.y)
                    }
                    drawPath(path, colors[channel.value] ?: Color.White, style = Stroke(3f))
                }
                pts.forEach { p ->
                    drawCircle(
                        colors[channel.value] ?: Color.White,
                        radius = 9f,
                        center = Offset(p[0] / 255f * size.width, (1f - p[1] / 255f) * size.height),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        ActionButton("Apply curves") {
            val p = pointsByChannel.value
            fun chans(key: String): String =
                JSONArray(p[key]!!.map { JSONArray().put(it[0].toDouble()).put(it[1].toDouble()) }).toString()
            vm.commit(
                EditOp.Curves(
                    master = if (channel.value == "master") chans("master") else "[]",
                    r = if (channel.value == "r") chans("r") else "[]",
                    g = if (channel.value == "g") chans("g") else "[]",
                    b = if (channel.value == "b") chans("b") else "[]",
                ),
            )
        }
    }
}

/** Pro light & tone adjustment stack (18 sliders, color-science pipeline). */
@Composable
private fun AdjustToolPanel(vm: EditorViewModel) {
    val names = listOf(
        "exposure", "brightness", "contrast", "highlights", "shadows", "whites",
        "blacks", "clarity", "dehaze", "saturation", "vibrance", "temperature",
        "tint", "fill_light", "vignette", "vignette_radius", "vignette_feather",
        "vignette_roundness",
    )
    val labels = mapOf(
        "fill_light" to "Fill light",
        "vignette_radius" to "Vignette radius",
        "vignette_feather" to "Vignette feather",
        "vignette_roundness" to "Vignette roundness",
    )
    val values = remember { mutableStateOf(names.associateWith { 0f }) }

    Column {
        names.forEach { name ->
            SliderRow(
                labels[name] ?: name.replaceFirstChar { it.uppercase() },
                values.value[name] ?: 0f,
                -100f..100f,
                valueText = "%.0f".format(values.value[name] ?: 0f),
            ) { v ->
                values.value = values.value + (name to v)
            }
        }
        ActionButton("Apply adjustments") {
            val json = JSONObject()
            values.value.forEach { (k, v) -> json.put(k, v.toDouble()) }
            vm.commit(EditOp.Adjust(json.toString()))
        }
    }
}

/** One-tap Picasa-style auto enhance with strength control. */
@Composable
private fun EnhanceToolPanel(vm: EditorViewModel) {
    val strength = remember { mutableStateOf(80) }
    Column {
        Text("Auto levels + local contrast + unsharp sharpening.", color = PicxelColors.TextSecondary, fontSize = 11.sp)
        SliderRow("Strength", strength.value.toFloat(), 20f..100f, valueText = "%.0f".format(strength.value)) { strength.value = it.toInt() }
        ActionButton("Enhance now") { vm.commit(EditOp.Enhance(strength.value)) }
    }
}

/** Tilt shift: linear band or radial focus with feather. */
@Composable
private fun TiltShiftToolPanel(vm: EditorViewModel) {
    val mode = remember { mutableStateOf("linear") }
    val y1 = remember { mutableFloatStateOf(0.35f) }
    val y2 = remember { mutableFloatStateOf(0.65f) }
    val feather = remember { mutableFloatStateOf(0.3f) }
    val intensity = remember { mutableFloatStateOf(0.7f) }
    val radius = remember { mutableFloatStateOf(0.35f) }

    Column {
        ChipRow(listOf("linear", "radial"), mode.value, onSelect = { mode.value = it })
        if (mode.value == "linear") {
            SliderRow("Band start", y1.value, 0f..1f) { y1.value = it }
            SliderRow("Band end", y2.value, 0f..1f) { y2.value = it }
        } else {
            SliderRow("Focus radius", radius.value, 0.05f..0.6f) { radius.value = it }
        }
        SliderRow("Feather", feather.value, 0.05f..0.8f) { feather.value = it }
        SliderRow("Blur strength", intensity.value, 0.1f..1f) { intensity.value = it }
        ActionButton("Apply tilt shift") {
            val json = JSONObject()
                .put("mode", mode.value)
                .put("y1", y1.value.toDouble())
                .put("y2", y2.value.toDouble())
                .put("feather", feather.value.toDouble())
                .put("intensity", intensity.value.toDouble())
                .put("cx", 0.5).put("cy", 0.5)
                .put("rx", radius.value.toDouble())
                .put("ry", radius.value.toDouble() * 0.8)
                .toString()
            vm.commit(EditOp.TiltShift(json))
        }
    }
}

/** 4-corner perspective / keystone correction. */
@Composable
private fun PerspectiveToolPanel(vm: EditorViewModel, bridge: ToolBridge) {
    val corners = remember {
        mutableStateOf(
            listOf(
                listOf(0.08f, 0.08f), listOf(0.92f, 0.08f),
                listOf(0.92f, 0.92f), listOf(0.08f, 0.92f),
            ),
        )
    }
    val activeCorner = remember { mutableStateOf(-1) }

    LaunchedEffect(Unit) {
        bridge.onDragStart.value = { nx, ny ->
            activeCorner.value = corners.value.indexOfFirst { abs(it[0] - nx) < 0.1f && abs(it[1] - ny) < 0.1f }
        }
        bridge.onDrag.value = { nx, ny ->
            val idx = activeCorner.value
            if (idx >= 0) {
                val list = corners.value.toMutableList()
                list[idx] = listOf(nx.coerceIn(0f, 1f), ny.coerceIn(0f, 1f))
                corners.value = list
            }
        }
        bridge.overlay.value = { toScreen, _ ->
            val pts = corners.value.map { toScreen(it[0], it[1]) }
            val path = Path()
            path.moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
            path.close()
            drawPath(path, PicxelColors.Accent, style = Stroke(3f))
            pts.forEach { drawCircle(Color.White, radius = 12f, center = it, style = Stroke(3f)) }
        }
    }

    Column {
        Text("Drag the four corners onto the quad that should become a straight rectangle.", color = PicxelColors.TextSecondary, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        ActionButton("Apply perspective fix") {
            vm.commit(EditOp.Perspective(corners.value))
        }
    }
}

/** Exact resize with aspect lock (Lanczos3 in Rust). */
@Composable
private fun ResizeToolPanel(vm: EditorViewModel) {
    val bmp = vm.proxy.value
    var wText by remember { mutableStateOf((bmp?.width ?: 1080).toString()) }
    var hText by remember { mutableStateOf((bmp?.height ?: 1080).toString()) }
    val lock = remember { mutableStateOf(true) }

    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = wText,
                onValueChange = { v ->
                    wText = v.filter { it.isDigit() }.take(5)
                    if (lock.value && bmp != null && v.isNotEmpty()) {
                        hText = (((v.toIntOrNull() ?: bmp.width) * bmp.height) / bmp.width).toString()
                    }
                },
                label = { Text("Width") },
                modifier = Modifier.weight(1f),
            )
            Switch(checked = lock.value, onCheckedChange = { lock.value = it })
            OutlinedTextField(
                value = hText,
                onValueChange = { v ->
                    hText = v.filter { it.isDigit() }.take(5)
                    if (lock.value && bmp != null && v.isNotEmpty()) {
                        wText = (((v.toIntOrNull() ?: bmp.height) * bmp.width) / bmp.height).toString()
                    }
                },
                label = { Text("Height") },
                modifier = Modifier.weight(1f),
            )
        }
        ActionButton(
            "Apply resize",
            enabled = (wText.toIntOrNull() ?: 0) > 15 && (hText.toIntOrNull() ?: 0) > 15,
        ) {
            val tw = wText.toIntOrNull() ?: return@ActionButton
            val th = hText.toIntOrNull() ?: return@ActionButton
            val b = vm.proxy.value ?: return@ActionButton
            vm.commit(EditOp.Resize(tw.toFloat() / b.width))
        }
    }
}

/** Rotate 90 steps, fine straighten, flips. */
@Composable
private fun FlipRotateToolPanel(vm: EditorViewModel) {
    val fine = remember { mutableFloatStateOf(0f) }
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Rotate 90° L") { vm.commit(EditOp.Rotate90(-1)) }
            ActionButton("Rotate 90° R") { vm.commit(EditOp.Rotate90(1)) }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Flip H") { vm.commit(EditOp.Flip(horizontal = true)) }
            ActionButton("Flip V") { vm.commit(EditOp.Flip(horizontal = false)) }
        }
        SliderRow("Straighten", fine.value, -45f..45f, valueText = "%.1f°".format(fine.value)) { fine.value = it }
        ActionButton("Apply straighten", enabled = abs(fine.value) > 0.2f) {
            vm.commit(EditOp.RotateFine(fine.value))
        }
    }
}

/** AI Enhance: Real-ESRGAN x2 tiles (model downloads on demand). */
@Composable
private fun AiEnhanceToolPanel(vm: EditorViewModel) {
    val manager = remember { AiModelManager(AppContext.get()) }
    val model = AiModels.UPSCALE
    val downloaded = remember { mutableStateOf(manager.isDownloaded(model)) }
    val progress = remember { mutableFloatStateOf(0f) }
    val running = remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column {
        Text(model.description, color = PicxelColors.TextSecondary, fontSize = 11.sp)
        if (!downloaded.value) {
            if (progress.value > 0f) {
                Slider(value = progress.value, onValueChange = {}, valueRange = 0f..100f, enabled = false)
            }
            ActionButton("Download model (${model.sizeBytes / 1_000_000} MB)") {
                scope.launch {
                    try {
                        manager.ensureDownloaded(model) { d, t ->
                            progress.value = if (t > 0) (d * 100f / t).coerceIn(0f, 100f) else 0f
                        }
                        downloaded.value = true
                    } catch (e: Exception) {
                        vm.statusText.value = "Download failed: ${e.message}"
                    }
                }
            }
        } else {
            ActionButton("AI Enhance (x2 upscale + denoise)", enabled = !running.value) {
                running.value = true
                vm.commit(EditOp.AiUpscale())
                running.value = false
            }
        }
    }
}

/** AI Expand: bigger canvas with mirror padding now, LaMa outpaint hook. */
@Composable
private fun AiExpandToolPanel(vm: EditorViewModel) {
    val factor = remember { mutableFloatStateOf(1.25f) }
    val useAi = remember { mutableStateOf(true) }
    Column {
        SliderRow("Expand to", factor.value, 1.1f..2f, valueText = "x%.2f".format(factor.value)) { factor.value = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = useAi.value, onCheckedChange = { useAi.value = it })
            Spacer(Modifier.width(8.dp))
            Text("Use AI outpainting when LaMa is downloaded", color = PicxelColors.TextSecondary, fontSize = 11.sp)
        }
        ActionButton("Expand canvas") {
            vm.commit(EditOp.Expand(factor.value, useAi.value))
        }
    }
}
