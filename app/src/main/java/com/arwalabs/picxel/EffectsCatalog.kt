package com.arwalabs.picxel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Parametric effect recipe used by both built-in studio presets (68+) and the
 * live online trending feed (catalog/effects_catalog.json). Stored verbatim
 * when a user pins a favorite so every favorite works permanently offline.
 */
data class EffectPreset(
    val id: String,
    val name: String,
    val category: String,
    val badge: String = "",
    val baseEffect: String = "none",
    val exposure: Float = 0f,     // -100..100
    val brightness: Float = 0f,   // -100..100
    val contrast: Float = 0f,     // -100..100
    val saturation: Float = 0f,   // -100..100
    val warmth: Float = 0f,       // -100..100
    val tint: Float = 0f,         // -100..100
    val fade: Float = 0f,         // 0..100
    val vignette: Float = 0f,     // 0..100
    val grain: Float = 0f,        // 0..100
    val glow: Float = 0f,         // 0..100
    val blur: Float = 0f,         // 0..100
    val tintColor: String = "",   // optional #RRGGBB wash
    val tintAlpha: Float = 0f,    // 0..1
    val isRemote: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("category", category)
        put("badge", badge)
        put("baseEffect", baseEffect)
        put("exposure", exposure.toDouble())
        put("brightness", brightness.toDouble())
        put("contrast", contrast.toDouble())
        put("saturation", saturation.toDouble())
        put("warmth", warmth.toDouble())
        put("tint", tint.toDouble())
        put("fade", fade.toDouble())
        put("vignette", vignette.toDouble())
        put("grain", grain.toDouble())
        put("glow", glow.toDouble())
        put("blur", blur.toDouble())
        put("tintColor", tintColor)
        put("tintAlpha", tintAlpha.toDouble())
        put("isRemote", isRemote)
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        fun fromJson(obj: JSONObject, isRemoteDefault: Boolean = false): EffectPreset? {
            val id = obj.optString("id").trim()
            val name = obj.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) return null
            return EffectPreset(
                id = id,
                name = name,
                category = obj.optString("category", "Trending").ifBlank { "Trending" },
                badge = obj.optString("badge", ""),
                baseEffect = obj.optString("baseEffect", "none"),
                exposure = obj.optDouble("exposure", 0.0).toFloat(),
                brightness = obj.optDouble("brightness", 0.0).toFloat(),
                contrast = obj.optDouble("contrast", 0.0).toFloat(),
                saturation = obj.optDouble("saturation", 0.0).toFloat(),
                warmth = obj.optDouble("warmth", 0.0).toFloat(),
                tint = obj.optDouble("tint", 0.0).toFloat(),
                fade = obj.optDouble("fade", 0.0).toFloat(),
                vignette = obj.optDouble("vignette", 0.0).toFloat(),
                grain = obj.optDouble("grain", 0.0).toFloat(),
                glow = obj.optDouble("glow", 0.0).toFloat(),
                blur = obj.optDouble("blur", 0.0).toFloat(),
                tintColor = obj.optString("tintColor", ""),
                tintAlpha = obj.optDouble("tintAlpha", 0.0).toFloat().coerceIn(0f, 0.85f),
                isRemote = obj.optBoolean("isRemote", isRemoteDefault),
            )
        }

        fun fromJsonString(json: String): EffectPreset? = try {
            fromJson(JSONObject(json))
        } catch (_: Throwable) {
            null
        }
    }
}

val EFFECT_CATEGORIES = listOf(
    "Favorites",
    "AI Match",
    "SIMPLE",
    "FX",
    "B&W",
    "BLUR",
    "COLORS",
    "Trending",
)

/** 68 handcrafted built-in studio presets spanning every Picsart category. */
val BUILTIN_EFFECT_PRESETS: List<EffectPreset> = listOf(
    // ---- AI Match / Pro Grade (8 studio filmic grades, rendered by the
    //      Rust filmic engine — authentic tone curves, never over-saturated) ----
    EffectPreset("grade_portra400", "Portra 400", "AI Match", "PRO", baseEffect = "grade_portra400"),
    EffectPreset("grade_fuji400h", "Fuji 400H", "AI Match", "PRO", baseEffect = "grade_fuji400h"),
    EffectPreset("grade_cinestill800t", "CineStill 800T", "AI Match", "PRO", baseEffect = "grade_cinestill800t"),
    EffectPreset("grade_teal_orange", "Teal & Orange", "AI Match", "PRO", baseEffect = "grade_teal_orange"),
    EffectPreset("grade_rich_mono", "Rich Monochrome", "AI Match", "PRO", baseEffect = "grade_rich_mono"),
    EffectPreset("grade_editorial_soft", "Editorial Soft", "AI Match", "PRO", baseEffect = "grade_editorial_soft"),
    EffectPreset("grade_warm_golden", "Warm Golden", "AI Match", "PRO", baseEffect = "grade_warm_golden"),
    EffectPreset("grade_moody_urban", "Moody Urban", "AI Match", "PRO", baseEffect = "grade_moody_urban"),

    // ---- Trending (12) ----
    EffectPreset("none", "Original", "Trending"),
    EffectPreset("tr_cyberglow", "CyberGlow", "Trending", "HOT", contrast = 24f, saturation = 30f, warmth = -18f, tint = 32f, glow = 24f, vignette = 24f, tintColor = "#D946EF", tintAlpha = 0.14f),
    EffectPreset("tr_golden_hour", "Golden Hour", "Trending", "HOT", exposure = 10f, contrast = 14f, saturation = 20f, warmth = 40f, fade = 12f, glow = 20f, tintColor = "#F59E0B", tintAlpha = 0.14f),
    EffectPreset("tr_moody_teal", "Moody Teal", "Trending", contrast = 26f, saturation = -12f, warmth = -28f, tint = -8f, fade = 12f, vignette = 36f, grain = 16f, tintColor = "#0F766E", tintAlpha = 0.16f),
    EffectPreset("tr_clean_aesthetic", "Clean Aesthetic", "Trending", "NEW", exposure = 12f, brightness = 6f, contrast = 8f, saturation = -10f, warmth = 10f, fade = 16f, tintColor = "#F8FAFC", tintAlpha = 0.06f),
    EffectPreset("tr_soft_dream", "Soft Dream", "Trending", exposure = 10f, contrast = -6f, saturation = 10f, warmth = 14f, tint = 12f, fade = 18f, glow = 32f, blur = 10f, tintColor = "#FBCFE8", tintAlpha = 0.10f),
    EffectPreset("tr_retro_kodak", "Retro Kodak", "Trending", exposure = 6f, contrast = 16f, saturation = 10f, warmth = 24f, fade = 22f, vignette = 20f, grain = 26f, tintColor = "#F59E0B", tintAlpha = 0.10f),
    EffectPreset("tr_neon_night", "Neon Night", "Trending", "HOT", exposure = -6f, contrast = 32f, saturation = 38f, warmth = -24f, tint = 36f, vignette = 30f, glow = 22f, tintColor = "#EC4899", tintAlpha = 0.16f),
    EffectPreset("tr_editorial_bw", "Editorial BW", "Trending", contrast = 32f, saturation = -100f, fade = 10f, vignette = 24f, grain = 18f),
    EffectPreset("tr_warm_mocha", "Warm Mocha", "Trending", exposure = 4f, contrast = 12f, saturation = -18f, warmth = 28f, fade = 24f, vignette = 18f, tintColor = "#92400E", tintAlpha = 0.13f),
    EffectPreset("tr_velvet_film", "Velvet Film", "Trending", exposure = -2f, contrast = 18f, saturation = -6f, warmth = 10f, tint = 16f, fade = 22f, grain = 24f, vignette = 28f, tintColor = "#7E22CE", tintAlpha = 0.12f),
    EffectPreset("tr_crisp_studio", "Crisp Studio", "Trending", exposure = 6f, contrast = 24f, saturation = 14f, warmth = 4f, vignette = 12f),

    // ---- FX (12) ----
    EffectPreset("fx_hdr_pop", "HDR Pop", "FX", baseEffect = "hdr_one", exposure = 4f, contrast = 34f, saturation = 24f, vignette = 14f),
    EffectPreset("fx_lucky", "Auto Magic", "FX", baseEffect = "lucky", exposure = 8f, contrast = 18f, saturation = 18f, warmth = 8f),
    EffectPreset("fx_glow_aura", "Glow Aura", "FX", baseEffect = "glow", exposure = 10f, contrast = 8f, saturation = 14f, glow = 40f),
    EffectPreset("fx_cinematic_1", "Cinematic I", "FX", baseEffect = "cinematic1", contrast = 24f, saturation = 12f, warmth = -18f, vignette = 28f, tintColor = "#0284C7", tintAlpha = 0.12f),
    EffectPreset("fx_cinematic_2", "Cinematic II", "FX", baseEffect = "cinematic2", exposure = -4f, contrast = 28f, saturation = -6f, warmth = 16f, fade = 14f, vignette = 34f, tintColor = "#EA580C", tintAlpha = 0.10f),
    EffectPreset("fx_cross_proc", "Cross Process", "FX", baseEffect = "cross_process", contrast = 26f, saturation = 26f, warmth = -12f, tint = -24f, fade = 12f, tintColor = "#0D9488", tintAlpha = 0.12f),
    EffectPreset("fx_dramatic", "Dramatic", "FX", exposure = -10f, contrast = 42f, saturation = -20f, vignette = 44f, grain = 14f),
    EffectPreset("fx_crisp_sharpen", "Sharpen", "FX", baseEffect = "sharpen", contrast = 20f, saturation = 8f),
    EffectPreset("fx_bleach", "Bleach Bypass", "FX", contrast = 36f, saturation = -52f, fade = 10f, vignette = 26f, grain = 18f),
    EffectPreset("fx_holga", "Toy Camera", "FX", contrast = 22f, saturation = 20f, warmth = 14f, vignette = 58f, grain = 34f),
    EffectPreset("fx_glitch_tint", "VHS Tint", "FX", contrast = 24f, saturation = 20f, warmth = -10f, tint = 28f, fade = 16f, grain = 32f, tintColor = "#A855F7", tintAlpha = 0.14f),
    EffectPreset("fx_dark_matte", "Dark Matte", "FX", exposure = -12f, contrast = 18f, saturation = -18f, fade = 30f, vignette = 42f),

    // ---- Vintage / Film (10) ----
    EffectPreset("vn_film_2", "Film 200", "SIMPLE", baseEffect = "film2", exposure = 6f, contrast = 12f, saturation = -8f, warmth = 18f, fade = 22f, grain = 26f),
    EffectPreset("vn_sepia", "Sepia", "SIMPLE", baseEffect = "sepia", contrast = 12f, saturation = -70f, warmth = 44f, fade = 18f, vignette = 26f, tintColor = "#92400E", tintAlpha = 0.24f),
    EffectPreset("vn_vintage_fade", "Faded 90s", "SIMPLE", exposure = 8f, contrast = -6f, saturation = -18f, warmth = 14f, fade = 36f, grain = 22f, vignette = 18f),
    EffectPreset("vn_agfa", "Agfa Warm", "SIMPLE", exposure = 6f, contrast = 16f, saturation = 8f, warmth = 30f, tint = 6f, fade = 18f, grain = 22f, tintColor = "#D97706", tintAlpha = 0.12f),
    EffectPreset("vn_kodachrome", "Kodachrome", "SIMPLE", contrast = 24f, saturation = 18f, warmth = 22f, fade = 12f, vignette = 22f, grain = 24f, tintColor = "#B45309", tintAlpha = 0.10f),
    EffectPreset("vn_instant", "Instant Cam", "SIMPLE", exposure = 10f, contrast = 8f, saturation = -12f, warmth = 16f, tint = -6f, fade = 28f, vignette = 20f, grain = 20f),
    EffectPreset("vn_analog_dust", "Analog Grain", "SIMPLE", contrast = 14f, saturation = -14f, warmth = 12f, fade = 20f, grain = 46f, vignette = 24f),
    EffectPreset("vn_nostalgia", "Nostalgia", "SIMPLE", exposure = 4f, contrast = 6f, saturation = -24f, warmth = 26f, fade = 30f, vignette = 32f, grain = 26f, tintColor = "#78350F", tintAlpha = 0.16f),
    EffectPreset("vn_old_paper", "Antique", "SIMPLE", exposure = 8f, contrast = -4f, saturation = -56f, warmth = 36f, fade = 34f, vignette = 38f, grain = 34f, tintColor = "#A16207", tintAlpha = 0.18f),
    EffectPreset("vn_lomo", "Lomo", "SIMPLE", contrast = 30f, saturation = 24f, warmth = 8f, vignette = 52f, grain = 22f),

    // ---- Light & Bokeh (8) ----
    EffectPreset("lt_sunbeam", "Sunbeam", "SIMPLE", exposure = 16f, brightness = 8f, contrast = 10f, warmth = 36f, fade = 14f, glow = 36f, tintColor = "#FBBF24", tintAlpha = 0.16f),
    EffectPreset("lt_pearl_glow", "Pearl Glow", "SIMPLE", exposure = 14f, brightness = 8f, contrast = 4f, saturation = -6f, glow = 42f, fade = 14f, tintColor = "#FDF2F8", tintAlpha = 0.14f),
    EffectPreset("lt_peach_leak", "Peach Leak", "SIMPLE", exposure = 10f, contrast = 12f, saturation = 16f, warmth = 30f, tint = 16f, glow = 34f, tintColor = "#FB7185", tintAlpha = 0.16f),
    EffectPreset("lt_neon_bloom", "Neon Bloom", "SIMPLE", contrast = 22f, saturation = 30f, warmth = -14f, tint = 28f, glow = 44f, tintColor = "#E879F9", tintAlpha = 0.14f),
    EffectPreset("lt_halo_white", "White Halo", "SIMPLE", exposure = 18f, contrast = 6f, saturation = -8f, fade = 18f, glow = 46f),
    EffectPreset("lt_sunset_leak", "Warm Leak", "SIMPLE", exposure = 10f, contrast = 14f, saturation = 20f, warmth = 44f, fade = 14f, glow = 30f, tintColor = "#F97316", tintAlpha = 0.18f),
    EffectPreset("lt_blue_hour", "Blue Hour", "SIMPLE", exposure = -4f, contrast = 16f, saturation = 12f, warmth = -34f, glow = 26f, tintColor = "#38BDF8", tintAlpha = 0.16f),
    EffectPreset("lt_champagne", "Champagne", "SIMPLE", exposure = 12f, contrast = 8f, saturation = -4f, warmth = 24f, fade = 18f, glow = 30f, tintColor = "#FDE68A", tintAlpha = 0.12f),

    // ---- Blur & Motion (8) ----
    EffectPreset("bl_soft_focus", "Soft Focus", "BLUR", baseEffect = "soft_focus", exposure = 6f, contrast = -6f, glow = 26f, blur = 18f),
    EffectPreset("bl_gaussian", "Gaussian", "BLUR", baseEffect = "blur_gaussian", blur = 44f),
    EffectPreset("bl_dream_mist", "Dream Mist", "BLUR", exposure = 10f, contrast = -8f, fade = 22f, glow = 34f, blur = 26f),
    EffectPreset("bl_motion", "Motion", "BLUR", baseEffect = "blur_motion", blur = 32f, contrast = 8f),
    EffectPreset("bl_radial", "Radial", "BLUR", baseEffect = "blur_radial", blur = 28f, vignette = 18f),
    EffectPreset("bl_portrait_haze", "Portrait Haze", "BLUR", exposure = 8f, contrast = -4f, warmth = 12f, fade = 18f, glow = 28f, blur = 16f),
    EffectPreset("bl_frosted", "Frosted Glass", "BLUR", exposure = 8f, contrast = -12f, saturation = -20f, fade = 26f, blur = 52f, tintColor = "#E2E8F0", tintAlpha = 0.12f),
    EffectPreset("bl_bokeh_blur", "Deep Bokeh", "BLUR", blur = 36f, glow = 30f, saturation = 10f),

    // ---- Colors & Duotone (10) ----
    EffectPreset("cl_vibrance", "Vibrance", "COLORS", baseEffect = "vibrance", contrast = 12f, saturation = 34f),
    EffectPreset("cl_warmify", "Warmify", "COLORS", baseEffect = "warmify", warmth = 38f, saturation = 14f, contrast = 8f),
    EffectPreset("cl_arctic", "Arctic Blue", "COLORS", exposure = 6f, contrast = 16f, saturation = -8f, warmth = -38f, tintColor = "#38BDF8", tintAlpha = 0.18f),
    EffectPreset("cl_lavender", "Lavender", "COLORS", exposure = 6f, contrast = 8f, saturation = 6f, warmth = -12f, tint = 34f, fade = 16f, tintColor = "#A78BFA", tintAlpha = 0.20f),
    EffectPreset("cl_emerald", "Emerald", "COLORS", contrast = 18f, saturation = 12f, warmth = -20f, tint = -34f, vignette = 20f, tintColor = "#059669", tintAlpha = 0.18f),
    EffectPreset("cl_coral_pop", "Coral Pop", "COLORS", exposure = 6f, contrast = 16f, saturation = 28f, warmth = 28f, tint = 14f, tintColor = "#FB7185", tintAlpha = 0.15f),
    EffectPreset("cl_magenta_duo", "Magenta Duo", "COLORS", contrast = 26f, saturation = 26f, warmth = -10f, tint = 42f, tintColor = "#E11D8F", tintAlpha = 0.24f),
    EffectPreset("cl_sunset_duo", "Sunset Duo", "COLORS", contrast = 22f, saturation = 24f, warmth = 36f, tint = 20f, tintColor = "#F43F5E", tintAlpha = 0.18f),
    EffectPreset("cl_indigo_mist", "Indigo Mist", "COLORS", exposure = -4f, contrast = 20f, saturation = -10f, warmth = -34f, tint = 24f, fade = 18f, tintColor = "#4338CA", tintAlpha = 0.22f),
    EffectPreset("cl_honey", "Honey Gold", "COLORS", exposure = 8f, contrast = 14f, saturation = 18f, warmth = 44f, tintColor = "#EAB308", tintAlpha = 0.15f),

    // ---- B&W (8) ----
    EffectPreset("bw_mono", "Mono", "B&W", baseEffect = "bw", contrast = 14f, saturation = -100f),
    EffectPreset("bw_hicon", "High Contrast", "B&W", baseEffect = "bw_hicon", contrast = 44f, saturation = -100f, vignette = 22f),
    EffectPreset("bw_soft", "Soft Mono", "B&W", baseEffect = "bw_soft", contrast = 4f, saturation = -100f, fade = 26f),
    EffectPreset("bw_red", "Red Filter", "B&W", baseEffect = "bw_red", contrast = 30f, saturation = -100f, exposure = 4f, grain = 14f),
    EffectPreset("bw_film_400", "Tri-X 400", "B&W", contrast = 32f, saturation = -100f, fade = 12f, vignette = 26f, grain = 34f),
    EffectPreset("bw_noir", "Noir", "B&W", exposure = -8f, contrast = 48f, saturation = -100f, vignette = 48f, grain = 20f),
    EffectPreset("bw_matte", "Matte Gray", "B&W", exposure = 4f, contrast = 10f, saturation = -100f, fade = 38f, vignette = 14f),
    EffectPreset("bw_silver", "Silver", "B&W", exposure = 10f, contrast = 22f, saturation = -100f, fade = 16f, grain = 16f),
)

/**
 * Manages offline Favorites (full recipes persisted to filesDir) and the live
 * online trending feed (fetched from GitHub raw JSON and cached offline).
 */
class EffectsRepository(private val context: Context) {

    private val favoritesFile = File(context.filesDir, "effects_favorites.json")
    private val cacheFile = File(context.filesDir, "effects_cache.json")

    companion object {
        const val REMOTE_CATALOG_URL =
            "https://raw.githubusercontent.com/khatkitanveer-debug/Picxa-mobi/main/catalog/effects_catalog.json"
    }

    fun loadFavorites(): List<EffectPreset> = runCatching {
        if (!favoritesFile.exists()) return emptyList()
        val arr = JSONArray(favoritesFile.readText())
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                EffectPreset.fromJson(obj)?.let { add(it) }
            }
        }
    }.getOrDefault(emptyList())

    fun saveFavorites(list: List<EffectPreset>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            val tmp = File(context.filesDir, "effects_favorites.json.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(favoritesFile)) {
                tmp.copyTo(favoritesFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun toggleFavorite(current: List<EffectPreset>, preset: EffectPreset): List<EffectPreset> {
        val next = if (current.any { it.id == preset.id }) {
            current.filterNot { it.id == preset.id }
        } else {
            listOf(preset) + current
        }
        saveFavorites(next)
        return next
    }

    fun loadCachedRemote(): List<EffectPreset> = runCatching {
        if (!cacheFile.exists()) return emptyList()
        parseCatalogJson(cacheFile.readText())
    }.getOrDefault(emptyList())

    suspend fun fetchRemoteCatalog(): Result<List<EffectPreset>> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(REMOTE_CATALOG_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Picxel-Android/1.0")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("HTTP $code")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = parseCatalogJson(body)
                if (parsed.isNotEmpty()) {
                    cacheFile.writeText(body)
                }
                parsed
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun parseCatalogJson(text: String): List<EffectPreset> {
        val root = JSONObject(text)
        val arr = root.optJSONArray("effects") ?: return emptyList()
        // legacy remote categories are normalized to the compact Picsart set
        val remap = mapOf(
            "Vintage / Film" to "SIMPLE",
            "Light & Bokeh" to "SIMPLE",
            "Blur & Motion" to "BLUR",
            "Colors & Duotone" to "COLORS",
        )
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                obj.optString("category").takeIf { it in remap }?.let { obj.put("category", remap[it]) }
                EffectPreset.fromJson(obj, isRemoteDefault = true)?.let { add(it) }
            }
        }
    }
}

/**
 * Pure-Kotlin + optional Rust hybrid renderer for parametric EffectPreset
 * recipes and fallback Adjust JSONs. Guarantees crisp, identical previews and
 * exports both on physical devices and in environments without libpicxel_core.so.
 */
object PresetRenderer {

    fun applyPreset(
        src: Bitmap,
        preset: EffectPreset,
        strength: Int = 85,
        fade: Int = 0,
        blend: Int = 0,
    ): Bitmap {
        if (preset.id == "none" && strength <= 0) {
            return src.copy(Bitmap.Config.ARGB_8888, false)
        }
        val w = src.width
        val h = src.height
        val effStrength = (strength.coerceIn(0, 100) / 100f)

        // Optional Rust base effect when native core is loaded (for emboss/edges/blur/etc.)
        var working: Bitmap = when {
            PicxelRustBridge.isNativeAvailable && preset.baseEffect != "none" -> {
                runCatching {
                    val raw = PicxelRustBridge.applyEffect(
                        src.toRgbaBytes(), w, h, preset.baseEffect, (strength).coerceIn(10, 100), 0, 0, 20f,
                    )
                    PicxelRustBridge.rgbaBytesToBitmap(raw, w, h)
                }.getOrElse { src.copy(Bitmap.Config.ARGB_8888, true) }
            }
            !PicxelRustBridge.isNativeAvailable && preset.baseEffect.startsWith("grade_") -> {
                applyGradeFallback(src, preset.baseEffect, strength)
            }
            else -> src.copy(Bitmap.Config.ARGB_8888, true)
        }

        // Apply optional fast blur pass purely in Kotlin
        if (preset.blur > 1f && !(PicxelRustBridge.isNativeAvailable && preset.baseEffect.startsWith("blur_"))) {
            val scale = (1f - (preset.blur / 100f) * 0.80f).coerceIn(0.14f, 0.92f)
            val sw = (w * scale).toInt().coerceAtLeast(8)
            val sh = (h * scale).toInt().coerceAtLeast(8)
            val small = Bitmap.createScaledBitmap(working, sw, sh, true)
            val blurred = Bitmap.createScaledBitmap(small, w, h, true)
            small.recycle()
            if (blurred !== working) working.recycle()
            working = blurred
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)

        // 1. ColorMatrix (exposure, brightness, contrast, saturation, warmth, tint, fade lift)
        val cm = buildColorMatrix(
            exposure = preset.exposure,
            brightness = preset.brightness,
            contrast = preset.contrast,
            saturation = preset.saturation,
            warmth = preset.warmth,
            tint = preset.tint,
            fade = preset.fade,
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        c.drawBitmap(working, 0f, 0f, paint)
        working.recycle()

        // 2. Optional tint wash
        if (preset.tintColor.isNotBlank() && preset.tintAlpha > 0.005f) {
            runCatching {
                val wash = Color.parseColor(preset.tintColor)
                val alphaInt = (preset.tintAlpha * 255f).toInt().coerceIn(0, 220)
                val wp = Paint().apply {
                    color = Color.argb(alphaInt, Color.red(wash), Color.green(wash), Color.blue(wash))
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                }
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), wp)
            }
        }

        // 3. Optional soft glow bloom pass
        if (preset.glow > 1f) {
            val gScale = 0.16f
            val gw = (w * gScale).toInt().coerceAtLeast(8)
            val gh = (h * gScale).toInt().coerceAtLeast(8)
            val glowSmall = Bitmap.createScaledBitmap(out, gw, gh, true)
            val glowFull = Bitmap.createScaledBitmap(glowSmall, w, h, true)
            glowSmall.recycle()
            val gp = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                alpha = ((preset.glow / 100f) * 115f).toInt().coerceIn(0, 140)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            }
            c.drawBitmap(glowFull, 0f, 0f, gp)
            glowFull.recycle()
        }

        // 4. Optional vignette radial gradient
        if (preset.vignette > 1f) {
            val radius = max(w, h) * 0.72f
            val alpha = ((preset.vignette / 100f) * 185f).toInt().coerceIn(0, 200)
            val vp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w / 2f, h / 2f, radius,
                    intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(alpha, 0, 0, 0)),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vp)
        }

        // 5. Optional deterministic film grain
        if (preset.grain > 2f) {
            applyGrain(out, (preset.grain / 100f) * 28f, preset.id.hashCode())
        }

        // 6. Mix with original according to strength, fade, and blend mode.
        // Filmic grades already blend by strength inside the engine (Rust or
        // the Kotlin fallback), so no extra mix-back is applied for them.
        val mix = if (preset.baseEffect.startsWith("grade_")) {
            1f
        } else {
            (effStrength * (1f - fade.coerceIn(0, 100) / 100f)).coerceIn(0f, 1f)
        }
        if (mix < 0.999f || blend != 0) {
            val finalBmp = src.copy(Bitmap.Config.ARGB_8888, true)
            val fc = Canvas(finalBmp)
            val bp = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (mix * 255f).toInt().coerceIn(0, 255)
                xfermode = when (blend) {
                    1 -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                    2 -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                    3 -> PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
                    4 -> PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
                    else -> null
                }
            }
            fc.drawBitmap(out, 0f, 0f, bp)
            out.recycle()
            return finalBmp
        }
        return out
    }

    /**
     * Pure-Kotlin filmic grade fallback (used when libpicxel_core.so is not
     * loaded). Mirrors the Rust filmic engine: matte-lifted tone curve with
     * soft highlight shoulder, per-channel density tilts, split-toning and
     * luma-attenuated grain, blended by strength for a non-destructive look.
     */
    private fun applyGradeFallback(src: Bitmap, id: String, strength: Int): Bitmap {
        val spec = GRADE_FALLBACKS.firstOrNull { it.first == id }?.second
            ?: return src.copy(Bitmap.Config.ARGB_8888, false)
        val s = strength.coerceIn(0, 100) / 100f
        if (s < 0.001f) return src.copy(Bitmap.Config.ARGB_8888, false)
        val w = src.width
        val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(w * h)
        out.getPixels(px, 0, w, 0, 0, w, h)
        val (contrast, lift, knee, softness, rC, gC, bC, hiTint, shTint, saturation, vibrance, grain) = spec
        for (i in px.indices) {
            val p = px[i]
            val a = p and 0xFF000000.toInt()
            val oR = (p shr 16 and 0xFF) / 255f
            val oG = (p shr 8 and 0xFF) / 255f
            val oB = (p and 0xFF) / 255f
            val o = floatArrayOf(oR, oG, oB)
            val c = FloatArray(3)
            val t3 = arrayOf(rC, gC, bC)
            for (k in 0..2) {
                // filmic tone curve: matte lift + gentle S-curve
                var v = lift * 0.10f + o[k] * (1f - lift * 0.10f)
                val nn = v - 0.5f
                val aa = 1.4f * contrast
                if (contrast > 0.001f) {
                    v = 0.5f + (tanhApprox(nn * aa) / tanhApprox(aa)) * 0.5f
                }
                // soft highlight shoulder
                if (v > knee) {
                    val t = (v - knee) / (1f - knee)
                    val compressed = t / (1f + softness * t)
                    v = knee + (1f - knee) * compressed * (1f + softness)
                }
                // per-channel density tilt by band
                val wHi = if (v > 0.45f) smooth01((v - 0.45f) / 0.55f) else 0f
                val wSh = if (v < 0.55f) smooth01((0.55f - v) / 0.55f) else 0f
                val wMid = (1f - wHi) * (1f - wSh)
                c[k] = (v * (1f + t3[k][0] * wSh + t3[k][1] * wMid + t3[k][2] * wHi)).coerceIn(0f, 1f)
            }
            // split-toning
            val lum = 0.299f * c[0] + 0.587f * c[1] + 0.114f * c[2]
            val wh = smooth01(((lum - 0.50f) / 0.50f).coerceIn(0f, 1f))
            val ws = smooth01(((0.52f - lum) / 0.52f).coerceIn(0f, 1f))
            for (k in 0..2) c[k] += hiTint[k] * wh + shTint[k] * ws
            // saturation + vibrance
            var gray = 0.299f * c[0] + 0.587f * c[1] + 0.114f * c[2]
            for (k in 0..2) c[k] = (gray + (c[k] - gray) * (1f + saturation * s)).coerceAtLeast(0f)
            val mx = max(c[0], max(c[1], c[2]))
            val mn = min(c[0], min(c[1], c[2]))
            val curSat = (mx - mn).coerceIn(0f, 1f)
            val skin = if (c[0] > c[1] && c[0] > c[2] && c[0] > 0.28f && curSat < 0.55f) 1f else 0f
            val vib = 1f + vibrance * s * (1f - curSat) * (1f - 0.6f * skin)
            gray = 0.299f * c[0] + 0.587f * c[1] + 0.114f * c[2]
            for (k in 0..2) c[k] = gray + (c[k] - gray) * vib
            // grain
            if (grain > 0.001f) {
                val x = i % w
                val y = i / w
                val n = ((x * 374761393 + y * 668265263 + 917 * 2654435761L) ushr 13) % 255
                val noise = (n - 127) / 127f * 0.08f * grain * s
                for (k in 0..2) c[k] += noise * (1f - kotlin.math.abs(c[k] - 0.5f) * 1.2f).coerceAtLeast(0.15f)
            }
            // non-destructive blend back over the original
            val r = ((o[0] * (1f - s) + c[0] * s).coerceIn(0f, 1f) * 255f).toInt()
            val g = ((o[1] * (1f - s) + c[1] * s).coerceIn(0f, 1f) * 255f).toInt()
            val b = ((o[2] * (1f - s) + c[2] * s).coerceIn(0f, 1f) * 255f).toInt()
            px[i] = a or (r shl 16) or (g shl 8) or b
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun smooth01(t: Float): Float {
        val v = t.coerceIn(0f, 1f)
        return v * v * (3f - 2f * v)
    }

    private fun tanhApprox(x: Float): Float {
        // fast tanh via exp2-free rational approximation (max error < 1%)
        val v = x.coerceIn(-8f, 8f)
        val v2 = v * v
        return v * (27f + v2) / (27f + 9f * v2)
    }

    /** Compact grade specs mirroring the Rust GRADES table (for fallback). */
    private val GRADE_FALLBACKS: List<Pair<String, GradeParams>> = listOf(
        "grade_portra400" to GradeParams(0.14f, 0.22f, 0.82f, 1.4f, floatArrayOf(0.030f, 0.020f, 0.040f), floatArrayOf(0.012f, 0.008f, 0.010f), floatArrayOf(-0.020f, -0.012f, -0.030f), floatArrayOf(0.045f, 0.020f, -0.020f), floatArrayOf(0.010f, 0.008f, -0.012f), -0.06f, 0.10f, 0.30f),
        "grade_fuji400h" to GradeParams(0.09f, 0.30f, 0.78f, 1.8f, floatArrayOf(-0.010f, -0.006f, -0.012f), floatArrayOf(0.018f, 0.010f, 0.014f), floatArrayOf(0.020f, 0.014f, 0.026f), floatArrayOf(0.010f, 0.014f, 0.008f), floatArrayOf(-0.008f, 0.020f, 0.026f), -0.10f, 0.06f, 0.22f),
        "grade_cinestill800t" to GradeParams(0.20f, 0.12f, 0.72f, 2.0f, floatArrayOf(-0.014f, -0.008f, 0.050f), floatArrayOf(-0.004f, 0.000f, -0.004f), floatArrayOf(0.024f, 0.014f, 0.010f), floatArrayOf(0.055f, 0.018f, -0.010f), floatArrayOf(-0.012f, 0.010f, 0.030f), 0.05f, 0.10f, 0.34f),
        "grade_teal_orange" to GradeParams(0.24f, 0.10f, 0.76f, 1.6f, floatArrayOf(0.012f, 0.006f, 0.030f), floatArrayOf(0.000f, 0.000f, 0.004f), floatArrayOf(-0.004f, 0.004f, 0.020f), floatArrayOf(0.060f, 0.026f, -0.040f), floatArrayOf(-0.030f, 0.020f, 0.048f), 0.04f, 0.12f, 0.14f),
        "grade_rich_mono" to GradeParams(0.30f, 0.06f, 0.80f, 1.5f, floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), -1.0f, 0f, 0.42f),
        "grade_editorial_soft" to GradeParams(0.05f, 0.34f, 0.74f, 2.2f, floatArrayOf(0.016f, 0.010f, 0.018f), floatArrayOf(0.008f, 0.004f, 0.008f), floatArrayOf(0.006f, 0.004f, 0.010f), floatArrayOf(0.020f, 0.016f, 0.012f), floatArrayOf(0.008f, 0.006f, 0.010f), -0.12f, 0.08f, 0.16f),
        "grade_warm_golden" to GradeParams(0.15f, 0.16f, 0.80f, 1.5f, floatArrayOf(0.030f, 0.018f, 0.036f), floatArrayOf(0.014f, 0.008f, 0.012f), floatArrayOf(-0.026f, -0.016f, -0.034f), floatArrayOf(0.055f, 0.032f, -0.026f), floatArrayOf(0.016f, 0.008f, -0.018f), 0.06f, 0.10f, 0.18f),
        "grade_moody_urban" to GradeParams(0.22f, 0.04f, 0.78f, 1.7f, floatArrayOf(-0.016f, -0.010f, -0.020f), floatArrayOf(-0.008f, -0.004f, -0.010f), floatArrayOf(0.014f, 0.008f, 0.020f), floatArrayOf(0.010f, 0.014f, 0.018f), floatArrayOf(-0.020f, 0.006f, 0.034f), -0.24f, 0.05f, 0.26f),
    )

    private data class GradeParams(
        val contrast: Float,
        val lift: Float,
        val knee: Float,
        val softness: Float,
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val hiTint: FloatArray,
        val shTint: FloatArray,
        val saturation: Float,
        val vibrance: Float,
        val grain: Float,
    )

    /** Pure-Kotlin fallback for AdjustToolPanel JSON when Rust JNI is unavailable. */
    fun applyAdjustJsonFallback(src: Bitmap, json: String): Bitmap {
        val obj = runCatching { JSONObject(json) }.getOrDefault(JSONObject())
        val exposure = obj.optDouble("exposure", 0.0).toFloat()
        val brightness = obj.optDouble("brightness", 0.0).toFloat()
        val contrast = obj.optDouble("contrast", 0.0).toFloat() +
            obj.optDouble("clarity", 0.0).toFloat() * 0.25f +
            obj.optDouble("dehaze", 0.0).toFloat() * 0.2f
        val saturation = obj.optDouble("saturation", 0.0).toFloat() +
            obj.optDouble("vibrance", 0.0).toFloat() * 0.6f
        val warmth = obj.optDouble("temperature", 0.0).toFloat()
        val tint = obj.optDouble("tint", 0.0).toFloat()
        val fade = obj.optDouble("blacks", 0.0).toFloat().coerceAtLeast(0f) * 0.5f +
            obj.optDouble("shadows", 0.0).toFloat().coerceAtLeast(0f) * 0.25f
        val vignette = abs(obj.optDouble("vignette", 0.0).toFloat())
        val preset = EffectPreset(
            id = "_adjust",
            name = "Adjust",
            category = "Trending",
            exposure = exposure,
            brightness = brightness,
            contrast = contrast,
            saturation = saturation,
            warmth = warmth,
            tint = tint,
            fade = fade,
            vignette = vignette,
        )
        return applyPreset(src, preset, strength = 100, fade = 0, blend = 0)
    }

    private fun buildColorMatrix(
        exposure: Float,
        brightness: Float,
        contrast: Float,
        saturation: Float,
        warmth: Float,
        tint: Float,
        fade: Float,
    ): ColorMatrix {
        val cm = ColorMatrix()

        // Saturation (-100 -> 0f, 0 -> 1f, +100 -> 2f)
        val sat = (1f + saturation / 100f).coerceIn(0f, 2.2f)
        cm.setSaturation(sat)

        // Exposure gain + contrast slope + brightness/fade offset
        val expGain = 2f.pow(exposure / 85f)
        val cSlope = (1f + contrast / 100f).coerceIn(0.35f, 2.1f)
        val scale = expGain * cSlope
        val brightOff = brightness * 1.15f
        val fadeLift = fade.coerceIn(0f, 100f) * 0.42f
        val contrastOff = (-0.5f * cSlope + 0.5f) * 255f

        val rGain = (1f + warmth / 320f + tint / 550f).coerceIn(0.7f, 1.4f)
        val gGain = (1f - tint / 420f).coerceIn(0.7f, 1.35f)
        val bGain = (1f - warmth / 320f + tint / 550f).coerceIn(0.7f, 1.4f)

        val off = contrastOff + brightOff + fadeLift
        val toneScale = if (fade > 1f) (1f - (fade / 100f) * 0.22f) else 1f
        val sR = scale * rGain * toneScale
        val sG = scale * gGain * toneScale
        val sB = scale * bGain * toneScale

        val tone = ColorMatrix(
            floatArrayOf(
                sR, 0f, 0f, 0f, off,
                0f, sG, 0f, 0f, off,
                0f, 0f, sB, 0f, off,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        cm.postConcat(tone)
        return cm
    }

    private fun applyGrain(bmp: Bitmap, amount: Float, seed: Int) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val rng = Random(seed)
        val amp = amount.toInt().coerceIn(1, 40)
        val span = amp * 2 + 1
        // Skip lightly for large images so preview stays snappy
        val step = if (w * h > 600_000) 2 else 1
        var y = 0
        while (y < h) {
            val row = y * w
            var x = 0
            while (x < w) {
                val n = rng.nextInt(span) - amp
                val idx = row + x
                val p = px[idx]
                val a = p and 0xFF000000.toInt()
                val r = ((p shr 16 and 0xFF) + n).coerceIn(0, 255)
                val g = ((p shr 8 and 0xFF) + n).coerceIn(0, 255)
                val b = ((p and 0xFF) + n).coerceIn(0, 255)
                px[idx] = a or (r shl 16) or (g shl 8) or b
                x += step
            }
            y += step
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }
}
