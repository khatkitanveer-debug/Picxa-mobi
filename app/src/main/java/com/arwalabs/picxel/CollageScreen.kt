package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.max
import kotlin.math.min

/** Layout cell coming back from the Rust collage engine (normalized). */
data class CellLayout(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val rot: Float,
    val z: Int,
    val fit: String,
    val blend: String,
) {
    companion object {
        fun fromJsonArray(arr: org.json.JSONArray): List<CellLayout> {
            val out = mutableListOf<CellLayout>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    CellLayout(
                        x = o.optDouble("x", 0.0).toFloat(),
                        y = o.optDouble("y", 0.0).toFloat(),
                        w = o.optDouble("w", 0.0).toFloat(),
                        h = o.optDouble("h", 0.0).toFloat(),
                        rot = o.optDouble("rot", 0.0).toFloat(),
                        z = o.optInt("z", i),
                        fit = o.optString("fit", "cover"),
                        blend = o.optString("blend", ""),
                    ),
                )
            }
            return out.sortedBy { it.z }
        }
    }
}

class CellTransform(var dx: Float = 0f, var dy: Float = 0f, var scale: Float = 1f, var rot: Float = 0f)

private val COLLAGE_MODES = listOf(
    "picture_pile" to "Picture Pile",
    "mosaic" to "Mosaic",
    "frame_mosaic" to "Frame Mosaic",
    "grid" to "Grid",
    "contact_sheet" to "Contact Sheet",
    "multiple_exposure" to "Multiple Exposure",
)

private val CANVAS_RATIOS = listOf("1:1", "4:5", "3:4", "16:9", "A4")

/**
 * 6-mode collage maker. Layout math runs in Rust (normalized rects, z-order,
 * blend), rendering via android Canvas with per-cell drag / pinch / rotate
 * and long-press z-order menu. Export renders at high resolution.
 */
@Composable
fun CollageScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val photos = remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    val mode = remember { mutableStateOf("grid") }
    val ratio = remember { mutableStateOf("1:1") }
    val border = remember { mutableFloatStateOf(0.015f) }
    val cornerRadius = remember { mutableFloatStateOf(0.02f) }
    val bgColor = remember { mutableStateOf("#FFFFFF") }
    val blurredBg = remember { mutableStateOf(false) }
    val layout = remember { mutableStateOf<List<CellLayout>>(emptyList()) }
    val cellTransforms: SnapshotStateList<CellTransform> = androidx.compose.runtime.mutableStateListOf()
    val selected = remember { mutableIntStateOf(-1) }
    val tick = remember { mutableIntStateOf(0) }
    val rendered = remember { mutableStateOf<Bitmap?>(null) }
    val exportBusy = remember { mutableStateOf(false) }
    val showSave = remember { mutableStateOf(false) }
    val savedMsg = remember { mutableStateOf("") }
    val showMenu = remember { mutableStateOf(false) }
    var canvasW by remember { mutableIntStateOf(1) }
    var canvasH by remember { mutableIntStateOf(1) }

    fun relayout() {
        val n = photos.value.size
        if (n == 0) return
        val seed = System.currentTimeMillis() and 0xFFFF
        val json = PicxelRustBridge.collageLayout(
            mode.value, n, 1000f, ratioCanvasAspect(ratio.value) * 1000f, seed,
            border.value, cornerRadius.value, 0.008f,
        )
        val arr = JSONArray(json)
        layout.value = CellLayout.fromJsonArray(arr)
        cellTransforms.clear()
        repeat(n) { cellTransforms.add(CellTransform()) }
        tick.value++
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 9),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    uris.take(9).mapNotNull { PicxelRustBridge.decodeUri(it, 1400) }
                }
                photos.value = loaded
                relayout()
            }
        }
    }

    LaunchedEffect(Unit) {
        if (photos.value.isNotEmpty()) relayout()
    }

    LaunchedEffect(mode.value, ratio.value, border.value, photos.value.size) {
        if (photos.value.isNotEmpty()) relayout()
    }

    // render at display resolution whenever anything changes
    LaunchedEffect(tick.value, bgColor.value, blurredBg.value, cornerRadius.value, border.value) {
        val ph = photos.value
        if (ph.isEmpty()) return@LaunchedEffect
        rendered.value = withContext(Dispatchers.Default) {
            renderCollage(
                photos = ph,
                cells = layout.value,
                transforms = cellTransforms,
                width = 1080,
                height = (1080 * ratioCanvasAspect(ratio.value)).toInt(),
                bgColor = bgColor.value,
                blurredBg = blurredBg.value,
                border = border.value,
                radius = cornerRadius.value,
            )
        }
    }

    // gesture helpers over the display canvas
    fun fitRect(w: Float, h: Float, aw: Float, ah: Float): FloatArray {
        val s = min(w / aw, h / ah)
        return floatArrayOf((w - aw * s) / 2f, (h - ah * s) / 2f, aw * s, ah * s)
    }

    fun cellAt(nx: Float, ny: Float): Int {
        val cells = layout.value
        for (i in cells.indices.reversed()) {
            val c = cells[i]
            if (nx >= c.x - 0.02f && nx <= c.x + c.w + 0.02f && ny >= c.y - 0.02f && ny <= c.y + c.h + 0.02f) {
                return i
            }
        }
        return -1
    }

    fun canvasToNorm(x: Float, y: Float): Pair<Float, Float> {
        val fitted = fitRect(canvasW.toFloat(), canvasH.toFloat(), 1f, ratioCanvasAspect(ratio.value))
        val nx = ((x - fitted[0]) / fitted[2]).coerceIn(0f, 1f)
        val ny = ((y - fitted[1]) / fitted[3]).coerceIn(0f, 1f)
        return nx to ny
    }

    Box(Modifier.fillMaxSize().background(PicxelColors.Background)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = PicxelColors.TextPrimary)
                }
                Text("Collage", color = PicxelColors.TextPrimary, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add photos", tint = PicxelColors.TextPrimary)
                }
                IconButton(onClick = { showSave.value = true }, enabled = rendered.value != null) {
                    Icon(Icons.Filled.Check, contentDescription = "Save", tint = PicxelColors.Ok)
                }
            }

            // canvas
            Box(Modifier.weight(1f).fillMaxWidth()) {
                androidx.compose.foundation.Canvas(
                    Modifier
                        .fillMaxSize()
                        .onSizeChanged { canvasW = it.width; canvasH = it.height }
                        .pointerInput(layout.value, photos.value.size) {
                            detectTapGestures(
                                onTap = { pos ->
                                    val (nx, ny) = canvasToNorm(pos.x, pos.y)
                                    selected.intValue = cellAt(nx, ny)
                                },
                                onLongPress = { pos ->
                                    val (nx, ny) = canvasToNorm(pos.x, pos.y)
                                    val idx = cellAt(nx, ny)
                                    if (idx >= 0) {
                                        selected.intValue = idx
                                        showMenu.value = true
                                    }
                                },
                            )
                        }
                        .pointerInput(layout.value, photos.value.size) {
                            detectTransformGestures { centroid, pan, zoom, rotationChange ->
                                val (nx, ny) = canvasToNorm(centroid.x, centroid.y)
                                val idx = if (selected.intValue >= 0) selected.intValue else cellAt(nx, ny)
                                if (idx >= 0 && idx < cellTransforms.size) {
                                    val t = cellTransforms[idx]
                                    t.dx += pan.x / max(canvasW, 1)
                                    t.dy += pan.y / max(canvasH, 1)
                                    t.scale = (t.scale * zoom).coerceIn(0.4f, 3f)
                                    t.rot += rotationChange
                                    tick.value++
                                }
                            }
                        },
                ) {
                    val bmp = rendered.value
                    if (bmp != null) {
                        val fitted = fitRect(size.width, size.height, 1f, ratioCanvasAspect(ratio.value))
                        drawImage(
                            image = bmp.asImageBitmap(),
                            srcOffset = androidx.compose.ui.unit.IntOffset(0, 0),
                            srcSize = androidx.compose.ui.unit.IntSize(bmp.width, bmp.height),
                            dstOffset = androidx.compose.ui.unit.IntOffset(fitted[0].toInt(), fitted[1].toInt()),
                            dstSize = androidx.compose.ui.unit.IntSize(fitted[2].toInt(), fitted[3].toInt()),
                        )
                        // selection outline
                        val idx = selected.intValue
                        if (idx >= 0 && idx < layout.value.size) {
                            val c = layout.value[idx]
                            drawRect(
                                PicxelColors.Accent,
                                topLeft = Offset(fitted[0] + c.x * fitted[2], fitted[1] + c.y * fitted[3]),
                                size = androidx.compose.ui.geometry.Size(c.w * fitted[2], c.h * fitted[3]),
                                style = Stroke(3f),
                            )
                        }
                    }
                }
                if (photos.value.isEmpty()) {
                    Text(
                        "Add 2–9 photos, choose a mode, drag & pinch to arrange.\nLong-press a photo for z-order actions.",
                        color = PicxelColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                }
                if (exportBusy.value) {
                    OrbitalLoader(size = 48.dp, modifier = Modifier.align(Alignment.Center))
                }
            }

            // controls
            Column(Modifier.fillMaxWidth().background(PicxelColors.Panel).navigationBarsPadding().padding(12.dp)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    COLLAGE_MODES.forEach { (id, label) ->
                        FilterChip(selected = mode.value == id, onClick = { mode.value = id }, label = { Text(label, fontSize = 11.sp) })
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CANVAS_RATIOS.forEach { r ->
                        FilterChip(selected = ratio.value == r, onClick = { ratio.value = r }, label = { Text(r, fontSize = 11.sp) })
                    }
                    listOf("#FFFFFF", "#000000", "#121212", "#F5E6CA").forEach { col ->
                        FilterChip(
                            selected = bgColor.value == col && !blurredBg.value,
                            onClick = { bgColor.value = col; blurredBg.value = false },
                            label = { Text(col, fontSize = 10.sp) },
                        )
                    }
                    FilterChip(selected = blurredBg.value, onClick = { blurredBg.value = !blurredBg.value }, label = { Text("Blur BG", fontSize = 11.sp) })
                }
                Slider(value = border.value, onValueChange = { border.value = it; tick.value++ }, valueRange = 0f..0.06f)
                Slider(value = cornerRadius.value, onValueChange = { cornerRadius.value = it; tick.value++ }, valueRange = 0f..0.08f)
            }
        }
    }

    if (showMenu.value) {
        fun bringToFront(idx: Int) {
            val cells = layout.value.toMutableList()
            if (idx < 0 || idx >= cells.size) return
            val c = cells.removeAt(idx)
            cells.add(c.copy(z = (cells.maxOfOrNull { it.z } ?: 0) + 1))
            layout.value = cells.sortedBy { it.z }
            tick.value++
        }

        fun sendToBack(idx: Int) {
            val cells = layout.value.toMutableList()
            if (idx < 0 || idx >= cells.size) return
            val c = cells.removeAt(idx)
            cells.add(0, c.copy(z = (cells.minOfOrNull { it.z } ?: 0) - 1))
            layout.value = cells.sortedBy { it.z }
            tick.value++
        }

        AlertDialog(
            onDismissRequest = { showMenu.value = false },
            title = { Text("Photo ${selected.intValue + 1}") },
            text = {
                Column {
                    TextButton(onClick = {
                        bringToFront(selected.intValue)
                        showMenu.value = false
                    }) { Text("Bring to front") }
                    TextButton(onClick = {
                        sendToBack(selected.intValue)
                        showMenu.value = false
                    }) { Text("Send to back") }
                    TextButton(onClick = {
                        val idx = selected.intValue
                        if (idx >= 0 && photos.value.size > 1) {
                            val newPhotos = photos.value.toMutableList().apply { removeAt(idx) }
                            photos.value = newPhotos
                            relayout()
                        }
                        showMenu.value = false
                    }) { Text("Remove photo") }
                }
            },
            confirmButton = { TextButton(onClick = { showMenu.value = false }) { Text("Close") } },
        )
    }

    if (showSave.value) {
        AlertDialog(
            onDismissRequest = { if (!exportBusy.value) showSave.value = false },
            title = { Text("Save collage") },
            text = {
                if (exportBusy.value) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { OrbitalLoader(size = 40.dp); StatusPill("Rendering high resolution…") }
                } else {
                    Text("Render at high resolution and save to Pictures/Picxel?")
                    savedMsg.value.takeIf { it.isNotEmpty() }?.let { Text(it, color = PicxelColors.Ok) }
                }
            },
            confirmButton = {
                if (!exportBusy.value) {
                    TextButton(onClick = {
                        exportBusy.value = true
                        scope.launch {
                            val ph = photos.value
                            if (ph.isNotEmpty()) {
                                val bmp = withContext(Dispatchers.Default) {
                                    renderCollage(
                                        photos = ph,
                                        cells = layout.value,
                                        transforms = cellTransforms,
                                        width = 2400,
                                        height = (2400 * ratioCanvasAspect(ratio.value)).toInt(),
                                        bgColor = bgColor.value,
                                        blurredBg = blurredBg.value,
                                        border = border.value,
                                        radius = cornerRadius.value,
                                    )
                                }
                                val saved = saveBitmapToGallery(AppContext.get(), bmp, "jpeg")
                                if (saved != null) DraftStore.record(AppContext.get(), bmp)
                                savedMsg.value = if (saved != null) {
                                    "Saved to gallery"
                                } else {
                                    "Save failed"
                                }
                            }
                            exportBusy.value = false
                        }
                    }) { Text("Save JPEG") }
                }
            },
            dismissButton = {
                if (!exportBusy.value) TextButton(onClick = { showSave.value = false }) { Text("Close") }
            },
        )
    }
}

private fun ratioCanvasAspect(ratio: String): Float = when (ratio) {
    "1:1" -> 1f
    "4:5" -> 5f / 4f
    "3:4" -> 4f / 3f
    "16:9" -> 9f / 16f
    "A4" -> 297f / 210f
    else -> 1f
}

/**
 * Render the collage at any resolution with android.graphics.Canvas.
 * Cells come from the Rust layout engine; user transforms (drag / pinch /
 * rotate) are applied per cell on top. "cover" crops to fill, "contain"
 * letterboxes. blend = "screen" blends via Porter-Duff for Multiple Exposure.
 */
private fun renderCollage(
    photos: List<Bitmap>,
    cells: List<CellLayout>,
    transforms: List<CellTransform>,
    width: Int,
    height: Int,
    bgColor: String,
    blurredBg: Boolean,
    border: Float,
    radius: Float,
): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    val minSide = min(width, height).toFloat()

    // background
    if (blurredBg && photos.isNotEmpty()) {
        val src = photos[0]
        val sw = (width / 8).coerceAtLeast(24)
        val sh = (height / 8).coerceAtLeast(24)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val blurred = PicxelRustBridge.rgbaBytesToBitmap(
            PicxelRustBridge.applyEffect(small.toRgbaBytes(), sw, sh, "blur_gaussian", 95, 0, 0, 0f),
            sw, sh,
        )
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val scaled = Bitmap.createScaledBitmap(blurred, width, height, true)
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        scaled.recycle()
        blurred.recycle()
        small.recycle()
    } else {
        canvas.drawColor(android.graphics.Color.parseColor(bgColor))
    }

    cells.forEachIndexed { index, cell ->
        val photo = photos.getOrNull(index) ?: return@forEachIndexed
        val t = transforms.getOrNull(index) ?: CellTransform()

        val cellLeft = cell.x * width + t.dx * width
        val cellTop = cell.y * height + t.dy * height
        val cellW = cell.w * width
        val cellH = cell.h * height
        val cx = cellLeft + cellW / 2f
        val cy = cellTop + cellH / 2f

        // photo scale: cover or contain within the cell, times user scale
        val baseScale = if (cell.fit == "contain") {
            min(cellW / photo.width, cellH / photo.height)
        } else {
            max(cellW / photo.width, cellH / photo.height)
        } * t.scale

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (cell.blend == "screen") {
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN)
        }

        // clip to rounded cell rect (unless free-form picture pile / exposure)
        val freeform = cell.rot != 0f || cell.blend.isNotEmpty()
        val save = canvas.save()
        if (!freeform) {
            val r = radius * minSide
            val path = android.graphics.Path()
            path.addRoundRect(
                RectF(cellLeft, cellTop, cellLeft + cellW, cellTop + cellH),
                r, r,
                android.graphics.Path.Direction.CW,
            )
            canvas.clipPath(path)
        }
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(cell.rot + t.rot)
        val dw = photo.width * baseScale
        val dh = photo.height * baseScale
        canvas.drawBitmap(photo, -dw / 2f, -dh / 2f, paint)
        canvas.restore()
        if (!freeform) canvas.restoreToCount(save)

        // border stroke for grid-style modes
        if (border > 0.001f && !freeform) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = border * minSide
                color = android.graphics.Color.parseColor(bgColor)
            }
            val r = radius * minSide
            val path = android.graphics.Path()
            path.addRoundRect(
                RectF(cellLeft, cellTop, cellLeft + cellW, cellTop + cellH),
                r, r,
                android.graphics.Path.Direction.CW,
            )
            canvas.drawPath(path, strokePaint)
        }
    }
    return out
}
