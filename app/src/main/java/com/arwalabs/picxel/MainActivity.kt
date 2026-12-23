package com.arwalabs.picxel

import android.Manifest
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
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
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import android.net.Uri as Uri0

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
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startUri: Uri0? = intent?.data
        setContent {
            PicxelTheme {
                PicxelApp(startUri?.toString())
            }
        }
    }
}

@Composable
fun PicxelApp(openUri: String? = null) {
    val nav = rememberNavController()
    val startRoute = if (openUri != null) "editor/${Uri.encode(openUri)}" else "gallery"

    // silent OTA check on app start
    LaunchedEffect(Unit) { OtaUpdateManager.checkSilently() }

    Box(Modifier.fillMaxSize()) {
        PermissionGate {
        NavHost(navController = nav, startDestination = startRoute) {
            composable("gallery") {
                GalleryScreen(
                    onEditImage = { uri -> nav.navigate("editor/${Uri.encode(uri.toString())}") },
                    onCollage = { nav.navigate("collage") },
                )
            }
            composable(
                route = "editor/{uri}",
                arguments = listOf(navArgument("uri") { type = NavType.StringType }),
            ) { entry ->
                val uri = Uri.decode(entry.arguments?.getString("uri") ?: "")
                val vm: EditorViewModel = viewModel()
                EditorScreen(vm = vm, uri = uri, onBack = { nav.popBackStack() })
            }
            composable(
                route = "removebg/{uri}",
                arguments = listOf(navArgument("uri") { type = NavType.StringType }),
            ) { entry ->
                val uri = Uri.decode(entry.arguments?.getString("uri") ?: "")
                RemoveBgScreen(uri = uri, onBack = { nav.popBackStack() })
            }
            composable(
                route = "objectremove/{uri}",
                arguments = listOf(navArgument("uri") { type = NavType.StringType }),
            ) { entry ->
                val uri = Uri.decode(entry.arguments?.getString("uri") ?: "")
                ObjectRemoveScreen(uri = uri, onBack = { nav.popBackStack() })
            }
            composable("collage") {
                CollageScreen(onBack = { nav.popBackStack() })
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
