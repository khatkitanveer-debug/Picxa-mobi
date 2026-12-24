// filmic.rs — Studio filmic color science: authentic film emulation grades
// and one-tap AI Auto image analysis.
//
// apply_grade(id, strength):
//   Every grade is a parametric film stock model — a tone curve with matte
//   black lift, a soft highlight shoulder (filmic roll-off), per-channel
//   density curves, split-toning (warm highlights / cool shadows) and
//   luma-attenuated film grain. `strength` blends the transformed result
//   back toward the original (0 = identity), so grades are fully
//   non-destructive and never destroy the photo.
//
// analyze_auto(img):
//   Downsampled luminance histogram + channel statistics -> conservative,
//   balanced Adjust JSON (exposure / shadows / highlights / contrast /
//   clarity / structure / vibrance / saturation / temperature / tint),
//   scaled by the caller's Strength slider in the app.

use crate::{clamp_u8, hash_prng, luma, smoothstep, Img};
use rayon::prelude::*;
use serde::Serialize;

// ----------------------------------------------------------------- helpers

#[inline]
fn mix(a: f32, b: f32, t: f32) -> f32 {
    a * (1.0 - t) + b * t
}

/// Filmic soft shoulder: compress values above `knee` smoothly, keeping
/// 0 -> 0 and 1 -> 1 fixed (normalized so white never dims).
#[inline]
fn shoulder(x: f32, knee: f32, softness: f32) -> f32 {
    if x <= knee || knee >= 1.0 {
        return x;
    }
    let t = (x - knee) / (1.0 - knee);
    let compressed = t / (1.0 + softness * t);
    let norm = 1.0 / (1.0 + softness); // value of compressed at t = 1
    knee + (1.0 - knee) * (compressed / norm)
}

/// Smooth matte S-curve with lifted blacks and soft highlights.
#[inline]
fn filmic_curve(x: f32, contrast: f32, lift: f32) -> f32 {
    // 1. matte black lift (soft floor)
    let floor = lift * 0.10;
    let mut v = floor + x * (1.0 - floor);
    // 2. gentle S-curve around mid gray
    if contrast.abs() > 0.001 {
        let n = v - 0.5;
        let a = 1.4 * contrast;
        let shaped = 0.5 + (n * a).tanh() / (a.tanh()) * 0.5;
        v = mix(v, shaped, contrast.abs().min(1.0));
    }
    v.clamp(0.0, 1.0)
}

/// Per-channel density tilt: shadows/mids/highlights channel gain triple.
#[inline]
fn channel_curve(v: f32, sh: f32, mid: f32, hi: f32) -> f32 {
    let w_hi = smoothstep(0.45, 1.0, v);
    let w_sh = smoothstep(0.55, 0.0, v);
    let w_mid = (1.0 - w_hi) * (1.0 - w_sh);
    v * (1.0 + sh * w_sh + mid * w_mid + hi * w_hi)
}

// ------------------------------------------------------------------ specs

#[derive(Debug, Clone, Copy)]
pub struct GradeSpec {
    pub id: &'static str,
    pub contrast: f32,        // S-curve strength 0..0.5
    pub lift: f32,            // matte black lift 0..0.6
    pub knee: f32,            // highlight shoulder knee 0..1
    pub softness: f32,        // shoulder softness 0..4
    pub r: [f32; 3],          // red shadow/mid/high tilt
    pub g: [f32; 3],
    pub b: [f32; 3],
    pub hi_tint: [f32; 3],    // split-tone highlight push (0..1 scaled)
    pub sh_tint: [f32; 3],    // split-tone shadow push
    pub saturation: f32,      // -1..1
    pub vibrance: f32,        // -1..1 (sat-weighted)
    pub grain: f32,           // 0..1 film grain
}

static GRADES: &[GradeSpec] = &[
    // Kodak Portra 400 — creamy warm skin tones, gentle contrast, airy pastel
    GradeSpec {
        id: "grade_portra400",
        contrast: 0.14, lift: 0.22, knee: 0.82, softness: 1.4,
        r: [0.030, 0.020, 0.040], g: [0.012, 0.008, 0.010], b: [-0.020, -0.012, -0.030],
        hi_tint: [0.045, 0.020, -0.020], sh_tint: [0.010, 0.008, -0.012],
        saturation: -0.06, vibrance: 0.10, grain: 0.30,
    },
    // Fuji Pro 400H — airy mint shadows, soft pastel highlights, low contrast
    GradeSpec {
        id: "grade_fuji400h",
        contrast: 0.09, lift: 0.30, knee: 0.78, softness: 1.8,
        r: [-0.010, -0.006, -0.012], g: [0.018, 0.010, 0.014], b: [0.020, 0.014, 0.026],
        hi_tint: [0.010, 0.014, 0.008], sh_tint: [-0.008, 0.020, 0.026],
        saturation: -0.10, vibrance: 0.06, grain: 0.22,
    },
    // CineStill 800T — tungsten cinema look, red halation highlights, teal shadows
    GradeSpec {
        id: "grade_cinestill800t",
        contrast: 0.20, lift: 0.12, knee: 0.72, softness: 2.0,
        r: [-0.014, -0.008, 0.050], g: [-0.004, 0.000, -0.004], b: [0.024, 0.014, 0.010],
        hi_tint: [0.055, 0.018, -0.010], sh_tint: [-0.012, 0.010, 0.030],
        saturation: 0.05, vibrance: 0.10, grain: 0.34,
    },
    // Teal & Orange — classic blockbuster grade
    GradeSpec {
        id: "grade_teal_orange",
        contrast: 0.24, lift: 0.10, knee: 0.76, softness: 1.6,
        r: [0.012, 0.006, 0.030], g: [0.000, 0.000, 0.004], b: [-0.004, 0.004, 0.020],
        hi_tint: [0.060, 0.026, -0.040], sh_tint: [-0.030, 0.020, 0.048],
        saturation: 0.04, vibrance: 0.12, grain: 0.14,
    },
    // Rich Monochrome — deep silver B&W with luminous highlights
    GradeSpec {
        id: "grade_rich_mono",
        contrast: 0.30, lift: 0.06, knee: 0.80, softness: 1.5,
        r: [0.0, 0.0, 0.0], g: [0.0, 0.0, 0.0], b: [0.0, 0.0, 0.0],
        hi_tint: [0.0, 0.0, 0.0], sh_tint: [0.0, 0.0, 0.0],
        saturation: -1.0, vibrance: 0.0, grain: 0.42,
    },
    // Editorial Soft — creamy low-contrast magazine finish
    GradeSpec {
        id: "grade_editorial_soft",
        contrast: 0.05, lift: 0.34, knee: 0.74, softness: 2.2,
        r: [0.016, 0.010, 0.018], g: [0.008, 0.004, 0.008], b: [0.006, 0.004, 0.010],
        hi_tint: [0.020, 0.016, 0.012], sh_tint: [0.008, 0.006, 0.010],
        saturation: -0.12, vibrance: 0.08, grain: 0.16,
    },
    // Warm Golden — sun-kissed golden hour warmth
    GradeSpec {
        id: "grade_warm_golden",
        contrast: 0.15, lift: 0.16, knee: 0.80, softness: 1.5,
        r: [0.030, 0.018, 0.036], g: [0.014, 0.008, 0.012], b: [-0.026, -0.016, -0.034],
        hi_tint: [0.055, 0.032, -0.026], sh_tint: [0.016, 0.008, -0.018],
        saturation: 0.06, vibrance: 0.10, grain: 0.18,
    },
    // Moody Urban — desaturated, cool deep shadows, cinematic brood
    GradeSpec {
        id: "grade_moody_urban",
        contrast: 0.22, lift: 0.04, knee: 0.78, softness: 1.7,
        r: [-0.016, -0.010, -0.020], g: [-0.008, -0.004, -0.010], b: [0.014, 0.008, 0.020],
        hi_tint: [0.010, 0.014, 0.018], sh_tint: [-0.020, 0.006, 0.034],
        saturation: -0.24, vibrance: 0.05, grain: 0.26,
    },
];

pub fn grade_ids() -> Vec<&'static str> {
    GRADES.iter().map(|g| g.id).collect()
}

// ----------------------------------------------------------------- engine

/// Apply one filmic grade. strength 0..1 blends the grade over the source,
/// so any strength stays balanced and reversible.
pub fn apply_grade(img: &Img, id: &str, strength: f32) -> Img {
    let spec = GRADES.iter().find(|g| g.id == id).map(|g| *g);
    let Some(g) = spec else { return img.clone() };
    let s = strength.clamp(0.0, 1.0);
    if s < 0.001 {
        return img.clone();
    }
    let (w, h) = (img.width(), img.height());
    let n = (w as usize) * (h as usize);
    let src = img.as_raw();
    let mut out_raw = Vec::with_capacity(n * 4);
    out_raw.extend_from_slice(src);

    let seed = 917u32;
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            let x = (i as u32) % w;
            let y = (i as u32) / w;
            let o = [px[0] as f32 / 255.0, px[1] as f32 / 255.0, px[2] as f32 / 255.0];

            // 1. filmic tone curve + per-channel density curves
            let mut c = [0.0f32; 3];
            for k in 0..3 {
                let t3 = match k { 0 => g.r, 1 => g.g, _ => g.b };
                let (sh, mid, hi) = (t3[0], t3[1], t3[2]);
                let v = filmic_curve(o[k], g.contrast, g.lift);
                let v = shoulder(v, g.knee, g.softness);
                c[k] = channel_curve(v, sh, mid, hi).clamp(0.0, 1.0);
            }

            // 2. split-toning: warm/cool push by luminance band
            let lum = luma(c[0], c[1], c[2]);
            let wh = smoothstep(0.50, 1.0, lum);
            let ws = smoothstep(0.52, 0.0, lum);
            for k in 0..3 {
                c[k] += g.hi_tint[k] * wh + g.sh_tint[k] * ws;
            }

            // 3. saturation (uniform) then vibrance (sat-weighted, skin-safe)
            let gray = luma(c[0], c[1], c[2]);
            for k in 0..3 {
                c[k] = (gray + (c[k] - gray) * (1.0 + g.saturation * s)).max(0.0);
            }
            let mx = c[0].max(c[1]).max(c[2]);
            let mn = c[0].min(c[1]).min(c[2]);
            let cur_sat = ((mx - mn) / 255.0f32.max(1.0)).clamp(0.0, 1.0);
            let rdom = c[0] > c[1] && c[0] > c[2] && c[0] > 0.28 && cur_sat < 0.55;
            let skin = if rdom { 1.0f32 } else { 0.0 };
            let vib = 1.0 + g.vibrance * s * (1.0 - cur_sat) * (1.0 - 0.6 * skin);
            let gray2 = luma(c[0], c[1], c[2]);
            for k in 0..3 {
                c[k] = gray2 + (c[k] - gray2) * vib;
            }

            // 4. luminous film grain (luma-attenuated, deterministic)
            if g.grain > 0.001 {
                let n1 = hash_prng(x, y, seed) - 0.5;
                let n2 = hash_prng(y, x, seed + 7) - 0.5;
                let noise = (n1 + n2) * 0.5 * 0.16 * g.grain * s;
                for k in 0..3 {
                    let atten = (1.0 - (c[k] - 0.5).abs() * 1.2).max(0.15);
                    c[k] += noise * atten;
                }
            }

            // blend the grade over the original by strength (non-destructive)
            for k in 0..3 {
                px[k] = clamp_u8(mix(o[k], c[k], s) * 255.0);
            }
        });

    Img::from_raw(w, h, out_raw).unwrap()
}

// -------------------------------------------------------------- AI Auto

#[derive(Debug, Clone, Serialize)]
pub struct AutoSuggestion {
    pub exposure: f32,
    pub brightness: f32,
    pub contrast: f32,
    pub clarity: f32,
    pub structure: f32,
    pub vibrance: f32,
    pub saturation: f32,
    pub temperature: f32,
    pub tint: f32,
    pub highlights: f32,
    pub shadows: f32,
    pub whites: f32,
    pub blacks: f32,
}

fn percentile(hist: &[u64; 256], total: u64, q: f32) -> u8 {
    let target = (total as f64 * q as f64) as u64;
    let mut acc = 0u64;
    for (v, &c) in hist.iter().enumerate() {
        acc += c;
        if acc >= target.max(1) {
            return v as u8;
        }
    }
    255
}

/// Analyze the image and return balanced, conservative adjustment values in
/// the -100..100 domain (JSON). The app's Strength slider scales them.
pub fn analyze_auto_json(img: &Img) -> String {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let n = w * h;
    let src = img.as_raw();

    // stride-sampled stats: at most ~160k samples for speed
    let stride = (n / 160_000).clamp(1, 4096);
    let mut hist = [0u64; 256];
    let mut sum_l2 = 0.0f64;
    let mut sum_r = 0.0f64;
    let mut sum_g = 0.0f64;
    let mut sum_b = 0.0f64;
    let mut sum_sat = 0.0f64;
    let mut samples = 0u64;
    let mut i = 0usize;
    while i < n {
        let r = src[i * 4] as f64;
        let g = src[i * 4 + 1] as f64;
        let b = src[i * 4 + 2] as f64;
        let l = 0.299 * r + 0.587 * g + 0.114 * b;
        hist[l as usize] += 1;
        sum_l2 += l * l;
        sum_r += r;
        sum_g += g;
        sum_b += b;
        let mx = r.max(g).max(b);
        let mn = r.min(g).min(b);
        sum_sat += (mx - mn) / 255.0;
        samples += 1;
        i += stride;
    }
    let total = samples.max(1) as f64;
    let mean_wl = (0.299 * sum_r + 0.587 * sum_g + 0.114 * sum_b) / total;
    let std_l = ((sum_l2 / total - mean_wl * mean_wl).max(0.0)).sqrt();
    let mean_r = sum_r / total;
    let mean_g = sum_g / total;
    let mean_b = sum_b / total;
    let mean_sat = (sum_sat / total) as f32;

    let p1 = percentile(&hist, samples, 0.01) as f32;
    let p5 = percentile(&hist, samples, 0.05) as f32;
    let p50 = percentile(&hist, samples, 0.50) as f32;
    let p95 = percentile(&hist, samples, 0.95) as f32;
    let p99 = percentile(&hist, samples, 0.99) as f32;

    // --- balanced, conservative suggestions (-100..100) ---
    // exposure: pull the median toward a comfortable mid tone
    let exposure = (((110.0 - p50) * 0.22).clamp(-22.0, 22.0)).round() as f32;
    // shadows: rescue crushed blacks, tame muddy ones
    let shadows = if p5 < 8.0 {
        ((10.0 - p5) * 2.2).clamp(10.0, 30.0)
    } else if p5 > 40.0 {
        -((p5 - 40.0) * 0.5).clamp(0.0, 12.0)
    } else {
        0.0
    };
    // highlights: recover near-clipping highlights, brighten flat tops
    let highlights = if p95 > 240.0 {
        -(((p95 - 240.0) * 1.6).clamp(6.0, 26.0))
    } else if p95 < 150.0 {
        ((150.0 - p95) * 0.30).clamp(0.0, 14.0)
    } else {
        0.0
    };
    // whites / blacks: gentle endpoint normalization only when needed
    let whites = if p99 > 252.0 { -8.0 } else if p99 < 210.0 { 10.0 } else { 0.0 };
    let blacks = if p1 < 3.0 { 12.0 } else if p1 > 60.0 { -10.0 } else { 0.0 };
    // contrast: nudge stdev toward a natural 46/255 filmic target
    let contrast = (((46.0 - std_l as f32) * 0.55).clamp(-12.0, 24.0)).round();
    // clarity / structure: small amounts, larger on flat images
    let flat = (std_l as f32) < 34.0;
    let clarity = if flat { 10.0 } else { 5.0 };
    let structure = if flat { 6.0 } else { 3.0 };
    // vibrance / saturation: boost dull images, calm loud ones
    let vibrance = if mean_sat < 0.16 {
        ((0.16 - mean_sat) * 130.0).clamp(6.0, 24.0)
    } else if mean_sat > 0.45 {
        -((mean_sat - 0.45) * 55.0).clamp(0.0, 10.0)
    } else {
        4.0
    };
    let saturation = if mean_sat > 0.52 { -6.0 } else { 0.0 };
    // white balance: gray-world neutralization, capped for a natural look
    let temperature = (((mean_b - mean_r) * 0.22).clamp(-18.0, 18.0)).round() as f32;
    let tint = (((mean_g - (mean_r + mean_b) * 0.5) * 0.20).clamp(-12.0, 12.0)).round() as f32;

    let s = AutoSuggestion {
        exposure,
        brightness: 0.0,
        contrast: contrast as f32,
        clarity,
        structure,
        vibrance,
        saturation,
        temperature,
        tint,
        highlights,
        shadows,
        whites,
        blacks,
    };
    serde_json::to_string(&s).unwrap_or_else(|_| "{}".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn gradient_img() -> Img {
        let w = 48u32;
        let h = 48u32;
        let mut buf = Vec::with_capacity((w * h * 4) as usize);
        for y in 0..h {
            for x in 0..w {
                let v = ((x + y) * 255 / (w + h)) as u8;
                buf.extend_from_slice(&[v, (v / 2 + 40) as u8, (255 - v) as u8, 255]);
            }
        }
        crate::rgba_to_image(&buf, w, h).unwrap()
    }

    #[test]
    fn test_all_grades_run_and_strength_zero_identity() {
        let img = gradient_img();
        for id in grade_ids() {
            let out = apply_grade(&img, id, 0.8);
            assert_eq!(out.width(), 48);
        }
        let zero = apply_grade(&img, "grade_portra400", 0.0);
        assert_eq!(zero.get_pixel(10, 10).0, img.get_pixel(10, 10).0);
    }

    #[test]
    fn test_grades_are_deterministic() {
        let img = gradient_img();
        let a = apply_grade(&img, "grade_teal_orange", 0.9);
        let b = apply_grade(&img, "grade_teal_orange", 0.9);
        assert_eq!(a.get_pixel(20, 20).0, b.get_pixel(20, 20).0);
    }

    #[test]
    fn test_matte_lift_raises_blacks() {
        let mut buf = vec![0u8; 8 * 8 * 4];
        for i in 0..64 {
            buf[i * 4] = 6;
            buf[i * 4 + 1] = 6;
            buf[i * 4 + 2] = 6;
            buf[i * 4 + 3] = 255;
        }
        let img = crate::rgba_to_image(&buf, 8, 8).unwrap();
        let out = apply_grade(&img, "grade_editorial_soft", 1.0);
        let p = out.get_pixel(3, 3).0;
        assert!(p[0] > 6, "matte lift must raise pure blacks, got {}", p[0]);
    }

    #[test]
    fn test_unknown_grade_is_identity() {
        let img = gradient_img();
        let out = apply_grade(&img, "nope", 1.0);
        assert_eq!(out.get_pixel(5, 5).0, img.get_pixel(5, 5).0);
    }

    #[test]
    fn test_analyze_auto_sane_json() {
        let img = gradient_img();
        let json = analyze_auto_json(&img);
        let v: serde_json::Value = serde_json::from_str(&json).unwrap();
        let exposure = v["exposure"].as_f64().unwrap();
        assert!(exposure.abs() <= 25.0, "exposure must stay conservative");
        for key in ["contrast", "shadows", "highlights", "vibrance"] {
            let x = v[key].as_f64().unwrap();
            assert!(x.abs() <= 100.0, "{key} out of range");
        }
    }
}
