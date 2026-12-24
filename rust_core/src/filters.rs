// filters.rs — The Effects engine. Every effect is a real, pure-Rust
// implementation with strength / fade / blend-mode control.
// Effect ids are matched by the Kotlin EffectsPanel.

use crate::{clamp_u8, gaussian_blur_rgb, hash_prng, luma, sample_bilinear, smoothstep, Img};
use rayon::prelude::*;

/// Apply one named effect. strength/fade in 0..1, blend: 0=normal,
/// 1=multiply, 2=screen, 3=overlay, 4=soft light, angle in degrees.
pub fn apply_effect(img: &Img, id: &str, strength: f32, fade: f32, blend: u8, angle: f32) -> Img {
    let s = strength.clamp(0.0, 1.0);
    let mut result = match id {
        "none" => img.clone(),
        "hdr_one" => hdr_one(img, s),
        "lucky" => im_feeling_lucky(img, s),
        "soft_focus" => soft_focus(img, s),
        "glow" => soft_focus(img, (s * 1.3).clamp(0.0, 1.0)),
        "sharpen" => unsharp(img, s * 1.6, 1.6),
        "warmify" => warmify(img, s),
        "cross_process" => cross_process(img, s),
        "bw" => bw(img, s, [0.299, 0.587, 0.114]),
        "bw_red" => bw(img, s, [0.62, 0.29, 0.09]),
        "bw_soft" => bw_soft(img, s),
        "bw_hicon" => bw_high_contrast(img, s),
        "sepia" => sepia(img, s),
        "grain" => film_grain(img, s, 42.0),
        "noise" => film_grain(img, s, 42.0),
        "cinematic1" => cinematic_teal_orange(img, s),
        "cinematic2" => cinematic_matte(img, s),
        "film2" => film_vintage_fade(img, s),
        "vibrance" => vibrance_boost(img, s),
        "vignette_fx" => vignette_fx(img, s),
        "emboss" => convolve(img, &[-2.0, -1.0, 0.0, -1.0, 1.0, 1.0, 0.0, 1.0, 2.0], 0.0, s),
        "edges" => convolve(img, &[0.0, -1.0, 0.0, -1.0, 4.0, -1.0, 0.0, -1.0, 0.0], 0.0, s),
        "blur_gaussian" => blur_gaussian(img, s, angle),
        "blur_motion" => blur_motion(img, s, angle),
        "blur_radial" => blur_radial(img, s),
        // studio filmic grades (Pro Grade / AI Match presets)
        "grade_portra400" | "grade_fuji400h" | "grade_cinestill800t"
        | "grade_teal_orange" | "grade_rich_mono" | "grade_editorial_soft"
        | "grade_warm_golden" | "grade_moody_urban" => {
            crate::filmic::apply_grade(img, id, s)
        }
        _ => img.clone(),
    };
    if fade > 0.001 {
        result = fade_blend(img, &result, fade, blend);
    }
    result
}

#[inline]
fn overlay_px(base: f32, top: f32) -> f32 {
    if base <= 127.5 {
        2.0 * base * top / 255.0
    } else {
        255.0 - 2.0 * (255.0 - base) * (255.0 - top) / 255.0
    }
}

#[inline]
fn soft_light_px(base: f32, top: f32) -> f32 {
    let b = base / 255.0;
    let t = top / 255.0;
    let d = if b <= 0.25 {
        ((16.0 * b - 12.0) * b + 4.0) * b
    } else {
        b.sqrt()
    };
    let r = if t <= 0.5 {
        b - (1.0 - 2.0 * t) * b * (1.0 - b)
    } else {
        b + (2.0 * t - 1.0) * (d - b)
    };
    r * 255.0
}

#[inline]
fn mix(a: f32, b: f32, t: f32) -> f32 {
    a * (1.0 - t) + b * t
}

pub fn fade_blend(orig: &Img, fx: &Img, amount: f32, blend: u8) -> Img {
    let (w, h) = (orig.width(), orig.height());
    let mut out_raw = orig.clone().into_raw();
    let fx_raw = fx.as_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            for c in 0..3 {
                let base = px[c] as f32;
                let top = fx_raw[i * 4 + c] as f32;
                let blended = match blend {
                    1 => base * top / 255.0,
                    2 => crate::screen(base, top),
                    3 => overlay_px(base, top),
                    4 => soft_light_px(base, top),
                    _ => top,
                };
                px[c] = clamp_u8(base * (1.0 - amount) + blended * amount);
            }
        });
    Img::from_raw(w, h, out_raw).unwrap()
}

/// Picasa HDR-ish: shadow lift + highlight compression + large-radius local
/// contrast + gentle saturation boost.
fn hdr_one(img: &Img, s: f32) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let radius = ((w.min(h) as f32) / 7.0).round().max(4.0) as usize;
    let src = img.as_raw();
    let mut plane = vec![0.0f32; w * h];
    for i in 0..w * h {
        plane[i] = luma(src[i * 4] as f32, src[i * 4 + 1] as f32, src[i * 4 + 2] as f32);
    }
    let blurred = crate::box_blur_f32(&plane, w, h, radius);
    let mut out_raw = img.clone().into_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            for c in 0..3 {
                let mut v = px[c] as f32;
                // shadow lift + highlight compress (filmic-ish)
                let lv: f32 = v / 255.0f32;
                let lifted: f32 = lv.powf(0.82f32);
                let compressed: f32 = 1.0f32 - (1.0f32 - lifted).powf(1.18f32);
                v = compressed * 255.0f32;
                // local contrast
                let detail = plane[i] - blurred[i];
                v += detail * 0.38 * s;
                // subtle saturation based on original channel values
                let gray = luma(px[0] as f32, px[1] as f32, px[2] as f32);
                let v2 = gray + (v - gray) * (1.0 + 0.22 * s);
                px[c] = clamp_u8(v2);
            }
        });
    Img::from_raw(w as u32, h as u32, out_raw).unwrap()
}

/// I'm Feeling Lucky: per-channel auto-levels from histogram percentiles,
/// gray-world white balance and mild vibrance.
fn im_feeling_lucky(img: &Img, s: f32) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let n = w * h;
    let src = img.as_raw();
    let mut luts = [[0u8; 256]; 3];
    let mut means = [0.0f32; 3];
    for c in 0..3 {
        let mut hist = [0u64; 256];
        for i in 0..n {
            hist[src[i * 4 + c] as usize] += 1;
        }
        let total = n as f64;
        let low_target = total * 0.004;
        let high_target = total * 0.996;
        let mut acc = 0u64;
        let mut lo = 0u8;
        let mut hi = 255u8;
        for (v, &cnt) in hist.iter().enumerate() {
            acc += cnt;
            if acc as f64 >= low_target {
                lo = v as u8;
                break;
            }
        }
        acc = 0;
        for (v, &cnt) in hist.iter().enumerate() {
            acc += cnt;
            if acc as f64 >= high_target {
                hi = v as u8;
                break;
            }
        }
        if hi <= lo {
            hi = (lo + 1).min(255);
        }
        let span = (hi - lo) as f32;
        let mut mean = 0.0f64;
        for v in 0..256usize {
            mean += (hist[v] as f64) * v as f64;
            let mapped = ((v as f32 - lo as f32) / span * 255.0).clamp(0.0, 255.0);
            let ident = v as f32;
            luts[c][v] = clamp_u8(ident * (1.0 - s) + mapped * s);
        }
        means[c] = (mean / total) as f32;
    }
    // gray-world white balance factors blended by strength
    let avg = (means[0] + means[1] + means[2]) / 3.0;
    let f = [
        1.0f32 + (avg / means[0].max(1.0) - 1.0) * 0.5 * s,
        1.0f32 + (avg / means[1].max(1.0) - 1.0) * 0.5 * s,
        1.0f32 + (avg / means[2].max(1.0) - 1.0) * 0.5 * s,
    ];
    let mut out_raw = img.clone().into_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .for_each(|px| {
            for c in 0..3 {
                let v = luts[c][px[c] as usize] as f32 * f[c];
                px[c] = clamp_u8(v);
            }
            // mild vibrance
            let mx = px[0].max(px[1]).max(px[2]);
            let mn = px[0].min(px[1]).min(px[2]);
            let gray = luma(px[0] as f32, px[1] as f32, px[2] as f32);
            let boost = 1.0 + 0.18 * s * (1.0 - (mx - mn) as f32 / 255.0);
            for c in 0..3 {
                px[c] = clamp_u8(gray + (px[c] as f32 - gray) * boost);
            }
        });
    Img::from_raw(w as u32, h as u32, out_raw).unwrap()
}

/// Soft Focus & Glow: gaussian blur screen-blended at strength.
fn soft_focus(img: &Img, s: f32) -> Img {
    let radius = ((img.width().min(img.height()) as f32) / 40.0).max(2.0) * (0.5 + s);
    let blurred = gaussian_blur_rgb(img, radius);
    let b = blurred.as_raw();
    let mut out_raw = img.clone().into_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            for c in 0..3 {
                let base = px[c] as f32;
                let glow = crate::screen(base, b[i * 4 + c] as f32);
                px[c] = clamp_u8(base + (glow - base) * s * 0.8);
            }
        });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

/// Unsharp mask sharpening.
pub fn unsharp(img: &Img, amount: f32, sigma: f32) -> Img {
    let blurred = gaussian_blur_rgb(img, sigma);
    let b = blurred.as_raw();
    let mut out_raw = img.clone().into_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            for c in 0..3 {
                let base = px[c] as f32;
                let detail = base - b[i * 4 + c] as f32;
                px[c] = clamp_u8(base + detail * amount);
            }
        });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

fn warmify(img: &Img, s: f32) -> Img {
    let mut out_raw = img.clone().into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let r = px[0] as f32;
        let g = px[1] as f32;
        let b = px[2] as f32;
        px[0] = clamp_u8(r * (1.0 + 0.10 * s) + 8.0 * s);
        px[1] = clamp_u8(g + 3.0 * s);
        px[2] = clamp_u8(b * (1.0 - 0.10 * s));
    });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

fn cross_process(img: &Img, s: f32) -> Img {
    let mut out_raw = img.clone().into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let r_curve = |v: f32| 255.0 * smoothstep(0.0, 1.0, (v / 255.0).powf(0.85) * 0.9 + 0.10);
        let g_curve = |v: f32| 255.0 * ((v / 255.0).powf(1.05) * 1.02).clamp(0.0, 1.0);
        let b_curve = |v: f32| {
            let t = v / 255.0;
            255.0 * (t * t * 0.85 + 0.06 * t).clamp(0.0, 1.0)
        };
        px[0] = clamp_u8(mix(px[0] as f32, r_curve(px[0] as f32), s));
        px[1] = clamp_u8(mix(px[1] as f32, g_curve(px[1] as f32), s));
        px[2] = clamp_u8(mix(px[2] as f32, b_curve(px[2] as f32), s));
    });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

/// Monochrome with channel weights (0.299/0.587/0.114 or red-filter style).
fn bw(img: &Img, s: f32, weights: [f32; 3]) -> Img {
    let mut out_raw = img.clone().into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let gray = px[0] as f32 * weights[0] + px[1] as f32 * weights[1] + px[2] as f32 * weights[2];
        for c in 0..3 {
            px[c] = clamp_u8(mix(px[c] as f32, gray, s));
        }
    });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

fn bw_soft(img: &Img, s: f32) -> Img {
    let mut out = bw(img, s, [0.30, 0.55, 0.15]);
    let mut out_raw = out.into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let gray = px[0] as f32;
        let lifted = gray * 0.90 + 26.0;
        for c in 0..3 {
            px[c] = clamp_u8(mix(gray, lifted, s));
        }
    });
    let (w, h) = (img.width(), img.height());
    out = Img::from_raw(w, h, out_raw).unwrap();
    out
}

fn bw_high_contrast(img: &Img, s: f32) -> Img {
    let mut out = bw(img, s, [0.33, 0.50, 0.17]);
    let mut out_raw = out.into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let gray = px[0] as f32;
        let hc = 255.0 * smoothstep(0.32, 0.72, gray / 255.0);
        for c in 0..3 {
            px[c] = clamp_u8(mix(gray, hc, s));
        }
    });
    let (w, h) = (img.width(), img.height());
    out = Img::from_raw(w, h, out_raw).unwrap();
    out
}

fn sepia(img: &Img, s: f32) -> Img {
    let mut out_raw = img.clone().into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let gray = px[0] as f32 * 0.299 + px[1] as f32 * 0.587 + px[2] as f32 * 0.114;
        let t = gray / 255.0;
        let sr = 255.0 * (t * 1.07 + 0.10).clamp(0.0, 1.0);
        let sg = 255.0 * (t * 0.90 + 0.04).clamp(0.0, 1.0);
        let sb = 255.0 * (t * 0.65).clamp(0.0, 1.0);
        px[0] = clamp_u8(mix(px[0] as f32, sr, s));
        px[1] = clamp_u8(mix(px[1] as f32, sg, s));
        px[2] = clamp_u8(mix(px[2] as f32, sb, s));
    });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

fn film_grain(img: &Img, s: f32, sigma: f32) -> Img {
    let (w, h) = (img.width() as u32, img.height() as u32);
    let mut out_raw = img.clone().into_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            let x = (i as u32) % w;
            let y = (i as u32) / w;
            let n1 = hash_prng(x, y, 991) - 0.5;
            let n2 = hash_prng(y, x, 993) - 0.5;
            let noise = (n1 + n2) * sigma * s;
            let gray = luma(px[0] as f32, px[1] as f32, px[2] as f32);
            for c in 0..3 {
                let atten = 1.0 - (px[c] as f32 / 255.0 - 0.5).abs();
                px[c] = clamp_u8(gray + noise * atten);
            }
        });
    Img::from_raw(w, h, out_raw).unwrap()
}

fn cinematic_teal_orange(img: &Img, s: f32) -> Img {
    let mut out_raw = img.clone().into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let gray = luma(px[0] as f32, px[1] as f32, px[2] as f32) / 255.0;
        let shadow_w = smoothstep(0.55, 0.0, gray);
        let high_w = smoothstep(0.45, 1.0, gray);
        let tr = px[0] as f32 + high_w * 24.0 * s - shadow_w * 12.0 * s;
        let tg = px[1] as f32 + high_w * 10.0 * s + shadow_w * 4.0 * s;
        let tb = px[2] as f32 - high_w * 18.0 * s + shadow_w * 26.0 * s;
        let nr = (tr - 128.0) * (1.0 + 0.08 * s) + 128.0;
        let ng = (tg - 128.0) * (1.0 + 0.08 * s) + 128.0;
        let nb = (tb - 128.0) * (1.0 + 0.08 * s) + 128.0;
        px[0] = clamp_u8(nr);
        px[1] = clamp_u8(ng);
        px[2] = clamp_u8(nb);
    });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

fn cinematic_matte(img: &Img, s: f32) -> Img {
    let mut out_raw = img.clone().into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let gray = luma(px[0] as f32, px[1] as f32, px[2] as f32);
        for c in 0..3 {
            let v = px[c] as f32;
            let g2 = gray + (v - gray) * (1.0 - 0.12 * s);
            let lifted = g2 * 0.94 + 16.0 * s;
            let cooled = if c == 2 {
                lifted + 8.0 * s * smoothstep(0.5, 1.0, gray / 255.0)
            } else {
                lifted
            };
            px[c] = clamp_u8(mix(v, cooled, s));
        }
    });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

fn film_vintage_fade(img: &Img, s: f32) -> Img {
    let mut out_raw = img.clone().into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let gray = luma(px[0] as f32, px[1] as f32, px[2] as f32);
        for c in 0..3 {
            let v = px[c] as f32;
            let desat = gray + (v - gray) * (1.0 - 0.20 * s);
            let faded = desat * 0.90 + 20.0 * s;
            let warm = match c {
                0 => faded + 14.0 * s,
                1 => faded + 6.0 * s,
                _ => faded - 6.0 * s,
            };
            px[c] = clamp_u8(mix(v, warm, s));
        }
    });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

fn vibrance_boost(img: &Img, s: f32) -> Img {
    let mut out_raw = img.clone().into_raw();
    out_raw.par_chunks_exact_mut(4).for_each(|px| {
        let mx = px[0].max(px[1]).max(px[2]);
        let mn = px[0].min(px[1]).min(px[2]);
        let gray = luma(px[0] as f32, px[1] as f32, px[2] as f32);
        let boost = 1.0 + s * (1.0 - (mx - mn) as f32 / 255.0);
        for c in 0..3 {
            px[c] = clamp_u8(gray + (px[c] as f32 - gray) * boost);
        }
    });
    let (w, h) = (img.width(), img.height());
    Img::from_raw(w, h, out_raw).unwrap()
}

fn vignette_fx(img: &Img, s: f32) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let (cx, cy) = (w as f32 / 2.0, h as f32 / 2.0);
    let max_d = (cx * cx + cy * cy).sqrt();
    let mut out_raw = img.clone().into_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            let x = (i % w) as f32;
            let y = (i / w) as f32;
            let d = ((x - cx) * (x - cx) + (y - cy) * (y - cy)).sqrt() / max_d;
            let fall = 1.0 - s * smoothstep(0.35, 1.0, d).powf(1.3);
            for c in 0..3 {
                px[c] = clamp_u8(px[c] as f32 * fall);
            }
        });
    Img::from_raw(w as u32, h as u32, out_raw).unwrap()
}

/// Generic 3x3 convolution over RGB with mix-back.
pub fn convolve(img: &Img, kernel: &[f32; 9], bias: f32, strength: f32) -> Img {
    let (w, h) = (img.width() as i32, img.height() as i32);
    let mut out = img.clone();
    for y in 0..h {
        for x in 0..w {
            let mut acc = [0.0f32; 3];
            for ky in -1..=1i32 {
                for kx in -1..=1i32 {
                    let sx = (x + kx).clamp(0, w - 1) as u32;
                    let sy = (y + ky).clamp(0, h - 1) as u32;
                    let p = img.get_pixel(sx, sy).0;
                    let k = kernel[((ky + 1) * 3 + (kx + 1)) as usize];
                    for c in 0..3 {
                        acc[c] += p[c] as f32 * k;
                    }
                }
            }
            let p = img.get_pixel(x as u32, y as u32).0;
            let mut o = [0u8; 4];
            o[3] = p[3];
            for c in 0..3 {
                o[c] = clamp_u8(mix(p[c] as f32, acc[c] + bias, strength));
            }
            out.get_pixel_mut(x as u32, y as u32).0 = o;
        }
    }
    out
}

fn blur_gaussian(img: &Img, s: f32, _angle: f32) -> Img {
    let radius = 1.0 + s * ((img.width().min(img.height()) as f32) / 30.0).max(4.0);
    gaussian_blur_rgb(img, radius)
}

fn blur_motion(img: &Img, s: f32, angle_deg: f32) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let len = 2.0 + s * ((w.min(h) as f32) / 12.0).max(6.0);
    let steps = ((len as usize) / 2).clamp(4, 64);
    let rad = angle_deg.to_radians();
    let (dx, dy) = (rad.cos() * len / 2.0, rad.sin() * len / 2.0);
    let mut out_raw = img.clone().into_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            let x = (i % w) as f32;
            let y = (i / w) as f32;
            let mut acc = [0.0f32; 3];
            for k in 0..steps {
                let t = k as f32 / (steps - 1).max(1) as f32;
                let sx = (x - dx + dx * 2.0 * t).clamp(0.0, (w - 1) as f32);
                let sy = (y - dy + dy * 2.0 * t).clamp(0.0, (h - 1) as f32);
                let sp = sample_bilinear(img, sx, sy);
                for c in 0..3 {
                    acc[c] += sp[c];
                }
            }
            for c in 0..3 {
                px[c] = clamp_u8(acc[c] / steps as f32);
            }
        });
    Img::from_raw(w as u32, h as u32, out_raw).unwrap()
}

fn blur_radial(img: &Img, s: f32) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let (cx, cy) = (w as f32 / 2.0, h as f32 / 2.0);
    let steps = 10usize;
    let max_scale = 0.04 + s * 0.12;
    let mut out_raw = img.clone().into_raw();
    out_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            let x = (i % w) as f32;
            let y = (i / w) as f32;
            let dx = x - cx;
            let dy = y - cy;
            let mut acc = [0.0f32; 3];
            for k in 0..steps {
                let t = k as f32 / steps as f32;
                let scale = 1.0 - max_scale * t;
                let sx = (cx + dx * scale).clamp(0.0, (w - 1) as f32);
                let sy = (cy + dy * scale).clamp(0.0, (h - 1) as f32);
                let sp = sample_bilinear(img, sx, sy);
                for c in 0..3 {
                    acc[c] += sp[c];
                }
            }
            for c in 0..3 {
                px[c] = clamp_u8(acc[c] / steps as f32);
            }
        });
    Img::from_raw(w as u32, h as u32, out_raw).unwrap()
}

/// One-tap Enhance: auto levels + local contrast + unsharp, all scaled by strength.
pub fn auto_enhance(img: &mut Img, strength: f32) {
    let leveled = im_feeling_lucky(img, 0.85 * strength.clamp(0.2, 1.0));
    let radius = ((img.width().min(img.height()) as f32) / 12.0).round().max(3.0) as usize;
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = leveled.as_raw();
    let mut plane = vec![0.0f32; w * h];
    for i in 0..w * h {
        plane[i] = luma(src[i * 4] as f32, src[i * 4 + 1] as f32, src[i * 4 + 2] as f32);
    }
    let blurred = crate::box_blur_f32(&plane, w, h, radius);
    let mut tmp_raw = leveled.into_raw();
    tmp_raw
        .par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            let detail = plane[i] - blurred[i];
            for c in 0..3 {
                px[c] = clamp_u8(px[c] as f32 + detail * 0.30 * strength);
            }
        });
    let tmp = Img::from_raw(w as u32, h as u32, tmp_raw).unwrap();
    let sharp = unsharp(&tmp, 0.55 * strength, 1.4);
    *img = sharp;
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_img() -> Img {
        let mut buf = Vec::with_capacity(16 * 16 * 4);
        for y in 0..16u32 {
            for x in 0..16u32 {
                let v = (x * 16) as u8;
                buf.extend_from_slice(&[v, 128, 255 - v, 255]);
            }
        }
        crate::rgba_to_image(&buf, 16, 16).unwrap()
    }

    #[test]
    fn test_all_effects_run() {
        let ids = [
            "none", "hdr_one", "lucky", "soft_focus", "glow", "sharpen", "warmify",
            "cross_process", "bw", "bw_red", "bw_soft", "bw_hicon", "sepia", "grain",
            "cinematic1", "cinematic2", "film2", "vibrance", "vignette_fx", "emboss",
            "edges", "blur_gaussian", "blur_motion", "blur_radial",
        ];
        let img = test_img();
        for id in ids {
            let out = apply_effect(&img, id, 0.8, 0.0, 0, 45.0);
            assert_eq!(out.width(), 16);
        }
    }

    #[test]
    fn test_fade_blend() {
        let img = test_img();
        let fx = apply_effect(&img, "hdr_one", 1.0, 0.0, 0, 0.0);
        let faded = fade_blend(&img, &fx, 0.5, 0);
        assert_eq!(faded.width(), 16);
    }

    #[test]
    fn test_auto_enhance() {
        let mut img = test_img();
        auto_enhance(&mut img, 0.8);
        assert_eq!(img.width(), 16);
    }
}
