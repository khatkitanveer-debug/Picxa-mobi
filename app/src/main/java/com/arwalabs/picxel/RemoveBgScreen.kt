package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.max

/**
 * Studio-grade background removal & replacement:
 *  - One tap calls the high-accuracy ONLINE matting model (BRIA RMBG-2.0
 *    class via a free public Space, honoring the user's Hugging Face token
 *    from Settings) with live status text, a working Cancel button and real
 *    error messages — never a blank screen or silent no-op.
 *  - Picsart-style Background Replacer bar right after the cutout:
 *    Transparent (checkerboard), White, Black, Ice Blue, custom hex /
 *    color wheel, 20 studio solids, 8 studio gradients, Edge Smooth /
 *    Feather and Drop Shadow sliders, Apply / Reset.
 *  - Eraser / Restore brush on the cutout alpha, ratio presets, instant
 *    PNG download. The checkerboard is shown ONLY here for transparent
 *    cutouts; the main editor canvas stays plain matte gray.
 */
@Composable
fun RemoveBgScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val engine = remember { BgRemoverEngine() }
    val status = remember { mutableStateOf("") }
    val running = remember { mutableStateOf(false) }
    val error = remember { mutableStateOf<String?>(null) }
    var removalJob by remember { mutableStateOf<Job?>(null) }

    val source = remember { mutableStateOf<Bitmap?>(null) }
    val cutout = remember { mutableStateOf<Bitmap?>(null) }
    val display = remember { mutableStateOf<Bitmap?>(null) }
    val spec = remember { mutableStateOf(BackgroundSpec()) }
    val photoBg = remember { mutableStateOf<Bitmap?>(null) }
    val showSaveDialog = remember { mutableStateOf(false) }
    val savedMsg = remember { mutableStateOf("") }
    val exportBusy = remember { mutableStateOf(false) }

    val brushMode = remember { mutableStateOf("view") } // view | erase | restore
    val brushSize = remember { mutableFloatStateOf(0.06f) }
    val brushTick = remember { mutableStateOf(0) }
    val canvasState = remember { EditorCanvasState() }
    val ratioIdx = remember { mutableStateOf(0) } // 0 original, 1 1:1, 2 4:5, 3 16:9, 4 9:16

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { PicxelRustBridge.decodeUri(picked, 1600) }
                if (bmp != null) {
                    photoBg.value?.recycle()
                    photoBg.value = bmp
                    spec.value = spec.value.copy(kind = "photo")
                }
            }
        }
    }

    // Pick up the image routed from the Home screen (or open the picker)
    val sourcePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) {
            cutout.value?.recycle()
            cutout.value = null
            scope.launch {
                source.value = withContext(Dispatchers.IO) { PicxelRustBridge.decodeUri(picked, 1440) }
            }
        }
    }
    LaunchedEffect(Unit) {
        val picked = PendingImage.consume()
        if (picked != null) {
            source.value = withContext(Dispatchers.IO) { PicxelRustBridge.decodeUri(picked, 1440) }
        }
    }

    suspend fun composeDisplay() {
        val cut = cutout.value ?: run {
            display.value = source.value
            return
        }
        display.value = withContext(Dispatchers.Default) {
            val composed = BackgroundComposer.compose(cut, spec.value, source.value, photoBg.value)
            val cropped = applyExportRatio(composed, ratioIdx.value)
            if (cropped !== composed) composed.recycle()
            cropped
        }
    }

    LaunchedEffect(
        cutout.value, spec.value, brushTick.value, photoBg.value, ratioIdx.value,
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
                cutout.value?.recycle()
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
                    style = MaterialTheme.typography.titleMedium,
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
                    checkerboard = cutout.value != null && spec.value.kind == "transparent",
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
                if (source.value == null && error.value == null) {
                    // sleek skeleton while the photo decodes
                    Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ShimmerBox(Modifier.size(width = 260.dp, height = 170.dp), cornerRadius = 18)
                        StatusPill("Loading photo…")
                    }
                }
                if (running.value) {
                    Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ShimmerBox(Modifier.size(width = 220.dp, height = 150.dp), cornerRadius = 16)
                        StatusPill(status.value.ifEmpty { "Removing background…" })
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
                if (error.value != null) {
                    EmptyState(
                        icon = PicxelIcons.Refresh,
                        message = error.value ?: "Removal failed — try again",
                        actionLabel = "Try again",
                        onAction = { error.value = null; runRemoval() },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }

            // bottom controls: matte Picsart Pro sheet
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = GlassSurfaceColorDeep,
                border = BorderStroke(1.dp, GlassBorderColor),
                shadowElevation = 12.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    if (cutout.value == null) {
                        Text(
                            "Removes the background with the high-accuracy online matting model " +
                                "(BRIA RMBG-2.0 class — hair, fur and clothing edges preserved).",
                            color = PicxelColors.TextSecondary,
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (source.value == null) {
                            ActionButton("Pick a photo", enabled = !running.value) {
                                sourcePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            }
                        } else {
                            ActionButton("Remove background", enabled = !running.value) {
                                runRemoval()
                            }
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

                        Spacer(Modifier.height(8.dp))

                        // ------- Picsart-style Background Replacer bar
                        BackgroundReplacerBar(
                            spec = spec.value,
                            onSpecChange = { spec.value = it },
                            onApply = {
                                scope.launch { composeDisplay() }
                                savedMsg.value = "Background applied"
                                status.value = ""
                            },
                            onReset = {
                                spec.value = BackgroundSpec()
                                photoBg.value?.recycle()
                                photoBg.value = null
                                ratioIdx.value = 0
                            },
                            showPhotoAndBlur = true,
                            onPickPhotoBg = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            hasPhotoBg = photoBg.value != null,
                        )

                        Spacer(Modifier.height(8.dp))

                        // ratio presets + re-run
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("Original", "1:1", "4:5", "16:9", "9:16").forEachIndexed { i, label ->
                                FilterChip(
                                    selected = ratioIdx.value == i,
                                    onClick = { ratioIdx.value = i },
                                    label = { Text(label, fontSize = 10.sp) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        ActionButton("Re-run removal", enabled = !running.value) {
                            runRemoval()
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
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { OrbitalLoader(size = 30.dp); StatusPill("Saving…") }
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
                                val ok = cut != null && saveBitmapToGallery(AppContext.get(), cut, "png") != null
                                if (ok) DraftStore.record(AppContext.get(), cut)
                                savedMsg.value = if (ok) "Saved PNG" else "Save failed"
                                exportBusy.value = false
                            }
                        }) { Text("PNG") }
                        TextButton(onClick = {
                            exportBusy.value = true
                            scope.launch {
                                val d = display.value
                                val ok = d != null && saveBitmapToGallery(AppContext.get(), d, "jpeg") != null
                                if (ok) DraftStore.record(AppContext.get(), d)
                                savedMsg.value = if (ok) "Saved with background" else "Save failed"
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
