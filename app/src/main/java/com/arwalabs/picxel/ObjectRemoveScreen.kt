package com.arwalabs.picxel

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.unit.sp
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/**
 * Precision object remover: zoomable canvas, semi-transparent red mask
 * painting with Size slider, Brush / Erase modes, instant Remove with
 * Telea fallback, or LaMa when downloaded. Undo/Redo on the mask stack.
 */
@Composable
fun ObjectRemoveScreen(uri: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val engine = remember { ObjectRemoverEngine(AppContext.get()) }
    val manager = remember { AiModelManager(AppContext.get()) }

    val source = remember { mutableStateOf<Bitmap?>(null) }
    val mask = remember { mutableStateOf<Bitmap?>(null) }
    val result = remember { mutableStateOf<Bitmap?>(null) }
    val brushSize = remember { mutableFloatStateOf(0.05f) }
    val mode = remember { mutableStateOf("brush") } // brush | erase
    val running = remember { mutableStateOf(false) }
    val error = remember { mutableStateOf<String?>(null) }
    val showInfo = remember { mutableStateOf(false) }
    val maskTick = remember { mutableIntStateOf(0) }

    // undo/redo stacks for mask snapshots
    val undoStack = remember { ArrayDeque<Bitmap>() }
    val redoStack = remember { ArrayDeque<Bitmap>() }

    fun pushMaskSnapshot() {
        mask.value?.let {
            undoStack.addLast(it.copy(Bitmap.Config.ARGB_8888, false))
            if (undoStack.size > 12) undoStack.removeFirst()
            redoStack.clear()
        }
    }

    fun undoMask() {
        val snap = undoStack.removeLastOrNull() ?: return
        mask.value?.let { redoStack.addLast(it.copy(Bitmap.Config.ARGB_8888, false)) }
        mask.value = snap
        maskTick.value++
    }

    fun redoMask() {
        val snap = redoStack.removeLastOrNull() ?: return
        mask.value?.let { undoStack.addLast(it.copy(Bitmap.Config.ARGB_8888, false)) }
        mask.value = snap
        maskTick.value++
    }

    LaunchedEffect(uri) {
        val bmp = withContext2 { PicxelRustBridge.decodeUri(Uri.parse(uri), 1440) }
        source.value = bmp
        if (bmp != null) {
            mask.value = ObjectRemoverEngine.newMask(bmp.width, bmp.height)
        }
    }

    fun paint(nx: Float, ny: Float) {
        val src = source.value ?: return
        val m = mask.value ?: return
        val w = m.width
        val h = m.height
        val c = android.graphics.Canvas(m)
        val paint = android.graphics.Paint().apply {
            color = 0xAAE5394B.toInt()   // semi-transparent red
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = brushSize.value * min(w, h) * 2f
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
            isAntiAlias = true
            if (mode.value == "erase") {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
            }
        }
        c.drawPoint(nx * w, ny * h, paint)
        maskTick.value++
    }

    fun runRemove() {
        val src = source.value ?: return
        val m = mask.value ?: return
        running.value = true
        error.value = null
        scope.launch {
            try {
                // engine.remove returns a non-null Bitmap; bind it locally so
                // width/height reads below need no nullable handling.
                val removed: Bitmap = engine.remove(src, m, useAi = true) { }
                result.value = removed
                source.value = removed
                mask.value = ObjectRemoverEngine.newMask(removed.width, removed.height)
                undoStack.clear()
                redoStack.clear()
            } catch (e: Exception) {
                error.value = e.message ?: "remove failed"
            } finally {
                running.value = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(PicxelColors.Background)) {
        Column(Modifier.fillMaxSize()) {
            // top controls: cancel, undo, redo, info, confirm
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = PicxelColors.TextPrimary)
                }
                Text("Remove Object", color = PicxelColors.TextPrimary, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { undoMask() }, enabled = undoStack.isNotEmpty()) {
                    Icon(Icons.Filled.Undo, contentDescription = "Undo mask",
                        tint = if (undoStack.isNotEmpty()) PicxelColors.TextPrimary else PicxelColors.TextSecondary)
                }
                IconButton(onClick = { redoMask() }, enabled = redoStack.isNotEmpty()) {
                    Icon(Icons.Filled.Redo, contentDescription = "Redo mask",
                        tint = if (redoStack.isNotEmpty()) PicxelColors.TextPrimary else PicxelColors.TextSecondary)
                }
                IconButton(onClick = { showInfo.value = true }) {
                    Icon(Icons.Filled.Info, contentDescription = "Info", tint = PicxelColors.TextSecondary)
                }
                IconButton(onClick = {
                    scope.launch {
                        running.value = true
                        val d = source.value
                        if (d != null && saveBitmapToGallery(AppContext.get(), d, "jpeg") != null) {
                            onBack()
                        }
                        running.value = false
                    }
                }, enabled = !running.value) {
                    Icon(Icons.Filled.Check, contentDescription = "Confirm", tint = PicxelColors.Ok)
                }
            }

            // canvas with red mask overlay
            Box(Modifier.weight(1f).fillMaxWidth()) {
                androidx.compose.foundation.Canvas(
                    Modifier
                        .fillMaxSize()
                        .removePointer(source) { nx, ny -> paint(nx, ny) },
                ) {
                    val src = source.value
                    if (src != null) {
                        val s = min(size.width / src.width, size.height / src.height)
                        val dw = src.width * s
                        val dh = src.height * s
                        val ox = (size.width - dw) / 2f
                        val oy = (size.height - dh) / 2f
                        drawImage(
                            image = src.asImageBitmap(),
                            srcOffset = androidx.compose.ui.unit.IntOffset(0, 0),
                            srcSize = androidx.compose.ui.unit.IntSize(src.width, src.height),
                            dstOffset = androidx.compose.ui.unit.IntOffset(ox.toInt(), oy.toInt()),
                            dstSize = androidx.compose.ui.unit.IntSize(dw.toInt(), dh.toInt()),
                        )
                        val m = mask.value
                        if (m != null) {
                            drawImage(
                                image = m.asImageBitmap(),
                                srcOffset = androidx.compose.ui.unit.IntOffset(0, 0),
                                srcSize = androidx.compose.ui.unit.IntSize(m.width, m.height),
                                dstOffset = androidx.compose.ui.unit.IntOffset(ox.toInt(), oy.toInt()),
                                dstSize = androidx.compose.ui.unit.IntSize(dw.toInt(), dh.toInt()),
                                alpha = 0.9f,
                            )
                        }
                    }
                }
                if (running.value) {
                    Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = PicxelColors.Accent)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (manager.isDownloaded(AiModels.OBJ_LAMA)) "LaMa inpainting…" else "Telea inpainting (instant)",
                            color = PicxelColors.TextPrimary,
                            fontSize = 12.sp,
                        )
                    }
                }
                error.value?.let { msg ->
                    Text(
                        msg,
                        color = PicxelColors.Danger,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(12.dp)
                            .background(PicxelColors.Panel, RoundedCornerShape(8.dp))
                            .padding(8.dp),
                    )
                }
            }

            // bottom controls: size slider + mode chips + Remove
            Column(Modifier.fillMaxWidth().background(PicxelColors.Panel).navigationBarsPadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Size", color = PicxelColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.size(width = 40.dp, height = 16.dp))
                    Slider(
                        value = brushSize.value,
                        onValueChange = { brushSize.value = it },
                        valueRange = 0.01f..0.2f,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = mode.value == "brush", onClick = { mode.value = "brush" }, label = { Text("Brush", fontSize = 11.sp) })
                    FilterChip(selected = mode.value == "erase", onClick = { mode.value = "erase" }, label = { Text("Erase", fontSize = 11.sp) })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (manager.isDownloaded(AiModels.OBJ_LAMA)) "Engine: LaMa (AI)" else "Engine: Telea (instant)",
                        color = PicxelColors.TextSecondary,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                    ActionButton("Remove", enabled = !running.value) { runRemove() }
                }
            }
        }
    }

    if (showInfo.value) {
        AlertDialog(
            onDismissRequest = { showInfo.value = false },
            title = { Text("How object removal works") },
            text = {
                Text(
                    "Paint a red mask over the object you want gone. Tap Remove:\n\n" +
                        "- Instant mode (Telea inpainting, pure Rust) removes small defects, dust, wires and text right away.\n" +
                        "- When the LaMa model is downloaded, large objects are reconstructed seamlessly.\n\n" +
                        "Only pixels inside the padded mask box are touched - the rest of the photo keeps full original sharpness.",
                )
            },
            confirmButton = { TextButton(onClick = { showInfo.value = false }) { Text("OK") } },
        )
    }
}

private suspend fun <T> withContext2(block: () -> T): T = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }

/**
 * Pointer plumbing for the remove canvas: converts screen space into image
 * space (fit-inside letterboxing) and forwards normalized coordinates.
 * Painting runs on drag so strokes start exactly where the finger lands.
 */
private fun Modifier.removePointer(
    source: androidx.compose.runtime.State<Bitmap?>,
    paint: (Float, Float) -> Unit,
): Modifier = this.pointerInput(source.value) {
    detectDragGestures(
        onDragStart = { pos ->
            val src = source.value ?: return@detectDragGestures
            val s = min(size.width.toFloat() / src.width, size.height.toFloat() / src.height)
            val ox = (size.width - src.width * s) / 2f
            val oy = (size.height - src.height * s) / 2f
            paint(
                ((pos.x - ox) / (src.width * s)).coerceIn(0f, 1f),
                ((pos.y - oy) / (src.height * s)).coerceIn(0f, 1f),
            )
        },
        onDrag = { change, _ ->
            val src = source.value ?: return@detectDragGestures
            change.consume()
            val pos = change.position
            val s = min(size.width.toFloat() / src.width, size.height.toFloat() / src.height)
            val ox = (size.width - src.width * s) / 2f
            val oy = (size.height - src.height * s) / 2f
            paint(
                ((pos.x - ox) / (src.width * s)).coerceIn(0f, 1f),
                ((pos.y - oy) / (src.height * s)).coerceIn(0f, 1f),
            )
        },
    )
}
