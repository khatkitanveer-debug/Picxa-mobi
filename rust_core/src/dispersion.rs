// dispersion.rs — Directional particle scatter (Dispersion tool) and the
// masked Motion trail / echo-blur engine. Both consume a user-painted mask.

use crate::{clamp_u8, hash_prng, Img};
use rayon::prelude::*;

#[derive(Debug, Clone, Copy, serde::Deserialize)]
#[serde(default)]
pub struct DispersionParams {
    pub angle: f32,
    pub distance: f32,
    pub density: f32,
    pub fade: f32,
    pub seed: i64,
}

impl Default for DispersionParams {
    fn default() -> Self {
        Self { angle: 0.0, distance: 0.35, density: 0.65, fade: 0.8, seed: 7 }
    }
}

impl DispersionParams {
    pub fn from_json(s: &str) -> Result<Self, String> {
        serde_json::from_str(s).map_err(|e| format!("bad dispersion json: {e}"))
    }
}

/// Chamfer distance transform: how deep inside the mask each pixel sits.
fn mask_depth(mask: &[u8], w: usize, h: usize) -> Vec<f32> {
    const INF: f32 = 1.0e9;
    let mut d = vec![INF; w * h];
    for i in 0..w * h {
        if mask[i] > 127 {
            d[i] = INF;
        } else {
            d[i] = 0.0;
        }
    }
    // forward pass
    for y in 0..h {
        for x in 0..w {
            let i = y * w + x;
            if d[i] == 0.0 {
                continue;
            }
            let mut best = d[i];
            if x > 0 {
                best = best.min(d[i - 1] + 1.0);
            }
            if y > 0 {
                best = best.min(d[i - w] + 1.0);
                if x > 0 {
                    best = best.min(d[i - w - 1] + 1.41);
                }
                if x + 1 < w {
                    best = best.min(d[i - w + 1] + 1.41);
                }
            }
            d[i] = best;
        }
    }
    // backward pass
    for y in (0..h).rev() {
        for x in (0..w).rev() {
            let i = y * w + x;
            if d[i] == 0.0 {
                continue;
            }
            let mut best = d[i];
            if x + 1 < w {
                best = best.min(d[i + 1] + 1.0);
            }
            if y + 1 < h {
                best = best.min(d[i + w] + 1.0);
                if x + 1 < w {
                    best = best.min(d[i + w + 1] + 1.41);
                }
                if x > 0 {
                    best = best.min(d[i + w - 1] + 1.41);
                }
            }
            d[i] = best;
        }
    }
    d
}

/// Scatter: masked pixels dissolve into directional particles.
/// The result keeps untouched pixels intact and adds an alpha channel.
pub fn apply_dispersion(img: &Img, mask: &[u8], p: &DispersionParams) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let n = w * h;
    let depth = mask_depth(mask, w, h);
    let mut max_depth = 0.0f32;
    for &v in depth.iter() {
        if v < 1.0e8 {
            max_depth = max_depth.max(v);
        }
    }
    let max_depth = max_depth.max(1.0);
    let rad = p.angle.to_radians();
    let (dirx, diry) = (rad.cos(), rad.sin());
    let max_shift = p.distance.max(0.02) * (w.min(h) as f32) * 0.6;
    let seed = p.seed as u32;

    // decide dissolution per pixel (deterministic)
    let mut removed = vec![false; n];
    let mut shift = vec![0.0f32; n];
    for y in 0..h {
        for x in 0..w {
            let i = y * w + x;
            if mask[i] <= 127 {
                continue;
            }
            let dnorm = (depth[i] / max_depth).clamp(0.0, 1.0);
            // shallow mask edges dissolve first
            let p_remove = p.density * (1.0 - dnorm * 0.85);
            let r1 = hash_prng(x as u32, y as u32, seed);
            if r1 < p_remove {
                removed[i] = true;
                let r2 = hash_prng(y as u32, x as u32, seed ^ 0x9E37);
                let r3 = hash_prng(x as u32, y as u32, seed ^ 0x51C7);
                let t = r2 * max_shift * (0.35 + 0.65 * (1.0 - dnorm));
                let jitter = (r3 - 0.5) * max_shift * 0.25;
                shift[i] = t;
                let _ = jitter;
            }
        }
    }

    // base output: removed pixels transparent
    let src = img.as_raw();
    let mut out = vec![0u8; n * 4];
    out.par_chunks_exact_mut(4)
        .enumerate()
        .for_each(|(i, px)| {
            if removed[i] {
                px[3] = 0;
            } else {
                px.copy_from_slice(&src[i * 4..i * 4 + 4]);
            }
        });

    // spawn particles from removed pixels
    let spawn = p.density * 0.85;
    for y in 0..h {
        for x in 0..w {
            let i = y * w + x;
            if !removed[i] {
                continue;
            }
            let r4 = hash_prng(x as u32 ^ 0xB7, y as u32, seed ^ 0x33);
            if r4 > spawn {
                continue;
            }
            let t = shift[i] / max_shift.max(1.0);
            let jitter_f = (hash_prng(y as u32, x as u32 ^ 0xA5, seed) - 0.5) * max_shift * 0.30;
            // perpendicular direction
            let px_f = x as f32 + dirx * shift[i] - diry * jitter_f;
            let py_f = y as f32 + diry * shift[i] + dirx * jitter_f;
            let ix = px_f.round() as isize;
            let iy = py_f.round() as isize;
            if ix < 0 || iy < 0 || ix >= w as isize || iy >= h as isize {
                continue;
            }
            let alpha = (255.0 * (1.0 - t) * p.fade.clamp(0.0, 1.0)).clamp(0.0, 255.0) as u32;
            let di = (iy as usize) * w + (ix as usize);
            if !removed[di] {
                continue; // don't paint over solid content
            }
            let d = &mut out[di * 4..di * 4 + 4];
            let a_dst = d[3] as u32;
            if a_dst >= alpha {
                continue;
            }
            let a_f = alpha as f32 / 255.0;
            for c in 0..3 {
                let v = src[i * 4 + c] as f32;
                let dv = d[c] as f32;
                let da = a_dst as f32 / 255.0;
                d[c] = clamp_u8(v * a_f + dv * da * (1.0 - a_f));
            }
            d[3] = alpha as u8;
        }
    }

    Img::from_raw(w as u32, h as u32, out).unwrap()
}

/// Masked motion trail: ghost copies of the masked content echoed along a
/// direction with decreasing alpha; solid mask pixels keep the original.
pub fn motion_trail(img: &Img, mask: &[u8], angle_deg: f32, steps: usize, strength: f32) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let steps = steps.clamp(2, 24);
    let rad = angle_deg.to_radians();
    let (dirx, diry) = (rad.cos(), rad.sin());
    let total = strength * (w.min(h) as f32) * 0.22;
    let mut out = img.clone();

    // farthest ghost first, nearest last; ghosts drawn under mask pixels
    for k in (1..=steps).rev() {
        let t = k as f32 / steps as f32;
        let dist = total * t;
        let alpha = 0.55 * (1.0 - t) * strength.clamp(0.0, 1.0);
        if alpha <= 0.01 {
            continue;
        }
        for y in 0..h {
            for x in 0..w {
                let mi = y * w + x;
                if mask[mi] > 127 {
                    continue; // object itself stays sharp
                }
                // sample the object shifted along the direction
                let sx = (x as f32 - dirx * dist).clamp(0.0, (w - 1) as f32);
                let sy = (y as f32 - diry * dist).clamp(0.0, (h - 1) as f32);
                let sp = crate::sample_bilinear(img, sx, sy);
                if sp[3] < 1.0 {
                    continue;
                }
                // only echo where the object actually exists near the source sample
                let six = sx.round() as usize;
                let siy = sy.round() as usize;
                if mask[siy * w + six] <= 127 {
                    continue;
                }
                let px = out.get_pixel_mut(x as u32, y as u32);
                for c in 0..3 {
                    let base = px[c] as f32;
                    let ghost = sp[c];
                    px[c] = clamp_u8(base * (1.0 - alpha) + ghost * alpha);
                }
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_dispersion_scatters() {
        let w = 48usize;
        let h = 48usize;
        let mut buf = Vec::with_capacity(w * h * 4);
        for _ in 0..w * h {
            buf.extend_from_slice(&[180, 60, 60, 255]);
        }
        let img = crate::rgba_to_image(&buf, w as u32, h as u32).unwrap();
        let mut mask = vec![0u8; w * h];
        for y in 10..20 {
            for x in 10..38 {
                mask[y * w + x] = 255;
            }
        }
        let p = DispersionParams { angle: 20.0, distance: 0.4, density: 0.9, fade: 1.0, seed: 3 };
        let out = apply_dispersion(&img, &mask, &p);
        // some pixels inside the mask must have become transparent
        let mut transparent = 0;
        for y in 10..20 {
            for x in 10..38 {
                if out.get_pixel(x as u32, y as u32).0[3] == 0 {
                    transparent += 1;
                }
            }
        }
        assert!(transparent > 40, "expected dissolved pixels, got {transparent}");
        // background outside the mask must be untouched
        assert_eq!(out.get_pixel(0, 0).0, [180, 60, 60, 255]);
    }

    #[test]
    fn test_motion_trail() {
        let w = 32usize;
        let h = 32usize;
        let mut buf = Vec::with_capacity(w * h * 4);
        for _ in 0..w * h {
            buf.extend_from_slice(&[10, 10, 10, 255]);
        }
        let img = crate::rgba_to_image(&buf, w as u32, h as u32).unwrap();
        let mut mask = vec![0u8; w * h];
        for y in 8..24 {
            for x in 8..16 {
                mask[y * w + x] = 255;
            }
        }
        let out = motion_trail(&img, &mask, 0.0, 8, 0.9);
        assert_eq!(out.width(), 32);
        // object pixels unchanged
        assert_eq!(out.get_pixel(10, 16).0, [10, 10, 10, 255]);
    }
}
