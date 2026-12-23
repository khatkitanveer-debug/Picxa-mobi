package com.arwalabs.picxel

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Picsart-style "Update available" bottom sheet driven by OtaUpdateManager.
 * Renders automatically when a newer versionCode is detected; survives
 * Downloading/Ready transitions without closing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OtaUpdateSheet() {
    val state by OtaUpdateManager.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val activeInfo = remember { mutableStateOf<OtaUpdateManager.UpdateInfo?>(null) }
    val dismissedCode = remember { mutableIntStateOf(-1) }

    LaunchedEffect(state) {
        val st = state
        if (st is OtaUpdateManager.OtaState.Available) {
            activeInfo.value = st.info
        }
    }

    val info = activeInfo.value
    val showSheet = info != null &&
        dismissedCode.intValue != info.versionCode &&
        state !is OtaUpdateManager.OtaState.UpToDate &&
        state !is OtaUpdateManager.OtaState.Failed &&
        state !is OtaUpdateManager.OtaState.Idle

    if (showSheet && info != null) {
        ModalBottomSheet(
            onDismissRequest = {
                dismissedCode.intValue = info.versionCode
                activeInfo.value = null
                OtaUpdateManager.reset()
            },
            containerColor = PicxelColors.Panel,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text(
                    "Update available",
                    color = PicxelColors.TextPrimary,
                    style = androidx.compose.material3.MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Picxel ${info.versionName} is ready to install (installed: ${OtaUpdateManager.installedVersionName()}).",
                    color = PicxelColors.TextSecondary,
                    fontSize = 12.sp,
                )
                if (info.changelog.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text("What's new", color = PicxelColors.TextPrimary, fontSize = 12.sp)
                    Text(info.changelog, color = PicxelColors.TextSecondary, fontSize = 11.sp)
                }
                Spacer(Modifier.height(14.dp))

                when (val st = state) {
                    is OtaUpdateManager.OtaState.Downloading -> {
                        LinearProgressIndicator(
                            progress = { st.progress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = PicxelColors.Accent,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("Downloading update… ${st.progress}%", color = PicxelColors.TextSecondary, fontSize = 11.sp)
                    }
                    is OtaUpdateManager.OtaState.Ready -> {
                        Text("Download verified (SHA-256).", color = PicxelColors.Ok, fontSize = 11.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                OtaUpdateManager.install(context, st.file)
                                dismissedCode.intValue = info.versionCode
                                activeInfo.value = null
                                OtaUpdateManager.reset()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Install now") }
                    }
                    is OtaUpdateManager.OtaState.Failed -> {
                        Text(st.message, color = PicxelColors.Danger, fontSize = 11.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { scope.launch { runCatching { OtaUpdateManager.download(info) } } },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Retry download") }
                    }
                    else -> {
                        Button(
                            onClick = { scope.launch { runCatching { OtaUpdateManager.download(info) } } },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Download & install") }
                    }
                }
                TextButton(
                    onClick = {
                        dismissedCode.intValue = info.versionCode
                        activeInfo.value = null
                        OtaUpdateManager.reset()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Later", color = PicxelColors.TextSecondary) }
            }
        }
    }
}
