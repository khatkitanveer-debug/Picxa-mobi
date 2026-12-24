// jni_bridge.rs — JNI surface for com.arwalabs.picxel.PicxelRustBridge.
// Contract: all pixel buffers are RGBA8 (4 bytes/pixel), row-major.
// Masks are single-channel u8 arrays of width*height.
// Every entry point is panic-guarded: an internal error returns an empty
// buffer (or "") instead of crashing the JVM process.

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jfloat, jint, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

// ---------------------------------------------------------------- helpers

fn read_bytes(env: &mut JNIEnv, arr: &JByteArray) -> Result<Vec<u8>, String> {
    let len = env
        .get_array_length(arr)
        .map_err(|e| format!("jni read bytes: {e}"))? as usize;
    if len == 0 {
        return Ok(Vec::new());
    }
    let mut buf = vec![0i8; len];
    env.get_byte_array_region(arr, 0, &mut buf)
        .map_err(|e| format!("jni read bytes: {e}"))?;
    Ok(buf.iter().map(|&b| b as u8).collect())
}

fn read_string(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
    let js = env.get_string(s).map_err(|e| format!("jni read string: {e}"))?;
    Ok(js.to_string_lossy().into_owned())
}

fn bytes_or_empty<'local>(env: &mut JNIEnv<'local>, result: Result<Vec<u8>, String>) -> JByteArray<'local> {
    match result {
        Ok(data) => match env.byte_array_from_slice(&data) {
            Ok(arr) => arr,
            Err(e) => {
                eprintln!("picxel_core jni alloc error: {e}");
                let _ = env.exception_clear();
                empty_byte_array(env)
            }
        },
        Err(e) => {
            eprintln!("picxel_core error: {e}");
            let _ = env.exception_clear();
            empty_byte_array(env)
        }
    }
}

fn empty_byte_array<'local>(env: &mut JNIEnv<'local>) -> JByteArray<'local> {
    let _ = env.exception_clear();
    match env.new_byte_array(0) {
        Ok(a) => a,
        Err(_) => unsafe { JByteArray::from_raw(std::ptr::null_mut()) },
    }
}

fn string_or_empty<'local>(env: &mut JNIEnv<'local>, result: Result<String, String>) -> JString<'local> {
    match result {
        Ok(s) => match env.new_string(s) {
            Ok(js) => js,
            Err(e) => {
                eprintln!("picxel_core jni string error: {e}");
                let _ = env.exception_clear();
                empty_string(env)
            }
        },
        Err(e) => {
            eprintln!("picxel_core error: {e}");
            let _ = env.exception_clear();
            empty_string(env)
        }
    }
}

fn empty_string<'local>(env: &mut JNIEnv<'local>) -> JString<'local> {
    let _ = env.exception_clear();
    match env.new_string("") {
        Ok(s) => s,
        Err(_) => unsafe { JString::from_raw(std::ptr::null_mut()) },
    }
}

fn parse_corners(json: &str) -> Result<[[f64; 2]; 4], String> {
    let raw: Vec<Vec<f64>> = serde_json::from_str(json).map_err(|e| format!("bad corners: {e}"))?;
    if raw.len() != 4 || raw.iter().any(|p| p.len() < 2) {
        return Err("corners must be 4 [x,y] pairs".into());
    }
    let mut out = [[0.0f64; 2]; 4];
    for (i, p) in raw.iter().enumerate() {
        out[i] = [p[0], p[1]];
    }
    Ok(out)
}

fn parse_polygon(json: &str) -> Result<Vec<(f32, f32)>, String> {
    let raw: Vec<Vec<f64>> = serde_json::from_str(json).map_err(|e| format!("bad polygon: {e}"))?;
    Ok(raw
        .into_iter()
        .filter(|p| p.len() >= 2)
        .map(|p| (p[0] as f32, p[1] as f32))
        .collect())
}

// ---------------------------------------------------------------- version

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_version<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> JString<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| {
        Ok(format!(
            "picxel-core {} / engines: filters+adjust+filmic+curves+perspective+matting+inpaint+warp+dispersion+collage+auto",
            env!("CARGO_PKG_VERSION")
        ))
    }))
    .unwrap_or_else(|_| Err("panic".into()));
    string_or_empty(&mut env, r)
}

// ---------------------------------------------------------------- adjust

fn apply_adjust_inner(
    env: &mut JNIEnv,
    pixels: &JByteArray,
    width: jint,
    height: jint,
    json: &JString,
) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let cfg = read_string(env, json)?;
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let p = crate::adjust::AdjustParams::from_json(&cfg)?;
    crate::adjust::apply_adjust(&mut img, &p);
    Ok(img.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_applyAdjust<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    json: JString<'local>,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| apply_adjust_inner(&mut env, &pixels, width, height, &json)))
        .unwrap_or_else(|_| Err("panic in applyAdjust".into()));
    bytes_or_empty(&mut env, r)
}

// ------------------------------------------------------------- AI Auto analysis

fn auto_adjust_params_inner(
    env: &mut JNIEnv,
    pixels: &JByteArray,
    width: jint,
    height: jint,
) -> Result<String, String> {
    let px = read_bytes(env, pixels)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    Ok(crate::filmic::analyze_auto_json(&img))
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_autoAdjustParams<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
) -> JString<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| auto_adjust_params_inner(&mut env, &pixels, width, height)))
        .unwrap_or_else(|_| Err("panic in autoAdjustParams".into()));
    string_or_empty(&mut env, r)
}

// ---------------------------------------------------------- super enhance

fn super_enhance_inner(
    env: &mut JNIEnv,
    pixels: &JByteArray,
    width: jint,
    height: jint,
    strength: jint,
) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    crate::enhance::super_enhance(&mut img, strength as f32);
    Ok(img.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_superEnhance<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    strength: jint,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| super_enhance_inner(&mut env, &pixels, width, height, strength)))
        .unwrap_or_else(|_| Err("panic in superEnhance".into()));
    bytes_or_empty(&mut env, r)
}

// ---------------------------------------------------------------- effects

fn apply_effect_inner(
    env: &mut JNIEnv,
    pixels: &JByteArray,
    width: jint,
    height: jint,
    effect_id: &JString,
    strength: jint,
    fade: jint,
    blend: jint,
    angle: jfloat,
) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let id = read_string(env, effect_id)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let out = crate::filters::apply_effect(
        &img,
        &id,
        strength as f32 / 100.0,
        fade as f32 / 100.0,
        blend as u8,
        angle,
    );
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_applyEffect<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    effect_id: JString<'local>,
    strength: jint,
    fade: jint,
    blend: jint,
    angle: jfloat,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| apply_effect_inner(&mut env, &pixels, width, height, &effect_id, strength, fade, blend, angle)))
        .unwrap_or_else(|_| Err("panic in applyEffect".into()));
    bytes_or_empty(&mut env, r)
}

fn auto_enhance_inner(
    env: &mut JNIEnv,
    pixels: &JByteArray,
    width: jint,
    height: jint,
    strength: jint,
) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    crate::filters::auto_enhance(&mut img, strength as f32 / 100.0);
    Ok(img.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_autoEnhance<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    strength: jint,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| auto_enhance_inner(&mut env, &pixels, width, height, strength)))
        .unwrap_or_else(|_| Err("panic in autoEnhance".into()));
    bytes_or_empty(&mut env, r)
}

// ---------------------------------------------------------------- curves

fn apply_curves_inner(
    env: &mut JNIEnv,
    pixels: &JByteArray,
    width: jint,
    height: jint,
    master: &JString,
    r: &JString,
    g: &JString,
    b: &JString,
) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let (m, rr, gg, bb) = (
        read_string(env, master)?,
        read_string(env, r)?,
        read_string(env, g)?,
        read_string(env, b)?,
    );
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let lut_m = build_lut(&m);
    let lut_r = build_lut(&rr);
    let lut_g = build_lut(&gg);
    let lut_b = build_lut(&bb);
    crate::curves::apply_curves(&mut img, lut_m.as_ref(), lut_r.as_ref(), lut_g.as_ref(), lut_b.as_ref());
    Ok(img.into_raw())
}

fn build_lut(json: &str) -> Option<[u8; 256]> {
    let pts = crate::curves::parse_points(json).ok()?;
    if pts.is_empty() {
        None
    } else {
        Some(crate::curves::pchip_lut(&pts))
    }
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_applyCurves<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    master: JString<'local>,
    r: JString<'local>,
    g: JString<'local>,
    b: JString<'local>,
) -> JByteArray<'local> {
    let r2 = catch_unwind(AssertUnwindSafe(|| apply_curves_inner(&mut env, &pixels, width, height, &master, &r, &g, &b)))
        .unwrap_or_else(|_| Err("panic in applyCurves".into()));
    bytes_or_empty(&mut env, r2)
}

// ---------------------------------------------------------------- tilt shift

fn tilt_shift_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, json: &JString) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let cfg = read_string(env, json)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let p = crate::transform::TiltShiftParams::from_json(&cfg)?;
    let out = crate::transform::tilt_shift(&img, &p);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_applyTiltShift<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    json: JString<'local>,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| tilt_shift_inner(&mut env, &pixels, width, height, &json)))
        .unwrap_or_else(|_| Err("panic in applyTiltShift".into()));
    bytes_or_empty(&mut env, r)
}

// ---------------------------------------------------------------- geometry

fn rotate_fine_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, angle: jfloat) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let out = crate::transform::rotate_fine(&img, angle);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_rotateFine<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    angle: jfloat,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| rotate_fine_inner(&mut env, &pixels, width, height, angle)))
        .unwrap_or_else(|_| Err("panic in rotateFine".into()));
    bytes_or_empty(&mut env, r)
}

fn flip_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, horizontal: jboolean) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let out = crate::transform::flip(&img, horizontal != 0);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_flipImage<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    horizontal: jboolean,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| flip_inner(&mut env, &pixels, width, height, horizontal)))
        .unwrap_or_else(|_| Err("panic in flipImage".into()));
    bytes_or_empty(&mut env, r)
}

fn resize_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, tw: jint, th: jint) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let out = crate::transform::resize(&img, tw as u32, th as u32);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_resizeImage<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    tw: jint,
    th: jint,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| resize_inner(&mut env, &pixels, width, height, tw, th)))
        .unwrap_or_else(|_| Err("panic in resizeImage".into()));
    bytes_or_empty(&mut env, r)
}

fn perspective_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, corners: &JString, out_w: jint, out_h: jint) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let cfg = read_string(env, corners)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let quad = parse_corners(&cfg)?;
    let out = crate::perspective::apply_perspective(&img, quad, out_w as u32, out_h as u32);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_applyPerspective<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    corners: JString<'local>,
    out_w: jint,
    out_h: jint,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| perspective_inner(&mut env, &pixels, width, height, &corners, out_w, out_h)))
        .unwrap_or_else(|_| Err("panic in applyPerspective".into()));
    bytes_or_empty(&mut env, r)
}

fn free_crop_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, polygon: &JString) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let cfg = read_string(env, polygon)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let poly = parse_polygon(&cfg)?;
    let out = crate::transform::free_crop(&img, &poly);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_freeCrop<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    polygon: JString<'local>,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| free_crop_inner(&mut env, &pixels, width, height, &polygon)))
        .unwrap_or_else(|_| Err("panic in freeCrop".into()));
    bytes_or_empty(&mut env, r)
}

fn shape_crop_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, shape: &JString, json: &JString) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let (shape_s, cfg) = (read_string(env, shape)?, read_string(env, json)?);
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let p = crate::transform::ShapeParams::from_json(&cfg)?;
    let out = crate::transform::shape_crop(&img, &shape_s, &p);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_shapeCrop<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    shape: JString<'local>,
    json: JString<'local>,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| shape_crop_inner(&mut env, &pixels, width, height, &shape, &json)))
        .unwrap_or_else(|_| Err("panic in shapeCrop".into()));
    bytes_or_empty(&mut env, r)
}

// ---------------------------------------------------------------- mask tools

fn dispersion_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, mask: &JByteArray, json: &JString) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let mk = read_bytes(env, mask)?;
    let cfg = read_string(env, json)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let p = crate::dispersion::DispersionParams::from_json(&cfg)?;
    let out = crate::dispersion::apply_dispersion(&img, &mk, &p);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_applyDispersion<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    mask: JByteArray<'local>,
    json: JString<'local>,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| dispersion_inner(&mut env, &pixels, width, height, &mask, &json)))
        .unwrap_or_else(|_| Err("panic in applyDispersion".into()));
    bytes_or_empty(&mut env, r)
}

fn motion_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, mask: &JByteArray, json: &JString) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let mk = read_bytes(env, mask)?;
    let cfg = read_string(env, json)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let v: serde_json::Value = serde_json::from_str(&cfg).map_err(|e| format!("bad motion json: {e}"))?;
    let angle = v.get("angle").and_then(|x| x.as_f64()).unwrap_or(0.0) as f32;
    let steps = v.get("steps").and_then(|x| x.as_i64()).unwrap_or(8).clamp(2, 24) as usize;
    let strength = v.get("strength").and_then(|x| x.as_f64()).unwrap_or(0.7) as f32;
    let out = crate::dispersion::motion_trail(&img, &mk, angle, steps, strength);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_applyMotionTrail<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    mask: JByteArray<'local>,
    json: JString<'local>,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| motion_inner(&mut env, &pixels, width, height, &mask, &json)))
        .unwrap_or_else(|_| Err("panic in applyMotionTrail".into()));
    bytes_or_empty(&mut env, r)
}

fn warp_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, json: &JString) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let cfg = read_string(env, json)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let strokes = crate::warp::parse_strokes(&cfg)?;
    let out = crate::warp::apply_warp(&img, &strokes);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_applyWarp<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    json: JString<'local>,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| warp_inner(&mut env, &pixels, width, height, &json)))
        .unwrap_or_else(|_| Err("panic in applyWarp".into()));
    bytes_or_empty(&mut env, r)
}

fn clone_stamp_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, json: &JString) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let cfg = read_string(env, json)?;
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    #[derive(serde::Deserialize)]
    struct DabsRaw {
        dabs: Vec<DabRaw>,
    }
    #[derive(serde::Deserialize)]
    #[serde(default)]
    struct DabRaw {
        sx: f32,
        sy: f32,
        tx: f32,
        ty: f32,
        radius: f32,
        hardness: f32,
    }
    impl Default for DabRaw {
        fn default() -> Self {
            Self { sx: 0.0, sy: 0.0, tx: 0.0, ty: 0.0, radius: 24.0, hardness: 0.6 }
        }
    }
    let raw: DabsRaw = serde_json::from_str(&cfg).map_err(|e| format!("bad clone json: {e}"))?;
    let dabs: Vec<crate::retouch::CloneDab> = raw
        .dabs
        .into_iter()
        .map(|d| crate::retouch::CloneDab { sx: d.sx, sy: d.sy, tx: d.tx, ty: d.ty, radius: d.radius, hardness: d.hardness })
        .collect();
    crate::retouch::clone_stamp(&mut img, &dabs);
    Ok(img.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_cloneStamp<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    json: JString<'local>,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| clone_stamp_inner(&mut env, &pixels, width, height, &json)))
        .unwrap_or_else(|_| Err("panic in cloneStamp".into()));
    bytes_or_empty(&mut env, r)
}

fn inpaint_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, mask: &JByteArray, radius: jint) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let mk = read_bytes(env, mask)?;
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    crate::inpaint_telea::inpaint(&mut img, &mk, radius.max(2) as usize);
    Ok(img.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_inpaintTelea<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    mask: JByteArray<'local>,
    radius: jint,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| inpaint_inner(&mut env, &pixels, width, height, &mask, radius)))
        .unwrap_or_else(|_| Err("panic in inpaintTelea".into()));
    bytes_or_empty(&mut env, r)
}

fn refine_matte_inner(env: &mut JNIEnv, rgb: &JByteArray, alpha: &JByteArray, width: jint, height: jint, radius: jint, eps: jfloat) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, rgb)?;
    let al = read_bytes(env, alpha)?;
    let img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    let out = crate::matting::refine_matte(&img, &al, radius as usize, eps.max(1e-6));
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_refineMatte<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    rgb: JByteArray<'local>,
    alpha: JByteArray<'local>,
    width: jint,
    height: jint,
    radius: jint,
    eps: jfloat,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| refine_matte_inner(&mut env, &rgb, &alpha, width, height, radius, eps)))
        .unwrap_or_else(|_| Err("panic in refineMatte".into()));
    bytes_or_empty(&mut env, r)
}

// ---------------------------------------------------------------- blending / retouch

fn blend_layers_inner(env: &mut JNIEnv, base: &JByteArray, over: &JByteArray, width: jint, height: jint, mode: &JString, opacity: jfloat) -> Result<Vec<u8>, String> {
    let b = read_bytes(env, base)?;
    let o = read_bytes(env, over)?;
    let mode_s = read_string(env, mode)?;
    let base_img = crate::rgba_to_image(&b, width as u32, height as u32)?;
    let over_img = crate::rgba_to_image(&o, width as u32, height as u32)?;
    let out = crate::blend::blend_layers(&base_img, &over_img, crate::blend::parse_blend(&mode_s), opacity);
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_blendLayers<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    base: JByteArray<'local>,
    over: JByteArray<'local>,
    width: jint,
    height: jint,
    mode: JString<'local>,
    opacity: jfloat,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| blend_layers_inner(&mut env, &base, &over, width, height, &mode, opacity)))
        .unwrap_or_else(|_| Err("panic in blendLayers".into()));
    bytes_or_empty(&mut env, r)
}

fn spot_heal_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, x: jfloat, y: jfloat, radius: jfloat) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    crate::retouch::spot_heal(&mut img, x, y, radius);
    Ok(img.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_spotHeal<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    x: jfloat,
    y: jfloat,
    radius: jfloat,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| spot_heal_inner(&mut env, &pixels, width, height, x, y, radius)))
        .unwrap_or_else(|_| Err("panic in spotHeal".into()));
    bytes_or_empty(&mut env, r)
}

fn smooth_skin_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, strength: jfloat) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    crate::matting::guided_smooth(&mut img, strength.clamp(0.0, 1.0));
    Ok(img.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_smoothSkin<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    strength: jfloat,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| smooth_skin_inner(&mut env, &pixels, width, height, strength)))
        .unwrap_or_else(|_| Err("panic in smoothSkin".into()));
    bytes_or_empty(&mut env, r)
}

fn dodge_inner(env: &mut JNIEnv, pixels: &JByteArray, width: jint, height: jint, x: jfloat, y: jfloat, radius: jfloat, strength: jfloat) -> Result<Vec<u8>, String> {
    let px = read_bytes(env, pixels)?;
    let mut img = crate::rgba_to_image(&px, width as u32, height as u32)?;
    crate::retouch::dodge_region(&mut img, x, y, radius, strength);
    Ok(img.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_dodgeRegion<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    x: jfloat,
    y: jfloat,
    radius: jfloat,
    strength: jfloat,
) -> JByteArray<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| dodge_inner(&mut env, &pixels, width, height, x, y, radius, strength)))
        .unwrap_or_else(|_| Err("panic in dodgeRegion".into()));
    bytes_or_empty(&mut env, r)
}

// ---------------------------------------------------------------- collage / dedup

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_collageLayout<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    mode: JString<'local>,
    count: jint,
    canvas_w: jfloat,
    canvas_h: jfloat,
    seed: jlong,
    border: jfloat,
    radius: jfloat,
    gap: jfloat,
) -> JString<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| -> Result<String, String> {
        let mode_s = read_string(&mut env, &mode)?;
        crate::collage::layout_json(
            &mode_s,
            count.max(1) as usize,
            canvas_w,
            canvas_h,
            seed.max(0) as u64,
            border,
            radius,
            gap,
        )
    }))
    .unwrap_or_else(|_| Err("panic in collageLayout".into()));
    string_or_empty(&mut env, r)
}

fn hash_file(path: &str, full: bool) -> Result<String, String> {
    use std::io::{Read, Seek};
    let meta = std::fs::metadata(path).map_err(|e| format!("stat: {e}"))?;
    let size = meta.len();
    let mut f = std::fs::File::open(path).map_err(|e| format!("open: {e}"))?;
    let mut hasher = blake3::Hasher::new();
    hasher.update(&size.to_le_bytes());
    if full {
        let mut buf = vec![0u8; 65536];
        loop {
            let n = f.read(&mut buf).map_err(|e| format!("read: {e}"))?;
            if n == 0 {
                break;
            }
            hasher.update(&buf[..n]);
        }
    } else {
        const WINDOW: u64 = 262_144;
        let head = WINDOW.min(size) as usize;
        let mut buf = vec![0u8; head];
        f.read_exact(&mut buf).map_err(|e| format!("read head: {e}"))?;
        hasher.update(&buf);
        if size > 3 * WINDOW {
            f.seek(std::io::SeekFrom::End(-(WINDOW as i64))).map_err(|e| format!("seek: {e}"))?;
            let mut tail = vec![0u8; WINDOW as usize];
            f.read_exact(&mut tail).map_err(|e| format!("read tail: {e}"))?;
            hasher.update(&tail);
        }
    }
    Ok(hasher.finalize().to_hex().to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_arwalabs_picxel_PicxelRustBridge_computeFileHash<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    full: jboolean,
) -> JString<'local> {
    let r = catch_unwind(AssertUnwindSafe(|| -> Result<String, String> {
        let p = read_string(&mut env, &path)?;
        hash_file(&p, full != 0)
    }))
    .unwrap_or_else(|_| Err("panic in computeFileHash".into()));
    string_or_empty(&mut env, r)
}
