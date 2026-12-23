plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.arwalabs.picxel"
    compileSdk = 34

    // CI exports ANDROID_NDK_VERSION after locating the NDK preinstalled on
    // the runner; locally AGP falls back to its default resolution.
    ndkVersion = System.getenv("ANDROID_NDK_VERSION") ?: "27.0.12077973"

    defaultConfig {
        applicationId = "com.arwalabs.picxel"
        minSdk = 26
        targetSdk = 34
        // OTA pipeline: every CI run gets a monotonically increasing
        // versionCode so the in-app updater can compare releases and match
        // version.json verbatim. Supports -PversionCode/-PversionName or
        // GITHUB_RUN_NUMBER env var.
        val resolvedVersionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull()
            ?: System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
            ?: 1
        val resolvedVersionName = (project.findProperty("versionName") as String?)?.takeIf { it.isNotBlank() }
            ?: "1.0.$resolvedVersionCode"
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        // On-demand AI model sources. Point these at your own GitHub Releases
        // (or Hugging Face repos) after forking; SHA-256 left empty means the
        // downloader skips verification for that model.
        buildConfigField("String", "MODEL_U2NETP_URL", "\"https://github.com/onnx/models/raw/main/validated/vision/body_analysis/u2net/u2netp.onnx\"")
        buildConfigField("String", "MODEL_BIREFNET_URL", "\"https://huggingface.co/ZhengPeng7/BiRefNet/resolve/main/model.onnx\"")
        buildConfigField("String", "MODEL_LAMA_URL", "\"https://huggingface.co/Carve/LaMa-ONNX/resolve/main/lama_fp32.onnx\"")
        buildConfigField("String", "MODEL_REALESRGAN_URL", "\"https://github.com/khatkitanveer-debug/Picxa-mobi/releases/download/models-v1/realesrgan_x2.onnx\"")
        buildConfigField("String", "SHA_U2NETP", "\"\"")
        buildConfigField("String", "SHA_BIREFNET", "\"\"")
        buildConfigField("String", "SHA_LAMA", "\"\"")
        buildConfigField("String", "SHA_REALESRGAN", "\"\"")

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Persistent signing via CI secrets (PICXEL_KEYSTORE / aliases).
        val ksPath = System.getenv("PICXEL_KEYSTORE")
        if (!ksPath.isNullOrBlank() && file(ksPath).exists()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("PICXEL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PICXEL_KEY_ALIAS")
                keyPassword = System.getenv("PICXEL_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        val persistentReleaseSigning = signingConfigs.findByName("release")
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (persistentReleaseSigning != null) {
                signingConfig = persistentReleaseSigning
            }
        }
        debug {
            isMinifyEnabled = false
            // Keep debug and release signed with the SAME persistent keystore
            // in CI so in-place OTA updates never fail with signature mismatch.
            signingConfig = when {
                persistentReleaseSigning != null -> persistentReleaseSigning
                file("${rootDir}/debug.keystore").exists() -> signingConfigs.getByName("debugConfig")
                else -> signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.navigation:navigation-compose:2.8.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // image loading for the gallery grid
    implementation("io.coil-kt:coil-compose:2.6.0")

    // EXIF orientation handling for the image importer
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // ONNX Runtime with NNAPI execution provider for on-device AI
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.18.0")
}
