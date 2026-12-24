package com.arwalabs.picxel

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

/**
 * Global application context holder for engines that need resources outside
 * of the Compose tree (ONNX sessions, MediaStore saves, sticker drawables).
 */
object AppContext {
    @Volatile
    private var app: Application? = null

    fun init(application: Application) {
        app = application
    }

    fun get(): Context = requireNotNull(app) { "AppContext not initialised" }
}

class PicxelApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppContext.init(this)
        // Heavy AI runs online (see OnlineAi.kt) — nothing to unpack at start.
    }
}

/**
 * Session store that hands the picked image from the gallery (or an external
 * SEND/VIEW intent, a Home quick-action pick, or a generated Blank Canvas)
 * to the editor / Remove BG studio without routing it through a nav route
 * string: content:// URIs contain ':', '/' and '%' which are fragile inside
 * percent-encoded route arguments (double decoding and mis-segmentation
 * broke image loading). A process-wide store is loss-free by construction.
 */
object PendingImage {
    @Volatile
    var uri: Uri? = null

    /** Generated bitmap (Blank Canvas) — takes precedence over [uri]. */
    @Volatile
    var bitmap: Bitmap? = null

    /** Quick-action target: "removebg" | "ai_enhance" | "crop" | "effects". */
    @Volatile
    var target: String? = null

    /** Consume the pending image (read-and-clear) for one editor instance. */
    fun consume(): Uri? {
        val u = uri
        uri = null
        return u
    }

    /** Consume the pending generated canvas bitmap (read-and-clear). */
    fun consumeBitmap(): Bitmap? {
        val b = bitmap
        bitmap = null
        return b
    }

    /** Consume the Home quick-action target (read-and-clear). */
    fun takeTarget(): String? {
        val t = target
        target = null
        return t
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Full edge-to-edge rendering: transparent dark system bars over the
        // matte #121212 background (screens add their own insets padding).
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // Incoming SEND/VIEW share: most apps attach the image via EXTRA_STREAM
        // rather than intent.data — accept both, then route it through the
        // session store (never through a percent-encoded route argument).
        val startUri: Uri? = intent?.data ?: incomingStreamUri()
        if (startUri != null) {
            PendingImage.uri = startUri
            PendingImage.bitmap = null
        }
        setContent {
            PicxelTheme {
                PicxelApp(hasIncoming = startUri != null)
            }
        }
    }

    private fun incomingStreamUri(): Uri? {
        val intent = this.intent ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM)
        }
    }
}

@Composable
fun PicxelApp(hasIncoming: Boolean = false) {
    val nav = rememberNavController()
    val startRoute = if (hasIncoming) "editor" else "home"

    // silent OTA check on app start
    LaunchedEffect(Unit) { OtaUpdateManager.checkSilently() }

    Box(Modifier.fillMaxSize()) {
        PermissionGate {
        NavHost(navController = nav, startDestination = startRoute) {
            composable("home") {
                HomeScreen(
                    onOpenEditor = { nav.navigate("editor") },
                    onOpenRemoveBg = { nav.navigate("removebg") },
                    onOpenCollage = { nav.navigate("collage") },
                    onOpenGallery = { nav.navigate("gallery") },
                    onOpenSettings = { nav.navigate("settings") },
                )
            }
            composable("gallery") {
                GalleryScreen(
                    onEditImage = { uri ->
                        PendingImage.bitmap = null
                        PendingImage.uri = uri
                        nav.navigate("editor")
                    },
                    onCollage = { nav.navigate("collage") },
                    onAiSettings = { nav.navigate("ai_settings") },
                )
            }
            composable("editor") {
                val vm: EditorViewModel = viewModel()
                EditorScreen(vm = vm, onBack = { nav.popBackStack() })
            }
            composable("removebg") {
                RemoveBgScreen(onBack = { nav.popBackStack() })
            }
            composable("collage") {
                CollageScreen(onBack = { nav.popBackStack() })
            }
            composable("settings") {
                SettingsScreen(
                    onBack = { nav.popBackStack() },
                    onOpenAiSettings = { nav.navigate("ai_settings") },
                )
            }
            composable("ai_settings") {
                AiSettingsScreen(onBack = { nav.popBackStack() })
            }
        }
        }

        // OTA "Update available" sheet (renders above everything when live)
        OtaUpdateSheet()
    }
}

@Composable
fun PermissionGate(content: @Composable () -> Unit) {
    var granted by remember { mutableStateOf(false) }
    var askedOnce by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result.values.any { it }
        askedOnce = true
    }

    LaunchedEffect(Unit) {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val anyGranted = perms.any {
            ContextCompat.checkSelfPermission(AppContext.get(), it) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (anyGranted) granted = true else launcher.launch(perms)
    }

    if (granted) {
        content()
    } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Picxel needs access to your photos")
                Spacer(Modifier.height(12.dp))
                Button(onClick = {
                    launcher.launch(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            arrayOf(
                                Manifest.permission.READ_MEDIA_IMAGES,
                                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                            )
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
                        } else {
                            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                        }
                    )
                }) {
                    Text("Grant access")
                }
                if (askedOnce) {
                    TextButton(onClick = {
                        val intent = android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", AppContext.get().packageName, null),
                        )
                        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        AppContext.get().startActivity(intent)
                    }) {
                        Text("Open settings")
                    }
                }
            }
        }
    }
}
