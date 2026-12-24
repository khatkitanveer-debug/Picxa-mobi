package com.arwalabs.picxel

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ---------------------------------------------------------------------------
// Picsart-style Home / Create screen — the launch surface of the app.
// Hero "Start Editing" card, six clean shortcut tiles, recent drafts row.
// ---------------------------------------------------------------------------

private data class HomeTile(val id: String, val label: String, val icon: ImageVector)

private val HOME_TILES = listOf(
    HomeTile("removebg", "Remove BG", PicxelIcons.RemoveBg),
    HomeTile("ai_enhance", "AI Enhance", PicxelIcons.AiEnhance),
    HomeTile("collage", "Collage", PicxelIcons.Collage),
    HomeTile("blank", "Blank Canvas", PicxelIcons.BlankCanvas),
    HomeTile("crop", "Crop & Rotate", PicxelIcons.Crop),
    HomeTile("effects", "Effects", PicxelIcons.Fx),
)

@Composable
fun HomeScreen(
    onOpenEditor: () -> Unit,
    onOpenRemoveBg: () -> Unit,
    onOpenCollage: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var drafts by remember { mutableStateOf<List<Draft>>(emptyList()) }
    var showBlankDialog by remember { mutableStateOf(false) }

    // single-photo pick for Start Editing and the quick-action tiles
    val pickFor = remember { mutableStateOf<String?>("editor") }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) {
            PendingImage.bitmap = null
            PendingImage.uri = picked
            when (pickFor.value) {
                "removebg" -> onOpenRemoveBg()
                else -> onOpenEditor()
            }
        }
        pickFor.value = "editor"
    }

    fun pick(target: String) {
        pickFor.value = target
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    LaunchedEffect(Unit) {
        drafts = withContext(Dispatchers.IO) { DraftStore.load(context) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(PicxelColors.Background),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            // ------------------------------- minimalist wordmark header
            // Sleek monoline mark + tight geometric "Picxel" wordmark with an
            // Ice Blue spark accent — no bulky clipart. Consistent 56dp bar
            // height with a hairline divider underneath.
            Column {
                Row(
                    Modifier.fillMaxWidth().height(56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // monoline logo mark: rounded-square outline + accent dot
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(30.dp)
                            .border(
                                1.75.dp,
                                Brush.linearGradient(listOf(PicxelColors.AccentSoft, PicxelColors.Accent)),
                                RoundedCornerShape(9.dp),
                            ),
                    ) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .background(
                                    Brush.linearGradient(listOf(PicxelColors.AccentSoft, PicxelColors.Accent)),
                                    CircleShape,
                                ),
                        )
                    }
                    Spacer(Modifier.width(9.dp))
                    Text(
                        "Picxel",
                        fontSize = 25.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PicxelColors.TextPrimary,
                        letterSpacing = (-0.4).sp,
                    )
                    Spacer(Modifier.width(3.dp))
                    Box(
                        Modifier
                            .padding(bottom = 8.dp)
                            .size(7.dp)
                            .background(
                                Brush.linearGradient(listOf(PicxelColors.AccentSoft, PicxelColors.Accent)),
                                CircleShape,
                            ),
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = "Settings",
                            tint = PicxelColors.TextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                // hairline divider under the header (#27272A at low alpha)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(0.75.dp)
                        .background(Color(0x3D27272A)),
                )
            }

            // ------------------------------- hero action card
            Surface(
                onClick = { pick("editor") },
                shape = RoundedCornerShape(18.dp),
                color = PicxelColors.Panel,
                border = androidx.compose.foundation.BorderStroke(1.dp, GlassActiveBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(52.dp)
                            .background(
                                Brush.linearGradient(listOf(PicxelColors.AccentSoft, PicxelColors.Accent)),
                                RoundedCornerShape(16.dp),
                            ),
                    ) {
                        Icon(
                            PicxelIcons.PlusSquare,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Column {
                        Text(
                            "Start Editing",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PicxelColors.TextPrimary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Pick a photo and jump straight into the editor",
                            fontSize = 11.sp,
                            color = PicxelColors.TextSecondary,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Icon(
                        PicxelIcons.ArrowNext,
                        contentDescription = null,
                        tint = PicxelColors.AccentSoft,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // ------------------------------- quick shortcuts (2 x 3 grid)
            Spacer(Modifier.height(20.dp))
            Text(
                "Quick Actions",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = PicxelColors.TextSecondary,
            )
            Spacer(Modifier.height(10.dp))
            HOME_TILES.chunked(3).forEach { rowTiles ->
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowTiles.forEach { tile ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = PicxelColors.Panel,
                            border = androidx.compose.foundation.BorderStroke(1.dp, PicxelColors.Divider),
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .clickable {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        when (tile.id) {
                                            "collage" -> onOpenCollage()
                                            "blank" -> showBlankDialog = true
                                            else -> pick(tile.id)
                                        }
                                    }
                                    .padding(vertical = 16.dp, horizontal = 4.dp),
                            ) {
                                Icon(
                                    tile.icon,
                                    contentDescription = tile.label,
                                    tint = PicxelColors.TextPrimary,
                                    modifier = Modifier.size(26.dp),
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    tile.label,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = PicxelColors.TextSecondary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // ------------------------------- recent drafts / history row
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Recent Projects",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PicxelColors.TextSecondary,
                )
                Spacer(Modifier.weight(1f))
                if (drafts.isNotEmpty()) {
                    Text(
                        "Tap to resume",
                        fontSize = 10.sp,
                        color = PicxelColors.TextSecondary,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            if (drafts.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = PicxelColors.Panel,
                    border = androidx.compose.foundation.BorderStroke(1.dp, PicxelColors.Divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Your recent edits will appear here",
                            fontSize = 11.sp,
                            color = PicxelColors.TextSecondary,
                        )
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    drafts.forEach { draft ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = PicxelColors.Panel,
                            border = androidx.compose.foundation.BorderStroke(1.dp, PicxelColors.Divider),
                            modifier = Modifier.size(width = 96.dp, height = 96.dp),
                        ) {
                            DraftThumb(draft) {
                                if (DraftStore.openInEditor(draft)) onOpenEditor()
                            }
                        }
                    }
                }
            }

            // ------------------------------- full gallery entry point
            Spacer(Modifier.height(16.dp))
            Surface(
                onClick = onOpenGallery,
                shape = RoundedCornerShape(14.dp),
                color = PicxelColors.Panel,
                border = androidx.compose.foundation.BorderStroke(1.dp, PicxelColors.Divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        PicxelIcons.Tools,
                        contentDescription = null,
                        tint = PicxelColors.TextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        "Browse full Gallery",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = PicxelColors.TextPrimary,
                    )
                    Spacer(Modifier.weight(1f))
                    Icon(
                        PicxelIcons.ArrowNext,
                        contentDescription = null,
                        tint = PicxelColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (showBlankDialog) {
        BlankCanvasDialog(
            onDismiss = { showBlankDialog = false },
            onCreate = { bmp ->
                showBlankDialog = false
                PendingImage.uri = null
                PendingImage.bitmap = bmp
                PendingImage.target = null
                onOpenEditor()
            },
        )
    }
}

@Composable
private fun DraftThumb(draft: Draft, onClick: () -> Unit) {
    val context = LocalContext.current
    val bmp = remember(draft.file.absolutePath) {
        runCatching {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(draft.file.absolutePath, opts)
            val sample = maxOf(
                1,
                maxOf(opts.outWidth, opts.outHeight) / 384,
            )
            val o2 = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            android.graphics.BitmapFactory.decodeFile(draft.file.absolutePath, o2)
        }.getOrNull()
    }
    Box(
        Modifier
            .fillMaxSize()
            .clickable { onClick() },
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Resume recent edit",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize().background(PicxelColors.PanelRaised))
        }
    }
}

/** Blank-canvas creation dialog: presets / custom size + background color. */
@Composable
private fun BlankCanvasDialog(
    onDismiss: () -> Unit,
    onCreate: (Bitmap) -> Unit,
) {
    var preset by remember { mutableStateOf("1:1") }
    var bg by remember { mutableStateOf("#FFFFFF") }
    var customW by remember { mutableStateOf("1080") }
    var customH by remember { mutableStateOf("1080") }
    val invalidSize = runCatching {
        customW.toInt() !in 16..4096 || customH.toInt() !in 16..4096
    }.getOrDefault(true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Blank Canvas", color = PicxelColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Size", color = PicxelColors.TextSecondary, fontSize = 11.sp)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("1:1", "4:5", "9:16", "16:9", "Custom").forEach { p ->
                        FilterChip(
                            selected = preset == p,
                            onClick = { preset = p },
                            label = { Text(p, fontSize = 11.sp) },
                        )
                    }
                }
                if (preset == "Custom") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = customW,
                            onValueChange = { customW = it.filter { c -> c.isDigit() }.take(4) },
                            label = { Text("Width") },
                            singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PicxelColors.Accent,
                                unfocusedBorderColor = PicxelColors.Divider,
                                focusedTextColor = PicxelColors.TextPrimary,
                                unfocusedTextColor = PicxelColors.TextPrimary,
                                cursorColor = PicxelColors.Accent,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = customH,
                            onValueChange = { customH = it.filter { c -> c.isDigit() }.take(4) },
                            label = { Text("Height") },
                            singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PicxelColors.Accent,
                                unfocusedBorderColor = PicxelColors.Divider,
                                focusedTextColor = PicxelColors.TextPrimary,
                                unfocusedTextColor = PicxelColors.TextPrimary,
                                cursorColor = PicxelColors.Accent,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (invalidSize) {
                        Text(
                            "Enter a size between 16 and 4096 px",
                            color = PicxelColors.Danger,
                            fontSize = 10.sp,
                        )
                    }
                }
                Text("Background", color = PicxelColors.TextSecondary, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "#FFFFFF" to "White",
                        "#0A0A0C" to "Black",
                        "#38BDF8" to "Ice Blue",
                        "TRANSPARENT" to "Transparent",
                    ).forEach { (hex, label) ->
                        FilterChip(
                            selected = bg == hex,
                            onClick = { bg = hex },
                            label = { Text(label, fontSize = 10.sp) },
                        )
                    }
                }
            }
        },
        containerColor = PicxelColors.Panel,
        confirmButton = {
            TextButton(
                enabled = if (preset == "Custom") !invalidSize else true,
                onClick = {
                    val w: Int
                    val h: Int
                    if (preset == "Custom") {
                        w = customW.toInt().coerceIn(16, 4096)
                        h = customH.toInt().coerceIn(16, 4096)
                    } else {
                        // fit inside 2048px on the long side
                        val long = 2048
                        val r = when (preset) {
                            "1:1" -> 1f
                            "4:5" -> 4f / 5f
                            "9:16" -> 9f / 16f
                            else -> 16f / 9f
                        }
                        w = if (r >= 1f) long else (long * r).toInt()
                        h = if (r >= 1f) (long / r).toInt() else long
                    }
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    if (bg != "TRANSPARENT") {
                        bmp.eraseColor(android.graphics.Color.parseColor(bg))
                    }
                    onCreate(bmp)
                },
            ) { Text("Create", color = PicxelColors.Accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = PicxelColors.TextSecondary) }
        },
    )
}
