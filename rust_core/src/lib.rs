// lib.rs — Picxel native core: shared image plumbing, blurs, math helpers.
// All public modules are used either by the JNI bridge or by unit tests.

pub mod adjust;
pub mod blend;
pub mod collage;
pub mod curves;
pub mod dispersion;
pub mod enhance;
pub mod filmic;
pub mod filters;
pub mod inpaint_telea;
pub mod jni_bridge;
pub mod matting;
pub mod perspective;
pub mod retouch;
pub mod transform;
pub mod warp;

pub type Img = image::ImageBuffer<image::Rgba<u8>, Vec<u8>>;

/// Build an RGBA image from a raw byte buffer. Validates size.
pub fn rgba_to_image(buf: &[u8], w: u32, h: u32) -> Result<Img, String> {
    let need = (w as usize) * (h as usize) * 4;
    if w == 0 || h == 0 {
        return Err("empty image dimensions".to_string());
    }
    if buf.len() < need {
        return Err(format!("buffer too small: {} < {}", buf.len(), need));
    }
    Img::from_raw(w, h, buf[..need].to_vec()).ok_or_else(|| "image buffer mismatch".to_string())
}

#[inline]
pub fn clamp_u8(v: f32) -> u8 {
    if v <= 0.0 {
        0
    } else if v >= 255.0 {
        255
    } else {
        v as u8
    }
}

#[inline]
pub fn clamp_f01(v: f32) -> f32 {
    if v <= 0.0 {
        0.0
    } else if v >= 1.0 {
        1.0
    } else {
        v
    }
}

#[inline]
pub fn luma(r: f32, g: f32, b: f32) -> f32 {
    0.299 * r + 0.587 * g + 0.114 * b
}

#[inline]
pub fn smoothstep(a: f32, b: f32, x: f32) -> f32 {
    let denom = b - a;
    if denom.abs() < 1e-6 {
        return if x >= b { 1.0 } else { 0.0 };
    }
    let t = clamp_f01((x - a) / denom);
    t * t * (3.0 - 2.0 * t)
}

/// Deterministic hash-based PRNG in [0,1) for particle engines / layout seeds.
#[inline]
pub fn hash_prng(x: u32, y: u32, seed: u32) -> f32 {
    let mut h = x
        .wrapping_mul(374761393)
        .wrapping_add(y.wrapping_mul(668265263))
        .wrapping_add(seed.wrapping_mul(2654435761));
    h ^= h >> 13;
    h = h.wrapping_mul(1274126177);
    h ^= h >> 16;
    (h & 0x00FF_FFFF) as f32 / 16_777_216.0
}

/// Separable box blur over a single f32 plane (O(n) sliding window).
pub fn box_blur_f32(src: &[f32], w: usize, h: usize, r: usize) -> Vec<f32> {
    if r == 0 || w == 0 || h == 0 {
        return src.to_vec();
    }
    let tmp = box_pass_f32(src, w, h, r, true);
    box_pass_f32(&tmp, w, h, r, false)
}

/// One axis pass of a box blur using prefix sums with edge-clamped windows.
fn box_pass_f32(src: &[f32], w: usize, h: usize, r: usize, horizontal: bool) -> Vec<f32> {
    let mut out = vec![0.0f32; src.len()];
    let a_len = if horizontal { w } else { h };
    let stride = if horizontal { 1usize } else { w };
    let lines = if horizontal { h } else { w };
    for line in 0..lines {
        let base = if horizontal { line * w } else { line };
        // prefix sums over the axis of this line
        let mut cum = vec![0.0f32; a_len + 1];
        for a in 0..a_len {
            cum[a + 1] = cum[a] + src[base + a * stride];
        }
        for a in 0..a_len {
            let lo = a.saturating_sub(r);
            let hi = (a + r).min(a_len - 1);
            let count = (hi - lo + 1) as f32;
            let sum = cum[hi + 1] - cum[lo];
            out[base + a * stride] = sum / count;
        }
    }
    out
}

/// Box blur (two-pass) over the RGB channels of an RGBA image, alpha preserved.
pub fn box_blur_rgb(img: &Img, r: usize) -> Img {
    if r == 0 {
        return img.clone();
    }
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = img.as_raw();
    let n = w * h;
    let mut planes = [vec![0.0f32; n], vec![0.0f32; n], vec![0.0f32; n]];
    for i in 0..n {
        planes[0][i] = src[i * 4] as f32;
        planes[1][i] = src[i * 4 + 1] as f32;
        planes[2][i] = src[i * 4 + 2] as f32;
    }
    let mut out = vec![0u8; n * 4];
    for (c, plane) in planes.iter_mut().enumerate() {
        let mut tmp = box_pass_f32(plane, w, h, r, true);
        tmp = box_pass_f32(&tmp, w, h, r, false);
        for i in 0..n {
            out[i * 4 + c] = clamp_u8(tmp[i]);
        }
    }
    for i in 0..n {
        out[i * 4 + 3] = src[i * 4 + 3];
    }
    Img::from_raw(w as u32, h as u32, out).unwrap()
}

/// Fast gaussian approximation: 3 box passes with radii matched to sigma.
pub fn gaussian_blur_rgb(img: &Img, sigma: f32) -> Img {
    if sigma < 0.4 {
        return img.clone();
    }
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = img.as_raw();
    let n = w * h;
    let mut planes = [vec![0.0f32; n], vec![0.0f32; n], vec![0.0f32; n]];
    for i in 0..n {
        planes[0][i] = src[i * 4] as f32;
        planes[1][i] = src[i * 4 + 1] as f32;
        planes[2][i] = src[i * 4 + 2] as f32;
    }
    let radii = boxes_for_gauss(sigma, 3);
    let mut out = vec![0u8; n * 4];
    for (c, plane) in planes.iter_mut().enumerate() {
        let mut tmp = plane.clone();
        for &r in radii.iter() {
            if r > 0 {
                tmp = box_pass_f32(&tmp, w, h, r, true);
                tmp = box_pass_f32(&tmp, w, h, r, false);
            }
        }
        for i in 0..n {
            out[i * 4 + c] = clamp_u8(tmp[i]);
        }
    }
    for i in 0..n {
        out[i * 4 + 3] = src[i * 4 + 3];
    }
    Img::from_raw(w as u32, h as u32, out).unwrap()
}

/// Ivan Kutskir's box-radius selection for gaussian approximation.
pub fn boxes_for_gauss(sigma: f32, passes: usize) -> [usize; 3] {
    let mut radii = [0usize; 3];
    let sigma = sigma.max(0.4);
    let w_ideal = (12.0 * sigma * sigma / passes as f32 + 1.0).sqrt();
    let mut wl = w_ideal.floor();
    if wl % 2.0 == 0.0 {
        wl -= 1.0;
    }
    let wu = wl + 2.0;
    let m_ideal = (12.0 * sigma * sigma - passes as f32 * wl * wl - 4.0 * passes as f32 * wl - 3.0 * passes as f32)
        / (-4.0 * wl - 4.0);
    let m = m_ideal.round();
    for i in 0..passes {
        let r = if i < m as usize { wl } else { wu };
        radii[i] = ((r - 1.0) / 2.0).max(0.0) as usize;
    }
    radii
}

/// Bilinear sample of an RGBA image with clamped coordinates.
#[inline]
pub fn sample_bilinear(img: &Img, x: f32, y: f32) -> [f32; 4] {
    let (w, h) = (img.width() as i32, img.height() as i32);
    let cl = |v: i32, max: i32| v.clamp(0, max - 1) as u32;
    let x0 = x.floor();
    let y0 = y.floor();
    let fx = x - x0;
    let fy = y - y0;
    let xi = x0 as i32;
    let yi = y0 as i32;
    let (x0i, x1i) = (cl(xi, w), cl(xi + 1, w));
    let (y0i, y1i) = (cl(yi, h), cl(yi + 1, h));
    let p00 = img.get_pixel(x0i, y0i).0;
    let p10 = img.get_pixel(x1i, y0i).0;
    let p01 = img.get_pixel(x0i, y1i).0;
    let p11 = img.get_pixel(x1i, y1i).0;
    let mut out = [0.0f32; 4];
    for c in 0..4 {
        let top = p00[c] as f32 * (1.0 - fx) + p10[c] as f32 * fx;
        let bot = p01[c] as f32 * (1.0 - fx) + p11[c] as f32 * fx;
        out[c] = top * (1.0 - fy) + bot * fy;
    }
    out
}

/// Screen blend helper (0..255 domain).
#[inline]
pub fn screen(a: f32, b: f32) -> f32 {
    255.0 - (255.0 - a) * (255.0 - b) / 255.0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_rgba_roundtrip() {
        let buf = vec![128u8; 64];
        let img = rgba_to_image(&buf, 4, 4).unwrap();
        assert_eq!(img.width(), 4);
        assert!(rgba_to_image(&buf[..10], 4, 4).is_err());
    }

    #[test]
    fn test_box_blur_constant() {
        let src = vec![100.0f32; 100 * 100];
        let out = box_blur_f32(&src, 100, 100, 5);
        assert!((out[5000] - 100.0).abs() < 1.0);
    }

    #[test]
    fn test_prng_deterministic() {
        let a = hash_prng(10, 20, 7);
        let b = hash_prng(10, 20, 7);
        assert!((a - b).abs() < 1e-9);
        assert!((0.0..1.0).contains(&a));
    }
}
