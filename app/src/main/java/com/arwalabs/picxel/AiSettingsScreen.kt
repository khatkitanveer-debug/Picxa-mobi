package com.arwalabs.picxel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Settings -> AI Settings: endpoint / function-name / optional token fields
 * for the online AI services (Remove BG + AI Enhance). Defaults point at the
 * free public Hugging Face Spaces verified with Picxel's client protocol;
 * power users can point them at any compatible Gradio Space.
 */
@Composable
fun AiSettingsScreen(onBack: () -> Unit) {
    var rmbgUrl by remember { mutableStateOf(OnlineAi.rmbgUrl()) }
    var rmbgFn by remember { mutableStateOf(OnlineAi.rmbgFn()) }
    var enhanceUrl by remember { mutableStateOf(OnlineAi.enhanceUrl()) }
    var enhanceFn by remember { mutableStateOf(OnlineAi.enhanceFn()) }
    var token by remember { mutableStateOf(OnlineAi.token()) }
    var saved by remember { mutableStateOf(false) }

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
                    "AI Settings",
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
                Spacer(Modifier.height(4.dp))
                Text(
                    "Heavy AI (Remove Background, AI Enhance) runs on free public AI endpoints. " +
                        "Fields below are editable — point them at any compatible Gradio Space " +
                        "(an image-in / image-or-file-out function).",
                    color = PicxelColors.TextSecondary,
                    fontSize = 12.sp,
                )

                SettingsCard(title = "Remove Background") {
                    Field("Service URL", rmbgUrl, "https://…hf.space") { rmbgUrl = it; saved = false }
                    Field("Function name", rmbgFn, "png") { rmbgFn = it; saved = false }
                }

                SettingsCard(title = "AI Enhance (Real-ESRGAN)") {
                    Field("Service URL", enhanceUrl, "https://…hf.space") { enhanceUrl = it; saved = false }
                    Field("Function name", enhanceFn, "predict") { enhanceFn = it; saved = false }
                }

                SettingsCard(title = "Access token (optional)") {
                    Field("Bearer token", token, "hf_… (only for gated endpoints)") { token = it; saved = false }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Save") {
                        OnlineAi.save(
                            url = rmbgUrl,
                            fn = rmbgFn,
                            enhanceUrl = enhanceUrl,
                            enhanceFn = enhanceFn,
                            token = token,
                        )
                        saved = true
                    }
                    ActionButton("Restore defaults") {
                        OnlineAi.save(
                            url = OnlineAi.DEFAULT_RMBG_URL,
                            fn = OnlineAi.DEFAULT_RMBG_FN,
                            enhanceUrl = OnlineAi.DEFAULT_ENHANCE_URL,
                            enhanceFn = OnlineAi.DEFAULT_ENHANCE_FN,
                            token = "",
                        )
                        rmbgUrl = OnlineAi.rmbgUrl()
                        rmbgFn = OnlineAi.rmbgFn()
                        enhanceUrl = OnlineAi.enhanceUrl()
                        enhanceFn = OnlineAi.enhanceFn()
                        token = OnlineAi.token()
                        saved = true
                    }
                }
                if (saved) {
                    Text("Saved.", color = PicxelColors.Ok, fontSize = 12.sp)
                }
                Text(
                    "Note: Object Remove and AI Expand use the instant on-device engine and never need a network call.",
                    color = PicxelColors.TextSecondary,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = PicxelColors.Panel,
        border = BorderStroke(1.dp, PicxelColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                color = PicxelColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            content()
        }
    }
}

@Composable
private fun Field(label: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = PicxelColors.TextSecondary, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            placeholder = { Text(placeholder, fontSize = 12.sp, color = PicxelColors.TextSecondary) },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = PicxelColors.Accent,
                unfocusedBorderColor = PicxelColors.Divider,
                focusedTextColor = PicxelColors.TextPrimary,
                unfocusedTextColor = PicxelColors.TextPrimary,
                cursorColor = PicxelColors.Accent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
