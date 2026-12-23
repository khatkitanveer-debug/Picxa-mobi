# Picxel — Rust-powered Photo Editor, Gallery & Collage for Android

**`com.arwalabs.picxel`** — a production-grade, offline-first photo editor with a
pure-Rust imaging core, on-device ONNX AI (background removal, object removal,
upscaling), a Picasa-style 6-mode collage maker, and a fast gallery with
BLAKE3 duplicate detection.

The native engine (`rust_core/`) compiles to `libpicxel_core.so` (arm64-v8a)
with **cargo-ndk**; the UI is Jetpack Compose + Material 3 dark theme.
You do **not** need a PC: GitHub Actions builds the APK for you on every push.

---

## Feature map

| Area | Engine | Where |
| --- | --- | --- |
| 18 Tools (Crop, Free Crop, Shape Crop, Dispersion, Clone, Stretch, Motion, Selection, Curves, Adjust, Enhance, Tilt Shift, Perspective, Resize, Flip/Rotate, AI Enhance, AI Replace, AI Expand) | Rust + Compose | `ToolsPanel.kt`, `transform.rs`, `warp.rs`, `curves.rs`, `dispersion.rs` |
| Effects (HDR-ish, I'm Feeling Lucky, Cinematic, Film, B&W, Sepia, Blurs, Glow…) with Strength/Fade/Blend + live thumbnail strip | Rust | `filters.rs`, `EffectsPanel.kt` |
| 12-slider Adjust (Exposure…Vignette) | Rust | `adjust.rs` |
| Retouch (Spot Heal / Smooth Skin / Brighten) | Rust Telea + guided filter | `retouch.rs`, `matting.rs` |
| Remove BG (Fast U2-Netp / Ultra BiRefNet-class, hair-accurate) + guided-filter edge refinement + decontamination + Eraser/Restore + backgrounds & shadows | ONNX Runtime (NNAPI) + Rust | `BgRemoverEngine.kt`, `matting.rs`, `RemoveBgScreen.kt` |
| Object Remover (red mask → LaMa / instant Telea, feathered patch paste) | ONNX + Rust | `ObjectRemoverEngine.kt`, `inpaint_telea.rs`, `ObjectRemoveScreen.kt` |
| AI Enhance (Real-ESRGAN x2 tiled with feathered seams + instant Rust Super-Enhance offline fallback) | ONNX + Rust | `UpscaleEngine` in `AiModelManager.kt`, `enhance.rs` |
| Pro Light & Tone (EV exposure, S-curve contrast, highlights/shadows recovery, whites/blacks, two-band clarity, dark-channel dehaze, skin-safe vibrance, Kelvin temp, p-norm vignette) | Rust | `adjust.rs` |
| 6-mode Collage (Picture Pile, Mosaic, Frame Mosaic, Grid, Contact Sheet, Multiple Exposure) with drag/pinch/rotate/z-order | Rust layout math + Canvas | `collage.rs`, `CollageScreen.kt` |
| Gallery with date/folder grouping, BLAKE3 thumbnail cache & duplicate finder | Rust BLAKE3 | `GalleryScreen.kt`, `jni_bridge.rs` |
| Text Studio (fonts incl. custom TTF/OTF + Indic shaping, letter spacing, line height, gradient fill, Shadow/Bend/Stroke/3D engines, backgrounds, autosaved projects, saved-image tray) | Canvas + StaticLayout | `TextStudioScreen.kt`, `TextStudioRenderer` |
| Non-destructive editing | JSON edit-graph replay | `EditorViewModel.kt` |
| OTA in-app updates (GitHub Releases `latest` + version.json + SHA-256 verified APK download) | GitHub Actions + Android | `build.yml`, `OtaUpdateManager.kt`, `OtaUpdateSheet.kt` |

Every heavy model downloads **on demand** from a configurable URL, is verified
(SHA-256 when configured), cached in app-private storage, and works 100%
offline afterwards. The base APK ships no AI weights.

## Repository layout

```
picxel/
├── .github/workflows/build.yml     # CI: Rust → .so → APK → artifact/Release
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── app/
│   ├── build.gradle.kts            # model URLs + BuildConfig, signing via secrets
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── res/                    # themes, adaptive icon, 10 stickers
│       └── java/com/arwalabs/picxel/
│           ├── MainActivity.kt     # nav host + Android 13/14 permission gate
│           ├── Theme.kt
│           ├── PicxelRustBridge.kt # JNI surface + RGBA conversions
│           ├── AiModelManager.kt   # model registry, downloader, ORT runtime, upscaler
│           ├── BgRemoverEngine.kt
│           ├── ObjectRemoverEngine.kt
│           ├── EditorViewModel.kt  # non-destructive op graph, undo/redo, export
│           ├── EditorScreen.kt     # 7-tab editor: Tools/Effects/Retouch/Remove BG/Sticker/Cutout/Text
│           ├── ToolsPanel.kt       # 18-tool grid + interactive panels
│           ├── EffectsPanel.kt
│           ├── RemoveBgScreen.kt
│           ├── ObjectRemoveScreen.kt
│           ├── CollageScreen.kt
│           └── GalleryScreen.kt
└── rust_core/
    ├── Cargo.toml
    └── src/
        ├── lib.rs            # blurs, sampling, PRNG helpers
        ├── adjust.rs         # 12 adjustments
        ├── curves.rs         # PCHIP spline tone curves
        ├── filters.rs        # 24 effects + auto-enhance
        ├── perspective.rs    # DLT homography keystone fix
        ├── matting.rs        # guided filter + alpha decontamination
        ├── inpaint_telea.rs  # Telea FMM inpainting
        ├── warp.rs           # liquify strokes
        ├── dispersion.rs     # particle scatter + motion trails
        ├── transform.rs      # rotate/resize/shape crops/tilt-shift
        ├── blend.rs          # 8 blend modes
        ├── retouch.rs        # spot heal, clone stamp, dodge
        ├── collage.rs        # 6 layout engines
        └── jni_bridge.rs     # panic-guarded JNI surface
```

## Build it on GitHub Actions (no PC needed)

1. Create a GitHub account repository (e.g. `khatkitanveer-debug/Picxa-mobi`).
2. Push this project (see the SSH section below).
3. Open the repo → **Actions** → the *Build Picxel APK* workflow runs
   automatically on push. Download the **Picxel-debug-apk** artifact and
   install it on your phone.
4. Optional release signing: add repo secrets
   `PICXEL_KEYSTORE_BASE64` (base64 of a `.keystore` file),
   `PICXEL_KEYSTORE_PASSWORD`, `PICXEL_KEY_ALIAS`, `PICXEL_KEY_PASSWORD`.
   Pushing a `v*` tag then publishes both APKs to a GitHub Release.

The workflow uses the **NDK preinstalled on `ubuntu-latest`** (auto-detected),
installs Rust + `aarch64-linux-android` + `cargo-ndk`, runs the Rust unit
tests, and builds with Gradle 8.9.

## Configure AI models

Model URLs and SHA-256 hashes are `buildConfigField`s in
`app/build.gradle.kts` and can be overridden at runtime via SharedPreferences
keys `url_<id>` / `sha_<id>` (see `AiModelManager`). Recommended sources:

| Model id | File | Size | Input | Suggested source |
| --- | --- | --- | --- | --- |
| `bg_fast` | `u2netp.onnx` | ~4.7 MB | 320×320 | onnx/models repo (default) |
| `bg_ultra` | `birefnet_general.onnx` | up to ~900 MB | 1024×1024 | upload a BiRefNet/RMBG-2.0 ONNX export to your own Releases |
| `obj_lama` | `lama_fp32.onnx` | ~205 MB | 512×512 | Carve/LaMa-ONNX (default) |
| `upscale` | `realesrgan_x2.onnx` | ~65 MB | 256×256 tiles | attach to your `Picxa-mobi` Releases (tag `models-v1` — the default URL) |

Fill `SHA_*` fields with `sha256sum <file>` outputs to enforce integrity.

## In-app OTA updates

Every push to `main` publishes a GitHub Release tagged **`latest`** containing
`Picxel-latest.apk` + `version.json` (`versionCode`, `versionName`, `apkUrl`,
`sha256`, `changelog`). The app (`OtaUpdateManager`) checks the release API
silently on start and via **Settings → Check for updates**, compares against
`BuildConfig.VERSION_CODE` (which CI derives from the run number), downloads
the APK with a live progress bar, verifies the SHA-256 digest, and launches
the one-tap package installer (`REQUEST_INSTALL_PACKAGES` + FileProvider).

## Build locally (if you ever get a machine)

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk
cd rust_core && cargo ndk --platform 26 -t arm64-v8a -o ../app/src/main/jniLibs build --release
cd .. && gradle assembleDebug   # or ./gradlew after adding a wrapper
```

## Getting the project onto GitHub (no PC needed)

The repository is pushed for you directly from the assistant sandbox — no
Termux, no local git. Two supported access methods:

**Option A — Deploy key (recommended, nothing secret ever shared):**

1. The sandbox generates a fresh ed25519 key pair; you receive only the
   **public** key (`.pub`). The private half never leaves the sandbox.
2. On GitHub open `khatkitanveer-debug/Picxa-mobi` → **Settings → Deploy keys
   → Add deploy key**, paste the public key and tick **Allow write access**.
3. The assistant runs `git push -u origin main` over SSH (port 22 is verified
   reachable; `ssh.github.com:443` is the fallback).
4. Revoke the deploy key afterwards if you wish — it is scoped to this single
   repository only.

**Option B — Fine-grained Personal Access Token over HTTPS:**

1. GitHub → Settings → Developer settings → **Fine-grained tokens** →
   *Generate new token*: repository access `Picxa-mobi` only,
   permission **Contents: Read and write**, short expiry.
2. Share the token in chat; the push runs as
   `git push https://x-access-token:<token>@github.com/khatkitanveer-debug/Picxa-mobi.git`.
   The token is used in-memory only (never written to any file) and can be
   revoked immediately after the push.

In both cases the first push of `main` triggers the **Build Picxel APK**
workflow automatically.

## License

MIT — see `LICENSE`.
