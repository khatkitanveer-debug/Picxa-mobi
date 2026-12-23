// curves.rs — Interactive tone curves: RGB master + per-channel splines.
// Uses the Fritsch–Carlson monotone cubic (PCHIP) interpolation so user
// control points never overshoot into banding artifacts.

use crate::{clamp_u8, Img};

/// Parse a JSON array of [x,y] pairs in the 0..255 domain, sorted by x.
pub fn parse_points(s: &str) -> Result<Vec<(f64, f64)>, String> {
    let raw: Vec<Vec<f64>> =
        serde_json::from_str(s).map_err(|e| format!("bad curve json: {e}"))?;
    if raw.is_empty() {
        return Ok(Vec::new());
    }
    let mut pts: Vec<(f64, f64)> = raw
        .into_iter()
        .filter(|p| p.len() >= 2)
        .map(|p| (p[0].clamp(0.0, 255.0), p[1].clamp(0.0, 255.0)))
        .collect();
    pts.sort_by(|a, b| a.0.partial_cmp(&b.0).unwrap_or(std::cmp::Ordering::Equal));
    if pts.len() == 1 {
        pts.push((255.0, pts[0].1));
    }
    Ok(pts)
}

/// Build a 256-entry LUT from monotone control points via PCHIP.
pub fn pchip_lut(points: &[(f64, f64)]) -> [u8; 256] {
    let mut lut = [0u8; 256];
    if points.is_empty() {
        for (i, v) in lut.iter_mut().enumerate() {
            *v = i as u8;
        }
        return lut;
    }
    let n = points.len();
    let x: Vec<f64> = points.iter().map(|p| p.0).collect();
    let y: Vec<f64> = points.iter().map(|p| p.1).collect();

    let mut h = vec![0.0f64; n.max(2) - 1];
    for i in 0..h.len() {
        h[i] = (x[i + 1] - x[i]).max(1e-6);
    }
    let mut d = vec![0.0f64; h.len()];
    for i in 0..d.len() {
        d[i] = (y[i + 1] - y[i]) / h[i];
    }
    let mut m = vec![0.0f64; n];
    if n >= 2 {
        m[0] = d[0];
        m[n - 1] = d[n - 2];
        for k in 1..n - 1 {
            if d[k - 1] * d[k] <= 0.0 {
                m[k] = 0.0;
            } else {
                m[k] = 3.0 * (h[k - 1] + h[k])
                    / ((2.0 * h[k] + h[k - 1]) / d[k - 1] + (h[k] + 2.0 * h[k - 1]) / d[k]);
            }
        }
    }

    for (u, out) in lut.iter_mut().enumerate() {
        let xv = u as f64;
        if xv <= x[0] {
            *out = clamp_u8(y[0] as f32);
            continue;
        }
        if xv >= x[n - 1] {
            *out = clamp_u8(y[n - 1] as f32);
            continue;
        }
        // find segment
        let mut seg = 0usize;
        while seg + 2 < n && xv > x[seg + 1] {
            seg += 1;
        }
        let t = ((xv - x[seg]) / h[seg]).clamp(0.0, 1.0);
        let t2 = t * t;
        let t3 = t2 * t;
        let h00 = 2.0 * t3 - 3.0 * t2 + 1.0;
        let h10 = t3 - 2.0 * t2 + t;
        let h01 = -2.0 * t3 + 3.0 * t2;
        let h11 = t3 - t2;
        let v = h00 * y[seg] + h10 * h[seg] * m[seg] + h01 * y[seg + 1] + h11 * h[seg] * m[seg + 1];
        *out = clamp_u8(v as f32);
    }
    lut
}

/// Apply up to four LUTs (master, R, G, B) to an image.
pub fn apply_curves(img: &mut Img, master: Option<&[u8; 256]>, r: Option<&[u8; 256]>, g: Option<&[u8; 256]>, b: Option<&[u8; 256]>) {
    let identity = {
        let mut id = [0u8; 256];
        for (i, v) in id.iter_mut().enumerate() {
            *v = i as u8;
        }
        id
    };
    let mr = master.unwrap_or(&identity);
    let lr = r.unwrap_or(&identity);
    let lg = g.unwrap_or(&identity);
    let lb = b.unwrap_or(&identity);
    for px in img.pixels_mut() {
        px[0] = mr[lr[px[0] as usize] as usize];
        px[1] = mr[lg[px[1] as usize] as usize];
        px[2] = mr[lb[px[2] as usize] as usize];
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_lut_identity() {
        let lut = pchip_lut(&[(0.0, 0.0), (255.0, 255.0)]);
        assert_eq!(lut[0], 0);
        assert_eq!(lut[255], 255);
        assert_eq!(lut[128], 128);
    }

    #[test]
    fn test_lut_monotone_boost() {
        let lut = pchip_lut(&[(0.0, 0.0), (128.0, 90.0), (255.0, 255.0)]);
        assert!(lut[128] < 128);
        assert!(lut[200] > lut[150]);
    }

    #[test]
    fn test_parse() {
        let pts = parse_points("[[0,0],[128,140],[255,255]]").unwrap();
        assert_eq!(pts.len(), 3);
        assert!(parse_points("[]").unwrap().is_empty());
    }
}
