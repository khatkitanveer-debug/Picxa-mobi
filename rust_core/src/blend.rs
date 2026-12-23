// blend.rs — Layer compositing used by Multiple Exposure, photo overlay
// layers and the FX fade/blend system.

use crate::Img;

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum LayerBlend {
    Normal,
    Multiply,
    Screen,
    Overlay,
    SoftLight,
    Lighten,
    Darken,
    Difference,
}

pub fn parse_blend(s: &str) -> LayerBlend {
    match s {
        "multiply" => LayerBlend::Multiply,
        "screen" => LayerBlend::Screen,
        "overlay" => LayerBlend::Overlay,
        "soft_light" | "softlight" => LayerBlend::SoftLight,
        "lighten" => LayerBlend::Lighten,
        "darken" => LayerBlend::Darken,
        "difference" => LayerBlend::Difference,
        _ => LayerBlend::Normal,
    }
}

#[inline]
pub fn blend_px(mode: LayerBlend, base: f32, top: f32) -> f32 {
    match mode {
        LayerBlend::Normal => top,
        LayerBlend::Multiply => base * top / 255.0,
        LayerBlend::Screen => crate::screen(base, top),
        LayerBlend::Overlay => {
            if base <= 127.5 {
                2.0 * base * top / 255.0
            } else {
                255.0 - 2.0 * (255.0 - base) * (255.0 - top) / 255.0
            }
        }
        LayerBlend::SoftLight => {
            let b = base / 255.0;
            let t = top / 255.0;
            let d = if b <= 0.25 { ((16.0 * b - 12.0) * b + 4.0) * b } else { b.sqrt() };
            let r = if t <= 0.5 {
                b - (1.0 - 2.0 * t) * b * (1.0 - b)
            } else {
                b + (2.0 * t - 1.0) * (d - b)
            };
            r * 255.0
        }
        LayerBlend::Lighten => base.max(top),
        LayerBlend::Darken => base.min(top),
        LayerBlend::Difference => (base - top).abs(),
    }
}

/// Composite `over` onto `base` (both RGBA, same size) with a blend mode and opacity.
pub fn blend_layers(base: &Img, over: &Img, mode: LayerBlend, opacity: f32) -> Img {
    let (w, h) = (base.width(), base.height());
    let mut out = base.clone();
    let op = opacity.clamp(0.0, 1.0);
    for y in 0..h {
        for x in 0..w {
            let b = base.get_pixel(x, y).0;
            let o = over.get_pixel(x, y).0;
            let top_alpha = (o[3] as f32 / 255.0) * op;
            let mut res = [0u8; 4];
            for c in 0..3 {
                let base_c = b[c] as f32;
                let blended = blend_px(mode, base_c, o[c] as f32);
                res[c] = crate::clamp_u8(base_c * (1.0 - top_alpha) + blended * top_alpha);
            }
            res[3] = b[3];
            out.get_pixel_mut(x, y).0 = res;
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_blend_modes() {
        assert!((blend_px(LayerBlend::Multiply, 200.0, 100.0) - 200.0 * 100.0 / 255.0).abs() < 0.1);
        assert!((blend_px(LayerBlend::Screen, 100.0, 100.0) - 100.0 - (100.0 * (255.0 - 100.0) / 255.0)).abs() < 0.5);
        assert_eq!(blend_px(LayerBlend::Lighten, 40.0, 90.0), 90.0);
        assert_eq!(blend_px(LayerBlend::Darken, 40.0, 90.0), 40.0);
    }

    #[test]
    fn test_layers() {
        let buf = vec![100u8; 16 * 16 * 4];
        let base = crate::rgba_to_image(&buf, 16, 16).unwrap();
        let mut over_buf = buf.clone();
        for i in 0..16 * 16 {
            over_buf[i * 4] = 250;
            over_buf[i * 4 + 3] = 255;
        }
        let over = crate::rgba_to_image(&over_buf, 16, 16).unwrap();
        let out = blend_layers(&base, &over, LayerBlend::Normal, 0.5);
        assert_eq!(out.get_pixel(8, 8).0[0], 175);
    }
}
