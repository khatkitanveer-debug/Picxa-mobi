package com.arwalabs.picxel

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * On-demand AI model download controller + glass bottom sheet.
 *
 * Any panel that may need a heavy model (Remove BG, AI Enhance, object
 * removal) hoists one controller, calls [ModelDownloadController.start] and
 * renders [ModelDownloadSheet]. The sheet shows the real byte progress in
 * percent, a working Cancel button, and the actual HTTP / IO / SHA-256 error
 * text when a URL fails — never a silent no-op.
 */
class ModelDownloadController {

    val activeModel = mutableStateOf<AiModel?>(null)
    val progress = mutableIntStateOf(0)
    val error = mutableStateOf<String?>(null)
    val downloading = mutableStateOf(false)

    private var job: Job? = null
    private var scopeRef: CoroutineScope? = null
    private var managerRef: AiModelManager? = null
    private var doneCb: (() -> Unit)? = null

    /** Begin (or restart) the download of [model]; on success closes the sheet and runs [onDone]. */
    fun start(model: AiModel, scope: CoroutineScope, manager: AiModelManager, onDone: () -> Unit = {}) {
        job?.cancel()
        scopeRef = scope
        managerRef = manager
        doneCb = onDone
        activeModel.value = model
        error.value = null
        progress.intValue = 0
        downloading.value = true
        job = scope.launch {
            try {
                manager.ensureDownloaded(model, onProgress = { downloaded, total ->
                    progress.intValue = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else 0
                })
                downloading.value = false
                activeModel.value = null
                doneCb?.invoke()
            } catch (e: CancellationException) {
                downloading.value = false
                activeModel.value = null
            } catch (e: Exception) {
                downloading.value = false
                error.value = e.message ?: e.javaClass.simpleName
            }
        }
    }

    /** Cancel the running download (removes the .part file via the manager). */
    fun cancel() {
        job?.cancel()
        job = null
        downloading.value = false
        activeModel.value = null
    }

    /** Retry after a failure with the remembered model / scope / manager. */
    fun retry() {
        val model = activeModel.value ?: return
        val scope = scopeRef ?: return
        val manager = managerRef ?: return
        start(model, scope, manager) { doneCb?.invoke() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelDownloadSheet(controller: ModelDownloadController) {
    val model = controller.activeModel.value ?: return
    val err = controller.error.value
    ModalBottomSheet(
        onDismissRequest = { controller.cancel() },
        containerColor = PicxelColors.Panel,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                "Download AI model",
                color = PicxelColors.TextPrimary,
                style = androidx.compose.material3.MaterialTheme.typography.headlineSmall,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "${model.displayName} — ${model.sizeBytes / 1_000_000} MB",
                color = PicxelColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(model.description, color = PicxelColors.TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(16.dp))

            LinearProgressIndicator(
                progress = { controller.progress.intValue / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = PicxelColors.Accent,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (controller.downloading.value) "Downloading… ${controller.progress.intValue}%" else "Waiting…",
                color = PicxelColors.TextSecondary,
                fontSize = 11.sp,
            )

            err?.let { msg ->
                Spacer(Modifier.height(10.dp))
                Text(
                    "Download failed: $msg",
                    color = PicxelColors.Danger,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { controller.retry() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Retry download")
                }
            }

            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = { controller.cancel() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Cancel", color = PicxelColors.TextSecondary) }
            Spacer(Modifier.height(2.dp))
            Text(
                "Runs once — the model is stored in app storage and every later run is fully offline.",
                color = PicxelColors.TextSecondary,
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}
