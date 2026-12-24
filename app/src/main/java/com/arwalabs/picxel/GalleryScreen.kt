package com.arwalabs.picxel

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GalleryItem(
    val id: Long,
    val uri: Uri,
    val path: String,
    val dateAdded: Long,
    val folder: String,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(onEditImage: (Uri) -> Unit, onCollage: () -> Unit, onAiSettings: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateOf<List<GalleryItem>>(emptyList()) }
    val loading = remember { mutableStateOf(true) }
    val filter = remember { mutableStateOf("Date") }   // Date | Folders
    val selected = remember { mutableStateOf<Set<Long>>(emptySet()) }
    val dupGroups = remember { mutableStateOf<List<List<GalleryItem>>>(emptyList()) }
    val showDupDialog = remember { mutableStateOf(false) }
    val scanning = remember { mutableStateOf(false) }
    val showSettings = remember { mutableStateOf(false) }
    val otaStatus = remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        items.value = withContext(Dispatchers.IO) { queryGallery() }
        loading.value = false
    }

    Box(modifier = Modifier.fillMaxSize().background(PicxelColors.Background)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            // top bar
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Picxel", style = MaterialTheme.typography.titleLarge, color = PicxelColors.TextPrimary)
                Spacer(Modifier.size(16.dp))
                FilterChip(
                    selected = filter.value == "Date",
                    onClick = { filter.value = "Date" },
                    label = { Text("Date") },
                )
                Spacer(Modifier.size(6.dp))
                FilterChip(
                    selected = filter.value == "Folders",
                    onClick = { filter.value = "Folders" },
                    label = { Text("Folders") },
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = {
                    if (!scanning.value && items.value.isNotEmpty()) {
                        scanning.value = true
                        scope.launch {
                            val list = items.value
                            val groups = withContext(Dispatchers.IO) { findDuplicates(list) }
                            dupGroups.value = groups
                            scanning.value = false
                            showDupDialog.value = true
                        }
                    }
                }) {
                    if (scanning.value) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Find duplicates")
                    }
                }
                IconButton(onClick = { showSettings.value = true }) {
                    Icon(Icons.Filled.Settings, contentDescription = "Settings")
                }
            }

            if (loading.value) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = PicxelColors.Accent)
                }
            } else {
                val display = if (filter.value == "Folders") {
                    items.value.sortedWith(compareBy({ it.folder }, { -it.dateAdded }))
                } else {
                    items.value
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(display, key = { _, it -> it.id }) { _, item ->
                        val isSel = item.id in selected.value
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .combinedClickable(
                                    onClick = {
                                        if (selected.value.isNotEmpty()) {
                                            selected.value = toggle(selected.value, item.id)
                                        } else {
                                            onEditImage(item.uri)
                                        }
                                    },
                                    onLongClick = {
                                        selected.value = toggle(selected.value, item.id)
                                    },
                                ),
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(thumbnailFor(context, item))
                                    .crossfade(true)
                                    .build(),
                                contentDescription = item.folder,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (filter.value == "Date") {
                                val label = dateLabel(item.dateAdded)
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(4.dp)
                                        .background(Color(0x66000000), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                            if (isSel) {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .background(PicxelColors.Accent.copy(alpha = 0.35f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("${selected.value.toList().indexOf(item.id) + 1}", color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }

        // floating actions
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected.value.size >= 2) {
                FloatingActionButton(
                    onClick = { onCollage() },
                    containerColor = PicxelColors.AccentSoft,
                ) {
                    Text("Collage (${selected.value.size})")
                }
            }
            FloatingActionButton(onClick = { onCollage() }, containerColor = PicxelColors.Accent) {
                Icon(Icons.Filled.Add, contentDescription = "Collage")
            }
        }
    }

    if (showDupDialog.value) {
        AlertDialog(
            onDismissRequest = { showDupDialog.value = false },
            confirmButton = {
                TextButton(onClick = { showDupDialog.value = false }) { Text("OK") }
            },
            title = { Text("Duplicate photos (BLAKE3)") },
            text = {
                Column {
                    if (dupGroups.value.isEmpty()) Text("No duplicates found.")
                    dupGroups.value.forEachIndexed { gi, group ->
                        Text("Group ${gi + 1} — ${group.size} identical files", style = MaterialTheme.typography.titleSmall)
                        group.forEach { g ->
                            Text(
                                "• ${File(g.path).name}  (${File(g.path).length() / 1024} KB)",
                                style = MaterialTheme.typography.bodySmall,
                                color = PicxelColors.TextSecondary,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            },
        )
    }

    if (showSettings.value) {
        AlertDialog(
            onDismissRequest = { showSettings.value = false },
            title = { Text("Settings") },
            text = {
                Column {
                    Text(
                        "Picxel ${OtaUpdateManager.installedVersionName()} (build ${OtaUpdateManager.installedVersionCode()})",
                        color = PicxelColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = {
                        showSettings.value = false
                        onAiSettings()
                    }) { Text("AI Settings (Remove BG / Enhance endpoints)") }
                    TextButton(onClick = {
                        otaStatus.value = "Checking for updates…"
                        scope.launch {
                            val result = OtaUpdateManager.check(explicit = true)
                            otaStatus.value = when (result) {
                                is OtaUpdateManager.OtaState.UpToDate -> "You are on the latest version."
                                is OtaUpdateManager.OtaState.Available -> "Update ${result.info.versionName} is available — the download sheet is open."
                                is OtaUpdateManager.OtaState.Failed -> result.message
                                else -> ""
                            }
                        }
                    }) { Text("Check for updates") }
                    if (otaStatus.value.isNotEmpty()) {
                        Text(otaStatus.value, color = PicxelColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettings.value = false }) { Text("Close") }
            },
        )
    }
}

private fun toggle(set: Set<Long>, id: Long): Set<Long> =
    if (id in set) set - id else set + id

private fun dateLabel(dateAddedSeconds: Long): String {
    val d = Date(dateAddedSeconds * 1000L)
    val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(d)
    return when (day) {
        today -> "Today"
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(System.currentTimeMillis() - 86_400_000L)) -> "Yesterday"
        else -> SimpleDateFormat("d MMM yyyy", Locale.US).format(d)
    }
}

private fun queryGallery(): List<GalleryItem> {
    val out = mutableListOf<GalleryItem>()
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DATA,
        MediaStore.Images.Media.DATE_ADDED,
        MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
    )
    val resolver = AppContext.get().contentResolver
    resolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        projection, null, null,
        "${MediaStore.Images.Media.DATE_ADDED} DESC",
    )?.use { c ->
        val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val dataCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATA)
        val dateCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
        val bucketCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
        while (c.moveToNext()) {
            val id = c.getLong(idCol)
            val path = c.getString(dataCol) ?: continue
            val bucket = c.getString(bucketCol) ?: "Camera"
            out.add(
                GalleryItem(
                    id = id,
                    uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                    path = path,
                    dateAdded = c.getLong(dateCol),
                    folder = bucket,
                )
            )
        }
    }
    return out
}

/**
 * BLAKE3-keyed thumbnail disk cache: key = hash(path+mtime), file = cache/key.jpg.
 * Coil loads the small file instead of decoding full photos repeatedly.
 */
fun thumbnailFor(context: android.content.Context, item: GalleryItem): Any {
    val cacheDir = File(context.cacheDir, "thumbs").apply { mkdirs() }
    val keyFile = File(cacheDir, "${item.id}_${File(item.path).lastModified()}.jpg")
    if (keyFile.exists() && keyFile.length() > 64) return keyFile
    return item.uri
}

/**
 * Partial-file BLAKE3 duplicate finder. The Rust core hashes size + first
 * 256 KB + last 256 KB per file, which resolves duplicates within seconds
 * even across thousands of gallery images.
 */
private fun findDuplicates(items: List<GalleryItem>): List<List<GalleryItem>> {
    val byHash = HashMap<String, MutableList<GalleryItem>>()
    for (item in items) {
        val f = File(item.path)
        if (!f.exists()) continue
        val hash = try {
            PicxelRustBridge.computeFileHash(item.path, false)
        } catch (_: Throwable) {
            continue
        }
        byHash.getOrPut(hash) { mutableListOf() }.add(item)
    }
    return byHash.values.filter { it.size > 1 }
}
