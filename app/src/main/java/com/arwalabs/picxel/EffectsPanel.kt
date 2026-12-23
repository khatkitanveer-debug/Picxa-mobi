package com.arwalabs.picxel

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Picsart Pro Effects sheet:
 *  - Persistent offline Favorites tab (stores full preset recipes)
 *  - 68+ built-in studio presets across 7 curated categories
 *  - Live online Trending feed (GitHub raw JSON cached offline in filesDir)
 *  - Corner heart toggle on every thumbnail
 *  - Inline Intensity, Opacity/Fade, and Blend mode controls
 */
@Composable
fun EffectsPanel(vm: EditorViewModel) {
    val scope = rememberCoroutineScope()
    val repo = remember { EffectsRepository(AppContext.get()) }
    var favorites by remember { mutableStateOf(repo.loadFavorites()) }
    var remotePresets by remember { mutableStateOf(repo.loadCachedRemote()) }
    var syncing by remember { mutableStateOf(false) }
    var syncHint by remember { mutableStateOf("") }

    var category by remember { mutableStateOf("Trending") }
    var selectedPreset by remember { mutableStateOf<EffectPreset?>(null) }
    val strength = remember { mutableIntStateOf(85) }
    val fade = remember { mutableIntStateOf(0) }
    val blend = remember { mutableIntStateOf(0) }

    val thumbs = remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    val thumbSeed = remember { mutableStateOf<Bitmap?>(null) }

    // Fetch live online trending catalog quietly on open
    fun syncRemoteFeed(manual: Boolean = false) {
        if (syncing) return
        syncing = true
        scope.launch {
            val res = repo.fetchRemoteCatalog()
            syncing = false
            res.onSuccess { list ->
                if (list.isNotEmpty()) {
                    remotePresets = list
                    if (manual) syncHint = "Synced ${list.size} online presets"
                }
            }.onFailure {
                if (manual) syncHint = "Offline — using saved & built-in presets"
            }
        }
    }

    LaunchedEffect(Unit) { syncRemoteFeed(manual = false) }

    val mergedPresets = remember(remotePresets) {
        val byId = LinkedHashMap<String, EffectPreset>()
        BUILTIN_EFFECT_PRESETS.forEach { byId[it.id] = it }
        remotePresets.forEach { byId[it.id] = it }
        byId.values.toList()
    }

    val visiblePresets = remember(category, favorites, mergedPresets) {
        if (category == "Favorites") {
            favorites
        } else {
            val list = mergedPresets.filter { it.category.equals(category, ignoreCase = true) }
            // Put remote "HOT"/"NEW" trending items right after Original
            val original = list.filter { it.id == "none" }
            val remote = list.filter { it.isRemote && it.id != "none" }
            val local = list.filter { !it.isRemote && it.id != "none" }
            original + remote + local
        }
    }

    // Build a small ~128px seed thumbnail from the current working proxy
    LaunchedEffect(vm.proxy.value) {
        val p = vm.proxy.value ?: return@LaunchedEffect
        if (p.isRecycled || p.width <= 0 || p.height <= 0) return@LaunchedEffect
        val longSide = maxOf(p.width, p.height)
        val s = (128f / longSide).coerceAtMost(1f)
        val w = (p.width * s).toInt().coerceAtLeast(16)
        val h = (p.height * s).toInt().coerceAtLeast(16)
        val seed = withContext(Dispatchers.Default) {
            runCatching { Bitmap.createScaledBitmap(p, w, h, true) }.getOrNull()
        }
        if (isActive) thumbSeed.value = seed
    }

    // Render live filtered thumbnails for the visible category
    LaunchedEffect(category, visiblePresets, thumbSeed.value) {
        val seed = thumbSeed.value ?: return@LaunchedEffect
        if (seed.isRecycled) return@LaunchedEffect
        val out = withContext(Dispatchers.Default) {
            val map = mutableMapOf<String, Bitmap>()
            for (preset in visiblePresets) {
                if (!isActive) break
                map[preset.id] = try {
                    if (preset.id == "none") seed
                    else PresetRenderer.applyPreset(seed, preset, strength = 85, fade = 0, blend = 0)
                } catch (t: Throwable) {
                    Log.w("PicxelEffects", "thumb failed for ${preset.id}", t)
                    seed
                }
            }
            map.toMap()
        }
        if (isActive) thumbs.value = out
    }

    // Live preview on the canvas
    LaunchedEffect(selectedPreset, strength.intValue, fade.intValue, blend.intValue) {
        val p = selectedPreset
        if (p == null || p.id == "none") {
            vm.setPreviewOp(null)
        } else {
            vm.setPreviewOp(
                EditOp.Preset(p.toJsonString(), strength.intValue, fade.intValue, blend.intValue),
            )
        }
    }
    DisposableEffect(Unit) {
        onDispose { vm.setPreviewOp(null) }
    }

    Surface(
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = PicxelColors.Panel,
        border = BorderStroke(1.dp, PicxelColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 10.dp),
        ) {
            // Category strip + online refresh icon
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 12.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EFFECT_CATEGORIES.forEach { cat ->
                        val active = category == cat
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { category = cat }
                                .padding(vertical = 4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (cat == "Favorites") {
                                    Icon(
                                        if (active || favorites.isNotEmpty()) PicxelIcons.HeartFilled else PicxelIcons.HeartOutline,
                                        contentDescription = "Favorites",
                                        tint = if (active) PicxelColors.Accent else PicxelColors.TextSecondary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                                Text(
                                    text = if (cat == "Favorites" && favorites.isNotEmpty()) "Favorites (${favorites.size})" else cat,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) PicxelColors.TextPrimary else PicxelColors.TextSecondary,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .width(20.dp)
                                    .height(2.dp)
                                    .background(
                                        if (active) Brush.horizontalGradient(listOf(PicxelColors.Accent, PicxelColors.AccentSoft))
                                        else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)),
                                        RoundedCornerShape(1.dp),
                                    ),
                            )
                        }
                    }
                }
                IconButton(
                    onClick = { syncRemoteFeed(manual = true) },
                    enabled = !syncing,
                ) {
                    if (syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 1.75.dp,
                            color = PicxelColors.AccentSoft,
                        )
                    } else {
                        Icon(
                            PicxelIcons.Refresh,
                            contentDescription = "Sync online trending effects",
                            tint = PicxelColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            if (syncHint.isNotEmpty()) {
                Text(
                    syncHint,
                    color = PicxelColors.TextSecondary,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
            }

            Spacer(Modifier.height(4.dp))

            // Thumbnails strip
            if (visiblePresets.isEmpty() && category == "Favorites") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(86.dp)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Tap the heart on any effect to save it here for instant offline use.",
                        color = PicxelColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(visiblePresets, key = { it.id }) { preset ->
                        val isFav = favorites.any { it.id == preset.id }
                        val isSelected = selectedPreset?.id == preset.id
                        EffectPresetCard(
                            preset = preset,
                            bitmap = thumbs.value[preset.id],
                            selected = isSelected,
                            favorite = isFav,
                            onSelect = {
                                if (preset.id == "none") {
                                    selectedPreset = null
                                    vm.setPreviewOp(null)
                                } else {
                                    selectedPreset = preset
                                }
                            },
                            onToggleFavorite = {
                                favorites = repo.toggleFavorite(favorites, preset)
                            },
                        )
                    }
                }
            }

            // Inline Intensity / Opacity / Blend controls
            val active = selectedPreset
            if (active != null && active.id != "none") {
                Spacer(Modifier.height(8.dp))
                Column(Modifier.padding(horizontal = 12.dp)) {
                    CompactEffectSlider(
                        label = "Intensity",
                        value = strength.intValue.toFloat(),
                        range = 10f..100f,
                        valueText = "${strength.intValue}%",
                        onChange = { strength.intValue = it.toInt() },
                    )
                    CompactEffectSlider(
                        label = "Opacity / Fade",
                        value = fade.intValue.toFloat(),
                        range = 0f..100f,
                        valueText = "${100 - fade.intValue}%",
                        onChange = { fade.intValue = it.toInt() },
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("Normal", "Multiply", "Screen", "Overlay", "Soft Light").forEachIndexed { idx, name ->
                                val selected = blend.intValue == idx
                                Surface(
                                    onClick = { blend.intValue = idx },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) PicxelColors.Accent.copy(alpha = 0.2f) else PicxelColors.PanelRaised,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) PicxelColors.Accent else PicxelColors.Divider,
                                    ),
                                ) {
                                    Text(
                                        name,
                                        fontSize = 11.sp,
                                        color = if (selected) PicxelColors.TextPrimary else PicxelColors.TextSecondary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = {
                                vm.commit(
                                    EditOp.Preset(active.toJsonString(), strength.intValue, fade.intValue, blend.intValue),
                                )
                                vm.setPreviewOp(null)
                                selectedPreset = null
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = PicxelColors.Accent,
                        ) {
                            Text(
                                "Apply",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EffectPresetCard(
    preset: EffectPreset,
    bitmap: Bitmap?,
    selected: Boolean,
    favorite: Boolean,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val borderColor = if (selected) PicxelColors.Accent else PicxelColors.Divider
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(72.dp)
            .clickable { onSelect() },
    ) {
        Box(modifier = Modifier.size(68.dp)) {
            if (bitmap != null && !bitmap.isRecycled) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = preset.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(68.dp)
                        .clip(shape)
                        .border(if (selected) 2.dp else 1.dp, borderColor, shape)
                        .background(PicxelColors.PanelRaised, shape),
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(68.dp)
                        .clip(shape)
                        .border(if (selected) 2.dp else 1.dp, borderColor, shape)
                        .background(PicxelColors.PanelRaised, shape),
                ) {
                    Text(
                        preset.name.take(2).uppercase(),
                        fontSize = 11.sp,
                        color = PicxelColors.TextSecondary,
                    )
                }
            }

            // Optional HOT / NEW pill on top-left
            if (preset.badge.isNotBlank() && preset.id != "none") {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(
                            if (preset.badge == "HOT") PicxelColors.Accent else PicxelColors.AiPurple,
                            RoundedCornerShape(4.dp),
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(
                        preset.badge,
                        color = Color.White,
                        fontSize = 7.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Corner heart toggle (48dp-safe touch target with crisp inner badge)
            if (preset.id != "none") {
                Box(
                    contentAlignment = Alignment.TopEnd,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .minimumInteractiveComponentSize()
                        .clickable { onToggleFavorite() }
                        .padding(4.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(22.dp)
                            .background(Color(0x990D0D0F), CircleShape),
                    ) {
                        Icon(
                            if (favorite) PicxelIcons.HeartFilled else PicxelIcons.HeartOutline,
                            contentDescription = if (favorite) "Remove ${preset.name} from favorites" else "Save ${preset.name} to favorites",
                            tint = if (favorite) PicxelColors.Accent else Color.White,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            preset.name,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) PicxelColors.TextPrimary else PicxelColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompactEffectSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = PicxelColors.TextSecondary, fontSize = 11.sp)
            Text(valueText, color = PicxelColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = value,
            valueRange = range,
            onValueChange = onChange,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = PicxelColors.Accent,
                inactiveTrackColor = PicxelColors.Divider,
            ),
            modifier = Modifier.height(28.dp),
        )
    }
}
