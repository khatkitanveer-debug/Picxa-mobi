package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * Studio-grade background removal & replacement:
 *  - Fast / Ultra model chips with download progress
 *  - Eraser / Restore brush on the cutout alpha
 *  - Background tabs: Transparent | Color | Gradient | Blur | Camera Roll
 *  - Shadow toggle, ratio presets, instant PNG download
 */
@Composable
fun RemoveBgScreen(uri: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val manager = remember { AiModelManager(AppContext.get()) }
    val engine = remember { BgRemoverEngine(AppContext.get()) }
    val model = remember { mutableStateOf(AiModels.BG_FAST) }
    val progress = remember { mutableStateOf(0f) }
    val status = remember { mutableStateOf("") }
    val running = remember { mutableStateOf(false) }
    val error = remember { mutableStateOf<String?>(null) }

    val source = remember { mutableStateOf<Bitmap?>(null) }
    val cutout = remember { mutableStateOf<Bitmap?>(null) }
    val display = remember { mutableStateOf<Bitmap?>(null) }
    val bgTab = remember { mutableStateOf("transparent") }
    val bgColor = remember { mutableStateOf("#FFFFFF") }
    val bgGradient = remember { mutableStateOf(0) }
    val shadow = remember { mutableStateOf(true) }
    val showSaveDialog = remember { mutableStateOf(false) }
    val savedMsg = remember { mutableStateOf("") }
    val exportBusy = remember { mutableStateOf(false) }
    val download = remember { ModelDownloadController() }

    val brushMode = remember { mutableStateOf("erase") } // erase | restore
    val brushSize = remember { mutableFloatStateOf(0.06f) }
    val brushTick = remember { mutableStateOf(0) }
    val canvasState = remember { EditorCanvasState() }
    val photoBitmap = remember { mutableStateOf<Bitmap?>(null) }
    val ratioIdx = remember { mutableStateOf(0) } // 0 original, 1 1:1, 2 4:5, 3 16:9, 4 9:16

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { PicxelRustBridge.decodeUri(picked, 1600) }
                if (bmp != null) {
                    photoBitmap.value?.recycle()
                    photoBitmap.value = bmp
                    bgTab.value = "photo"
                }
            }
        }
    }

    LaunchedEffect(uri) {
        withContext(Dispatchers.IO) { manager.extractBundledIfPresent(AiModels.BG_FAST) }
        source.value = withContext(Dispatchers.IO) { PicxelRustBridge.decodeUri(Uri.parse(uri), 1440) }
    }

    suspend fun composeDisplay() {
        val cut = cutout.value ?: run {
            display.value = source.value
            return
        }
        display.value = withContext(Dispatchers.Default) {
            val w = cut.width
            val h = cut.height
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(out)
            val tab = bgTab.value
            when (tab) {
                "transparent" -> { /* checkerboard drawn in UI */ }
                "color" -> c.drawColor(android.graphics.Color.parseColor(bgColor.value))
                "gradient" -> {
                    val pairs = listOf(
                        intArrayOf(0xFF6A11CB.toInt(), 0xFF2575FC.toInt()),
                        intArrayOf(0xFFF7971E.toInt(), 0xFFFFD200.toInt()),
                        intArrayOf(0xFF11998E.toInt(), 0xFF38EF7D.toInt()),
                        intArrayOf(0xFFEE0979.toInt(), 0xFFFF6A00.toInt()),
                        intArrayOf(0xFF396AFC.toInt(), 0xFF2948FF.toInt()),
                    )
                    val p = pairs[bgGradient.value % pairs.size]
                    val paint = Paint().apply {
                        shader = android.graphics.LinearGradient(
                            0f, 0f, w.toFloat(), h.toFloat(),
                            p[0], p[1], android.graphics.Shader.TileMode.CLAMP,
                        )
                    }
                    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                }
                "blur" -> {
                    val src = source.value
                    if (src != null) {
                        // deep blur via Rust gaussian on a small copy, upscaled back
                        val sw = (w / 6).coerceAtLeast(16)
                        val sh = (h / 6).coerceAtLeast(16)
                        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
                        val blurred = PicxelRustBridge.rgbaBytesToBitmap(
                            PicxelRustBridge.applyEffect(small.toRgbaBytes(), sw, sh, "blur_gaussian", 90, 0, 0, 0f),
                            sw, sh,
                        )
                        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                        val scaled = Bitmap.createScaledBitmap(blurred, w, h, true)
                        c.drawBitmap(scaled, 0f, 0f, paint)
                        scaled.recycle()
                        blurred.recycle()
                        small.recycle()
                    }
                }
                "photo" -> {
                    val pb = photoBitmap.value
                    if (pb != null && !pb.isRecycled) {
                        val s = maxOf(w / pb.width.toFloat(), h / pb.height.toFloat())
                        val dw = pb.width * s
                        val dh = pb.height * s
                        c.drawBitmap(
                            pb, null,
                            android.graphics.RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f),
                            Paint(Paint.FILTER_BITMAP_FLAG),
                        )
                    }
                }
            }
            // subject
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if (shadow.value && tab != "transparent") {
                c.save()
                val sp = Paint(paint).apply {
                    setShadowLayer(h * 0.02f, 0f, h * 0.012f, 0x66000000)
                }
                c.drawBitmap(cut, 0f, 0f, sp)
                c.restore()
            } else {
                c.drawBitmap(cut, 0f, 0f, paint)
            }
            val cropped = applyExportRatio(out, ratioIdx.value)
            if (cropped !== out) out.recycle()
            cropped
        }
    }

    LaunchedEffect(cutout.value, bgTab.value, bgColor.value, bgGradient.value, shadow.value, brushTick.value, photoBitmap.value, ratioIdx.value) {
        composeDisplay()
    }

    fun runRemoval() {
        val src = source.value ?: return
        running.value = true
        error.value = null
        status.value = "Preparing…"
        scope.launch {
            try {
                val result = engine.removeBackground(src, model.value, refine = true) { p ->
                    progress.value = p.toFloat()
                    status.value = if (p < 70) "Cutting out the subject…" else "Refining edges…"
                }
                cutout.value = result
            } catch (e: CancellationException) {
                // cancelled by the user / caller — not an error
            } catch (e: Exception) {
                error.value = e.message ?: "Removal failed — try again"
            } finally {
                running.value = false
                status.value = ""
            }
        }
    }

    // brush edits apply directly to the cutout alpha
    fun paintCutout(nx: Float, ny: Float) {
        val cut = cutout.value ?: return
        val w = cut.width
        val h = cut.height
        val c = android.graphics.Canvas(cut)
        val paint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = brushSize.value * min(w, h) * 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isAntiAlias = true
            xfermode = android.graphics.PorterDuffXfermode(
                if (brushMode.value == "erase") android.graphics.PorterDuff.Mode.CLEAR
                else android.graphics.PorterDuff.Mode.SRC_OVER,
            )
            color = 0xFFFFFFFF.toInt()
        }
        c.drawPoint(nx * w, ny * h, paint)
        brushTick.value++
    }

    Box(Modifier.fillMaxSize().background(PicxelColors.Background)) {
        Column(Modifier.fillMaxSize()) {
            // top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(PicxelColors.Background)
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(
                    icon = PicxelIcons.Back,
                    contentDescription = "Back",
                    onClick = onBack,
                )
                Text(
                    "Remove BG",
                    color = PicxelColors.TextPrimary,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                GlassIconButton(
                    icon = PicxelIcons.Download,
                    contentDescription = "Save PNG",
                    onClick = { showSaveDialog.value = true },
                    enabled = cutout.value != null,
                    tint = PicxelColors.TextPrimary,
                )
            }

            // canvas
            Box(Modifier.weight(1f).fillMaxWidth()) {
                EditorCanvas(
                    bitmap = display.value ?: source.value,
                    state = canvasState,
                    checkerboard = bgTab.value == "transparent",
                    allowPanZoom = brushMode.value == "view",
                    onTap = { nx, ny ->
                        if (cutout.value != null && brushMode.value != "view") paintCutout(nx, ny)
                    },
                    onDragStart = { nx, ny ->
                        if (cutout.value != null && brushMode.value != "view") paintCutout(nx, ny)
                    },
                    onDrag = { nx, ny ->
                        if (cutout.value != null && brushMode.value != "view") paintCutout(nx, ny)
                    },
                )
                if (running.value) {
                    Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = PicxelColors.Accent)
                        Spacer(Modifier.height(8.dp))
                        Text("${progress.value.toInt()}%", color = PicxelColors.TextPrimary)
                        Text(status.value, color = PicxelColors.TextSecondary, fontSize = 11.sp)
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

            // bottom controls: matte Picsart Pro sheet with 16dp top corners
            Surface(
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                color = PicxelColors.Panel,
                border = BorderStroke(1.dp, PicxelColors.Divider),
                shadowElevation = 12.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                // model chips
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(AiModels.BG_FAST, AiModels.BG_ULTRA).forEach { m ->
                        FilterChip(
                            selected = model.value.id == m.id,
                            onClick = { model.value = m },
                            label = { Text(m.displayName, fontSize = 11.sp) },
                        )
                    }
                    if (manager.isDownloaded(model.value)) {
                        Text("ready", color = PicxelColors.Ok, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically))
                    } else {
                        Text("${model.value.sizeBytes / 1_000_000} MB", color = PicxelColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }
                Text(
                    AiModels.byId(model.value.id).description,
                    color = PicxelColors.TextSecondary,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(8.dp))

                // brush row
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("view", "erase", "restore").forEach { m ->
                        FilterChip(
                            selected = brushMode.value == m,
                            onClick = { brushMode.value = m },
                            label = {
                                Text(
                                    when (m) {
                                        "view" -> "View"
                                        "erase" -> "Eraser"
                                        else -> "Restore"
                                    },
                                    fontSize = 11.sp,
                                )
                            },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Slider(
                        value = brushSize.value,
                        onValueChange = { brushSize.value = it },
                        valueRange = 0.02f..0.2f,
                        modifier = Modifier.weight(1f),
                    )
                }

                // background tabs
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("transparent", "color", "gradient", "blur", "photo").forEach { tab ->
                        FilterChip(
                            selected = bgTab.value == tab,
                            onClick = {
                                bgTab.value = tab
                                if (tab == "photo" && photoBitmap.value == null) {
                                    photoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            },
                            label = {
                                Text(
                                    when (tab) {
                                        "transparent" -> "Transparent"
                                        "color" -> "Color"
                                        "gradient" -> "Gradient"
                                        "photo" -> "Camera roll"
                                        else -> "Blur"
                                    },
                                    fontSize = 11.sp,
                                )
                            },
                        )
                    }
                }
                when (bgTab.value) {
                    "color" -> {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("#FFFFFF", "#000000", "#F5F5F5", "#1A237E", "#B71C1C", "#E8F5E9", "#FFF3E0").forEach { col ->
                                FilterChip(
                                    selected = bgColor.value == col,
                                    onClick = { bgColor.value = col },
                                    label = { Text(col, fontSize = 10.sp) },
                                )
                            }
                        }
                    }
                    "gradient" -> {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (0..4).forEach { g ->
                                FilterChip(
                                    selected = bgGradient.value == g,
                                    onClick = { bgGradient.value = g },
                                    label = { Text("Style ${g + 1}", fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Original", "1:1", "4:5", "16:9", "9:16").forEachIndexed { i, label ->
                        FilterChip(
                            selected = ratioIdx.value == i,
                            onClick = { ratioIdx.value = i },
                            label = { Text(label, fontSize = 10.sp) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = shadow.value, onClick = { shadow.value = !shadow.value }, label = { Text("Drop shadow", fontSize = 11.sp) })
                    Spacer(Modifier.weight(1f))
                    if (cutout.value == null) {
                        val ready = manager.isDownloaded(model.value)
                        ActionButton(
                            if (ready) "Remove BG" else "Fetch model & remove",
                            enabled = !running.value,
                        ) {
                            if (manager.isDownloaded(model.value)) {
                                runRemoval()
                            } else {
                                download.start(model.value, scope, manager) { runRemoval() }
                            }
                        }
                    } else {
                        ActionButton("Re-run", enabled = !running.value) {
                            runRemoval()
                        }
                    }
                }
                }
            }
        }
    }

    ModelDownloadSheet(download)

    if (showSaveDialog.value) {
        AlertDialog(
            onDismissRequest = { if (!exportBusy.value) showSaveDialog.value = false },
            title = { Text("Export cutout") },
            text = {
                if (exportBusy.value) {
                    Column { CircularProgressIndicator(); Text("Saving…") }
                } else {
                    Text("Save the cutout with transparency as PNG into Pictures/Picxel?")
                    savedMsg.value.takeIf { it.isNotEmpty() }?.let { Text(it, color = PicxelColors.Ok) }
                }
            },
            confirmButton = {
                if (!exportBusy.value) {
                    Row {
                        TextButton(onClick = {
                            exportBusy.value = true
                            scope.launch {
                                val cut = cutout.value
                                savedMsg.value = if (cut != null && saveBitmapToGallery(AppContext.get(), cut, "png") != null) {
                                    "Saved PNG"
                                } else {
                                    "Save failed"
                                }
                                exportBusy.value = false
                            }
                        }) { Text("PNG") }
                        TextButton(onClick = {
                            exportBusy.value = true
                            scope.launch {
                                val d = display.value
                                savedMsg.value = if (d != null && saveBitmapToGallery(AppContext.get(), d, "jpeg") != null) {
                                    "Saved with background"
                                } else {
                                    "Save failed"
                                }
                                exportBusy.value = false
                            }
                        }) { Text("With background") }
                    }
                }
            },
            dismissButton = {
                if (!exportBusy.value) TextButton(onClick = { showSaveDialog.value = false }) { Text("Close") }
            },
        )
    }
}

/** Cover-fit and center-crop the composed image to an export aspect preset (0 = original). */
private fun applyExportRatio(bmp: Bitmap, idx: Int): Bitmap {
    if (idx <= 0) return bmp
    val aspects = floatArrayOf(1f, 4f / 5f, 16f / 9f, 9f / 16f)
    val a = aspects[(idx - 1).coerceIn(0, aspects.size - 1)]
    val m = maxOf(bmp.width, bmp.height)
    val tw = if (a >= 1f) m else (m * a).toInt().coerceAtLeast(1)
    val th = if (a >= 1f) (m / a).toInt().coerceAtLeast(1) else m
    val s = maxOf(tw.toFloat() / bmp.width, th.toFloat() / bmp.height)
    val sw = (bmp.width * s).toInt().coerceAtLeast(tw)
    val sh = (bmp.height * s).toInt().coerceAtLeast(th)
    val scaled = Bitmap.createScaledBitmap(bmp, sw, sh, true)
    val x = ((sw - tw) / 2).coerceAtLeast(0)
    val y = ((sh - th) / 2).coerceAtLeast(0)
    val out = Bitmap.createBitmap(scaled, x, y, tw, th)
    if (out !== scaled) scaled.recycle()
    return out
}
