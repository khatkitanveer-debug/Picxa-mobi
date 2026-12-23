package com.arwalabs.picxel

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Effects tab: iOS-style glass category pills + live preview thumbnail strip
 * (each thumbnail is rendered through the same Rust engine on a small proxy
 * of the photo) + strength / fade / blend sliders. Tapping an effect previews
 * it live; Apply commits it to the edit graph.
 *
 * Crash-safety contract: every native call is wrapped, thumbnails render
 * sequentially (bounded) on Dispatchers.Default from a tiny ~140px seed, and
 * quick tab switches cancel cleanly through isActive checks — a failure can
 * never bubble out of a LaunchedEffect and kill the process.
 */
@Composable
fun EffectsPanel(vm: EditorViewModel) {
    val categories = listOf("SIMPLE", "FX", "B&W", "BLUR", "COLORS")
    val category = remember { mutableStateOf("SIMPLE") }
    val selected = remember { mutableStateOf("none") }
    // EditOp.Effect takes Int strength/fade/blend, so keep them as Int states
    // and convert only at the SliderRow boundary (which works in Float).
    val strength = remember { mutableIntStateOf(80) }
    val fade = remember { mutableIntStateOf(0) }
    val blend = remember { mutableIntStateOf(0) }

    val thumbs = remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    val thumbSeed = remember { mutableStateOf<Bitmap?>(null) }

    // Build a ~140px seed thumbnail from the proxy. Fully guarded: any
    // failure (recycled proxy after undo, OOM on a low-RAM device, native
    // error) falls back to a framework downscale or leaves placeholders.
    LaunchedEffect(vm.preview.value) {
        val p = vm.proxy.value ?: return@LaunchedEffect
        if (p.isRecycled || p.width <= 0 || p.height <= 0) return@LaunchedEffect
        val long = maxOf(p.width, p.height)
        val s = 140f / long
        val w = (p.width * s).toInt().coerceAtLeast(1)
        val h = (p.height * s).toInt().coerceAtLeast(1)
        val seed = withContext(Dispatchers.Default) {
            try {
                PicxelRustBridge.rgbaBytesToBitmap(
                    PicxelRustBridge.resizeImage(p.toRgbaBytes(), p.width, p.height, w, h),
                    w, h,
                )
            } catch (t: Throwable) {
                Log.w("PicxelEffects", "seed resize failed; using framework downscale", t)
                try {
                    Bitmap.createScaledBitmap(p, w, h, true)
                } catch (_: Throwable) {
                    null
                }
            }
        }
        if (isActive) thumbSeed.value = seed
    }

    // Render thumbnails for the current category: sequential and bounded on
    // Dispatchers.Default, one small effect at a time, each in its own
    // try/catch with an isActive bail-out for quick tab switches.
    LaunchedEffect(category.value, thumbSeed.value) {
        val seed = thumbSeed.value ?: return@LaunchedEffect
        if (seed.isRecycled) return@LaunchedEffect
        val ids = effectsFor(category.value)
        val out = withContext(Dispatchers.Default) {
            val map = mutableMapOf<String, Bitmap>()
            val bytes = try {
                seed.toRgbaBytes()
            } catch (t: Throwable) {
                Log.w("PicxelEffects", "seed pixel read failed", t)
                null
            }
            if (bytes != null && bytes.size == seed.width * seed.height * 4) {
                for (id in ids) {
                    if (!isActive) break
                    map[id] = try {
                        val applied = PicxelRustBridge.applyEffect(
                            bytes, seed.width, seed.height, id, 85, 0, 0, 20f,
                        )
                        PicxelRustBridge.rgbaBytesToBitmap(applied, seed.width, seed.height)
                    } catch (_: Throwable) {
                        seed // graceful placeholder: show the un-filtered seed
                    }
                }
            }
            map.toMap()
        }
        if (isActive) thumbs.value = out
    }

    // live preview the selected effect on the real proxy
    LaunchedEffect(selected.value, strength.value, fade.value, blend.value) {
        if (selected.value == "none") {
            vm.setPreviewOp(null)
        } else {
            vm.setPreviewOp(
                EditOp.Effect(selected.value, strength.value, fade.value, blend.value, 20f),
            )
        }
    }
    DisposableEffect(Unit) {
        onDispose { vm.setPreviewOp(null) }
    }

    Column(Modifier.padding(12.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categories.forEach { c ->
                GlassCategoryPill(
                    label = c,
                    selected = category.value == c,
                    onClick = { category.value = c },
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(effectsFor(category.value)) { id ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable { selected.value = id },
                ) {
                    EffectThumb(id = id, bitmap = thumbs.value[id], selected = selected.value == id)
                    Text(
                        effectLabel(id),
                        fontSize = 10.sp,
                        color = if (selected.value == id) PicxelColors.Accent else PicxelColors.TextSecondary,
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        if (selected.value != "none") {
            SliderRow("Strength", strength.value.toFloat(), 10f..100f, valueText = "${strength.value}%") {
                strength.value = it.toInt()
            }
            SliderRow("Fade (mix with original)", fade.value.toFloat(), 0f..100f, valueText = "${fade.value}%") {
                fade.value = it.toInt()
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Normal", "Multiply", "Screen", "Overlay", "Soft Light").forEachIndexed { i, name ->
                    FilterChip(
                        selected = blend.value == i,
                        onClick = { blend.value = i },
                        label = { Text(name, fontSize = 11.sp) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            ActionButton("Apply effect") {
                vm.commit(EditOp.Effect(selected.value, strength.value, fade.value, blend.value, 20f))
                vm.setPreviewOp(null)
                selected.value = "none"
            }
        } else {
            Text("Tap a thumbnail to preview it live, then Apply.", color = PicxelColors.TextSecondary, fontSize = 11.sp)
        }
    }
}

/** iOS-style glass category pill with an animated accent border when active. */
@Composable
private fun GlassCategoryPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(
        targetValue = if (selected) GlassActiveTint else GlassSurfaceColor,
        label = "pillBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) GlassActiveBorder else GlassBorderColor,
        label = "pillBorder",
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) PicxelColors.TextPrimary else PicxelColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/** 64dp live-preview thumbnail with iOS-rounded corners and a glowing
 *  accent border while selected (placeholder glass card while rendering). */
@Composable
private fun EffectThumb(id: String, bitmap: Bitmap?, selected: Boolean) {
    val shape = RoundedCornerShape(16.dp)
    val borderColor = if (selected) PicxelColors.Accent else GlassBorderColor
    val borderWidth = if (selected) 2.dp else 1.dp
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = effectLabel(id),
            modifier = Modifier
                .size(64.dp)
                .border(width = borderWidth, color = borderColor, shape = shape)
                .clip(shape)
                .background(PicxelColors.PanelRaised, shape),
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(64.dp)
                .border(width = borderWidth, color = borderColor, shape = shape)
                .background(GlassSurfaceColor, shape),
        ) {
            Text(
                effectLabel(id).take(2).uppercase(),
                fontSize = 10.sp,
                color = PicxelColors.TextSecondary,
            )
        }
    }
}

data class EffectDef(val id: String, val label: String, val category: String)

val EFFECTS = listOf(
    EffectDef("none", "None", "SIMPLE"),
    EffectDef("sharpen", "Sharpen", "SIMPLE"),
    EffectDef("soft_focus", "Soft Focus", "SIMPLE"),
    EffectDef("grain", "Grain", "SIMPLE"),
    EffectDef("sepia", "Sepia", "SIMPLE"),
    EffectDef("bw", "B&W", "SIMPLE"),
    EffectDef("hdr_one", "HDR-ish", "FX"),
    EffectDef("lucky", "I'm Feeling Lucky", "FX"),
    EffectDef("glow", "Glow", "FX"),
    EffectDef("emboss", "Emboss", "FX"),
    EffectDef("edges", "Edges", "FX"),
    EffectDef("cinematic1", "Cinematic 1", "FX"),
    EffectDef("cinematic2", "Cinematic 2", "FX"),
    EffectDef("film2", "Film 2", "FX"),
    EffectDef("cross_process", "Cross Process", "FX"),
    EffectDef("bw", "Mono", "B&W"),
    EffectDef("bw_red", "Red Filter", "B&W"),
    EffectDef("bw_soft", "Soft Mono", "B&W"),
    EffectDef("bw_hicon", "High Contrast", "B&W"),
    EffectDef("blur_gaussian", "Gaussian", "BLUR"),
    EffectDef("blur_motion", "Motion", "BLUR"),
    EffectDef("blur_radial", "Radial", "BLUR"),
    EffectDef("vignette_fx", "Vignette", "COLORS"),
    EffectDef("warmify", "Warmify", "COLORS"),
    EffectDef("vibrance", "Vibrance", "COLORS"),
    EffectDef("cinematic1", "Teal & Orange", "COLORS"),
    EffectDef("film2", "Vintage Fade", "COLORS"),
)

fun effectsFor(category: String): List<String> =
    EFFECTS.filter { it.category == category }.map { it.id }.distinct()

fun effectLabel(id: String): String = EFFECTS.firstOrNull { it.id == id }?.label ?: id
