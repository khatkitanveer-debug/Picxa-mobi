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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import kotlinx.coroutines.launch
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

/**
 * Register this panel's Picsart-style top-bar chrome (title, Apply / Cancel /
 * Reset). Lambdas are captured through rememberUpdatedState so registrations
 * always invoke the latest closure; the 250ms re-assert wins the race against
 * the host's chrome clear on tool switches. Panels own `hasPending` — they
 * flip it in their callbacks / composition as edits appear.
 */
@Composable
private fun RegisterToolChrome(
    title: String,
    showReset: Boolean = false,
    closesOnApply: Boolean = true,
    apply: (() -> Unit)?,
    cancel: (() -> Unit)?,
    reset: (() -> Unit)? = null,
) {
    val chrome = LocalToolChrome.current
    val curApply by androidx.compose.runtime.rememberUpdatedState(apply)
    val curCancel by androidx.compose.runtime.rememberUpdatedState(cancel)
    val curReset by androidx.compose.runtime.rememberUpdatedState(reset)
    DisposableEffect(title) {
        chrome.title = title
        chrome.showReset = showReset
        chrome.closesOnApply = closesOnApply
        chrome.onApply = { curApply?.invoke() }
        chrome.onCancel = { curCancel?.invoke() }
        chrome.onReset = { curReset?.invoke() }
        onDispose { }
    }
    LaunchedEffect(title, showReset, closesOnApply) {
        kotlinx.coroutines.delay(250)
        chrome.title = title
        chrome.showReset = showReset
        chrome.closesOnApply = closesOnApply
        chrome.onApply = { curApply?.invoke() }
        chrome.onCancel = { curCancel?.invoke() }
        chrome.onReset = { curReset?.invoke() }
    }
}

@Composable
fun ToolsPanel(vm: EditorViewModel, activeTool: MutableState<String?>, bridge: ToolBridge, chrome: ToolChromeState) {
    val tool = activeTool.value ?: return
    Surface(
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        color = GlassSurfaceColorDeep,
        border = BorderStroke(1.dp, GlassBorderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(236.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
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
                "perspective" -> PerspectiveToolPanel(vm, bridge, onBackToCrop = { activeTool.value = "crop" })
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
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            color = PicxelColors.Panel,
            border = BorderStroke(1.dp, PicxelColors.Divider),
            shadowElevation = 14.dp,
            modifier = Modifier.width(292.dp),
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
                                                    .size(24.dp),
                                            )
                                            if (tool.showAiBadge) {
                                                Box(
                                                    modifier = Modifier
                                                        .background(
                                                            androidx.compose.ui.graphics.Brush.linearGradient(
                                                                listOf(PicxelColors.AccentSoft, PicxelColors.AiBlue),
                                                            ),
                                                            RoundedCornerShape(6.dp),
                                                        )
                                                        .padding(horizontal = 3.5.dp, vertical = 1.dp),
                                                ) {
                                                    Text(
                                                        "Ai",
                                                        color = Color(0xFF0B1220),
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
                                            lineHeight = 11.sp,
                                            color = PicxelColors.TextPrimary,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 2,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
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

/**
 * Picsart-style Crop: the crop frame stays FIXED and centered in the
 * viewport for the chosen aspect ratio, while the user smoothly pans and
 * pinch-zooms (1x-6x) the image underneath it. Image bounds are clamped so
 * no empty gap can appear inside the crop frame. Apply converts the frame
 * into exact image-pixel coordinates. Sub-tabs: Crop / Rotate / Perspective.
 */
@Composable
private fun CropToolPanel(vm: EditorViewModel, bridge: ToolBridge) {
    var tab by remember { mutableStateOf("crop") }
    when (tab) {
        "rotate" -> RotateStraightenPanel(vm, onBackToCrop = { tab = "crop" })
        "perspective" -> PerspectiveToolPanel(vm, bridge, onBackToCrop = { tab = "crop" })
        else -> FixedFrameCropPanel(vm, bridge, onOpenRotate = { tab = "rotate" }, onOpenPerspective = { tab = "perspective" })
    }
}

@Composable
private fun FixedFrameCropPanel(
    vm: EditorViewModel,
    bridge: ToolBridge,
    onOpenRotate: () -> Unit,
    onOpenPerspective: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val aspect = remember { mutableStateOf("free") }
    val transform = remember { CropTransformState() }

    fun targetRatio(a: String): Float = when (a) {
        "1:1" -> 1f
        "3:4" -> 3f / 4f
        "3:2" -> 3f / 2f
        "4:5" -> 4f / 5f
        "9:16" -> 9f / 16f
        "16:9" -> 16f / 9f
        else -> 0f
    }

    /**
     * Fixed crop frame in viewport pixels: centered, locked to the aspect
     * ratio, and fitted inside the base (untransformed) image bounds so the
     * whole frame always sits over real photo content.
     */
    fun frameRect(vw: Float, vh: Float, bw: Float, bh: Float): FloatArray {
        val fit = min(vw / bw, vh / bh)
        val dw0 = bw * fit
        val dh0 = bh * fit
        val ix0 = (vw - dw0) / 2f
        val iy0 = (vh - dh0) / 2f
        val r = targetRatio(aspect.value)
        if (r <= 0f) return floatArrayOf(ix0, iy0, dw0, dh0)
        // largest centered rect of ratio r inside the image fit bounds
        var fw = dw0
        var fh = fw / r
        if (fh > dh0) {
            fh = dh0
            fw = fh * r
        }
        return floatArrayOf(vw / 2f - fw / 2f, vh / 2f - fh / 2f, fw, fh)
    }

    fun register() {
        bridge.cropTransform.value = transform
        // fixed frame: no handles to grab; the gesture loop then gives every
        // touch to the image (1-finger pan when zoomed, 2-finger always)
        bridge.onGrabTest.value = { _, _ -> false }
        bridge.onGrabDrag.value = { _, _ -> }
        bridge.onGrabEnd.value = { }
        bridge.overlay.value = { _, _ ->
            val bmp = vm.proxy.value
            val vp = bridge.canvasSize.value
            if (bmp != null && !bmp.isRecycled && vp.width > 0 && vp.height > 0) {
                val vw = size.width
                val vh = size.height
                val f = frameRect(vw, vh, bmp.width.toFloat(), bmp.height.toFloat())
                val fx0 = f[0]; val fy0 = f[1]; val fx1 = f[0] + f[2]; val fy1 = f[1] + f[3]
                // dim everything outside the fixed frame
                fun shade(sx: Float, sy: Float, sw: Float, sh: Float) = drawRect(
                    Color.Black.copy(alpha = 0.45f),
                    topLeft = Offset(sx, sy),
                    size = Size(sw, sh),
                )
                shade(0f, 0f, vw, fy0.coerceAtLeast(0f))
                shade(0f, fy1, vw, (vh - fy1).coerceAtLeast(0f))
                shade(0f, fy0, fx0.coerceAtLeast(0f), fy1 - fy0)
                shade(fx1, fy0, (vw - fx1).coerceAtLeast(0f), fy1 - fy0)
                // rule-of-thirds grid inside the frame
                val gw = fx1 - fx0
                val gh = fy1 - fy0
                if (gw > 0f && gh > 0f) {
                    val gridColor = Color.White.copy(alpha = 0.30f)
                    for (i in 1..2) {
                        drawLine(gridColor, Offset(fx0 + gw * i / 3f, fy0), Offset(fx0 + gw * i / 3f, fy1), strokeWidth = 1.5f)
                        drawLine(gridColor, Offset(fx0, fy0 + gh * i / 3f), Offset(fx1, fy0 + gh * i / 3f), strokeWidth = 1.5f)
                    }
                }
                // ice-blue frame + white corner brackets
                drawRect(PicxelColors.Accent, topLeft = Offset(fx0, fy0), size = Size(gw, gh), style = Stroke(3f))
                val len = 40f
                listOf(Offset(fx0, fy0), Offset(fx1, fy0), Offset(fx1, fy1), Offset(fx0, fy1))
                    .forEachIndexed { i, c ->
                        val sxDir = if (i == 0 || i == 3) 1f else -1f
                        val syDir = if (i == 0 || i == 1) 1f else -1f
                        drawLine(Color.White, c, Offset(c.x + sxDir * len, c.y), strokeWidth = 7f)
                        drawLine(Color.White, c, Offset(c.x, c.y + syDir * len), strokeWidth = 7f)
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
        // sub-tabs matching Picsart: CROP | ROTATE | PERSPECTIVE
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = true, onClick = { }, label = { Text("Crop", fontSize = 11.sp) })
            FilterChip(selected = false, onClick = onOpenRotate, label = { Text("Rotate", fontSize = 11.sp) })
            FilterChip(selected = false, onClick = onOpenPerspective, label = { Text("Perspective", fontSize = 11.sp) })
        }
        Spacer(Modifier.height(6.dp))
        ChipRow(
            listOf("free", "1:1", "3:4", "3:2", "16:9", "4:5", "9:16"),
            aspect.value,
            onSelect = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                aspect.value = it
                transform.reset()
            },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Pinch to zoom the photo (1x-6x) and drag it under the fixed crop frame. The photo always fills the frame.",
            color = PicxelColors.TextSecondary,
            fontSize = 11.sp,
        )
        RegisterToolChrome(
            title = "Crop",
            showReset = true,
            apply = {
                val bmp = vm.proxy.value
                val vp = bridge.canvasSize.value
                if (bmp != null && !bmp.isRecycled && vp.width > 0 && vp.height > 0) {
                val vw = vp.width.toFloat()
                val vh = vp.height.toFloat()
                val bw = bmp.width.toFloat()
                val bh = bmp.height.toFloat()
                val f = frameRect(vw, vh, bw, bh)
                val fit = min(vw / bw, vh / bh)
                val s = fit * transform.scale
                val imgLeft = (vw - bw * s) / 2f + transform.offsetX
                val imgTop = (vh - bh * s) / 2f + transform.offsetY
                val ix0 = ((f[0] - imgLeft) / s).coerceIn(0f, bw - 1f)
                val iy0 = ((f[1] - imgTop) / s).coerceIn(0f, bh - 1f)
                val ix1 = ((f[0] + f[2] - imgLeft) / s).coerceIn(1f, bw)
                val iy1 = ((f[1] + f[3] - imgTop) / s).coerceIn(1f, bh)
                vm.commit(
                    EditOp.Crop(
                        ix0 / bw, iy0 / bh,
                        (ix1 - ix0) / bw, (iy1 - iy0) / bh,
                    ),
                )
                transform.reset()
                }
            },
            cancel = { transform.reset() },
            reset = { transform.reset() },
        )
        val cropChrome = LocalToolChrome.current
        cropChrome.hasPending = true
    }
}

/**
 * Rotate / Straighten sub-tab: tick-ruler straighten slider with live
 * preview, quick 90-degree rotations and flips — exactly the Picsart
 * "Rotate" pane.
 */
@Composable
private fun RotateStraightenPanel(vm: EditorViewModel, onBackToCrop: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val fine = remember { mutableFloatStateOf(0f) }

    // live preview of the straighten angle
    LaunchedEffect(fine.value) {
        if (abs(fine.value) < 0.2f) {
            vm.setPreviewOp(null)
        } else {
            kotlinx.coroutines.delay(40)
            if (abs(fine.value) >= 0.2f) vm.setPreviewOp(EditOp.RotateFine(fine.value))
        }
    }
    DisposableEffect(Unit) {
        onDispose { vm.setPreviewOp(null) }
    }

    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = false, onClick = onBackToCrop, label = { Text("Crop", fontSize = 11.sp) })
            FilterChip(selected = true, onClick = { }, label = { Text("Rotate", fontSize = 11.sp) })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Rotate 90\u00b0 L") { vm.commit(EditOp.Rotate90(-1)) }
            ActionButton("Rotate 90\u00b0 R") { vm.commit(EditOp.Rotate90(1)) }
            ActionButton("Flip H") { vm.commit(EditOp.Flip(horizontal = true)) }
            ActionButton("Flip V") { vm.commit(EditOp.Flip(horizontal = false)) }
        }
        Spacer(Modifier.height(10.dp))
        // tick-ruler (every 5 degrees, highlighted center notch)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(30.dp)
                .padding(horizontal = 24.dp),
        ) {
            val w = size.width
            val cx = w / 2f
            val span = 90f // 45 degrees each side across the full width
            var a = -45f
            while (a <= 45f) {
                val x = cx + (a / span) * w
                val isMajor = (a.toInt() % 15 == 0)
                drawLine(
                    if (isMajor) PicxelColors.TextSecondary else PicxelColors.Divider,
                    Offset(x, if (isMajor) 6f else 10f),
                    Offset(x, 20f),
                    strokeWidth = if (isMajor) 2f else 1f,
                )
                a += 5f
            }
            // center marker
            drawLine(PicxelColors.Accent, Offset(cx, 2f), Offset(cx, 24f), strokeWidth = 2.5f)
            val px = cx + (fine.value / span) * w
            drawCircle(PicxelColors.Accent, radius = 5f, center = Offset(px, 14f))
        }
        SliderRow(
            "Straighten",
            fine.value,
            -45f..45f,
            valueText = "%.1f\u00b0".format(fine.value),
        ) { v ->
            val snapped = (v * 2f).toInt() / 2f // snap to 0.5-degree steps
            // light tick when the angle crosses zero
            if ((fine.value < 0f && snapped >= 0f) || (fine.value > 0f && snapped <= 0f)) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            fine.value = snapped
        }
        RegisterToolChrome(
            title = "Rotate",
            showReset = true,
            apply = {
                if (abs(fine.value) >= 0.2f) {
                    vm.commit(EditOp.RotateFine(fine.value))
                    fine.value = 0f
                    vm.setPreviewOp(null)
                }
            },
            cancel = {
                fine.value = 0f
                vm.setPreviewOp(null)
            },
            reset = {
                fine.value = 0f
                vm.setPreviewOp(null)
            },
        )
        val rotateChrome = LocalToolChrome.current
        rotateChrome.hasPending = abs(fine.value) > 0.2f
    }
}

/** 4-corner perspective / keystone correction (Perspective sub-tab). */
@Composable
private fun PerspectiveToolPanel(vm: EditorViewModel, bridge: ToolBridge, onBackToCrop: () -> Unit) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = false, onClick = onBackToCrop, label = { Text("Crop", fontSize = 11.sp) })
            FilterChip(selected = false, onClick = { }, label = { Text("Perspective", fontSize = 11.sp) })
        }
        Text("Drag the four corners onto the quad that should become a straight rectangle.", color = PicxelColors.TextSecondary, fontSize = 11.sp)
        RegisterToolChrome(
            title = "Perspective",
            apply = {
                val changed = corners.value != listOf(
                    listOf(0.08f, 0.08f), listOf(0.92f, 0.08f),
                    listOf(0.92f, 0.92f), listOf(0.08f, 0.92f),
                )
                if (changed) vm.commit(EditOp.Perspective(corners.value))
            },
            cancel = { },
        )
        val perspChrome = LocalToolChrome.current
        perspChrome.hasPending = corners.value != listOf(
            listOf(0.08f, 0.08f), listOf(0.92f, 0.08f),
            listOf(0.92f, 0.92f), listOf(0.08f, 0.92f),
        )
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
        RegisterToolChrome(
            title = "Free Crop",
            apply = {
                if (lasso.value.size >= 3) {
                    vm.commit(EditOp.FreeCrop(lasso.value))
                    lasso.value = emptyList()
                }
            },
            cancel = { lasso.value = emptyList() },
        )
        val freeChrome = LocalToolChrome.current
        freeChrome.hasPending = lasso.value.size >= 3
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
        RegisterToolChrome(
            title = "Shape Crop",
            apply = {
                val c = android.graphics.Color.parseColor(colors[colorIdx.value])
                val json = JSONObject()
                    .put("cx", 0.5).put("cy", 0.5)
                    .put("rx", 0.45).put("ry", 0.45)
                    .put("rotation", 0.0)
                    .put("border", border.value.toDouble())
                    .put("border_color", JSONArray().put(c shr 16 and 0xFF).put(c shr 8 and 0xFF).put(c and 0xFF))
                    .toString()
                vm.commit(EditOp.ShapeCrop(shape.value, json))
            },
            cancel = { },
        )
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

        val maskChrome = LocalToolChrome.current
        when (kind) {
            MaskToolKind.DISPERSION -> {
                SliderRow("Direction", angle.value, -180f..180f, valueText = "%.0f°".format(angle.value)) { angle.value = it }
                SliderRow("Scatter distance", strength.value, 0.05f..1f) { strength.value = it }
                SliderRow("Particle density", density.value, 0.1f..1f) { density.value = it }
                RegisterToolChrome(
                    title = "Dispersion",
                    apply = {
                        val mask = painter.copyMask()
                        if (mask != null) {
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
                    },
                    cancel = { painter.clear() },
                    reset = { painter.clear() },
                )
            }
            MaskToolKind.MOTION -> {
                SliderRow("Direction", angle.value, -180f..180f, valueText = "%.0f°".format(angle.value)) { angle.value = it }
                SliderRow("Trail length", strength.value, 0.1f..1.5f) { strength.value = it }
                RegisterToolChrome(
                    title = "Motion",
                    apply = {
                        val mask = painter.copyMask()
                        if (mask != null) {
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
                    },
                    cancel = { painter.clear() },
                    reset = { painter.clear() },
                )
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
                RegisterToolChrome(
                    title = "Selection",
                    apply = null,
                    cancel = { painter.clear() },
                )
            }
            MaskToolKind.AI_REPLACE -> {
                Text(
                    "Paint over the object to remove, then Apply. Uses the instant on-device Telea inpainting engine — no download needed.",
                    color = PicxelColors.TextSecondary,
                    fontSize = 11.sp,
                )
                RegisterToolChrome(
                    title = "AI Replace",
                    apply = {
                        val mask = painter.copyMask()
                        if (mask != null) {
                            working.value = true
                            val idx = vm.putAsset(mask)
                            vm.commit(EditOp.AiRemoveObject(idx, useAi = true))
                            working.value = false
                        }
                    },
                    cancel = { painter.clear() },
                    reset = { painter.clear() },
                )
            }
        }
        maskChrome.hasPending = painter.mask != null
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
        RegisterToolChrome(
            title = "Clone",
            apply = {
                if (dabs.value.isNotEmpty()) {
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
            },
            cancel = { dabs.value = emptyList() },
            reset = { dabs.value = emptyList() },
        )
        val cloneChrome = LocalToolChrome.current
        cloneChrome.hasPending = dabs.value.isNotEmpty()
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
        RegisterToolChrome(
            title = "Stretch",
            apply = {
                if (strokes.value.isNotEmpty()) {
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
            },
            cancel = { strokes.value = emptyList() },
            reset = { strokes.value = emptyList() },
        )
        val stretchChrome = LocalToolChrome.current
        stretchChrome.hasPending = strokes.value.isNotEmpty()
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
        val defaultPts = mapOf(
            "master" to listOf(listOf(0f, 0f), listOf(255f, 255f)),
            "r" to listOf(listOf(0f, 0f), listOf(255f, 255f)),
            "g" to listOf(listOf(0f, 0f), listOf(255f, 255f)),
            "b" to listOf(listOf(0f, 0f), listOf(255f, 255f)),
        )
        RegisterToolChrome(
            title = "Curves",
            showReset = true,
            apply = {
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
            },
            cancel = { pointsByChannel.value = defaultPts },
            reset = { pointsByChannel.value = defaultPts },
        )
        val curvesChrome = LocalToolChrome.current
        curvesChrome.hasPending = pointsByChannel.value != defaultPts
    }
}

/**
 * Picsart-style Adjust: ONE Amount slider directly above a horizontal
 * scrollable icon strip (15 pro parameters) with live preview, plus the
 * AI Auto button: histogram-based auto correction with an adjustable
 * Strength (0-100%) that never clips or destroys the photo. Apply / Cancel
 * live in the top bar via [RegisterToolChrome].
 */
@Composable
private fun AdjustToolPanel(vm: EditorViewModel) {
    data class AdjustParam(val key: String, val label: String, val icon: ImageVector)

    val params = listOf(
        AdjustParam("exposure", "Exposure", PicxelIcons.AdjustExposure),
        AdjustParam("brightness", "Brightness", PicxelIcons.AdjustBrightness),
        AdjustParam("contrast", "Contrast", PicxelIcons.AdjustContrast),
        AdjustParam("highlights", "Highlights", PicxelIcons.AdjustHighlights),
        AdjustParam("shadows", "Shadows", PicxelIcons.AdjustShadows),
        AdjustParam("whites", "Whites", PicxelIcons.AdjustWhites),
        AdjustParam("blacks", "Blacks", PicxelIcons.AdjustBlacks),
        AdjustParam("clarity", "Clarity", PicxelIcons.AdjustClarity),
        AdjustParam("structure", "Structure", PicxelIcons.AdjustStructure),
        AdjustParam("vibrance", "Vibrance", PicxelIcons.AdjustVibrance),
        AdjustParam("saturation", "Saturation", PicxelIcons.AdjustSaturation),
        AdjustParam("temperature", "Warmth", PicxelIcons.AdjustTemperature),
        AdjustParam("tint", "Tint", PicxelIcons.AdjustHue),
        AdjustParam("vignette", "Vignette", PicxelIcons.AdjustVignette),
        AdjustParam("grain", "Grain", PicxelIcons.AdjustGrain),
    )
    val values = remember { mutableStateOf(params.associate { it.key to 0f }) }
    val selected = remember { mutableStateOf(params.first().key) }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val chrome = LocalToolChrome.current
    // AI Auto state: raw suggestions and the Strength (0-100) applied to them
    val autoRaw = remember { mutableStateOf<JSONObject?>(null) }
    val autoStrength = remember { mutableIntStateOf(65) }
    val analyzing = remember { mutableStateOf(false) }

    val amount = values.value[selected.value] ?: 0f
    val anyChange = values.value.values.any { abs(it) > 0.5f }

    fun applyAuto(strength: Int) {
        val raw = autoRaw.value ?: return
        val s = strength.coerceIn(0, 100) / 100.0
        val next = params.associate { it.key to 0f }.toMutableMap()
        raw.keys().forEach { k ->
            val v = raw.optDouble(k, 0.0) * s
            if (k in next.keys && abs(v) >= 0.5) next[k] = v.toFloat()
        }
        values.value = next
    }

    // Live debounced preview as the user drags the Amount slider.
    LaunchedEffect(values.value) {
        val current = values.value
        val hasChange = current.values.any { abs(it) > 0.5f }
        if (!hasChange) {
            vm.setPreviewOp(null)
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(50)
        val json = JSONObject()
        current.forEach { (k, v) -> if (abs(v) > 0.5f) json.put(k, v.toDouble()) }
        if (json.length() > 0) vm.setPreviewOp(EditOp.Adjust(json.toString())) else vm.setPreviewOp(null)
    }
    DisposableEffect(Unit) {
        onDispose { vm.setPreviewOp(null) }
    }
    RegisterToolChrome(
        title = "Adjust",
        showReset = true,
        apply = {
            val json = JSONObject()
            values.value.forEach { (k, v) -> if (abs(v) > 0.5f) json.put(k, v.toDouble()) }
            if (json.length() > 0) vm.commit(EditOp.Adjust(json.toString()))
            values.value = params.associate { it.key to 0f }
            autoRaw.value = null
            vm.setPreviewOp(null)
        },
        cancel = {
            values.value = params.associate { it.key to 0f }
            autoRaw.value = null
            vm.setPreviewOp(null)
        },
        reset = {
            values.value = params.associate { it.key to 0f }
            autoRaw.value = null
            vm.setPreviewOp(null)
        },
    )
    // pending edits flag follows the sliders
    chrome.hasPending = anyChange

    Column {
        // ---- AI Auto row: one-tap histogram auto correction + Strength ----
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = GlassActiveTint,
            border = BorderStroke(1.dp, GlassActiveBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (analyzing.value) {
                    OrbitalLoader(size = 20.dp)
                } else {
                    Icon(
                        PicxelIcons.AiAuto,
                        contentDescription = null,
                        tint = PicxelColors.AccentSoft,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    "AI Auto",
                    color = PicxelColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (autoRaw.value != null) {
                    Column(Modifier.weight(1.4f)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Strength", color = PicxelColors.TextSecondary, fontSize = 10.sp)
                            Text("${autoStrength.intValue}%", color = PicxelColors.AccentSoft, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                        }
                        Slider(
                            value = autoStrength.intValue.toFloat(),
                            valueRange = 0f..100f,
                            onValueChange = {
                                autoStrength.intValue = it.toInt()
                                applyAuto(autoStrength.intValue)
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = PicxelColors.Accent,
                                inactiveTrackColor = PicxelColors.Divider,
                            ),
                            modifier = Modifier.height(24.dp),
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Surface(
                    onClick = {
                        if (analyzing.value || vm.busy.value) return@Surface
                        analyzing.value = true
                        scope.launch {
                            val raw = vm.analyzeAutoAdjust(100)
                            analyzing.value = false
                            if (raw != null && raw.length() > 0) {
                                autoRaw.value = raw
                                applyAuto(autoStrength.intValue)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else {
                                vm.statusText.value = "AI Auto unavailable — try manual sliders"
                            }
                        }
                    },
                    enabled = !analyzing.value && !vm.busy.value,
                    shape = RoundedCornerShape(12.dp),
                    color = PicxelColors.Accent,
                ) {
                    Text(
                        if (autoRaw.value != null) "Re-run" else "Analyze",
                        color = Color(0xFF0B1220),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        // single Amount slider with numeric value on the right
        SliderRow(
            "Amount",
            amount,
            -100f..100f,
            valueText = "%.0f".format(amount),
        ) { v ->
            // light tick when the slider crosses zero
            val prev = values.value[selected.value] ?: 0f
            if ((prev < 0f && v >= 0f) || (prev > 0f && v <= 0f)) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            values.value = values.value + (selected.value to v)
        }
        Spacer(Modifier.height(6.dp))
        // horizontal scrollable icon strip
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            params.forEach { p ->
                val active = selected.value == p.key
                val touched = abs(values.value[p.key] ?: 0f) > 0.5f
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { selected.value = p.key }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Icon(
                        p.icon,
                        contentDescription = p.label,
                        tint = when {
                            active -> PicxelColors.Accent
                            touched -> PicxelColors.TextPrimary
                            else -> PicxelColors.TextSecondary
                        },
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        p.label,
                        fontSize = 9.sp,
                        maxLines = 1,
                        color = if (active) PicxelColors.Accent else PicxelColors.TextSecondary,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    )
                    Box(
                        Modifier
                            .padding(top = 2.dp)
                            .size(4.dp)
                            .background(
                                if (touched) PicxelColors.Accent else Color.Transparent,
                                CircleShape,
                            ),
                    )
                }
            }
        }
    }
}

/** One-tap Picasa-style auto enhance with strength control. */
@Composable
private fun EnhanceToolPanel(vm: EditorViewModel) {
    val strength = remember { mutableStateOf(80) }
    RegisterToolChrome(
        title = "Enhance",
        apply = { vm.commit(EditOp.Enhance(strength.value)) },
        cancel = { },
    )
    Column {
        Text("Auto levels + local contrast + unsharp sharpening.", color = PicxelColors.TextSecondary, fontSize = 11.sp)
        SliderRow("Strength", strength.value.toFloat(), 20f..100f, valueText = "%.0f".format(strength.value)) { strength.value = it.toInt() }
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
        RegisterToolChrome(
            title = "Tilt Shift",
            apply = {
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
            },
            cancel = { },
        )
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
        RegisterToolChrome(
            title = "Resize",
            apply = {
                val tw = wText.toIntOrNull()
                val th = hText.toIntOrNull()
                val b = vm.proxy.value
                if (tw != null && th != null && b != null) {
                    vm.commit(EditOp.Resize(tw.toFloat() / b.width))
                }
            },
            cancel = { },
        )
        val resizeChrome = LocalToolChrome.current
        resizeChrome.hasPending = (wText.toIntOrNull() ?: 0) > 15 && (hText.toIntOrNull() ?: 0) > 15 &&
            bmp != null && (wText.toIntOrNull() != bmp.width || hText.toIntOrNull() != bmp.height)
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
        RegisterToolChrome(
            title = "Flip / Rotate",
            showReset = true,
            apply = {
                if (abs(fine.value) >= 0.2f) vm.commit(EditOp.RotateFine(fine.value))
            },
            cancel = { fine.value = 0f },
            reset = { fine.value = 0f },
        )
        val flipChrome = LocalToolChrome.current
        flipChrome.hasPending = abs(fine.value) > 0.2f
    }
}

/**
 * AI Enhance: online Real-ESRGAN x2 with live status (Uploading… / Enhancing… /
 * Done), a strict 45s timeout, a working Cancel button and an instant
 * fallback to the offline Rust Super-Enhance engine — never spins forever.
 */
@Composable
private fun AiEnhanceToolPanel(vm: EditorViewModel) {
    Column {
        Text(
            "Online Real-ESRGAN sharpens, denoises and upscales x2. If the service is slow or offline, " +
                "the instant on-device Super-Enhance engine is applied automatically.",
            color = PicxelColors.TextSecondary,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(10.dp))
        if (vm.aiRunning.value) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbitalLoader(size = 20.dp)
                StatusPill(vm.aiStatus.value.ifEmpty { "Enhancing details…" })
                Spacer(Modifier.weight(1f))
                ActionButton("Cancel", enabled = true) { vm.cancelAi() }
            }
        }
        RegisterToolChrome(
            title = "AI Enhance",
            apply = {
                if (!vm.busy.value) {
                    vm.commitAi(EditOp.AiUpscale("upscale")) { status -> vm.aiStatus.value = status }
                }
            },
            cancel = { },
        )
        val aienhChrome = LocalToolChrome.current
        aienhChrome.hasPending = false
    }
}

/** AI Expand: bigger canvas with smart instant edge fill (on-device engine). */
@Composable
private fun AiExpandToolPanel(vm: EditorViewModel) {
    val factor = remember { mutableFloatStateOf(1.25f) }
    Column {
        SliderRow("Expand to", factor.value, 1.1f..2f, valueText = "x%.2f".format(factor.value)) { factor.value = it }
        Text(
            "Extends the canvas and fills the new borders with a seamless mirrored edge fill — instant and fully offline.",
            color = PicxelColors.TextSecondary,
            fontSize = 11.sp,
        )
        RegisterToolChrome(
            title = "AI Expand",
            apply = { vm.commit(EditOp.Expand(factor.value, useAi = true)) },
            cancel = { },
        )
    }
}
