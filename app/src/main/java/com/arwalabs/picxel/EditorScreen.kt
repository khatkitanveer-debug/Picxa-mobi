package com.arwalabs.picxel

import android.graphics.Bitmap
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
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
                    // Clamp pan: at most 50% of the image width/height may
                    // pass the viewport edge, so at least half of the photo
                    // always stays visible and reachable on screen.
                    val b = currentBitmap
                    if (b != null && canvasW > 0 && canvasH > 0) {
                        val s = min(canvasW.toFloat() / b.width, canvasH.toFloat() / b.height) * state.scale
                        val dw = b.width * s
                        val dh = b.height * s
                        val maxX = (dw * 0.5f).coerceAtLeast(0f)
                        val maxY = (dh * 0.5f).coerceAtLeast(0f)
                        state.offsetX = state.offsetX.coerceIn(-maxX, maxX)
                        state.offsetY = state.offsetY.coerceIn(-maxY, maxY)
                    }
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

/**
 * Picsart-style tool chrome contract: every active tool panel registers its
 * title, pending-changes state and Apply / Cancel / Reset actions here, and
 * the top bar renders the matching edit mode (x | title + Reset | Ice Blue
 * check). Panels re-register on enter and clear on dispose.
 */
class ToolChromeState {
    var title by mutableStateOf("")
    var hasPending by mutableStateOf(false)
    var showReset by mutableStateOf(false)
    /** Whether Apply should also close the tool (Remove BG stays open). */
    var closesOnApply by mutableStateOf(true)
    var onApply by mutableStateOf<(() -> Unit)?>(null)
    var onCancel by mutableStateOf<(() -> Unit)?>(null)
    var onReset by mutableStateOf<(() -> Unit)?>(null)

    fun clear() {
        title = ""
        hasPending = false
        showReset = false
        closesOnApply = true
        onApply = null
        onCancel = null
        onReset = null
    }
}

/** Tool panels read the active chrome through this local (same package). */
val LocalToolChrome = androidx.compose.runtime.staticCompositionLocalOf<ToolChromeState> {
    ToolChromeState()
}

// ---------------------------------------------------------------------------
// iOS-style glass chrome: translucent surfaces, hairline borders, circular
// top-bar buttons and the floating icon+label bottom bar.
// ---------------------------------------------------------------------------

// Matte dark chrome tokens matching Picsart Pro (#121212 / #1C1C1E / #2C2C30)
// with the Ice Blue accent reserved for the active element only.
val GlassSurfaceColor = Color(0xFF242424)      // raised pill surface
val GlassSurfaceColorDeep = Color(0xF51C1C1E)  // floating sheet surface
val SheetColor = Color(0xFF1C1C1E)             // matte tool sheet
val GlassBorderColor = Color(0xFF2C2C30)       // hairline border
val GlassActiveTint = Color(0x2438BDF8)        // subtle ice-blue wash
val GlassActiveBorder = Color(0x9938BDF8)      // crisp accent border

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
    EditorTabDef("removebg", "Remove BG", PicxelIcons.RemoveBg),
    EditorTabDef("text", "Text", PicxelIcons.Text),
)

/** Clean Picsart Pro bottom-bar item: 22dp vector icon, 10sp label, ice-blue active state. */
@Composable
private fun EditorBottomTab(
    tab: EditorTabDef,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val iconTint by animateColorAsState(
        targetValue = if (selected) PicxelColors.Accent else PicxelColors.TextSecondary,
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
                    .size(width = 56.dp, height = 50.dp)
                    .background(PicxelColors.PanelRaised, RoundedCornerShape(10.dp))
                    .align(Alignment.Center),
            )
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 7.dp, end = 8.dp)
                    .size(7.dp)
                    .background(PicxelColors.Accent, CircleShape),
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
        } else {
            val canvasBmp = PendingImage.consumeBitmap()
            if (canvasBmp != null) {
                vm.loadBitmap(canvasBmp)
            } else if (vm.preview.value == null && vm.statusText.value.isEmpty()) {
                vm.statusText.value = "No photo selected — pick one below to start editing"
            }
        }
    }

    val currentTab = remember { mutableStateOf("tools") }
    val activeTool = remember { mutableStateOf<String?>(null) }
    // Clean idle editor mode: the photo opens centered on the matte canvas
    // with only the collapsed bottom navigation visible — no sheet, popover
    // or panel until the user explicitly taps a tool.
    val showToolsPopover = remember { mutableStateOf(false) }
    val showAiSheet = remember { mutableStateOf(false) }
    val showExportDialog = remember { mutableStateOf(false) }
    val showTextStudio = remember { mutableStateOf(false) }

    // Quick-action routing from the Home screen: Remove BG / AI Enhance /
    // Crop & Rotate / Effects open straight into the right tool.
    LaunchedEffect(Unit) {
        when (PendingImage.takeTarget()) {
            "removebg" -> currentTab.value = "removebg"
            "ai_enhance" -> {
                currentTab.value = "tools"
                activeTool.value = "ai_enhance"
            }
            "crop" -> {
                currentTab.value = "tools"
                activeTool.value = "crop"
                showToolsPopover.value = false
            }
            "effects" -> currentTab.value = "effects"
        }
    }
    val exportBusy = remember { mutableStateOf(false) }
    val savedMsg = remember { mutableStateOf("") }
    val showDiscardDialog = remember { mutableStateOf(false) }
    // Before / After hold-to-compare + smart export selections
    val comparing = remember { mutableStateOf(false) }
    val exportFormat = remember { mutableStateOf(PicxelPrefs.exportFormat()) }
    val exportScale = remember { mutableStateOf(1f) }
    val shareBusy = remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val emptyPickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { picked -> picked?.let { vm.load(it) } }

    // ------------------------- tool chrome (edit-mode top bar) -------------------------
    val chrome = remember { ToolChromeState() }
    /** Edit mode = a tool/function is actively open (tool panel, Effects, Remove BG). */
    val editMode = activeTool.value != null ||
        currentTab.value == "effects" ||
        currentTab.value == "removebg"
    /** Pending navigation captured behind the unsaved-changes dialog. */
    val pendingAction = remember { mutableStateOf<(() -> Unit)?>(null) }
    val showPendingDialog = remember { mutableStateOf(false) }

    fun exitTool() {
        activeTool.value = null
        showToolsPopover.value = false
        if (currentTab.value != "tools") currentTab.value = "tools"
    }

    /** x in edit mode: discard-or-prompt, never silently lose edits. */
    fun cancelTool() {
        if (chrome.hasPending && chrome.onCancel != null) {
            pendingAction.value = {
                chrome.onCancel?.invoke()
                chrome.hasPending = false
                exitTool()
            }
            showPendingDialog.value = true
        } else {
            chrome.onCancel?.invoke()
            chrome.hasPending = false
            exitTool()
        }
    }

    fun requestExit() {
        if (vm.hasUnsavedEdits() && !exportBusy.value) {
            showDiscardDialog.value = true
        } else {
            vm.close()
            onBack()
        }
    }

    /** Bottom nav / Back in edit mode: confirm unapplied tool changes first. */
    fun guarded(action: () -> Unit) {
        if (editMode && chrome.hasPending && chrome.onApply != null) {
            pendingAction.value = action
            showPendingDialog.value = true
        } else {
            action()
        }
    }

    BackHandler {
        when {
            showPendingDialog.value -> showPendingDialog.value = false
            showDiscardDialog.value -> showDiscardDialog.value = false
            editMode -> cancelTool()
            else -> requestExit()
        }
    }

    fun saveAndClose() {
        showDiscardDialog.value = false
        exportBusy.value = true
        scope.launch {
            val u = vm.export(AppContext.get(), exportFormat.value, exportScale.value)
            exportBusy.value = false
            if (u != null) DraftStore.record(AppContext.get(), vm.preview.value)
            vm.statusText.value = if (u != null) "Saved to Pictures/Picxel" else "Save failed"
            vm.close()
            onBack()
        }
    }

    // clear gestures whenever the tab or tool changes
    LaunchedEffect(currentTab.value, activeTool.value) {
        bridge.clear()
        if (activeTool.value == null) chrome.clear()
    }

    Box(Modifier.fillMaxSize().background(PicxelColors.Background)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalToolChrome provides chrome) {
        Column(Modifier.fillMaxSize()) {
            // ------------------------ dual-mode top bar (56dp, hairline divider)
            // Idle mode: Close | Undo / Redo / Quick Save | Next.
            // Edit mode (a tool/function is open): x | title + Reset | Ice Blue check.
            Surface(
                color = PicxelColors.Background,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    if (editMode) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .statusBarsPadding()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassIconButton(
                                icon = PicxelIcons.Close,
                                contentDescription = "Cancel",
                                onClick = { cancelTool() },
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                chrome.title.ifEmpty { "Edit" },
                                color = PicxelColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            if (chrome.showReset && chrome.onReset != null) {
                                Spacer(Modifier.width(2.dp))
                                GlassIconButton(
                                    icon = PicxelIcons.Refresh,
                                    contentDescription = "Reset",
                                    onClick = { chrome.onReset?.invoke() },
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            GlassIconButton(
                                icon = PicxelIcons.Check,
                                contentDescription = "Apply",
                                enabled = chrome.onApply != null && !vm.busy.value,
                                tint = PicxelColors.Accent,
                                onClick = {
                                    val apply = chrome.onApply
                                    val closes = chrome.closesOnApply
                                    apply?.invoke()
                                    chrome.hasPending = false
                                    if (closes) exitTool()
                                },
                            )
                        }
                    } else {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .statusBarsPadding()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassIconButton(
                                icon = PicxelIcons.Close,
                                contentDescription = "Close",
                                onClick = { requestExit() },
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
                                        val u = vm.export(AppContext.get(), exportFormat.value, exportScale.value)
                                        if (u != null) DraftStore.record(AppContext.get(), vm.preview.value)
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
                    }
                    // hairline divider under the top bar (#27272A at low alpha)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(0.75.dp)
                            .background(Color(0x3D27272A)),
                    )
                }
            }

            // ------------------------------------------------ canvas
            Box(Modifier.weight(1f).fillMaxWidth().background(PicxelColors.Canvas)) {
                EditorCanvas(
                    bitmap = if (comparing.value) vm.original else vm.preview.value,
                    state = canvasState,
                    // plain matte dark gray canvas; the checkerboard is only
                    // shown inside Remove BG for transparent cutouts
                    checkerboard = false,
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
                        // shimmering scanline over the photo while an AI job runs
                        if (vm.aiRunning.value) ScanlineOverlay(Modifier.zIndex(1f))
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OrbitalLoader(size = 54.dp)
                            StatusPill(vm.aiStatus.value.ifEmpty { "Working…" })
                            Surface(
                                onClick = { vm.cancelAi() },
                                shape = RoundedCornerShape(20.dp),
                                color = Color(0xCC1C1C1E),
                                border = BorderStroke(1.dp, GlassBorderColor),
                            ) {
                                Text(
                                    "Cancel",
                                    color = PicxelColors.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }

                // ---------- Before / After hold-to-compare floating button
                if (vm.preview.value != null && !vm.busy.value) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xB21C1C1E),
                        border = BorderStroke(1.dp, GlassBorderColor),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 10.dp, end = 12.dp)
                            .zIndex(3f),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onPress = {
                                            comparing.value = true
                                            try {
                                                awaitRelease()
                                            } finally {
                                                comparing.value = false
                                            }
                                        },
                                    )
                                },
                        ) {
                            Icon(
                                PicxelIcons.Eye,
                                contentDescription = "Hold to compare Before / After",
                                tint = if (comparing.value) PicxelColors.Accent else PicxelColors.TextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                if (comparing.value) {
                    StatusPill(
                        "Before",
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp)
                            .zIndex(3f),
                    )
                }

                // ------------------- clean empty state when nothing is loaded
                if (!vm.busy.value && vm.preview.value == null) {
                    EmptyState(
                        icon = PicxelIcons.PlusSquare,
                        message = "No photo selected — pick one to start editing",
                        actionLabel = "Pick a photo",
                        onAction = {
                            emptyPickLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        modifier = Modifier.align(Alignment.Center).zIndex(3f),
                    )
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
                    AnimatedContent(
                        targetState = currentTab.value,
                        transitionSpec = {
                            (fadeIn(animationSpec = tween(180)) +
                                slideInVertically(animationSpec = tween(180)) { it / 10 })
                                .togetherWith(fadeOut(animationSpec = tween(120)))
                        },
                        label = "editorPanel",
                    ) { tab ->
                        when (tab) {
                            "tools" -> if (activeTool.value != null) ToolsPanel(vm, activeTool, bridge, chrome)
                            "effects" -> EffectsPanel(vm, chrome)
                            "removebg" -> QuickRemoveBgPanel(vm, chrome)
                            "text" -> {
                                Surface(
                                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                                    color = GlassSurfaceColorDeep,
                                    border = BorderStroke(1.dp, GlassBorderColor),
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
            }

            // ---------------------------------- clean 4-item Picsart bottom bar
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = Color(0xF21C1C1E),
                border = BorderStroke(1.dp, GlassBorderColor),
                shadowElevation = 18.dp,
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
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val popoverToggle = tab.id == currentTab.value &&
                                    tab.id == "tools" && activeTool.value == null
                                if (popoverToggle) {
                                    showToolsPopover.value = !showToolsPopover.value
                                } else guarded {
                                    if (tab.id == "tools") {
                                        if (currentTab.value == "tools" && activeTool.value != null) {
                                            // leaving the open tool back to idle
                                            chrome.onCancel?.invoke()
                                            chrome.hasPending = false
                                            activeTool.value = null
                                            showToolsPopover.value = false
                                        } else {
                                            currentTab.value = "tools"
                                            activeTool.value = null
                                            showToolsPopover.value = false
                                        }
                                    } else {
                                        currentTab.value = tab.id
                                        activeTool.value = null
                                        if (tab.id == "text") showTextStudio.value = true
                                    }
                                }
                            },
                        )
                    }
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
                    Triple("AI Enhance", "Online Real-ESRGAN x2/x4 with instant fallback", PicxelIcons.AiEnhance) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "tools"
                        activeTool.value = "ai_enhance"
                    },
                    Triple("Remove BG", "High-accuracy online matting (RMBG-2.0)", PicxelIcons.RemoveBg) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "removebg"
                        activeTool.value = null
                    },
                    Triple("AI Object Remove", "Brush over distractions — instant Telea erase", PicxelIcons.AiReplace) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "tools"
                        activeTool.value = "ai_replace"
                    },
                    Triple("AI Expand", "Extend image borders with smart edge fill", PicxelIcons.AiExpand) to {
                        showAiSheet.value = false
                        showToolsPopover.value = false
                        currentTab.value = "tools"
                        activeTool.value = "ai_expand"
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
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { if (!exportBusy.value && !shareBusy.value) showExportDialog.value = false },
            sheetState = sheetState,
            containerColor = PicxelColors.Panel,
            contentColor = PicxelColors.TextPrimary,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Export & Save",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PicxelColors.TextPrimary,
                )
                if (exportBusy.value) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    ) {
                        ShimmerBox(Modifier.size(width = 200.dp, height = 110.dp), cornerRadius = 14)
                        Text(
                            "Applying edits to the untouched original…",
                            color = PicxelColors.TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                } else {
                    Text("Format", color = PicxelColors.TextSecondary, fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ExportOptionCard(
                            title = "PNG",
                            subtitle = "Preserve Transparency",
                            selected = exportFormat.value == "png",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                exportFormat.value = "png"
                                PicxelPrefs.setExportFormat("png")
                            },
                        )
                        ExportOptionCard(
                            title = "JPG",
                            subtitle = "High Quality",
                            selected = exportFormat.value == "jpeg",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                exportFormat.value = "jpeg"
                                PicxelPrefs.setExportFormat("jpeg")
                            },
                        )
                    }
                    Text("Quality / Scale", color = PicxelColors.TextSecondary, fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ExportOptionCard(
                            title = "Standard",
                            subtitle = "100%",
                            selected = exportScale.value < 1.5f,
                            modifier = Modifier.weight(1f),
                            onClick = { exportScale.value = 1f },
                        )
                        ExportOptionCard(
                            title = "Ultra HD",
                            subtitle = "2x",
                            selected = exportScale.value > 1.5f,
                            modifier = Modifier.weight(1f),
                            onClick = { exportScale.value = 2f },
                        )
                    }
                    savedMsg.value.takeIf { it.isNotEmpty() }?.let {
                        Text(it, color = PicxelColors.Ok, fontSize = 12.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ActionButton("Save to Gallery") {
                            exportBusy.value = true
                            scope.launch {
                                val u = vm.export(AppContext.get(), exportFormat.value, exportScale.value)
                                exportBusy.value = false
                                if (u != null) DraftStore.record(AppContext.get(), vm.preview.value)
                                savedMsg.value = if (u != null) "Saved to Pictures/Picxel" else "Save failed"
                            }
                        }
                        Surface(
                            onClick = {
                                shareBusy.value = true
                                scope.launch {
                                    val uri = vm.exportForShare(AppContext.get(), exportFormat.value, exportScale.value)
                                    shareBusy.value = false
                                    if (uri != null) {
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = if (exportFormat.value == "png") "image/png" else "image/jpeg"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        runCatching {
                                            AppContext.get().startActivity(Intent.createChooser(send, "Share image"))
                                        }.onFailure { vm.statusText.value = "Could not open the share sheet" }
                                    } else {
                                        vm.statusText.value = "Share failed"
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = PicxelColors.PanelRaised,
                            border = BorderStroke(1.dp, PicxelColors.Divider),
                            modifier = Modifier.height(44.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (shareBusy.value) {
                                    OrbitalLoader(size = 16.dp)
                                } else {
                                    Icon(
                                        PicxelIcons.ArrowNext,
                                        contentDescription = null,
                                        tint = PicxelColors.AccentSoft,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Text(
                                    "Share",
                                    color = PicxelColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    // --------------------------- Discard changes? (accidental-exit guard)
    if (showDiscardDialog.value) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog.value = false },
            title = { Text("Discard changes?", color = PicxelColors.TextPrimary) },
            text = {
                Text(
                    "Your edits to this photo haven't been saved yet.",
                    color = PicxelColors.TextSecondary,
                    fontSize = 13.sp,
                )
            },
            containerColor = PicxelColors.Panel,
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog.value = false
                    vm.close()
                    onBack()
                }) { Text("Discard", color = PicxelColors.Danger, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showDiscardDialog.value = false }) {
                        Text("Cancel", color = PicxelColors.TextSecondary)
                    }
                    TextButton(onClick = { saveAndClose() }, enabled = !exportBusy.value) {
                        Text("Save", color = PicxelColors.Accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
        )
    }

    // --------------- Apply changes? (unapplied tool changes on switch)
    if (showPendingDialog.value) {
        AlertDialog(
            onDismissRequest = {
                showPendingDialog.value = false
                pendingAction.value = null
            },
            title = { Text("Apply changes?", color = PicxelColors.TextPrimary) },
            text = {
                Text(
                    "You have unsaved edits in ${chrome.title.ifEmpty { "this tool" }}.",
                    color = PicxelColors.TextSecondary,
                    fontSize = 13.sp,
                )
            },
            containerColor = PicxelColors.Panel,
            shape = RoundedCornerShape(18.dp),
            confirmButton = {
                TextButton(onClick = {
                    showPendingDialog.value = false
                    val act = pendingAction.value
                    pendingAction.value = null
                    // Save: apply the tool changes, then proceed
                    chrome.onApply?.invoke()
                    chrome.hasPending = false
                    if (chrome.closesOnApply) exitTool()
                    act?.invoke()
                }, enabled = chrome.onApply != null && !vm.busy.value) {
                    Text("Save", color = PicxelColors.Accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showPendingDialog.value = false
                        val act = pendingAction.value
                        pendingAction.value = null
                        // Discard: revert tool changes, then proceed
                        chrome.onCancel?.invoke()
                        chrome.hasPending = false
                        exitTool()
                        act?.invoke()
                    }) {
                        Text("Discard", color = PicxelColors.Danger, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = {
                        showPendingDialog.value = false
                        pendingAction.value = null
                    }) {
                        Text("Cancel", color = PicxelColors.TextSecondary)
                    }
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Tab panels
// ---------------------------------------------------------------------------

/**
 * In-editor quick background removal: one tap calls the high-accuracy online
 * matting service (BRIA RMBG-2.0 class) with live status text and a working
 * Cancel button. The moment the cutout exists, the full Picsart-style
 * Background Replacer bar appears — Transparent / White / Black / Ice Blue /
 * custom hex, 20 studio solids, 8 gradients, Edge Smooth / Feather and Drop
 * Shadow sliders, Apply / Reset — committed as a replayable
 * [EditOp.SetBackground] so undo and export stay lossless.
 */
@Composable
fun QuickRemoveBgPanel(vm: EditorViewModel, chrome: ToolChromeState) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        if (vm.aiRunning.value) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbitalLoader(size = 18.dp)
                Text(
                    vm.aiStatus.value.ifEmpty { "Removing background…" },
                    color = PicxelColors.TextSecondary,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.weight(1f))
                ActionButton("Cancel", enabled = true) { vm.cancelAi() }
            }
        } else {
            Text(
                "One tap removes the background with the high-accuracy online matting model " +
                    "(BRIA RMBG-2.0 class — hair, fur and clothing edges preserved). " +
                    "Then restyle it below: colors, gradients, feather and shadow.",
                color = PicxelColors.TextSecondary,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(8.dp))
            ActionButton(
                "Remove background",
                enabled = !vm.busy.value && vm.preview.value != null,
            ) {
                vm.commitAi(EditOp.AiRemoveBg("online")) { status -> vm.aiStatus.value = status }
            }
        }

        // ------- Background Replacer (appears right after the cutout exists)
        if (vm.ops.any { it is EditOp.AiRemoveBg }) {
            Spacer(Modifier.height(12.dp))
            val spec = remember { mutableStateOf(BackgroundSpec()) }
            // live preview of the chosen background while tweaking
            LaunchedEffect(spec.value) {
                vm.setPreviewOp(EditOp.SetBackground(spec.value.toJson()))
            }
            DisposableEffect(Unit) {
                onDispose { vm.setPreviewOp(null) }
            }
            // Tool chrome: the top-bar check applies the pending background,
            // x discards it; Remove BG stays open after applying.
            LaunchedEffect(Unit) {
                chrome.title = "Remove BG"
                chrome.closesOnApply = false
                chrome.showReset = true
                chrome.onApply = {
                    vm.commit(EditOp.SetBackground(spec.value.toJson()))
                    spec.value = BackgroundSpec()
                    vm.statusText.value = "Background applied"
                }
                chrome.onCancel = {
                    spec.value = BackgroundSpec()
                    vm.setPreviewOp(null)
                }
                chrome.onReset = {
                    spec.value = BackgroundSpec()
                    vm.setPreviewOp(null)
                }
                kotlinx.coroutines.delay(300)
                chrome.title = "Remove BG"
                chrome.closesOnApply = false
            }
            chrome.hasPending = spec.value != BackgroundSpec()
            BackgroundReplacerBar(
                spec = spec.value,
                onSpecChange = { spec.value = it },
                onApply = {
                    vm.commit(EditOp.SetBackground(spec.value.toJson()))
                    spec.value = BackgroundSpec()
                    vm.statusText.value = "Background applied"
                },
                onReset = {
                    spec.value = BackgroundSpec()
                    vm.setPreviewOp(null)
                },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Tip: export as PNG to preserve transparency when the background is Transparent.",
                color = PicxelColors.TextSecondary,
                fontSize = 10.sp,
            )
        } else {
            // No cutout yet: chrome is just the tab title; x exits the tab.
            LaunchedEffect(Unit) {
                chrome.title = "Remove BG"
                chrome.hasPending = false
                chrome.showReset = false
                chrome.onApply = null
                chrome.onCancel = null
                chrome.onReset = null
            }
        }
    }
}

/** Selectable option card used by the Smart Export sheet (PNG/JPG, scale). */
@Composable
private fun ExportOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) GlassActiveTint else PicxelColors.PanelRaised,
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) GlassActiveBorder else PicxelColors.Divider,
        ),
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) PicxelColors.AccentSoft else PicxelColors.TextPrimary,
            )
            Text(subtitle, fontSize = 10.sp, color = PicxelColors.TextSecondary)
        }
    }
}
