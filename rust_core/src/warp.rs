// warp.rs — Stretch / Liquify engine. Real mesh-free backward-mapped warp:
// strokes accumulate displacement fields with gaussian falloff, then the
// image is resampled through the inverse field with bilinear sampling.

use crate::Img;

#[derive(Debug, Clone)]
pub struct WarpStroke {
    pub cx: f32,
    pub cy: f32,
    pub dx: f32,
    pub dy: f32,
    pub radius: f32,
    pub strength: f32,
    /// push | grow | shrink | twirl_cw | twirl_ccw
    pub mode: String,
}

pub fn parse_strokes(json: &str) -> Result<Vec<WarpStroke>, String> {
    #[derive(serde::Deserialize)]
    struct Raw {
        strokes: Vec<StrokeRaw>,
    }
    #[derive(serde::Deserialize)]
    #[serde(default)]
    struct StrokeRaw {
        cx: f32,
        cy: f32,
        dx: f32,
        dy: f32,
        radius: f32,
        strength: f32,
        mode: String,
    }
    impl Default for StrokeRaw {
        fn default() -> Self {
            Self { cx: 0.0, cy: 0.0, dx: 0.0, dy: 0.0, radius: 60.0, strength: 0.6, mode: "push".into() }
        }
    }
    let raw: Raw = serde_json::from_str(json).map_err(|e| format!("bad warp json: {e}"))?;
    Ok(raw
        .strokes
        .into_iter()
        .map(|s| WarpStroke {
            cx: s.cx,
            cy: s.cy,
            dx: s.dx,
            dy: s.dy,
            radius: s.radius.max(4.0),
            strength: s.strength.clamp(0.0, 2.0),
            mode: s.mode,
        })
        .collect())
}

#[inline]
fn falloff(dist: f32, radius: f32) -> f32 {
    if dist >= radius * 2.0 {
        0.0
    } else {
        let t = dist / radius;
        (-(t * t) * 2.2).exp()
    }
}

/// Backward-mapped liquify: for every destination pixel we accumulate the
/// source offset from all strokes and bilinear-resample.
pub fn apply_warp(img: &Img, strokes: &[WarpStroke]) -> Img {
    if strokes.is_empty() {
        return img.clone();
    }
    let (w, h) = (img.width() as usize, img.height() as usize);
    let mut out = img.clone();
    for y in 0..h {
        for x in 0..w {
            let px = x as f32;
            let py = y as f32;
            let mut ox = 0.0f32;
            let mut oy = 0.0f32;
            for st in strokes {
                let dx = px - st.cx;
                let dy = py - st.cy;
                let dist = (dx * dx + dy * dy).sqrt();
                let f = falloff(dist, st.radius) * st.strength;
                if f <= 1e-4 {
                    continue;
                }
                match st.mode.as_str() {
                    "push" => {
                        // content follows the drag vector
                        ox += f * st.dx;
                        oy += f * st.dy;
                    }
                    "grow" => {
                        // sample toward center -> magnify
                        ox += f * dx * 0.45;
                        oy += f * dy * 0.45;
                    }
                    "shrink" => {
                        ox -= f * dx * 0.35;
                        oy -= f * dy * 0.35;
                    }
                    "twirl_cw" | "twirl_ccw" => {
                        let sign = if st.mode == "twirl_cw" { 1.0 } else { -1.0 };
                        let theta = f * std::f32::consts::FRAC_PI_4 * 0.6;
                        let (s_, c_) = (theta * sign).sin_cos();
                        // rotate the sampling point around stroke center
                        let rx = c_ * dx - s_ * dy;
                        let ry = s_ * dx + c_ * dy;
                        ox += dx - rx;
                        oy += dy - ry;
                    }
                    _ => {}
                }
            }
            if ox.abs() < 0.01 && oy.abs() < 0.01 {
                continue;
            }
            let sx = (px - ox).clamp(0.0, (w - 1) as f32);
            let sy = (py - oy).clamp(0.0, (h - 1) as f32);
            let sp = crate::sample_bilinear(img, sx, sy);
            out.get_pixel_mut(x as u32, y as u32).0 = [
                sp[0].clamp(0.0, 255.0) as u8,
                sp[1].clamp(0.0, 255.0) as u8,
                sp[2].clamp(0.0, 255.0) as u8,
                sp[3].clamp(0.0, 255.0) as u8,
            ];
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_parse() {
        let strokes = parse_strokes(r#"{"strokes":[{"cx":10,"cy":10,"dx":5,"dy":0,"radius":40,"strength":0.8,"mode":"push"}]}"#).unwrap();
        assert_eq!(strokes.len(), 1);
        assert_eq!(strokes[0].mode, "push");
    }

    #[test]
    fn test_warp_push() {
        let mut buf = Vec::with_capacity(64 * 64 * 4);
        for y in 0..64u32 {
            for x in 0..64u32 {
                let v = if x < 32 { 30 } else { 220 };
                buf.extend_from_slice(&[v, v, v, 255]);
            }
        }
        let img = crate::rgba_to_image(&buf, 64, 64).unwrap();
        let strokes = vec![WarpStroke {
            cx: 32.0, cy: 32.0, dx: 10.0, dy: 0.0, radius: 30.0, strength: 1.0, mode: "push".into(),
        }];
        let out = apply_warp(&img, &strokes);
        // content follows the drag: stroke center samples ~10px left, so the
        // hard edge at x=32 is pushed right. Pixel (39,32) lands dark now.
        let moved = out.get_pixel(39, 32).0[0];
        assert!(moved < 100, "edge must be dragged by push, got {moved}");
        // and the stroke center itself is filled from far left of the edge
        let replaced = out.get_pixel(32, 32).0[0];
        assert!(replaced < 100, "content must shift with the stroke, got {replaced}");
    }
}
