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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * Studio-grade background removal & replacement:
 *  - One tap calls the high-accuracy ONLINE matting model (BRIA RMBG-2.0
 *    class via a free public Space) with live status text, a working Cancel
 *    button and real error messages — never a blank screen or silent no-op.
 *  - Background Changer bar right after the cutout: Transparent
 *    (checkerboard), White, Black, Ice Blue, solid palette + custom color
 *    picker, gradient swatches — with Apply / Reset.
 *  - Eraser / Restore brush on the cutout alpha, drop shadow, ratio presets,
 *    instant PNG download. The checkerboard is shown ONLY here for
 *    transparent cutouts; the main editor canvas stays plain matte gray.
 */
@Composable
fun RemoveBgScreen(uri: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val engine = remember { BgRemoverEngine() }
    val status = remember { mutableStateOf("") }
    val running = remember { mutableStateOf(false) }
    val error = remember { mutableStateOf<String?>(null) }
    var removalJob by remember { mutableStateOf<Job?>(null) }

    val source = remember { mutableStateOf<Bitmap?>(null) }
    val cutout = remember { mutableStateOf<Bitmap?>(null) }
    val display = remember { mutableStateOf<Bitmap?>(null) }
    val bgKind = remember { mutableStateOf("transparent") } // transparent | color | gradient | blur | photo
    val bgColor = remember { mutableStateOf("#FFFFFF") }
    val customHue = remember { mutableFloatStateOf(203f) }
    val customSat = remember { mutableFloatStateOf(0.9f) }
    val bgGradient = remember { mutableIntStateOf(0) }
    val shadow = remember { mutableStateOf(true) }
    val showSaveDialog = remember { mutableStateOf(false) }
    val savedMsg = remember { mutableStateOf("") }
    val exportBusy = remember { mutableStateOf(false) }

    val brushMode = remember { mutableStateOf("view") } // view | erase | restore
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
                    bgKind.value = "photo"
                }
            }
        }
    }

    LaunchedEffect(uri) {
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
            val kind = bgKind.value
            when (kind) {
                "transparent" -> { /* checkerboard drawn in UI only */ }
                "color" -> c.drawColor(android.graphics.Color.parseColor(bgColor.value))
                "gradient" -> {
                    val pairs = listOf(
                        intArrayOf(0xFF7DD3FC.toInt(), 0xFF0EA5E9.toInt()),  // ice blue
                        intArrayOf(0xFF6A11CB.toInt(), 0xFF2575FC.toInt()),
                        intArrayOf(0xFFF7971E.toInt(), 0xFFFFD200.toInt()),
                        intArrayOf(0xFF11998E.toInt(), 0xFF38EF7D.toInt()),
                        intArrayOf(0xFFEE0979.toInt(), 0xFFFF6A00.toInt()),
                        intArrayOf(0xFF396AFC.toInt(), 0xFF2948FF.toInt()),
                    )
                    val p = pairs[bgGradient.intValue % pairs.size]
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
            if (shadow.value && kind != "transparent") {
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

    LaunchedEffect(
        cutout.value, bgKind.value, bgColor.value, bgGradient.intValue,
        shadow.value, brushTick.value, photoBitmap.value, ratioIdx.value,
    ) {
        composeDisplay()
    }

    fun runRemoval() {
        val src = source.value ?: return
        running.value = true
        error.value = null
        status.value = "Preparing…"
        removalJob = scope.launch {
            try {
                val result = engine.removeBackground(src, refine = true, onStatus = { status.value = it })
                cutout.value = result
                status.value = ""
            } catch (e: CancellationException) {
                // cancelled by the user — not an error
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

    fun selectColor(hex: String) {
        bgKind.value = "color"
        bgColor.value = hex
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

            // canvas — checkerboard ONLY for the transparent cutout view
            Box(Modifier.weight(1f).fillMaxWidth()) {
                EditorCanvas(
                    bitmap = display.value ?: source.value,
                    state = canvasState,
                    checkerboard = cutout.value != null && bgKind.value == "transparent",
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
                        Text(
                            status.value.ifEmpty { "Removing background…" },
                            color = PicxelColors.TextPrimary,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            onClick = {
                                removalJob?.cancel()
                                removalJob = null
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = PicxelColors.PanelRaised,
                            border = BorderStroke(1.dp, PicxelColors.Divider),
                        ) {
                            Text(
                                "Cancel",
                                color = PicxelColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                            )
                        }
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

            // bottom controls: matte Picsart Pro sheet
            Surface(
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                color = PicxelColors.Panel,
                border = BorderStroke(1.dp, PicxelColors.Divider),
                shadowElevation = 12.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                    if (cutout.value == null) {
                        Text(
                            "Removes the background with the high-accuracy online matting model " +
                                "(BRIA RMBG-2.0 class — hair, fur and clothing edges preserved).",
                            color = PicxelColors.TextSecondary,
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        ActionButton("Remove background", enabled = !running.value && source.value != null) {
                            runRemoval()
                        }
                    } else {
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

                        Spacer(Modifier.height(6.dp))

                        // ------- Background Changer bar
                        Text(
                            "Background",
                            color = PicxelColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Transparent (checkerboard swatch)
                            BgSwatch(
                                selected = bgKind.value == "transparent",
                                onClick = { bgKind.value = "transparent" },
                            ) {
                                Canvas(Modifier.size(30.dp)) {
                                    val cell = size.width / 4f
                                    var x = 0f
                                    while (x < size.width) {
                                        var y = 0f
                                        while (y < size.height) {
                                            drawRect(
                                                color = if (((x / cell + y / cell).toInt() % 2) == 0)
                                                    Color(0xFFB9B9C0) else Color(0xFF6E6E76),
                                                topLeft = androidx.compose.ui.geometry.Offset(x, y),
                                                size = androidx.compose.ui.geometry.Size(cell, cell),
                                            )
                                            y += cell
                                        }
                                        x += cell
                                    }
                                }
                            }
                            // solid swatches
                            listOf(
                                "#FFFFFF" to "White",
                                "#000000" to "Black",
                                "#7DD3FC" to "Ice Blue",
                                "#0EA5E9" to "Sky",
                                "#F43F5E" to "Rose",
                                "#22C55E" to "Green",
                                "#F59E0B" to "Amber",
                                "#8B5CF6" to "Violet",
                            ).forEach { (hex, name) ->
                                BgSwatch(
                                    selected = bgKind.value == "color" && bgColor.value == hex,
                                    onClick = { selectColor(hex) },
                                ) {
                                    Box(
                                        Modifier
                                            .size(30.dp)
                                            .background(androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(hex)), RoundedCornerShape(15.dp)),
                                    )
                                }
                            }
                            // gradient swatches
                            listOf(
                                listOf(Color(0xFF7DD3FC), Color(0xFF0EA5E9)),
                                listOf(Color(0xFF6A11CB), Color(0xFF2575FC)),
                                listOf(Color(0xFFF7971E), Color(0xFFFFD200)),
                                listOf(Color(0xFF11998E), Color(0xFF38EF7D)),
                                listOf(Color(0xFFEE0979), Color(0xFFFF6A00)),
                                listOf(Color(0xFF396AFC), Color(0xFF2948FF)),
                            ).forEachIndexed { gi, colors ->
                                BgSwatch(
                                    selected = bgKind.value == "gradient" && bgGradient.intValue == gi,
                                    onClick = {
                                        bgKind.value = "gradient"
                                        bgGradient.intValue = gi
                                    },
                                ) {
                                    Box(
                                        Modifier
                                            .size(30.dp)
                                            .background(
                                                Brush.linearGradient(colors),
                                                RoundedCornerShape(15.dp),
                                            ),
                                    )
                                }
                            }
                            // photo background
                            BgSwatch(
                                selected = bgKind.value == "photo",
                                onClick = {
                                    bgKind.value = "photo"
                                    if (photoBitmap.value == null) {
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                },
                            ) {
                                Icon(
                                    PicxelIcons.Resize,
                                    contentDescription = "Photo background",
                                    tint = PicxelColors.TextPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        // custom color picker (hue + saturation) for solid fills
                        if (bgKind.value == "color") {
                            Spacer(Modifier.height(8.dp))
                            Text("Custom color", color = PicxelColors.TextSecondary, fontSize = 11.sp)
                            Slider(
                                value = customHue.value,
                                onValueChange = {
                                    customHue.value = it
                                    bgColor.value = hslToHex(it, customSat.value)
                                },
                                valueRange = 0f..360f,
                                colors = androidx.compose.material3.SliderDefaults.colors(
                                    thumbColor = PicxelColors.Accent,
                                    activeTrackColor = PicxelColors.Accent,
                                    inactiveTrackColor = PicxelColors.Divider,
                                ),
                            )
                            Slider(
                                value = customSat.value,
                                onValueChange = {
                                    customSat.value = it
                                    bgColor.value = hslToHex(customHue.value, it)
                                },
                                valueRange = 0.1f..1f,
                            )
                        }

                        Spacer(Modifier.height(6.dp))

                        // ratio presets
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Original", "1:1", "4:5", "16:9", "9:16").forEachIndexed { i, label ->
                                FilterChip(
                                    selected = ratioIdx.value == i,
                                    onClick = { ratioIdx.value = i },
                                    label = { Text(label, fontSize = 10.sp) },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = shadow.value, onClick = { shadow.value = !shadow.value }, label = { Text("Drop shadow", fontSize = 11.sp) })
                            Spacer(Modifier.weight(1f))
                            ActionButton("Reset") {
                                bgKind.value = "transparent"
                                bgColor.value = "#FFFFFF"
                                bgGradient.intValue = 0
                                ratioIdx.value = 0
                                shadow.value = true
                            }
                            ActionButton("Apply") {
                                // the preview IS the composition; Apply persists the choice
                                scope.launch { composeDisplay() }
                                savedMsg.value = "Background applied"
                                status.value = ""
                            }
                            ActionButton("Re-run", enabled = !running.value) {
                                runRemoval()
                            }
                        }
                    }
                }
            }
        }
    }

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

/** Circular background swatch with an ice-blue ring when selected. */
@Composable
private fun BgSwatch(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(42.dp)
            .clickable { onClick() }
            .then(
                if (selected) {
                    Modifier
                        .border(2.dp, PicxelColors.Accent, RoundedCornerShape(21.dp))
                        .background(PicxelColors.PanelRaised, RoundedCornerShape(21.dp))
                } else {
                    Modifier
                        .border(1.dp, PicxelColors.Divider, RoundedCornerShape(21.dp))
                        .background(PicxelColors.PanelRaised, RoundedCornerShape(21.dp))
                },
            ),
    ) {
        content()
    }
}

/** Hue/saturation slider pair -> #RRGGBB hex (L fixed at 0.62). */
private fun hslToHex(hue: Float, sat: Float): String {
    val c = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, 0.62f))
    return "#%06X".format(c and 0xFFFFFF)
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
