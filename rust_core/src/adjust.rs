// adjust.rs — Non-destructive 12-adjustment tone/color engine.
// Every value arrives in the -100..100 slider domain and maps to a real
// photographic transfer; clarity uses large-radius local contrast on luminance.

use crate::{clamp_u8, luma, smoothstep, Img};
use rayon::prelude::*;

#[derive(Debug, Clone, Copy, serde::Deserialize)]
#[serde(default)]
pub struct AdjustParams {
    pub exposure: f32,
    pub brightness: f32,
    pub contrast: f32,
    pub clarity: f32,
    pub saturation: f32,
    pub vibrance: f32,
    pub temperature: f32,
    pub tint: f32,
    pub highlights: f32,
    pub shadows: f32,
    pub fill_light: f32,
    pub vignette: f32,
}

impl Default for AdjustParams {
    fn default() -> Self {
        Self {
            exposure: 0.0,
            brightness: 0.0,
            contrast: 0.0,
            clarity: 0.0,
            saturation: 0.0,
            vibrance: 0.0,
            temperature: 0.0,
            tint: 0.0,
            highlights: 0.0,
            shadows: 0.0,
            fill_light: 0.0,
            vignette: 0.0,
        }
    }
}

impl AdjustParams {
    pub fn from_json(s: &str) -> Result<Self, String> {
        serde_json::from_str(s).map_err(|e| format!("bad adjust json: {e}"))
    }
}

/// Luminance plane blurred for the clarity (local contrast) stage.
fn clarity_reference(img: &Img, radius: usize) -> Vec<f32> {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = img.as_raw();
    let mut plane = vec![0.0f32; w * h];
    for i in 0..w * h {
        plane[i] = luma(
            src[i * 4] as f32,
            src[i * 4 + 1] as f32,
            src[i * 4 + 2] as f32,
        );
    }
    crate::box_blur_f32(&plane, w, h, radius.max(1))
}

pub fn apply_adjust(img: &mut Img, p: &AdjustParams) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let exposure_f = 2.0f32.powf(p.exposure / 50.0);
    let bright_add = p.brightness / 100.0 * 70.0;
    let contrast_f = 1.0 + p.contrast / 100.0 * 0.9;
    let sat_f = 1.0 + p.saturation / 100.0;
    let vib_f = p.vibrance / 100.0;
    let temp = p.temperature / 100.0 * 45.0;
    let tint = p.tint / 100.0 * 36.0;
    let hl = p.highlights / 100.0;
    let sh = p.shadows / 100.0;
    let fill = p.fill_light / 100.0 * 55.0;
    let vig = p.vignette / 100.0;
    let clarity = p.clarity / 100.0;

    let (cx, cy) = ((w as f32) / 2.0, (h as f32) / 2.0);
    let max_d = ((cx * cx + cy * cy).sqrt()).max(1.0);

    let ref_lum: Option<Vec<f32>> = if clarity.abs() > 0.01 {
        let r = ((w.min(h) as f32) / 24.0).round().max(2.0) as usize;
        Some(clarity_reference(img, r))
    } else {
        None
    };

    let (w_u32, h_u32) = (img.width(), img.height());
    let mut raw = std::mem::replace(img, Img::new(1, 1)).into_raw();
    let row_len = (w_u32 as usize) * 4;
    raw.par_chunks_exact_mut(row_len).enumerate().for_each(|(y, row)| {
        for x in 0..w {
            let i = x * 4;
            let orig_r = row[i] as f32;
            let orig_g = row[i + 1] as f32;
            let orig_b = row[i + 2] as f32;
            let orig_lum = luma(orig_r, orig_g, orig_b);
            let mut r = orig_r;
            let mut g = orig_g;
            let mut b = orig_b;

            // exposure -> brightness -> contrast
            r *= exposure_f;
            g *= exposure_f;
            b *= exposure_f;
            r += bright_add;
            g += bright_add;
            b += bright_add;
            r = (r - 128.0) * contrast_f + 128.0;
            g = (g - 128.0) * contrast_f + 128.0;
            b = (b - 128.0) * contrast_f + 128.0;

            // tone separation: highlights / shadows / fill light
            let lum = luma(r, g, b) / 255.0;
            if hl.abs() > 0.01 {
                let m = smoothstep(0.35, 1.0, lum);
                let d = hl * m * 70.0;
                r += d;
                g += d;
                b += d;
            }
            if sh.abs() > 0.01 {
                let m = smoothstep(0.65, 0.0, lum);
                let d = sh * m * 70.0;
                r += d;
                g += d;
                b += d;
            }
            if fill.abs() > 0.01 {
                let m = (1.0 - lum).powf(1.6);
                let d = fill * m;
                r += d;
                g += d;
                b += d;
            }

            // white balance: temperature (amber/blue) + tint (green/magenta)
            r += temp;
            b -= temp;
            g -= tint;

            // clarity: unsharp on luminance with large radius (local contrast)
            if let Some(ref_l) = ref_lum.as_ref() {
                let lv = ref_l[y * w + x];
                let detail = orig_lum - lv;
                let k = clarity * 0.85;
                r += detail * k;
                g += detail * k;
                b += detail * k;
            }

            // saturation / vibrance
            let gray = luma(r, g, b);
            if sat_f != 1.0 {
                r = gray + (r - gray) * sat_f;
                g = gray + (g - gray) * sat_f;
                b = gray + (b - gray) * sat_f;
            }
            if vib_f.abs() > 0.01 {
                let mx = r.max(g).max(b);
                let mn = r.min(g).min(b);
                let cur_sat = ((mx - mn) / 255.0).clamp(0.0, 1.0);
                let boost = 1.0 + vib_f * (1.0 - cur_sat) * 0.9;
                r = gray + (r - gray) * boost;
                g = gray + (g - gray) * boost;
                b = gray + (b - gray) * boost;
            }

            // vignette: radial falloff from center
            if vig.abs() > 0.01 {
                let dx = (x as f32 - cx) / max_d;
                let dy = (y as f32 - cy) / max_d;
                let d = (dx * dx + dy * dy).sqrt();
                let fall = 1.0 - vig * smoothstep(0.35, 1.0, d).powf(1.4);
                r *= fall;
                g *= fall;
                b *= fall;
            }

            row[i] = clamp_u8(r);
            row[i + 1] = clamp_u8(g);
            row[i + 2] = clamp_u8(b);
        }
    });
    *img = Img::from_raw(w_u32, h_u32, raw).expect("pixel buffer size preserved");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_adjust_identity_and_extremes() {
        let buf = vec![128u8; 4 * 4 * 4];
        let mut img = crate::rgba_to_image(&buf, 4, 4).unwrap();
        apply_adjust(&mut img, &AdjustParams::default());
        assert_eq!(img.get_pixel(1, 1).0[0], 128);
        let mut p = AdjustParams::default();
        p.exposure = 100.0;
        p.vignette = 100.0;
        apply_adjust(&mut img, &p); // must not panic
        // center must be blown out to white; corners darkened by vignette
        assert_eq!(img.get_pixel(2, 2).0[0], 255);
        assert!(img.get_pixel(0, 0).0[0] < 255);
    }

    #[test]
    fn test_parse() {
        let p = AdjustParams::from_json(r#"{"contrast": 20, "vignette": -30}"#).unwrap();
        assert_eq!(p.contrast, 20.0);
        assert_eq!(p.vignette, -30.0);
        assert!(AdjustParams::from_json("bad").is_err());
    }
}
