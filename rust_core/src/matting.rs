// matting.rs — Edge refinement for AI background removal.
// 1) Guided filter (He et al., grayscale guide) smooths the network alpha
//    while respecting real image edges (hair strands, fur, glass gaps).
// 2) Color decontamination removes background color spill from premultiplied
//    edge statistics so metallic/jewellery edges stay crisp with no halo.

use crate::{clamp_u8, Img};

/// O(n) edge-clamped box filter over an f32 plane.
pub fn box_filter_f32(src: &[f32], w: usize, h: usize, r: usize) -> Vec<f32> {
    crate::box_blur_f32(src, w, h, r)
}

/// Guided filter with a grayscale guide. q = a*I + b solved per window.
pub fn guided_filter_gray(
    guide: &[f32],
    p: &[f32],
    w: usize,
    h: usize,
    r: usize,
    eps: f32,
) -> Vec<f32> {
    let n = w * h;
    let mut ip = vec![0.0f32; n];
    let mut ii = vec![0.0f32; n];
    for i in 0..n {
        ip[i] = guide[i] * p[i];
        ii[i] = guide[i] * guide[i];
    }
    let mean_i = box_filter_f32(guide, w, h, r);
    let mean_p = box_filter_f32(p, w, h, r);
    let mean_ip = box_filter_f32(&ip, w, h, r);
    let mean_ii = box_filter_f32(&ii, w, h, r);

    let mut a = vec![0.0f32; n];
    let mut b = vec![0.0f32; n];
    for i in 0..n {
        let cov_ip = mean_ip[i] - mean_i[i] * mean_p[i];
        let var_i = mean_ii[i] - mean_i[i] * mean_i[i];
        a[i] = cov_ip / (var_i + eps);
        b[i] = mean_p[i] - a[i] * mean_i[i];
    }
    let mean_a = box_filter_f32(&a, w, h, r);
    let mean_b = box_filter_f32(&b, w, h, r);
    let mut q = vec![0.0f32; n];
    for i in 0..n {
        q[i] = mean_a[i] * guide[i] + mean_b[i];
    }
    q
}

/// Refine a network alpha matte against the original RGB and decontaminate
/// edge colors. Returns straight-alpha RGBA ready for PNG export.
pub fn refine_matte(rgb: &Img, alpha_u8: &[u8], radius: usize, eps: f32) -> Img {
    let (w, h) = (rgb.width() as usize, rgb.height() as usize);
    let n = w * h;
    let src = rgb.as_raw();

    let mut guide = vec![0.0f32; n];
    let mut alpha = vec![0.0f32; n];
    for i in 0..n {
        guide[i] = 0.299 * src[i * 4] as f32 + 0.587 * src[i * 4 + 1] as f32 + 0.114 * src[i * 4 + 2] as f32;
        alpha[i] = alpha_u8.get(i).copied().unwrap_or(255) as f32 / 255.0;
    }

    let refined = guided_filter_gray(&guide, &alpha, w, h, radius.max(2), eps);
    let refined: Vec<f32> = refined.iter().map(|v| v.clamp(0.0, 1.0)).collect();

    // Decontamination statistics from premultiplied box stats
    let r2 = (radius * 2).max(4);
    let mut a_blur = box_filter_f32(&refined, w, h, r2);
    let mut inv_alpha = vec![0.0f32; n];
    let mut prem = [vec![0.0f32; n], vec![0.0f32; n], vec![0.0f32; n]];
    let mut prem_inv = [vec![0.0f32; n], vec![0.0f32; n], vec![0.0f32; n]];
    for i in 0..n {
        inv_alpha[i] = 1.0 - refined[i];
        for c in 0..3 {
            let v = src[i * 4 + c] as f32;
            prem[c][i] = v * refined[i];
            prem_inv[c][i] = v * inv_alpha[i];
        }
    }
    for v in a_blur.iter_mut() {
        *v = v.max(1e-3);
    }
    let inv_blur = {
        let mut b = box_filter_f32(&inv_alpha, w, h, r2);
        for v in b.iter_mut() {
            *v = v.max(1e-3);
        }
        b
    };
    let mut fg_est = [vec![0.0f32; n], vec![0.0f32; n], vec![0.0f32; n]];
    let mut bg_est = [vec![0.0f32; n], vec![0.0f32; n], vec![0.0f32; n]];
    for c in 0..3 {
        let bp = box_filter_f32(&prem[c], w, h, r2);
        let bq = box_filter_f32(&prem_inv[c], w, h, r2);
        for i in 0..n {
            fg_est[c][i] = bp[i] / a_blur[i];
            bg_est[c][i] = bq[i] / inv_blur[i];
        }
    }
    drop(a_blur);

    let mut out = vec![0u8; n * 4];
    for i in 0..n {
        let a = refined[i];
        let mut cols = [0.0f32; 3];
        for c in 0..3 {
            let v = src[i * 4 + c] as f32;
            // Unmix: C = a*F + (1-a)*B -> F = (C - (1-a)*B) / max(a, floor)
            let unmixed = (v - (1.0 - a) * bg_est[c][i]) / a.max(0.06);
            let unmixed = unmixed.clamp(0.0, 255.0);
            // Only replace color in the transition band; keep solid regions raw
            let band = 1.0 - (a * 2.0 - 1.0).abs().clamp(0.0, 1.0);
            cols[c] = v * (1.0 - band) + unmixed * band;
            cols[c] = cols[c].clamp(0.0, 255.0);
        }
        out[i * 4] = clamp_u8(cols[0]);
        out[i * 4 + 1] = clamp_u8(cols[1]);
        out[i * 4 + 2] = clamp_u8(cols[2]);
        out[i * 4 + 3] = clamp_u8(a * 255.0);
    }
    Img::from_raw(w as u32, h as u32, out).unwrap()
}

/// Edge-aware skin smoothing built on the guided filter (per channel).
pub fn guided_smooth(img: &mut Img, strength: f32) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let n = w * h;
    let src = img.as_raw().clone();
    let radius = ((w.min(h) as f32) / 45.0).round().max(3.0) as usize;
    let eps = 260.0f32;
    let mut smoothed = vec![0u8; n * 4];
    for c in 0..3 {
        let mut plane = vec![0.0f32; n];
        for i in 0..n {
            plane[i] = src[i * 4 + c] as f32;
        }
        let q = guided_filter_gray(&plane, &plane, w, h, radius, eps);
        for i in 0..n {
            smoothed[i * 4 + c] = clamp_u8(q[i]);
        }
    }
    for i in 0..n {
        smoothed[i * 4 + 3] = src[i * 4 + 3];
    }
    let mut raw = std::mem::replace(img, Img::new(1, 1)).into_raw();
    for i in 0..n * 4 {
        let o = raw[i] as f32;
        let s = smoothed[i] as f32;
        raw[i] = clamp_u8(o * (1.0 - strength) + s * strength);
    }
    *img = Img::from_raw(w as u32, h as u32, raw).expect("pixel buffer size preserved");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_guided_filter_flat() {
        let w = 32;
        let h = 32;
        let guide = vec![100.0f32; w * h];
        let p = vec![100.0f32; w * h];
        let q = guided_filter_gray(&guide, &p, w, h, 4, 1.0);
        assert!((q[500] - 100.0).abs() < 1.0);
    }

    #[test]
    fn test_refine_matte() {
        let mut buf = Vec::with_capacity(32 * 32 * 4);
        for _ in 0..32 * 32 {
            buf.extend_from_slice(&[200, 150, 100, 255]);
        }
        let img = crate::rgba_to_image(&buf, 32, 32).unwrap();
        let alpha = vec![255u8; 32 * 32];
        let out = refine_matte(&img, &alpha, 4, 1.0);
        assert_eq!(out.get_pixel(5, 5).0[3], 255);
        assert_eq!(out.get_pixel(5, 5).0[0], 200);
    }

    #[test]
    fn test_guided_smooth() {
        let mut buf = Vec::with_capacity(32 * 32 * 4);
        for i in 0..32 * 32 {
            let v = ((i % 32) * 8) as u8;
            buf.extend_from_slice(&[v, v, v, 255]);
        }
        let mut img = crate::rgba_to_image(&buf, 32, 32).unwrap();
        guided_smooth(&mut img, 0.8);
        assert!(img.get_pixel(16, 16).0[0] > 0);
    }
}
