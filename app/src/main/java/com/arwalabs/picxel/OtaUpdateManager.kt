package com.arwalabs.picxel

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Over-The-Air update pipeline backed by GitHub Releases.
 *
 * Release layout (published by .github/workflows/build.yml on every push to
 * main): a GitHub Release tagged `latest` carrying
 *   - `Picxel-latest.apk`
 *   - `version.json` { versionCode, versionName, apkUrl, sha256, changelog }
 *
 * The manager checks the Releases API on app start (silently) and manually
 * from Settings -> Check for updates. When the remote versionCode is newer
 * than the installed one it raises [OtaState.Available], downloads the APK
 * with a live progress bar, verifies the SHA-256 digest and hands the file to
 * the Android package installer via a FileProvider content Uri.
 */
object OtaUpdateManager {

    private const val RELEASE_API =
        "https://api.github.com/repos/khatkitanveer-debug/Picxa-mobi/releases/latest"

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val sha256: String,
        val changelog: String,
    )

    sealed class OtaState {
        data object Idle : OtaState()
        data object Checking : OtaState()
        data class Available(val info: UpdateInfo) : OtaState()
        data object UpToDate : OtaState()
        data class Failed(val message: String) : OtaState()
        data class Downloading(val progress: Int) : OtaState()
        data class Ready(val file: File, val info: UpdateInfo) : OtaState()
    }

    private val _state = MutableStateFlow<OtaState>(OtaState.Idle)
    val state: StateFlow<OtaState> = _state

    fun installedVersionCode(): Int = BuildConfig.VERSION_CODE
    fun installedVersionName(): String = BuildConfig.VERSION_NAME

    fun reset() {
        _state.value = OtaState.Idle
    }

    /** Quiet background check on app start: failures stay invisible. */
    suspend fun checkSilently() {
        try {
            check(explicit = false)
        } catch (_: Exception) {
            _state.value = OtaState.Idle
        }
    }

    /** Manual check (Settings). Surfaces errors for display. */
    suspend fun check(explicit: Boolean): OtaState {
        _state.value = OtaState.Checking
        try {
            val info = fetchLatestInfo()
            val next = if (info != null && info.versionCode > installedVersionCode()) {
                OtaState.Available(info)
            } else {
                OtaState.UpToDate
            }
            _state.value = next
            return next
        } catch (e: Exception) {
            val failed = OtaState.Failed(e.message ?: "Update check failed")
            _state.value = if (explicit) failed else OtaState.Idle
            return failed
        }
    }

    private suspend fun fetchLatestInfo(): UpdateInfo? = withContext(Dispatchers.IO) {
        val releaseJson = httpGetString(RELEASE_API) ?: return@withContext null
        val release = JSONObject(releaseJson)
        val assets = release.optJSONArray("assets") ?: return@withContext null
        var metaUrl: String? = null
        var apkUrl: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            val url = a.optString("browser_download_url", "")
            if (name == "version.json") metaUrl = url
            if (name.endsWith(".apk")) apkUrl = url
        }
        val meta = metaUrl?.let { httpGetString(it) } ?: return@withContext null
        val o = JSONObject(meta)
        UpdateInfo(
            versionCode = o.optInt("versionCode", 0),
            versionName = o.optString("versionName", ""),
            apkUrl = o.optString("apkUrl", apkUrl ?: ""),
            sha256 = o.optString("sha256", "").trim(),
            changelog = o.optString("changelog", "").trim(),
        )
    }

    /** Stream the APK into app-private storage with progress + SHA-256 verify. */
    suspend fun download(info: UpdateInfo): File = withContext(Dispatchers.IO) {
        val dir = File(AppContext.get().filesDir, "ota").apply { mkdirs() }
        val dest = File(dir, "picxel_update.apk")
        val tmp = File(dir, "picxel_update.apk.part")
        try {
            val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
            }
            conn.connect()
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code while downloading the update")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
            val md = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var read = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        read += n
                        if (total > 0 && read - lastReport > 512 * 1024) {
                            lastReport = read
                            _state.value = OtaState.Downloading(((read * 100) / total).toInt().coerceIn(0, 99))
                        }
                    }
                }
            }
            if (info.sha256.isNotBlank()) {
                val actual = md.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(info.sha256, ignoreCase = true)) {
                    throw IOException("Update signature mismatch — download rejected")
                }
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            _state.value = OtaState.Ready(dest, info)
            dest
        } catch (e: Exception) {
            tmp.delete()
            _state.value = OtaState.Failed(e.message ?: "Update download failed")
            throw e
        }
    }

    /**
     * Launch the system package installer for the downloaded APK.
     * Returns false when the "install unknown apps" consent is missing
     * (the system settings page is opened in that case).
     */
    fun install(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        val pm = context.packageManager
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            !pm.canRequestPackageInstalls()
        ) {
            val settings = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settings)
            return false
        }
        val uri: Uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    private fun httpGetString(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Picxel-Ota/1.0")
        }
        conn.connect()
        val code = conn.responseCode
        if (code !in 200..299) throw IOException("GitHub API returned HTTP $code")
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    fun sha256OfFile(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { fis ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
