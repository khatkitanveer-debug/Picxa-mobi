package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min

// ---------------------------------------------------------------------------
// Tool catalog (18 tools)
// ---------------------------------------------------------------------------

data class ToolDef(
    val id: String,
    val name: String,
    val icon: ImageVector,
    val showAiBadge: Boolean = false,
)

/**
 * Exact 5-row Picsart Pro 4-column grid layout:
 *  Row 1: Crop, Free Crop, Shape Crop, Dispersion
 *  Row 2: Clone, AI Replace, Stretch, Motion
 *  Row 3: Selection, Curves, Adjust, Enhance
 *  Row 4: Tilt Shift, Perspective, Resize, Flip/Rotate
 *  Row 5: AI Enhance, AI Expand (with tiny purple Ai badge)
 */
val TOOLS = listOf(
    ToolDef("crop", "Crop", PicxelIcons.Crop),
    ToolDef("freecrop", "Free Crop", PicxelIcons.FreeCrop),
    ToolDef("shapecrop", "Shape Crop", PicxelIcons.ShapeCrop),
    ToolDef("dispersion", "Dispersion", PicxelIcons.Dispersion),
    ToolDef("clone", "Clone", PicxelIcons.Clone),
    ToolDef("ai_replace", "AI Replace", PicxelIcons.AiReplace),
    ToolDef("stretch", "Stretch", PicxelIcons.Stretch),
    ToolDef("motion", "Motion", PicxelIcons.Motion),
    ToolDef("selection", "Selection", PicxelIcons.Selection),
    ToolDef("curves", "Curves", PicxelIcons.Curves),
    ToolDef("adjust", "Adjust", PicxelIcons.Adjust),
    ToolDef("enhance", "Enhance", PicxelIcons.Enhance),
    ToolDef("tiltshift", "Tilt Shift", PicxelIcons.TiltShift),
    ToolDef("perspective", "Perspective", PicxelIcons.Perspective),
    ToolDef("resize", "Resize", PicxelIcons.Resize),
    ToolDef("fliprotate", "Flip/Rotate", PicxelIcons.FlipRotate),
    ToolDef("ai_enhance", "AI Enhance", PicxelIcons.AiEnhance),
    ToolDef("ai_expand", "AI Expand", PicxelIcons.AiExpand, showAiBadge = true),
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
    val tool = activeTool.value ?: return
    Surface(
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = PicxelColors.Panel,
        border = BorderStroke(1.dp, PicxelColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(236.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    TOOLS.firstOrNull { it.id == tool }?.name ?: tool,
                    style = MaterialTheme.typography.titleSmall,
                    color = PicxelColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Surface(
                    onClick = { activeTool.value = null },
                    shape = RoundedCornerShape(10.dp),
                    color = PicxelColors.PanelRaised,
                    border = BorderStroke(1.dp, PicxelColors.Divider),
                ) {
                    Text(
                        "Back",
                        color = PicxelColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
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
// Left-anchored Picsart Pro 4-column floating Tools popover
// ---------------------------------------------------------------------------

@Composable
fun ToolsPopoverGrid(
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = appear,
        enter = slideInVertically(tween(220)) { it / 4 } + fadeIn(tween(180)),
        exit = slideOutVertically(tween(160)) { it / 4 } + fadeOut(tween(120)),
        modifier = modifier,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            color = PicxelColors.Panel,
            border = BorderStroke(1.dp, PicxelColors.Divider),
            shadowElevation = 14.dp,
            modifier = Modifier.width(268.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                val rows = TOOLS.chunked(4)
                rows.forEachIndexed { rowIdx, rowTools ->
                    if (rowIdx > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(0.75.dp)
                                .background(PicxelColors.Divider),
                        )
                    }
                    Row(Modifier.fillMaxWidth()) {
                        for (colIdx in 0 until 4) {
                            val tool = rowTools.getOrNull(colIdx)
                            if (tool != null) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onSelect(tool.id) }
                                        .padding(vertical = 12.dp, horizontal = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Box(contentAlignment = Alignment.TopEnd) {
                                            Icon(
                                                tool.icon,
                                                contentDescription = tool.name,
                                                tint = PicxelColors.TextPrimary,
                                                modifier = Modifier
                                                    .padding(top = 2.dp, end = 4.dp)
                                                    .size(22.dp),
                                            )
                                            if (tool.showAiBadge) {
                                                Box(
                                                    modifier = Modifier
                                                        .background(
                                                            androidx.compose.ui.graphics.Brush.linearGradient(
                                                                listOf(PicxelColors.AccentSoft, PicxelColors.AiPurple),
                                                            ),
                                                            RoundedCornerShape(6.dp),
                                                        )
                                                        .padding(horizontal = 3.5.dp, vertical = 1.dp),
                                                ) {
                                                    Text(
                                                        "Ai",
                                                        color = Color.White,
                                                        fontSize = 8.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        lineHeight = 9.sp,
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(5.dp))
                                        Text(
                                            tool.name,
                                            fontSize = 10.sp,
                                            color = PicxelColors.TextPrimary,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Individual tools
// ---------------------------------------------------------------------------

private enum class CropHandle { TL, TR, BR, BL, TOP, BOTTOM, LEFT, RIGHT, MOVE }

/**
 * Crop: smooth pinch zoom (1x..6x) + pan when zoomed, draggable 4 corner and
 * 4 edge handles (44dp targets), PLUS dragging inside the frame moves the
 * whole crop box smoothly. Aspect-ratio locks and exact viewport-to-image
 * crop on Apply.
 */
@Composable
private fun CropToolPanel(vm: EditorViewModel, bridge: ToolBridge) {
    val rect = remember { mutableStateOf(floatArrayOf(0.08f, 0.08f, 0.84f, 0.84f)) } // x,y,w,h
    val aspect = remember { mutableStateOf("free") }
    val transform = remember { CropTransformState() }
    val handle = remember { mutableStateOf<CropHandle?>(null) }
    val moveStartNorm = remember { mutableStateOf(Offset.Zero) }
    val moveStartRect = remember { mutableStateOf(floatArrayOf(0.08f, 0.08f, 0.84f, 0.84f)) }
    val hitRadius = with(LocalDensity.current) { 44.dp.toPx() }
    val minSide = 0.08f

    fun targetRatio(a: String): Float = when (a) {
        "1:1" -> 1f
        "4:5" -> 4f / 5f
        "9:16" -> 9f / 16f
        "16:9" -> 16f / 9f
        else -> 0f
    }

    fun applyAspect(a: String) {
        aspect.value = a
        if (a == "free") return
        val bmp = vm.proxy.value ?: return
        if (bmp.isRecycled) return
        val imgAspect = bmp.width.toFloat() / bmp.height
        val target = targetRatio(a)
        val r = rect.value
        val cx = r[0] + r[2] / 2f
        val cy = r[1] + r[3] / 2f
        var w = r[2].coerceAtLeast(0.3f)
        var h = w * imgAspect / target
        if (h > 0.92f) {
            h = 0.92f
            w = h * target / imgAspect
        }
        if (w > 0.92f) {
            w = 0.92f
            h = w * imgAspect / target
        }
        val x = (cx - w / 2f).coerceIn(0f, 1f - w)
        val y = (cy - h / 2f).coerceIn(0f, 1f - h)
        rect.value = floatArrayOf(x, y, w, h)
    }

    // screen-space geometry of the (possibly zoomed) photo — the same math the
    // canvas uses, so handles and the drawn frame always match the photo
    fun geometry(cw: Float, ch: Float, bmp: Bitmap): FloatArray {
        val fit = min(cw / bmp.width, ch / bmp.height)
        val s = fit * transform.scale
        val dw = bmp.width * s
        val dh = bmp.height * s
        val ox = (cw - dw) / 2f + transform.offsetX
        val oy = (ch - dh) / 2f + transform.offsetY
        return floatArrayOf(ox, oy, dw, dh)
    }

    fun handlePoints(r: FloatArray, g: FloatArray, locked: Boolean): List<Pair<CropHandle, Offset>> {
        val x0 = g[0] + r[0] * g[2]
        val y0 = g[1] + r[1] * g[3]
        val x1 = g[0] + (r[0] + r[2]) * g[2]
        val y1 = g[1] + (r[1] + r[3]) * g[3]
        val pts = mutableListOf(
            CropHandle.TL to Offset(x0, y0),
            CropHandle.TR to Offset(x1, y0),
            CropHandle.BR to Offset(x1, y1),
            CropHandle.BL to Offset(x0, y1),
        )
        if (!locked) {
            pts.add(CropHandle.TOP to Offset((x0 + x1) / 2f, y0))
            pts.add(CropHandle.BOTTOM to Offset((x0 + x1) / 2f, y1))
            pts.add(CropHandle.LEFT to Offset(x0, (y0 + y1) / 2f))
            pts.add(CropHandle.RIGHT to Offset(x1, (y0 + y1) / 2f))
        }
        return pts
    }

    fun register() {
        bridge.cropTransform.value = transform
        bridge.onGrabEnd.value = { handle.value = null }
        bridge.onGrabTest.value = { sx, sy ->
            val bmp = vm.proxy.value
            val vp = bridge.canvasSize.value
            if (bmp == null || bmp.isRecycled || vp.width == 0 || vp.height == 0) {
                handle.value = null
                false
            } else {
                val g = geometry(vp.width.toFloat(), vp.height.toFloat(), bmp)
                val locked = aspect.value != "free"
                var best: CropHandle? = null
                var bestD = Float.MAX_VALUE
                handlePoints(rect.value, g, locked).forEach { (h, p) ->
                    val dx = p.x - sx
                    val dy = p.y - sy
                    val d2 = dx * dx + dy * dy
                    if (d2 < bestD) {
                        bestD = d2
                        best = h
                    }
                }
                val found = best
                if (found != null && bestD <= hitRadius * hitRadius) {
                    handle.value = found
                    true
                } else {
                    val r = rect.value
                    val x0 = g[0] + r[0] * g[2]
                    val y0 = g[1] + r[1] * g[3]
                    val x1 = g[0] + (r[0] + r[2]) * g[2]
                    val y1 = g[1] + (r[1] + r[3]) * g[3]
                    if (sx in x0..x1 && sy in y0..y1) {
                        // Grab inside the box -> drag the entire crop box cleanly.
                        handle.value = CropHandle.MOVE
                        moveStartNorm.value = Offset(
                            ((sx - g[0]) / g[2]).coerceIn(0f, 1f),
                            ((sy - g[1]) / g[3]).coerceIn(0f, 1f),
                        )
                        moveStartRect.value = r.copyOf()
                        true
                    } else {
                        handle.value = null
                        false
                    }
                }
            }
        }
        bridge.onGrabDrag.value = { sx, sy ->
            run {
                val bmp = vm.proxy.value ?: return@run
                val vp = bridge.canvasSize.value
                if (bmp.isRecycled || vp.width == 0 || vp.height == 0) return@run
                val h = handle.value ?: return@run
                val g = geometry(vp.width.toFloat(), vp.height.toFloat(), bmp)
                val nx = ((sx - g[0]) / g[2]).coerceIn(0f, 1f)
                val ny = ((sy - g[1]) / g[3]).coerceIn(0f, 1f)
                if (h == CropHandle.MOVE) {
                    val startR = moveStartRect.value
                    val dx = nx - moveStartNorm.value.x
                    val dy = ny - moveStartNorm.value.y
                    val newX = (startR[0] + dx).coerceIn(0f, 1f - startR[2])
                    val newY = (startR[1] + dy).coerceIn(0f, 1f - startR[3])
                    rect.value = floatArrayOf(newX, newY, startR[2], startR[3])
                    return@run
                }
                val imgAspect = bmp.width.toFloat() / bmp.height
                val target = targetRatio(aspect.value)
                val locked = target > 0f
                val r = rect.value
                val x0 = r[0]
                val y0 = r[1]
                val x1 = r[0] + r[2]
                val y1 = r[1] + r[3]
                rect.value = when (h) {
                    CropHandle.TL, CropHandle.TR, CropHandle.BR, CropHandle.BL -> {
                        // opposite corner stays anchored while this one follows the finger
                        val ax = if (h == CropHandle.TL || h == CropHandle.BL) x1 else x0
                        val ay = if (h == CropHandle.TL || h == CropHandle.TR) y1 else y0
                        val leftOfAnchor = h == CropHandle.TL || h == CropHandle.BL
                        val aboveAnchor = h == CropHandle.TL || h == CropHandle.TR
                        val maxW = (if (leftOfAnchor) ax else 1f - ax).coerceAtLeast(minSide)
                        val maxH = (if (aboveAnchor) ay else 1f - ay).coerceAtLeast(minSide)
                        var w = abs(nx - ax).coerceIn(minSide, maxW)
                        var hh = abs(ny - ay).coerceIn(minSide, maxH)
                        if (locked) {
                            val k = imgAspect / target // hh = w * k keeps the image-pixel ratio
                            hh = (w * k).coerceIn(minSide, maxH)
                            w = (hh / k).coerceIn(minSide, maxW)
                            hh = (w * k).coerceIn(minSide, maxH)
                        }
                        floatArrayOf(
                            if (leftOfAnchor) ax - w else ax,
                            if (aboveAnchor) ay - hh else ay,
                            w,
                            hh,
                        )
                    }
                    CropHandle.TOP -> {
                        val ny0 = ny.coerceIn(0f, y1 - minSide)
                        floatArrayOf(x0, ny0, x1 - x0, y1 - ny0)
                    }
                    CropHandle.BOTTOM -> {
                        val ny1 = ny.coerceIn(y0 + minSide, 1f)
                        floatArrayOf(x0, y0, x1 - x0, ny1 - y0)
                    }
                    CropHandle.LEFT -> {
                        val nx0 = nx.coerceIn(0f, x1 - minSide)
                        floatArrayOf(nx0, y0, x1 - nx0, y1 - y0)
                    }
                    CropHandle.RIGHT -> {
                        val nx1 = nx.coerceIn(x0 + minSide, 1f)
                        floatArrayOf(x0, y0, nx1 - x0, y1 - y0)
                    }
                    CropHandle.MOVE -> r
                }
            }
        }
        bridge.overlay.value = { _, _ ->
            val bmp = vm.proxy.value
            if (bmp != null && !bmp.isRecycled) {
                val g = geometry(size.width, size.height, bmp)
                val r = rect.value
                val x0 = g[0] + r[0] * g[2]
                val y0 = g[1] + r[1] * g[3]
                val x1 = g[0] + (r[0] + r[2]) * g[2]
                val y1 = g[1] + (r[1] + r[3]) * g[3]
                // dim everything outside the crop rect
                fun shade(sx: Float, sy: Float, sw: Float, sh: Float) = drawRect(
                    Color.Black.copy(alpha = 0.45f),
                    topLeft = Offset(sx, sy),
                    size = Size(sw, sh),
                )
                shade(0f, 0f, size.width, y0.coerceAtLeast(0f))
                shade(0f, y1, size.width, (size.height - y1).coerceAtLeast(0f))
                shade(0f, y0, x0.coerceAtLeast(0f), y1 - y0)
                shade(x1, y0, (size.width - x1).coerceAtLeast(0f), y1 - y0)
                // rule-of-thirds grid inside the frame
                val gw = x1 - x0
                val gh = y1 - y0
                if (gw > 0f && gh > 0f) {
                    val gridColor = Color.White.copy(alpha = 0.30f)
                    for (i in 1..2) {
                        drawLine(gridColor, Offset(x0 + gw * i / 3f, y0), Offset(x0 + gw * i / 3f, y1), strokeWidth = 1.5f)
                        drawLine(gridColor, Offset(x0, y0 + gh * i / 3f), Offset(x1, y0 + gh * i / 3f), strokeWidth = 1.5f)
                    }
                }
                // accent frame + Picsart-style white corner brackets
                drawRect(PicxelColors.Accent, topLeft = Offset(x0, y0), size = Size(x1 - x0, y1 - y0), style = Stroke(3f))
                val len = 40f
                listOf(Offset(x0, y0), Offset(x1, y0), Offset(x1, y1), Offset(x0, y1))
                    .forEachIndexed { i, c ->
                        val sxDir = if (i == 0 || i == 3) 1f else -1f
                        val syDir = if (i == 0 || i == 1) 1f else -1f
                        drawLine(Color.White, c, Offset(c.x + sxDir * len, c.y), strokeWidth = 7f)
                        drawLine(Color.White, c, Offset(c.x, c.y + syDir * len), strokeWidth = 7f)
                    }
                // edge midpoint bars (free ratio only — locked ratios resize via corners)
                if (aspect.value == "free") {
                    val barW = 26f
                    val barH = 7f
                    val barShape = CornerRadius(barH / 2f)
                    drawRoundRect(Color.White, topLeft = Offset((x0 + x1) / 2f - barW / 2f, y0 - barH / 2f), size = Size(barW, barH), cornerRadius = barShape)
                    drawRoundRect(Color.White, topLeft = Offset((x0 + x1) / 2f - barW / 2f, y1 - barH / 2f), size = Size(barW, barH), cornerRadius = barShape)
                    drawRoundRect(Color.White, topLeft = Offset(x0 - barH / 2f, (y0 + y1) / 2f - barW / 2f), size = Size(barH, barW), cornerRadius = barShape)
                    drawRoundRect(Color.White, topLeft = Offset(x1 - barH / 2f, (y0 + y1) / 2f - barW / 2f), size = Size(barH, barW), cornerRadius = barShape)
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            bridge.cropTransform.value = null
            bridge.onGrabTest.value = null
            bridge.onGrabDrag.value = null
            bridge.onGrabEnd.value = null
            bridge.overlay.value = null
            transform.reset()
            handle.value = null
        }
    }

    LaunchedEffect(Unit) {
        register()
        // The host clears the bridge on every tool change (its LaunchedEffect
        // may run after this panel registers); keep re-asserting our handlers
        // while this panel stays composed so the crop frame always responds.
        while (true) {
            kotlinx.coroutines.delay(200)
            if (bridge.onGrabTest.value == null) register()
        }
    }

    Column {
        ChipRow(listOf("free", "1:1", "4:5", "9:16", "16:9"), aspect.value, onSelect = { applyAspect(it) })
        Spacer(Modifier.height(6.dp))
        Text(
            "Drag inside the box to move it, drag corners/edges to resize, or pinch with 2 fingers to zoom (1x–6x).",
            color = PicxelColors.TextSecondary,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(6.dp))
        ActionButton("Apply crop") {
            val r = rect.value
            vm.commit(EditOp.Crop(r[0], r[1], r[2], r[3]))
            rect.value = floatArrayOf(0.05f, 0.05f, 0.90f, 0.90f)
            transform.reset()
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

    // Live debounced preview as the user drags any light/tone slider.
    LaunchedEffect(values.value) {
        val current = values.value
        val hasChange = current.values.any { abs(it) > 0.5f }
        if (!hasChange) {
            vm.setPreviewOp(null)
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(50)
        val json = JSONObject()
        current.forEach { (k, v) -> json.put(k, v.toDouble()) }
        vm.setPreviewOp(EditOp.Adjust(json.toString()))
    }
    DisposableEffect(Unit) {
        onDispose { vm.setPreviewOp(null) }
    }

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
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(
                "Reset",
                enabled = values.value.values.any { abs(it) > 0.5f },
            ) {
                values.value = names.associateWith { 0f }
                vm.setPreviewOp(null)
            }
            ActionButton(
                "Apply adjustments",
                enabled = values.value.values.any { abs(it) > 0.5f },
            ) {
                val json = JSONObject()
                values.value.forEach { (k, v) -> json.put(k, v.toDouble()) }
                vm.commit(EditOp.Adjust(json.toString()))
                values.value = names.associateWith { 0f }
                vm.setPreviewOp(null)
            }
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

/** AI Enhance: bundled offline Real-ESRGAN x2 with automatic native/Kotlin Super-Enhance fallback. */
@Composable
private fun AiEnhanceToolPanel(vm: EditorViewModel) {
    val manager = remember { AiModelManager(AppContext.get()) }
    val model = AiModels.UPSCALE
    val ready = remember { mutableStateOf(manager.isDownloaded(model)) }

    Column {
        Text(
            if (ready.value) {
                "Offline Real-ESRGAN x2 model is ready — sharpens, denoises and enhances instantly."
            } else {
                "Instant offline Super-Enhance is ready (denoise + auto tone + clarity + x2 upscale)."
            },
            color = PicxelColors.TextSecondary,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(10.dp))
        ActionButton(
            if (ready.value) "Run AI Enhance (Offline)" else "Run AI Enhance",
            enabled = !vm.busy.value,
        ) {
            vm.commit(EditOp.AiUpscale())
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
