// enhance.rs — "Super-Enhance": instant, zero-download pro enhancement pass
// used as the offline fallback for the AI Enhance tool.
//
// Pipeline (strength 0..1):
//   1. Adaptive bilateral denoise   — edge-preserving, range sigma scales
//      inversely with strength so flat noise melts while edges stay crisp
//   2. Gray-world white balance     — bounded channel-gain equalisation
//   3. Auto tone polish             — 0.5/99.5 percentile stretch on the
//      luminance histogram, blended by strength
//   4. Micro-contrast clarity       — medium-radius luminance unsharp with
//      dead-zone
//   5. Detail recovery              — small-radius unsharp mask
//
// All stages are deterministic and rayon-parallel.

use crate::{clamp_u8, luma, smoothstep, Img};
use rayon::prelude::*;

#[inline]
fn gauss(x: f32, sigma: f32) -> f32 {
    (-x * x / (2.0 * sigma * sigma)).exp()
}

/// Edge-preserving bilateral smooth, radius 2 window, on RGB.
fn bilateral(img: &Img, strength: f32) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = img.as_raw();
    let sigma_s = 1.4f32;
    let sigma_r = 30.0f32 - 18.0 * strength.clamp(0.0, 1.0); // stronger -> tighter
    let spatial: Vec<f32> = (0..25)
        .map(|k| {
            let dx = (k % 5) as f32 - 2.0;
            let dy = (k / 5) as f32 - 2.0;
            gauss((dx * dx + dy * dy).sqrt(), sigma_s)
        })
        .collect();

    let out = src
        .par_chunks_exact(w * 4)
        .enumerate()
        .flat_map_iter(|(y, row)| {
            let mut line = Vec::with_capacity(w * 4);
            for x in 0..w {
                let i = x * 4;
                let r0 = row[i] as f32;
                let g0 = row[i + 1] as f32;
                let b0 = row[i + 2] as f32;
                let mut wr = 0.0f32;
                let mut sr = 0.0f32;
                let mut sg = 0.0f32;
                let mut sb = 0.0f32;
                for k in 0..25 {
                    let ny = (y as i32 + k as i32 / 5 - 2).clamp(0, h as i32 - 1) as usize;
                    let nx = (x as i32 + k as i32 % 5 - 2).clamp(0, w as i32 - 1) as usize;
                    let j = ny * w * 4 + nx * 4;
                    let s = src;
                    let cd = ((s[j] as f32 - r0).abs()
                        + (s[j + 1] as f32 - g0).abs()
                        + (s[j + 2] as f32 - b0).abs())
                        / 3.0;
                    let weight = spatial[k] * gauss(cd, sigma_r);
                    wr += weight;
                    sr += weight * s[j] as f32;
                    sg += weight * s[j + 1] as f32;
                    sb += weight * s[j + 2] as f32;
                }
                let f = 0.35 + 0.65 * strength; // blend original back for safety
                line.push(clamp_u8(r0 + (sr / wr - r0) * f));
                line.push(clamp_u8(g0 + (sg / wr - g0) * f));
                line.push(clamp_u8(b0 + (sb / wr - b0) * f));
                line.push(row[i + 3]);
            }
            line
        })
        .collect::<Vec<u8>>();
    Img::from_raw(w as u32, h as u32, out).expect("size preserved")
}

fn luma_plane(img: &Img) -> Vec<f32> {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = img.as_raw();
    (0..w * h)
        .map(|i| luma(src[i * 4] as f32, src[i * 4 + 1] as f32, src[i * 4 + 2] as f32))
        .collect()
}

/// Gray-world white balance with bounded gains, blended by amount.
fn gray_world(img: &mut Img, amount: f32) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = img.as_raw();
    let n = (w * h) as f32;
    let (mut mr, mut mg, mut mb) = (0.0f64, 0.0f64, 0.0f64);
    for i in 0..(w * h) {
        mr += src[i * 4] as f64;
        mg += src[i * 4 + 1] as f64;
        mb += src[i * 4 + 2] as f64;
    }
    mr /= n as f64; mg /= n as f64; mb /= n as f64;
    let target = 0.299 * mr + 0.587 * mg + 0.114 * mb;
    if target < 1.0 {
        return;
    }
    let gain = |m: f64| ((target / m).clamp(0.85, 1.18) as f32 - 1.0) * amount + 1.0;
    let gr = gain(mr);
    let gg = gain(mg);
    let gb = gain(mb);
    let (w_u32, h_u32) = (img.width(), img.height());
    let mut raw = std::mem::replace(img, Img::new(1, 1)).into_raw();
    raw.par_chunks_exact_mut(4).for_each(|px| {
        px[0] = clamp_u8(px[0] as f32 * gr);
        px[1] = clamp_u8(px[1] as f32 * gg);
        px[2] = clamp_u8(px[2] as f32 * gb);
    });
    *img = Img::from_raw(w_u32, h_u32, raw).expect("size preserved");
}

/// Luminance percentile stretch (0.5 / 99.5), blended by amount.
fn auto_tone(img: &mut Img, amount: f32) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let plane = luma_plane(img);
    let mut hist = vec![0u32; 256];
    for v in &plane {
        hist[(*v).clamp(0.0, 255.0) as usize] += 1;
    }
    let total = (w * h) as f32;
    let percentile = |q: f32| -> f32 {
        let mut acc = 0u32;
        for (bin, c) in hist.iter().enumerate() {
            acc += c;
            if acc as f32 >= q * total {
                return bin as f32;
            }
        }
        255.0
    };
    let lo = percentile(0.005);
    let hi = percentile(0.995).max(lo + 8.0);
    let (w_u32, h_u32) = (img.width(), img.height());
    let mut raw = std::mem::replace(img, Img::new(1, 1)).into_raw();
    raw.par_chunks_exact_mut(4).for_each(|px| {
        for c in px.iter_mut().take(3) {
            let stretched = ((*c as f32 - lo) * 255.0 / (hi - lo)).clamp(0.0, 255.0);
            *c = clamp_u8(*c as f32 + (stretched - *c as f32) * amount);
        }
    });
    *img = Img::from_raw(w_u32, h_u32, raw).expect("size preserved");
}

/// Luminance-band unsharp with dead-zone. radius in px, amount in 0..1.
fn unsharp_luma(img: &mut Img, radius: usize, amount: f32, deadzone: f32) {
    if amount <= 0.01 {
        return;
    }
    let (w, h) = (img.width() as usize, img.height() as usize);
    let plane = luma_plane(img);
    let blurred = crate::box_blur_f32(&plane, w, h, radius.max(1));
    let (w_u32, h_u32) = (img.width(), img.height());
    let mut raw = std::mem::replace(img, Img::new(1, 1)).into_raw();
    raw.par_chunks_exact_mut(w_u32 as usize * 4)
        .enumerate()
        .for_each(|(y, row)| {
            for x in 0..w as usize {
                let i = x * 4;
                let detail = plane[y * w + x] - blurred[y * w + x];
                let dz = smoothstep(deadzone * 0.25, deadzone, detail.abs());
                let k = detail * amount * dz;
                row[i] = clamp_u8(row[i] as f32 + k);
                row[i + 1] = clamp_u8(row[i + 1] as f32 + k);
                row[i + 2] = clamp_u8(row[i + 2] as f32 + k);
            }
        });
    *img = Img::from_raw(w_u32, h_u32, raw).expect("size preserved");
}

/// Full Super-Enhance pipeline in place. strength 0..100 from the UI.
pub fn super_enhance(img: &mut Img, strength: f32) {
    let s = (strength / 100.0).clamp(0.0, 1.0);
    if s <= 0.01 {
        return;
    }
    let min_dim = img.width().min(img.height()) as usize;

    let denoised = bilateral(img, s);
    *img = denoised;
    gray_world(img, 0.7 * s);
    auto_tone(img, 0.6 * s);
    unsharp_luma(img, (min_dim / 60).max(2), 0.5 * s, 10.0); // micro-contrast
    unsharp_luma(img, 2, 0.55 * s, 3.0); // fine detail recovery
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_super_enhance_runs_and_preserves_alpha() {
        // noisy-ish flat image with a transparent corner pixel
        let mut buf = vec![0u8; 16 * 16 * 4];
        for i in (0..buf.len()).step_by(4) {
            let v = 110 + ((i / 4 * 37) % 23) as u8;
            buf[i] = v;
            buf[i + 1] = v;
            buf[i + 2] = v;
            buf[i + 3] = 255;
        }
        buf[0 * 4 + 3] = 0; // transparent pixel
        let mut img = crate::rgba_to_image(&buf, 16, 16).unwrap();
        super_enhance(&mut img, 60.0);
        assert_eq!(img.get_pixel(0, 0).0[3], 0, "alpha must be preserved");
        assert_eq!(img.get_pixel(8, 8).0[3], 255);
    }

    #[test]
    fn test_super_enhance_zero_is_identity() {
        let buf = vec![142u8; 8 * 8 * 4];
        let mut img = crate::rgba_to_image(&buf, 8, 8).unwrap();
        super_enhance(&mut img, 0.0);
        assert_eq!(img.get_pixel(4, 4).0[0], 142);
    }

    #[test]
    fn test_bilateral_smooths_noise_keeps_edge() {
        // left half 100, right half 180, noise +-10
        let w = 16usize;
        let h = 8usize;
        let mut buf = vec![0u8; w * h * 4];
        for y in 0..h {
            for x in 0..w {
                let base = if x < w / 2 { 100.0 } else { 180.0 };
                let noisy = base + (((x * 31 + y * 17) % 21) as f32 - 10.0);
                let i = (y * w + x) * 4;
                buf[i] = noisy as u8;
                buf[i + 1] = noisy as u8;
                buf[i + 2] = noisy as u8;
                buf[i + 3] = 255;
            }
        }
        let mut img = crate::rgba_to_image(&buf, w as u32, h as u32).unwrap();
        let noisy = bilateral(&img, 1.0);
        let src_before = luma_plane(&img);
        let after = luma_plane(&noisy);
        // variance must drop
        let mean = |v: &[f32]| v.iter().sum::<f32>() / v.len() as f32;
        let var = |v: &[f32]| {
            let m = mean(v);
            v.iter().map(|x| (x - m).powi(2)).sum::<f32>() / v.len() as f32
        };
        // Measure noise on a flat patch (columns 1..6) — whole-image variance is
        // dominated by the 100-vs-180 step, not the noise we want to quantify.
        let patch = |p: &[f32], lo: usize, hi: usize| {
            (0..h)
                .flat_map(move |y| (lo..hi).map(move |x| p[y * w + x]))
                .collect::<Vec<f32>>()
        };
        let before_var = var(&patch(&src_before, 1, 6));
        let after_var = var(&patch(&after, 1, 6));
        assert!(after_var < before_var * 0.7, "noise must be reduced");
        // the half-image edge must survive: right side stays far brighter
        let left_mean = mean(&patch(&after, 1, 6));
        let right_mean = mean(&patch(&after, 10, 15));
        assert!(
            right_mean - left_mean > 60.0,
            "edge must be preserved (left {} vs right {})",
            left_mean,
            right_mean
        );
    }
}
