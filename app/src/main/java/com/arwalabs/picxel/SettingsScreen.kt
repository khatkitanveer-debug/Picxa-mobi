package com.arwalabs.picxel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Modern settings hub: grouped dark rounded cards — AI API & Token, Default
 * Export Format, OTA Updates, Clear Cache and About Picxel — with subtle
 * Ice Blue active states.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAiSettings: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var exportFormat by remember { mutableStateOf(PicxelPrefs.exportFormat()) }
    var cacheCleared by remember { mutableStateOf(false) }
    var otaStatus by remember { mutableStateOf("") }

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
                GlassIconButton(icon = PicxelIcons.Back, contentDescription = "Back", onClick = onBack)
                Text(
                    "Settings",
                    color = PicxelColors.TextPrimary,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Spacer(Modifier.height(6.dp))

                // ------------------------------ AI API & Token card
                SettingsCard(title = "AI API & Token", subtitle = "Remove BG and AI Enhance endpoints, Hugging Face token") {
                    ActionButton("Open AI Settings", onClick = onOpenAiSettings)
                }

                // ------------------------------ Default Export Format card
                SettingsCard(title = "Default Export Format", subtitle = "Used by Quick Save and the export sheet") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = exportFormat == "jpeg",
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                exportFormat = "jpeg"
                                PicxelPrefs.setExportFormat("jpeg")
                            },
                            label = { Text("JPG (High Quality)", fontSize = 11.sp) },
                        )
                        FilterChip(
                            selected = exportFormat == "png",
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                exportFormat = "png"
                                PicxelPrefs.setExportFormat("png")
                            },
                            label = { Text("PNG (Transparency)", fontSize = 11.sp) },
                        )
                    }
                }

                // ------------------------------ OTA Updates card
                SettingsCard(title = "OTA Updates", subtitle = "In-app updates delivered straight from GitHub Releases") {
                    Text(
                        "Installed: Picxel ${OtaUpdateManager.installedVersionName()} (build ${OtaUpdateManager.installedVersionCode()})",
                        color = PicxelColors.TextSecondary,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    ActionButton("Check for updates") {
                        otaStatus = "Checking for updates…"
                        scope.launch {
                            val result = OtaUpdateManager.check(explicit = true)
                            otaStatus = when (result) {
                                is OtaUpdateManager.OtaState.UpToDate -> "You are on the latest version."
                                is OtaUpdateManager.OtaState.Available ->
                                    "Update ${result.info.versionName} is available — the download sheet is open."
                                is OtaUpdateManager.OtaState.Failed -> result.message
                                else -> ""
                            }
                        }
                    }
                    if (otaStatus.isNotEmpty()) {
                        Text(otaStatus, color = PicxelColors.TextSecondary, fontSize = 11.sp)
                    }
                }

                // ------------------------------ Clear Cache card
                SettingsCard(title = "Clear Cache", subtitle = "Removes cached thumbnails, shared exports and effect feed cache") {
                    ActionButton("Clear cache") {
                        cacheCleared = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    File(AppContext.get().cacheDir, "thumbs").deleteRecursively()
                                    File(AppContext.get().cacheDir, "share").deleteRecursively()
                                    File(AppContext.get().filesDir, "effects_cache").deleteRecursively()
                                }
                            }
                            cacheCleared = true
                        }
                    }
                    if (cacheCleared) {
                        Text("Cache cleared.", color = PicxelColors.Ok, fontSize = 11.sp)
                    }
                }

                // ------------------------------ About card
                SettingsCard(title = "About Picxel", subtitle = "Photo editor with a Rust imaging core") {
                    Text(
                        "Picxel ${OtaUpdateManager.installedVersionName()} — non-destructive editing, online AI matting " +
                            "and enhancement, collage, text studio and OTA updates.",
                        color = PicxelColors.TextSecondary,
                        fontSize = 11.sp,
                    )
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, subtitle: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = PicxelColors.Panel,
        border = BorderStroke(1.dp, PicxelColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                color = PicxelColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                subtitle,
                color = PicxelColors.TextSecondary,
                fontSize = 11.sp,
            )
            content()
        }
    }
}
