// retouch.rs — Retouch tools: spot healing (local Telea inpaint), radial
// dodge/brighten and clone stamping. Skin smoothing lives in matting.rs.

use crate::Img;

#[derive(Debug, Clone, Copy)]
pub struct CloneDab {
    pub sx: f32,
    pub sy: f32,
    pub tx: f32,
    pub ty: f32,
    pub radius: f32,
    pub hardness: f32,
}

/// Clone stamp: copy texture from source crosshair to target circle with a
/// feathered edge. One dab = one brush tap.
pub fn clone_stamp(img: &mut Img, dabs: &[CloneDab]) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    for dab in dabs {
        let radius = dab.radius.clamp(2.0, 300.0);
        let hardness = dab.hardness.clamp(0.0, 1.0);
        let solid = radius * hardness;
        let x0 = ((dab.tx - radius).floor().max(0.0)) as usize;
        let x1 = ((dab.tx + radius).ceil().min((w - 1) as f32)) as usize;
        let y0 = ((dab.ty - radius).floor().max(0.0)) as usize;
        let y1 = ((dab.ty + radius).ceil().min((h - 1) as f32)) as usize;
        for py in y0..=y1 {
            for px in x0..=x1 {
                let dx = px as f32 - dab.tx;
                let dy = py as f32 - dab.ty;
                let dist = (dx * dx + dy * dy).sqrt();
                if dist > radius {
                    continue;
                }
                let alpha = if dist <= solid {
                    1.0
                } else {
                    1.0 - crate::smoothstep(solid, radius, dist)
                };
                if alpha <= 0.01 {
                    continue;
                }
                // sample from the source location offset by the dab delta
                let sx = (px as f32 - dab.tx + dab.sx).clamp(0.0, (w - 1) as f32);
                let sy = (py as f32 - dab.ty + dab.sy).clamp(0.0, (h - 1) as f32);
                let sp = crate::sample_bilinear(img, sx, sy);
                let p = img.get_pixel_mut(px as u32, py as u32);
                for c in 0..4 {
                    let v = p[c] as f32;
                    p[c] = crate::clamp_u8(v * (1.0 - alpha) + sp[c] * alpha);
                }
            }
        }
    }
}

/// Heal a circular blemish at (x, y) using local inpainting on a cropped
/// patch so repeated dabs stay fast on mid-range phones.
pub fn spot_heal(img: &mut Img, x: f32, y: f32, radius: f32) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let radius = radius.clamp(3.0, 120.0);
    let pad = (radius * 2.0).ceil() as usize + 4;
    let x0 = ((x - radius - pad as f32).floor().max(0.0)) as usize;
    let y0 = ((y - radius - pad as f32).floor().max(0.0)) as usize;
    let x1 = ((x + radius + pad as f32).ceil().min((w - 1) as f32)) as usize;
    let y1 = ((y + radius + pad as f32).ceil().min((h - 1) as f32)) as usize;
    if x1 <= x0 || y1 <= y0 {
        return;
    }
    let cw = x1 - x0 + 1;
    let ch = y1 - y0 + 1;

    // crop patch
    let mut patch = Vec::with_capacity(cw * ch * 4);
    for py in y0..=y1 {
        for px in x0..=x1 {
            let p = img.get_pixel(px as u32, py as u32).0;
            patch.extend_from_slice(&p);
        }
    }
    let mut patch_img = crate::Img::from_raw(cw as u32, ch as u32, patch).unwrap();

    crate::inpaint_telea::inpaint_circle(
        &mut patch_img,
        x - x0 as f32,
        y - y0 as f32,
        radius,
    );

    // paste healed patch back
    for py in y0..=y1 {
        for px in x0..=x1 {
            let lp = patch_img.get_pixel((px - x0) as u32, (py - y0) as u32).0;
            img.get_pixel_mut(px as u32, py as u32).0 = lp;
        }
    }
}

/// Radial dodge: brighten a circular region with smooth falloff.
pub fn dodge_region(img: &mut Img, cx: f32, cy: f32, radius: f32, strength: f32) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let strength = strength.clamp(0.0, 1.0);
    let x0 = ((cx - radius).floor().max(0.0)) as usize;
    let x1 = ((cx + radius).ceil().min((w - 1) as f32)) as usize;
    let y0 = ((cy - radius).floor().max(0.0)) as usize;
    let y1 = ((cy + radius).ceil().min((h - 1) as f32)) as usize;
    for y in y0..=y1 {
        for x in x0..=x1 {
            let dx = x as f32 - cx;
            let dy = y as f32 - cy;
            let d = (dx * dx + dy * dy).sqrt() / radius.max(1.0);
            if d > 1.0 {
                continue;
            }
            let fall = (1.0 - d * d) * (1.0 - d * d);
            let k = strength * fall;
            let px = img.get_pixel_mut(x as u32, y as u32);
            for c in 0..3 {
                let v = px[c] as f32;
                // screen-style dodge keeps highlights from clipping hard
                let dodged = v + (255.0 - v) * k * 0.6;
                px[c] = crate::clamp_u8(dodged);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_spot_heal() {
        let w = 40usize;
        let h = 40usize;
        let mut buf = Vec::with_capacity(w * h * 4);
        for _ in 0..w * h {
            buf.extend_from_slice(&[110, 140, 170, 255]);
        }
        // blemish
        for y in 18..23 {
            for x in 18..23 {
                let i = (y * w + x) * 4;
                buf[i] = 250;
                buf[i + 1] = 30;
                buf[i + 2] = 30;
            }
        }
        let mut img = crate::rgba_to_image(&buf, w as u32, h as u32).unwrap();
        spot_heal(&mut img, 20.0, 20.0, 5.0);
        let healed = img.get_pixel(20, 20).0;
        assert!(healed[0] < 200, "red blemish must be removed, got {}", healed[0]);
        assert!((healed[1] as i32 - 140).abs() <= 25);
    }

    #[test]
    fn test_dodge() {
        let mut buf = vec![50u8; 20 * 20 * 4];
        let mut img = crate::rgba_to_image(&buf, 20, 20).unwrap();
        dodge_region(&mut img, 10.0, 10.0, 6.0, 0.9);
        assert!(img.get_pixel(10, 10).0[0] > 80);
        assert_eq!(img.get_pixel(0, 0).0[0], 50);
    }
}
