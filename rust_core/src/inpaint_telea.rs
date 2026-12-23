// inpaint_telea.rs — Telea (2004) Fast Marching Method inpainting.
// Real production-grade algorithm used as the zero-download fallback for the
// Object Remover and as the engine for Spot Heal / small blemish removal.
// Hole pixels are filled by weighted averaging over known neighborhoods with
// direction (isophote), distance and level-set weights.

use crate::Img;
use std::collections::BinaryHeap;

const KNOWN: u8 = 0;
const BAND: u8 = 1;
const INSIDE: u8 = 2;
const LARGE: f32 = 1.0e6;

#[derive(PartialEq)]
struct HeapNode {
    t: f32,
    idx: usize,
}
impl Eq for HeapNode {}
impl PartialOrd for HeapNode {
    fn partial_cmp(&self, other: &Self) -> Option<std::cmp::Ordering> {
        Some(self.cmp(other))
    }
}
impl Ord for HeapNode {
    fn cmp(&self, other: &Self) -> std::cmp::Ordering {
        // min-heap: reverse of t ordering
        other
            .t
            .partial_cmp(&self.t)
            .unwrap_or(std::cmp::Ordering::Equal)
    }
}

struct FmmState {
    w: usize,
    h: usize,
    flags: Vec<u8>,
    t: Vec<f32>,
}

impl FmmState {
    #[inline]
    fn idx(&self, x: i32, y: i32) -> usize {
        (y as usize) * self.w + (x as usize)
    }
    #[inline]
    fn inside(&self, x: i32, y: i32) -> bool {
        x >= 0 && y >= 0 && x < self.w as i32 && y < self.h as i32
    }
    #[inline]
    fn safe_t(&self, x: i32, y: i32) -> f32 {
        if self.inside(x, y) {
            self.t[self.idx(x, y)].min(LARGE)
        } else {
            LARGE
        }
    }
}

/// Eikonal solve: FMM distance for a pixel from its 4-neighborhood.
fn eikonal(st: &FmmState, x: i32, y: i32) -> f32 {
    let t_left = st.safe_t(x - 1, y);
    let t_right = st.safe_t(x + 1, y);
    let t_up = st.safe_t(x, y - 1);
    let t_down = st.safe_t(x, y + 1);
    let t1 = t_left.min(t_right);
    let t2 = t_up.min(t_down);
    if (t1 - t2).abs() >= 1.0 {
        t1.min(t2) + 1.0
    } else {
        0.5 * (t1 + t2) + (2.0f32 - (t1 - t2) * (t1 - t2)).max(0.0).sqrt() * 0.5
    }
    .min(LARGE)
}

/// Inpaint one hole pixel using weighted KNOWN neighbors within `radius`.
fn inpaint_pixel(img: &mut Img, st: &FmmState, x: usize, y: usize, radius: i32) {
    let _ = (st.w, st.h);
    let xi = x as i32;
    let yi = y as i32;
    // normal = normalized gradient of the level set T at (x, y)
    let gx = (st.safe_t(xi + 1, yi) - st.safe_t(xi - 1, yi)) * 0.5;
    let gy = (st.safe_t(xi, yi + 1) - st.safe_t(xi, yi - 1)) * 0.5;
    let glen = (gx * gx + gy * gy).sqrt().max(1e-9);
    let (nx, ny) = (gx / glen, gy / glen);

    let mut acc = [0.0f32; 4];
    let mut wsum = 0.0f32;
    let center_t = st.t[st.idx(xi, yi)].min(LARGE);
    for dy in -radius..=radius {
        for dx in -radius..=radius {
            let qx = xi + dx;
            let qy = yi + dy;
            if !st.inside(qx, qy) {
                continue;
            }
            let qi = st.idx(qx, qy);
            if st.flags[qi] != KNOWN {
                continue;
            }
            let dvx = -(dx as f32);
            let dvy = -(dy as f32);
            let dist = (dvx * dvx + dvy * dvy).sqrt();
            if dist < 1e-6 {
                continue;
            }
            // directional weight: isophote alignment
            let dir_w = ((nx * dvx / dist + ny * dvy / dist).abs()) + 1e-6;
            // distance weight
            let dist_w = 1.0 / (dist * dist);
            // level-set weight
            let lev_w = 1.0 / (1.0 + (center_t - st.t[qi].min(LARGE)).abs());
            let weight = dir_w * dist_w * lev_w;
            let p = img.get_pixel(qx as u32, qy as u32).0;
            for c in 0..4 {
                acc[c] += p[c] as f32 * weight;
            }
            wsum += weight;
        }
    }
    if wsum <= 1e-9 {
        return;
    }
    let px = img.get_pixel_mut(x as u32, y as u32);
    for c in 0..4 {
        px[c] = crate::clamp_u8(acc[c] / wsum);
    }
}

/// Fill the masked region (mask[i] > 127 means hole) of `img` in place.
pub fn inpaint(img: &mut Img, mask: &[u8], radius: usize) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let n = w * h;
    if w == 0 || h == 0 {
        return;
    }
    let mut flags = vec![KNOWN; n];
    let mut t = vec![0.0f32; n];
    let mut hole_count = 0usize;
    for i in 0..n {
        if mask.get(i).copied().unwrap_or(0) > 127 {
            flags[i] = INSIDE;
            t[i] = LARGE;
            hole_count += 1;
        }
    }
    if hole_count == 0 || hole_count == n {
        return; // nothing to do / no known pixels to source from
    }
    let radius = (radius as i32).clamp(2, 12);

    let mut st = FmmState { w, h, flags, t };
    let mut heap: BinaryHeap<HeapNode> = BinaryHeap::with_capacity(n / 4);

    // Seed: KNOWN pixels adjacent to the hole form the initial narrow band.
    for y in 0..h {
        for x in 0..w {
            let i = y * w + x;
            if st.flags[i] != KNOWN {
                continue;
            }
            let (xi, yi) = (x as i32, y as i32);
            let mut adjacent_hole = false;
            for (dx, dy) in [(-1i32, 0i32), (1, 0), (0, -1), (0, 1)] {
                let nx = xi + dx;
                let ny = yi + dy;
                if st.inside(nx, ny) && st.flags[st.idx(nx, ny)] == INSIDE {
                    adjacent_hole = true;
                    break;
                }
            }
            if adjacent_hole {
                st.flags[i] = BAND;
                heap.push(HeapNode { t: 0.0, idx: i });
            }
        }
    }

    while let Some(node) = heap.pop() {
        let i = node.idx;
        if st.flags[i] != BAND {
            continue;
        }
        st.flags[i] = KNOWN;
        let x = (i % w) as i32;
        let y = (i / w) as i32;
        for (dx, dy) in [(-1i32, 0i32), (1, 0), (0, -1), (0, 1)] {
            let nx = x + dx;
            let ny = y + dy;
            if !st.inside(nx, ny) {
                continue;
            }
            let ni = st.idx(nx, ny);
            if st.flags[ni] == INSIDE {
                let tt = eikonal(&st, nx, ny);
                st.t[ni] = tt.min(st.t[ni]);
                // fill this newly-reached hole pixel now
                inpaint_pixel(img, &st, nx as usize, ny as usize, radius);
                st.flags[ni] = BAND;
                heap.push(HeapNode { t: st.t[ni], idx: ni });
            }
        }
    }
}

/// Spot-friendly helper: build a circular mask and inpaint it.
pub fn inpaint_circle(img: &mut Img, cx: f32, cy: f32, radius: f32) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let r2 = radius * radius;
    let x0 = ((cx - radius - 1.0).floor().max(0.0)) as usize;
    let x1 = ((cx + radius + 1.0).ceil().min((w - 1) as f32)) as usize;
    let y0 = ((cy - radius - 1.0).floor().max(0.0)) as usize;
    let y1 = ((cy + radius + 1.0).ceil().min((h - 1) as f32)) as usize;
    let mut mask = vec![0u8; w * h];
    for y in y0..=y1 {
        for x in x0..=x1 {
            let dx = x as f32 - cx;
            let dy = y as f32 - cy;
            if dx * dx + dy * dy <= r2 {
                mask[y * w + x] = 255;
            }
        }
    }
    inpaint(img, &mask, 6);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_fill_small_hole() {
        // uniform background with a square hole; filled color must be background
        let w = 48u32;
        let h = 48u32;
        let mut buf = Vec::with_capacity((w * h * 4) as usize);
        for _ in 0..w * h {
            buf.extend_from_slice(&[90, 120, 150, 255]);
        }
        let mut img = crate::rgba_to_image(&buf, w, h).unwrap();
        let mut mask = vec![0u8; (w * h) as usize];
        for y in 20..28u32 {
            for x in 20..28u32 {
                mask[(y * w + x) as usize] = 255;
            }
        }
        inpaint(&mut img, &mask, 5);
        let filled = img.get_pixel(24, 24).0;
        assert!((filled[0] as i32 - 90).abs() <= 12);
        assert!((filled[2] as i32 - 150).abs() <= 12);
    }

    #[test]
    fn test_circle_hole() {
        let mut buf = vec![200u8; 40 * 40 * 4];
        for i in 0..40 * 40 {
            buf[i * 4 + 1] = 80;
        }
        let mut img = crate::rgba_to_image(&buf, 40, 40).unwrap();
        inpaint_circle(&mut img, 20.0, 20.0, 6.0);
        let p = img.get_pixel(20, 20).0;
        assert!((p[1] as i32 - 80).abs() <= 20);
    }

    #[test]
    fn test_full_mask_noop() {
        let mut buf = vec![10u8; 16 * 16 * 4];
        let mut img = crate::rgba_to_image(&buf, 16, 16).unwrap();
        let mask = vec![255u8; 16 * 16];
        inpaint(&mut img, &mask, 5); // must not panic / hang
        assert_eq!(img.get_pixel(0, 0).0[0], 10);
    }
}
