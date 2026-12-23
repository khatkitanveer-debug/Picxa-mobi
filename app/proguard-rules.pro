# Picxel ProGuard rules

# JNI bridge: native code resolves these symbols reflectively by name.
-keep class com.arwalabs.picxel.PicxelRustBridge { *; }

# ONNX Runtime
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Coil
-dontwarn coil.**

# Kotlin coroutines
-dontwarn kotlinx.coroutines.**

# Keep org.json used by overlay payloads
-keep class org.json.** { *; }
-dontwarn org.json.**
