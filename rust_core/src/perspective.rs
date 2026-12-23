// perspective.rs — 4-corner keystone/perspective correction via DLT homography.
// The user drags four corners of a quad on the source image; the quad is
// mapped to a clean output rectangle with transparent background.

use crate::Img;
use nalgebra::{SMatrix, SVector};

/// Compute 3x3 homography mapping src quad -> dst quad (Direct Linear Transform).
pub fn homography(src: &[[f64; 2]; 4], dst: &[[f64; 2]; 4]) -> Result<[[f64; 3]; 3], String> {
    let mut a = SMatrix::<f64, 8, 8>::zeros();
    let mut bv = SVector::<f64, 8>::zeros();
    for i in 0..4 {
        let [x, y] = src[i];
        let [u, v] = dst[i];
        let r = i * 2;
        a[(r, 0)] = x; a[(r, 1)] = y; a[(r, 2)] = 1.0;
        a[(r, 3)] = 0.0; a[(r, 4)] = 0.0; a[(r, 5)] = 0.0;
        a[(r, 6)] = -u * x; a[(r, 7)] = -u * y;
        bv[r] = u;
        a[(r + 1, 0)] = 0.0; a[(r + 1, 1)] = 0.0; a[(r + 1, 2)] = 0.0;
        a[(r + 1, 3)] = x; a[(r + 1, 4)] = y; a[(r + 1, 5)] = 1.0;
        a[(r + 1, 6)] = -v * x; a[(r + 1, 7)] = -v * y;
        bv[r + 1] = v;
    }
    let sol = a
        .lu()
        .solve(&bv)
        .ok_or_else(|| "homography system singular".to_string())?;
    Ok([
        [sol[0], sol[1], sol[2]],
        [sol[3], sol[4], sol[5]],
        [sol[6], sol[7], 1.0],
    ])
}

/// Analytic 3x3 inverse via adjugate / determinant.
pub fn invert_h3(h: &[[f64; 3]; 3]) -> Result<[[f64; 3]; 3], String> {
    let a = h[0][0]; let b = h[0][1]; let c = h[0][2];
    let d = h[1][0]; let e = h[1][1]; let f = h[1][2];
    let g = h[2][0]; let i = h[2][1]; let j = h[2][2];
    let det = a * (e * j - f * i) - b * (d * j - f * g) + c * (d * i - e * g);
    if det.abs() < 1e-12 {
        return Err("homography not invertible".to_string());
    }
    let inv = 1.0 / det;
    Ok([
        [(e * j - f * i) * inv, (c * i - b * j) * inv, (b * f - c * e) * inv],
        [(f * g - d * j) * inv, (a * j - c * g) * inv, (c * d - a * f) * inv],
        [(d * i - e * g) * inv, (b * g - a * i) * inv, (a * e - b * d) * inv],
    ])
}

#[inline]
fn apply_h(h: &[[f64; 3]; 3], x: f64, y: f64) -> (f64, f64, f64) {
    let wx = h[0][0] * x + h[0][1] * y + h[0][2];
    let wy = h[1][0] * x + h[1][1] * y + h[1][2];
    let wz = h[2][0] * x + h[2][1] * y + h[2][2];
    (wx, wy, wz)
}

/// Warp the source quad (corners given in source pixels, order TL,TR,BR,BL)
/// onto an out_w x out_h rectangle. Outside pixels become transparent.
pub fn apply_perspective(img: &Img, corners: [[f64; 2]; 4], out_w: u32, out_h: u32) -> Img {
    let dst = [
        [0.0, 0.0],
        [out_w as f64 - 1.0, 0.0],
        [out_w as f64 - 1.0, out_h as f64 - 1.0],
        [0.0, out_h as f64 - 1.0],
    ];
    let h_fwd = match homography(&corners, &dst) {
        Ok(h) => h,
        Err(_) => return img.clone(),
    };
    let h_inv = match invert_h3(&h_fwd) {
        Ok(h) => h,
        Err(_) => return img.clone(),
    };
    let mut out = crate::Img::new(out_w, out_h);
    for oy in 0..out_h {
        for ox in 0..out_w {
            let (wx, wy, wz) = apply_h(&h_inv, ox as f64, oy as f64);
            if wz.abs() < 1e-12 {
                continue;
            }
            let sx = (wx / wz) as f32;
            let sy = (wy / wz) as f32;
            let (w, hh) = (img.width() as f32, img.height() as f32);
            if sx < -1.0 || sy < -1.0 || sx > w || sy > hh {
                continue;
            }
            let sp = crate::sample_bilinear(img, sx.clamp(0.0, w - 1.0), sy.clamp(0.0, hh - 1.0));
            let edge_miss = sx < 0.0 || sy < 0.0 || sx > w - 1.0 || sy > hh - 1.0;
            let alpha = if edge_miss { 0u8 } else { sp[3].clamp(0.0, 255.0) as u8 };
            out.get_pixel_mut(ox, oy).0 = [
                sp[0].clamp(0.0, 255.0) as u8,
                sp[1].clamp(0.0, 255.0) as u8,
                sp[2].clamp(0.0, 255.0) as u8,
                alpha,
            ];
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_identity() {
        let quad = [[0.0, 0.0], [100.0, 0.0], [100.0, 100.0], [0.0, 100.0]];
        let h = homography(&quad, &quad).unwrap();
        let (wx, wy, wz) = apply_h(&h, 50.0, 50.0);
        assert!((wx / wz - 50.0).abs() < 1e-6);
        assert!((wy / wz - 50.0).abs() < 1e-6);
    }

    #[test]
    fn test_keystone_roundtrip() {
        let src = [[0.0, 0.0], [90.0, 8.0], [94.0, 96.0], [6.0, 90.0]];
        let dst = [[0.0, 0.0], [100.0, 0.0], [100.0, 100.0], [0.0, 100.0]];
        let h = homography(&src, &dst).unwrap();
        let hinv = invert_h3(&h).unwrap();
        // src[2] should map to dst[2]
        let (wx, wy, wz) = apply_h(&h, 94.0, 96.0);
        assert!((wx / wz - 100.0).abs() < 1e-3);
        assert!((wy / wz - 100.0).abs() < 1e-3);
        // and dst[2] back to src[2]
        let (ux, uy, uz) = apply_h(&hinv, 100.0, 100.0);
        assert!((ux / uz - 94.0).abs() < 1e-3);
        assert!((uy / uz - 96.0).abs() < 1e-3);
    }

    #[test]
    fn test_warp_size() {
        let buf = vec![100u8; 32 * 32 * 4];
        let img = crate::rgba_to_image(&buf, 32, 32).unwrap();
        let corners = [[0.0, 0.0], [30.0, 2.0], [31.0, 30.0], [1.0, 29.0]];
        let out = apply_perspective(&img, corners, 32, 32);
        assert_eq!(out.width(), 32);
    }
}
