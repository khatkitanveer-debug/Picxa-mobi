// transform.rs — Geometry tools: fine rotation, flips, Lanczos3 resize,
// free-hand polygon crop, shape crops (circle/square/rounded/triangle/
// heart/star with optional border) and tilt-shift depth-of-field.

use crate::{clamp_u8, Img};

/// Arbitrary-angle rotation with canvas expansion and transparent corners.
pub fn rotate_fine(img: &Img, angle_deg: f32) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let rad = angle_deg.to_radians();
    let (s_, c_) = rad.sin_cos();
    let out_w = (w as f32 * c_.abs() + h as f32 * s_.abs()).ceil() as usize;
    let out_h = (w as f32 * s_.abs() + h as f32 * c_.abs()).ceil() as usize;
    let mut out = Img::new(out_w as u32, out_h as u32);
    let (cx_in, cy_in) = (w as f32 / 2.0, h as f32 / 2.0);
    let (cx_out, cy_out) = (out_w as f32 / 2.0, out_h as f32 / 2.0);
    for y in 0..out_h {
        for x in 0..out_w {
            // inverse rotate destination -> source
            let dx = x as f32 - cx_out;
            let dy = y as f32 - cy_out;
            let sx = cx_in + dx * c_ + dy * s_;
            let sy = cy_in - dx * s_ + dy * c_;
            if sx < -0.5 || sy < -0.5 || sx > (w - 1) as f32 + 0.5 || sy > (h - 1) as f32 + 0.5 {
                continue;
            }
            let sp = crate::sample_bilinear(
                img,
                sx.clamp(0.0, (w - 1) as f32),
                sy.clamp(0.0, (h - 1) as f32),
            );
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

pub fn flip(img: &Img, horizontal: bool) -> Img {
    let (w, h) = (img.width(), img.height());
    let mut out = Img::new(w, h);
    for y in 0..h {
        for x in 0..w {
            let (sx, sy) = if horizontal { (w - 1 - x, y) } else { (x, h - 1 - y) };
            *out.get_pixel_mut(x, y) = *img.get_pixel(sx, sy);
        }
    }
    out
}

/// Lanczos3 resampling via the image crate.
pub fn resize(img: &Img, tw: u32, th: u32) -> Img {
    let tw = tw.max(1).min(8192);
    let th = th.max(1).min(8192);
    image::imageops::resize(img, tw, th, image::imageops::FilterType::Lanczos3)
}

/// Point-in-polygon via ray casting.
fn point_in_poly(poly: &[(f32, f32)], x: f32, y: f32) -> bool {
    let mut inside = false;
    let n = poly.len();
    let mut j = n - 1;
    for i in 0..n {
        let (xi, yi) = poly[i];
        let (xj, yj) = poly[j];
        if ((yi > y) != (yj > y)) && (x < (xj - xi) * (y - yi) / (yj - yi + 1e-9) + xi) {
            inside = !inside;
        }
        j = i;
    }
    inside
}

/// Distance from point to segment (for border rendering on polygon shapes).
fn dist_to_seg(px: f32, py: f32, ax: f32, ay: f32, bx: f32, by: f32) -> f32 {
    let abx = bx - ax;
    let aby = by - ay;
    let apx = px - ax;
    let apy = py - ay;
    let ab2 = abx * abx + aby * aby;
    let t = if ab2 <= 1e-9 { 0.0 } else { ((apx * abx + apy * aby) / ab2).clamp(0.0, 1.0) };
    let cx = ax + abx * t - px;
    let cy = ay + aby * t - py;
    (cx * cx + cy * cy).sqrt()
}

fn dist_to_poly(poly: &[(f32, f32)], x: f32, y: f32) -> f32 {
    let n = poly.len();
    let mut best = f32::MAX;
    let mut j = n - 1;
    for i in 0..n {
        best = best.min(dist_to_seg(x, y, poly[j].0, poly[j].1, poly[i].0, poly[i].1));
        j = i;
    }
    best
}

/// Lasso / free crop: keep content inside the polygon, crop to its bbox.
pub fn free_crop(img: &Img, polygon: &[(f32, f32)]) -> Img {
    if polygon.len() < 3 {
        return img.clone();
    }
    let (w, h) = (img.width() as usize, img.height() as usize);
    let min_x = polygon.iter().map(|p| p.0).fold(f32::MAX, f32::min).max(0.0).floor() as usize;
    let max_x = polygon.iter().map(|p| p.0).fold(f32::MIN, f32::max).min((w - 1) as f32).ceil() as usize;
    let min_y = polygon.iter().map(|p| p.1).fold(f32::MAX, f32::min).max(0.0).floor() as usize;
    let max_y = polygon.iter().map(|p| p.1).fold(f32::MIN, f32::max).min((h - 1) as f32).ceil() as usize;
    if max_x <= min_x || max_y <= min_y {
        return img.clone();
    }
    let ow = max_x - min_x + 1;
    let oh = max_y - min_y + 1;
    let mut out = Img::new(ow as u32, oh as u32);
    for y in 0..oh {
        for x in 0..ow {
            let fx = (x + min_x) as f32 + 0.5;
            let fy = (y + min_y) as f32 + 0.5;
            if point_in_poly(polygon, fx, fy) {
                *out.get_pixel_mut(x as u32, y as u32) =
                    *img.get_pixel((x + min_x) as u32, (y + min_y) as u32);
            }
        }
    }
    out
}

#[derive(Debug, Clone)]
pub struct ShapeParams {
    pub cx: f32,
    pub cy: f32,
    pub rx: f32,
    pub ry: f32,
    pub rotation: f32,
    pub border: f32,
    pub color: [u8; 3],
}

impl ShapeParams {
    pub fn from_json(s: &str) -> Result<Self, String> {
        #[derive(serde::Deserialize)]
        #[serde(default)]
        struct Raw {
            cx: f32,
            cy: f32,
            rx: f32,
            ry: f32,
            rotation: f32,
            border: f32,
            border_color: [u8; 3],
        }
        impl Default for Raw {
            fn default() -> Self {
                Self { cx: 0.0, cy: 0.0, rx: 0.0, ry: 0.0, rotation: 0.0, border: 0.0, border_color: [255, 255, 255] }
            }
        }
        let r: Raw = serde_json::from_str(s).map_err(|e| format!("bad shape json: {e}"))?;
        Ok(Self {
            cx: r.cx,
            cy: r.cy,
            rx: r.rx.max(4.0),
            ry: r.ry.max(4.0),
            rotation: r.rotation,
            border: r.border.max(0.0),
            color: r.border_color,
        })
    }
}

#[derive(Debug, Clone)]
pub struct TiltShiftParams {
    /// "linear" | "radial"
    pub mode: String,
    pub y1: f32,
    pub y2: f32,
    pub feather: f32,
    pub intensity: f32,
    pub cx: f32,
    pub cy: f32,
    pub rx: f32,
    pub ry: f32,
}

impl TiltShiftParams {
    pub fn from_json(s: &str) -> Result<Self, String> {
        #[derive(serde::Deserialize)]
        #[serde(default)]
        struct Raw {
            mode: String,
            y1: f32,
            y2: f32,
            feather: f32,
            intensity: f32,
            cx: f32,
            cy: f32,
            rx: f32,
            ry: f32,
        }
        impl Default for Raw {
            fn default() -> Self {
                Self {
                    mode: "linear".into(),
                    y1: 0.35,
                    y2: 0.65,
                    feather: 0.35,
                    intensity: 0.6,
                    cx: 0.5,
                    cy: 0.5,
                    rx: 0.35,
                    ry: 0.30,
                }
            }
        }
        let r: Raw = serde_json::from_str(s).map_err(|e| format!("bad tiltshift json: {e}"))?;
        Ok(Self {
            mode: if r.mode == "radial" { "radial".into() } else { "linear".into() },
            y1: r.y1.clamp(0.0, 1.0),
            y2: r.y2.clamp(0.0, 1.0),
            feather: r.feather.clamp(0.02, 1.0),
            intensity: r.intensity.clamp(0.0, 1.0),
            cx: r.cx,
            cy: r.cy,
            rx: r.rx.max(0.02),
            ry: r.ry.max(0.02),
        })
    }
}

/// Signed distance-ish for each shape: negative = inside.
fn shape_inside_border(shape: &str, sp: &ShapeParams, x: f32, y: f32) -> (bool, bool) {
    let (dx, dy) = (x - sp.cx, y - sp.cy);
    let rad = -sp.rotation.to_radians();
    let (s_, c_) = rad.sin_cos();
    let rx = dx * c_ - dy * s_;
    let ry = dx * s_ + dy * c_;

    let inside = |v: f32| v <= 0.0;
    let (sdf_signed, _known_edge) = match shape {
        "circle" => ((rx * rx / (sp.rx * sp.rx) + ry * ry / (sp.ry * sp.ry)).sqrt() - 1.0, true),
        "square" => {
            let sx = (rx.abs() - sp.rx).max((ry.abs() - sp.ry).max(0.0))
                + (rx.abs() - sp.rx).max(0.0).min((ry.abs() - sp.ry).max(0.0));
            (sx, true)
        }
        "rounded" => {
            // iq rounded-box SDF: q = |p| - (b - r); sdf = len(max(q,0)) + min(max(qx,qy),0) - r
            let rr = (sp.rx.min(sp.ry)) * 0.25;
            let qxf = rx.abs() - (sp.rx - rr);
            let qyf = ry.abs() - (sp.ry - rr);
            let outside = (qxf.max(0.0) * qxf.max(0.0) + qyf.max(0.0) * qyf.max(0.0)).sqrt();
            let inside_edge = qxf.max(qyf).min(0.0);
            (outside + inside_edge - rr, true)
        }
        "triangle" => {
            let r = sp.ry;
            let pts = [
                (0.0, -r),
                (r * 0.8660254, r * 0.5),
                (-r * 0.8660254, r * 0.5),
            ];
            let inside_tri = point_in_poly(&pts, rx, ry);
            let d = dist_to_poly(&pts, rx, ry);
            (if inside_tri { -d } else { d }, true)
        }
        "heart" => {
            // classic implicit heart curve, scaled into the box
            let hx = rx / (sp.rx * 1.30);
            let hy = ry / (sp.ry * 1.30);
            let a = hx * hx + hy * hy - 1.0;
            let v = a * a * a - hx * hx * hy * hy * hy;
            // approximate signed distance via gradient magnitude of the implicit
            let eps = 0.02;
            let dxg = (implicit_heart(hx + eps, hy) - v) / eps;
            let dyg = (implicit_heart(hx, hy + eps) - v) / eps;
            let g = (dxg * dxg + dyg * dyg).sqrt().max(1e-4);
            (v / g, true)
        }
        "star" => {
            let r = sp.ry * 1.15;
            let mut pts = Vec::with_capacity(10);
            for k in 0..10 {
                let ang = -std::f32::consts::FRAC_PI_2 + k as f32 * std::f32::consts::PI / 5.0;
                let rr = if k % 2 == 0 { r } else { r * 0.42 };
                pts.push((rr * ang.cos(), rr * ang.sin()));
            }
            let inside_star = point_in_poly(&pts, rx, ry);
            let d = dist_to_poly(&pts, rx, ry);
            (if inside_star { -d } else { d }, true)
        }
        _ => ((rx * rx / (sp.rx * sp.rx) + ry * ry / (sp.ry * sp.ry)).sqrt() - 1.0, true),
    };
    let in_shape = inside(sdf_signed);
    let on_border = sp.border > 0.5 && sdf_signed <= 0.0 && sdf_signed >= -sp.border;
    (in_shape, on_border)
}

fn implicit_heart(x: f32, y: f32) -> f32 {
    let a = x * x + y * y - 1.0;
    a * a * a - x * x * y * y * y
}

/// Shape crop: content outside the shape becomes transparent; optional inner
/// border ring painted in the given color.
pub fn shape_crop(img: &Img, shape: &str, sp: &ShapeParams) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let mut out = img.clone();
    for y in 0..h {
        for x in 0..w {
            let (in_shape, on_border) = shape_inside_border(shape, sp, x as f32 + 0.5, y as f32 + 0.5);
            let px = out.get_pixel_mut(x as u32, y as u32);
            if on_border {
                px.0 = [sp.color[0], sp.color[1], sp.color[2], 255];
            } else if !in_shape {
                px.0 = [0, 0, 0, 0];
            }
        }
    }
    out
}

/// Tilt shift: linear band or radial ellipse sharp zone, feathered blur outside.
pub fn tilt_shift(img: &Img, p: &TiltShiftParams) -> Img {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let blur_radius = 1.0 + p.intensity * ((w.min(h) as f32) / 22.0).max(6.0);
    let blurred = crate::gaussian_blur_rgb(img, blur_radius);
    let mut out = img.clone();
    for y in 0..h {
        for x in 0..w {
            let nx = x as f32 / w as f32;
            let ny = y as f32 / h as f32;
            let blur_w = if p.mode == "radial" {
                let dx = (nx - p.cx) / p.rx;
                let dy = (ny - p.cy) / p.ry;
                let d = (dx * dx + dy * dy).sqrt();
                crate::smoothstep(1.0, 1.0 + p.feather, d)
            } else {
                let (a, b) = if p.y1 <= p.y2 { (p.y1, p.y2) } else { (p.y2, p.y1) };
                let d_out = if ny < a { a - ny } else if ny > b { ny - b } else { 0.0 };
                crate::smoothstep(0.0, p.feather, d_out)
            };
            if blur_w <= 0.01 {
                continue;
            }
            let o = out.get_pixel_mut(x as u32, y as u32);
            let bl = blurred.get_pixel(x as u32, y as u32).0;
            for c in 0..3 {
                o.0[c] = clamp_u8(o.0[c] as f32 * (1.0 - blur_w) + bl[c] as f32 * blur_w);
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_rotate_flip_resize() {
        let buf = vec![128u8; 20 * 30 * 4];
        let img = crate::rgba_to_image(&buf, 20, 30).unwrap();
        let r = rotate_fine(&img, 30.0);
        // out_w = 20*cos30 + 30*sin30 = 17.32+15 = 32.32 -> 33
        // out_h = 20*sin30 + 30*cos30 = 10+25.98 = 35.98 -> 36
        assert_eq!((r.width(), r.height()), (33, 36));
        let f = flip(&img, true);
        assert_eq!(f.get_pixel(0, 0).0[0], 128);
        let rz = resize(&img, 10, 15);
        assert_eq!((rz.width(), rz.height()), (10, 15));
    }

    #[test]
    fn test_free_crop() {
        let mut buf = Vec::with_capacity(40 * 40 * 4);
        for _ in 0..40 * 40 {
            buf.extend_from_slice(&[9, 9, 9, 255]);
        }
        let img = crate::rgba_to_image(&buf, 40, 40).unwrap();
        let poly = vec![(5.0, 5.0), (35.0, 5.0), (35.0, 35.0), (5.0, 35.0)];
        let out = free_crop(&img, &poly);
        assert_eq!(out.width(), 31);
        assert_eq!(out.get_pixel(15, 15).0[0], 9);
    }

    #[test]
    fn test_shapes() {
        let mut buf = Vec::with_capacity(60 * 60 * 4);
        for _ in 0..60 * 60 {
            buf.extend_from_slice(&[200, 200, 200, 255]);
        }
        let img = crate::rgba_to_image(&buf, 60, 60).unwrap();
        let sp = ShapeParams { cx: 30.0, cy: 30.0, rx: 22.0, ry: 22.0, rotation: 0.0, border: 3.0, color: [255, 0, 0] };
        for shape in ["circle", "square", "rounded", "triangle", "heart", "star"] {
            let out = shape_crop(&img, shape, &sp);
            // center stays opaque, far corner transparent
            assert_eq!(out.get_pixel(30, 30).0[3], 255, "{shape} center");
            assert_eq!(out.get_pixel(59, 59).0[3], 0, "{shape} corner");
        }
        // border ring must be painted in the border color on the circle edge
        let out = shape_crop(&img, "circle", &sp);
        let border_px = out.get_pixel(30, 30 + 22 - 1).0;
        assert_eq!([border_px[0], border_px[1], border_px[2]], [255, 0, 0], "circle border");
    }

    #[test]
    fn test_tilt_shift() {
        let buf = vec![180u8; 40 * 60 * 4];
        let img = crate::rgba_to_image(&buf, 40, 60).unwrap();
        let p = TiltShiftParams {
            mode: "linear".into(), y1: 0.4, y2: 0.6, feather: 0.2, intensity: 0.8,
            cx: 0.5, cy: 0.5, rx: 0.3, ry: 0.3,
        };
        let out = tilt_shift(&img, &p);
        // sharp band pixel equals original
        assert_eq!(out.get_pixel(20, 30).0[0], 180);
    }
}
