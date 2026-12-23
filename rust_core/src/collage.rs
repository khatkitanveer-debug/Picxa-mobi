// collage.rs — 6-mode collage layout engine (Picasa replacement).
// Pure layout math: returns normalized cells (x, y, w, h in canvas units,
// rotation degrees, z-order, fit rule, optional blend) that the Kotlin
// compositor renders with Canvas. All randomness is seeded and stable.

use serde::Serialize;

#[derive(Debug, Clone, Serialize)]
pub struct CellLayout {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
    pub rot: f32,
    pub z: u32,
    pub fit: String,   // "cover" | "contain"
    pub blend: String, // "" = normal
}

pub const MODES: [&str; 6] = [
    "picture_pile",
    "mosaic",
    "frame_mosaic",
    "grid",
    "contact_sheet",
    "multiple_exposure",
];

struct Rng(u64);
impl Rng {
    fn new(seed: u64) -> Self {
        Rng(seed.max(1))
    }
    fn next_u32(&mut self) -> u32 {
        // xorshift64
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        (x >> 32) as u32
    }
    fn next_f32(&mut self) -> f32 {
        self.next_u32() as f32 / u32::MAX as f32
    }
    fn range(&mut self, a: f32, b: f32) -> f32 {
        a + (b - a) * self.next_f32()
    }
}

fn cell(x: f32, y: f32, w: f32, h: f32, rot: f32, z: u32, fit: &str) -> CellLayout {
    CellLayout { x, y, w, h, rot, z, fit: fit.to_string(), blend: String::new() }
}

pub fn collage_layout(
    mode: &str,
    count: usize,
    cw: f32,
    ch: f32,
    seed: u64,
    border: f32,
    radius: f32,
    gap: f32,
) -> Result<Vec<CellLayout>, String> {
    let count = count.max(1).min(64);
    let mut rng = Rng::new(seed ^ 0x9E3779B97F4A7C15);
    let border = border.clamp(0.0, 0.2);
    let gap = gap.clamp(0.0, 0.15);

    let layouts = match mode {
        "picture_pile" => picture_pile(count, cw, ch, &mut rng),
        "mosaic" => mosaic(count, cw, ch, border, gap, &mut rng),
        "frame_mosaic" => frame_mosaic(count, cw, ch, border, gap),
        "grid" => grid(count, cw, ch, border, gap),
        "contact_sheet" => contact_sheet(count, cw, ch, border),
        "multiple_exposure" => multiple_exposure(count, cw, ch, &mut rng),
        other => return Err(format!("unknown collage mode: {other}")),
    };
    let _ = radius; // corner radius is applied by the Kotlin renderer
    Ok(layouts)
}

fn picture_pile(count: usize, cw: f32, ch: f32, rng: &mut Rng) -> Vec<CellLayout> {
    let mut out = Vec::with_capacity(count);
    for i in 0..count {
        let w = rng.range(0.42, 0.62);
        let h = rng.range(0.42, 0.62);
        let x = rng.range(0.02, 0.98 - w);
        let y = rng.range(0.02, 0.98 - h);
        let rot = rng.range(-9.0, 9.0);
        out.push(cell(x, y, w, h, rot, i as u32, "cover"));
    }
    let _ = (cw, ch);
    out
}

fn mosaic(count: usize, _cw: f32, _ch: f32, border: f32, gap: f32, rng: &mut Rng) -> Vec<CellLayout> {
    // binary space partitioning
    struct Node {
        x: f32,
        y: f32,
        w: f32,
        h: f32,
    }
    let mut leaves: Vec<Node> = vec![Node { x: border, y: border, w: 1.0 - 2.0 * border, h: 1.0 - 2.0 * border }];
    while leaves.len() < count {
        // split the largest leaf
        leaves.sort_by(|a, b| {
            let area = |n: &Node| n.w * n.h;
            area(b).partial_cmp(&area(a)).unwrap_or(std::cmp::Ordering::Equal)
        });
        let n = leaves.remove(0);
        let ratio = rng.range(0.38, 0.62);
        if n.w >= n.h {
            let w1 = n.w * ratio;
            if w1 < 0.06 || n.w - w1 < 0.06 {
                leaves.push(n);
                break;
            }
            leaves.push(Node { x: n.x, y: n.y, w: w1, h: n.h });
            leaves.push(Node { x: n.x + w1, y: n.y, w: n.w - w1, h: n.h });
        } else {
            let h1 = n.h * ratio;
            if h1 < 0.06 || n.h - h1 < 0.06 {
                leaves.push(n);
                break;
            }
            leaves.push(Node { x: n.x, y: n.y, w: n.w, h: h1 });
            leaves.push(Node { x: n.x, y: n.y + h1, w: n.w, h: n.h - h1 });
        }
    }
    let m = 2.0 * gap;
    leaves
        .iter()
        .enumerate()
        .map(|(i, n)| cell(n.x + gap, n.y + gap, (n.w - m).max(0.02), (n.h - m).max(0.02), 0.0, i as u32, "cover"))
        .collect()
}

fn frame_mosaic(count: usize, cw: f32, ch: f32, border: f32, gap: f32) -> Vec<CellLayout> {
    let mut out = Vec::new();
    let b = border.max(0.01);
    let inner_w = 1.0 - 2.0 * b;
    let inner_h = 1.0 - 2.0 * b;
    // center hero cell: ~62% of the shorter axis
    let hero_frac = 0.62f32;
    let hero_w = if cw >= ch { hero_frac } else { hero_frac * (cw / ch) };
    let hero_h = if cw >= ch { hero_frac * (ch / cw) } else { hero_frac };
    let hero_w = hero_w.min(inner_w * 0.8);
    let hero_h = hero_h.min(inner_h * 0.8);
    let hx = b + (inner_w - hero_w) / 2.0;
    let hy = b + (inner_h - hero_h) / 2.0;
    out.push(cell(hx + gap, hy + gap, (hero_w - 2.0 * gap).max(0.02), (hero_h - 2.0 * gap).max(0.02), 0.0, 0, "cover"));

    let rest = count.saturating_sub(1).max(1);
    // distribute remaining cells along top and bottom rows of the frame
    let top_count = (rest + 1) / 2;
    let bottom_count = rest - top_count;
    let side_w = inner_w * 0.86;
    let side_x = b + (inner_w - side_w) / 2.0;
    let strip_h = ((inner_h - hero_h) * 0.42).min(0.16);
    for i in 0..top_count {
        let cw_i = side_w / top_count as f32;
        out.push(cell(
            side_x + i as f32 * cw_i + gap,
            b + gap,
            (cw_i - 2.0 * gap).max(0.02),
            (strip_h - 2.0 * gap).max(0.02),
            0.0,
            (i + 1) as u32,
            "cover",
        ));
    }
    for i in 0..bottom_count {
        let cw_i = side_w / bottom_count as f32;
        out.push(cell(
            side_x + i as f32 * cw_i + gap,
            b + inner_h - strip_h + gap,
            (cw_i - 2.0 * gap).max(0.02),
            (strip_h - 2.0 * gap).max(0.02),
            0.0,
            (top_count + i + 1) as u32,
            "cover",
        ));
    }
    out
}

fn grid(count: usize, cw: f32, ch: f32, border: f32, gap: f32) -> Vec<CellLayout> {
    // choose cols/rows to best match the canvas aspect
    let aspect = cw / ch;
    let mut best = (1usize, count);
    let mut best_err = f32::MAX;
    for cols in 1..=count {
        let rows = (count + cols - 1) / cols;
        let cell_aspect = (cw / cols as f32) / (ch / rows as f32);
        let err = (cell_aspect - 1.0).abs() + (cell_aspect - aspect).abs() * 0.15;
        if err < best_err {
            best_err = err;
            best = (cols, rows);
        }
    }
    let (cols, rows) = best;
    let inner_w = 1.0 - 2.0 * border;
    let inner_h = 1.0 - 2.0 * border;
    let cell_w = inner_w / cols as f32;
    let cell_h = inner_h / rows as f32;
    let mut out = Vec::new();
    for i in 0..count {
        let r = i / cols;
        let c = i % cols;
        let _ = r;
        out.push(cell(
            border + c as f32 * cell_w + gap,
            border + (i / cols) as f32 * cell_h + gap,
            (cell_w - 2.0 * gap).max(0.02),
            (cell_h - 2.0 * gap).max(0.02),
            0.0,
            i as u32,
            "cover",
        ));
    }
    out
}

fn contact_sheet(count: usize, _cw: f32, _ch: f32, border: f32) -> Vec<CellLayout> {
    // uniform grid, contain-fit, generous white margins like a photographer's sheet
    let cols = ((count as f32).sqrt().ceil()) as usize;
    let rows = (count + cols - 1) / cols;
    let inner_w = 1.0 - 2.0 * border;
    let inner_h = 1.0 - 2.0 * border;
    let cell_w = inner_w / cols as f32;
    let cell_h = inner_h / rows as f32;
    let margin = 0.018f32;
    (0..count)
        .map(|i| {
            cell(
                border + (i % cols) as f32 * cell_w + margin,
                border + (i / cols) as f32 * cell_h + margin,
                (cell_w - 2.0 * margin).max(0.02),
                (cell_h - 2.0 * margin).max(0.02),
                0.0,
                i as u32,
                "contain",
            )
        })
        .collect()
}

fn multiple_exposure(count: usize, cw: f32, ch: f32, rng: &mut Rng) -> Vec<CellLayout> {
    let mut out = Vec::new();
    let _ = (cw, ch);
    for i in 0..count {
        let rot = if count > 1 { rng.range(-1.5, 1.5) } else { 0.0 };
        let mut c = cell(0.0, 0.0, 1.0, 1.0, rot, i as u32, "cover");
        c.blend = if i == 0 {
            String::new()
        } else {
            "screen".to_string()
        };
        out.push(c);
    }
    out
}

pub fn layout_json(
    mode: &str,
    count: usize,
    cw: f32,
    ch: f32,
    seed: u64,
    border: f32,
    radius: f32,
    gap: f32,
) -> Result<String, String> {
    let cells = collage_layout(mode, count, cw, ch, seed, border, radius, gap)?;
    serde_json::to_string(&cells).map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_all_modes_partition() {
        for mode in MODES {
            let cells = collage_layout(mode, 6, 1000.0, 1000.0, 42, 0.02, 0.01, 0.008).unwrap();
            assert_eq!(cells.len(), 6, "mode {mode}");
            for c in &cells {
                assert!(c.w > 0.0 && c.h > 0.0);
                assert!(c.x >= -0.001 && c.y >= -0.001);
            }
        }
    }

    #[test]
    fn test_grid_counts() {
        let cells = collage_layout("grid", 7, 1600.0, 900.0, 1, 0.02, 0.01, 0.01).unwrap();
        assert_eq!(cells.len(), 7);
        // total grid area should cover the canvas roughly
        let area: f32 = cells.iter().map(|c| c.w * c.h).sum();
        assert!(area > 0.5 && area < 1.2, "area {area}");
    }

    #[test]
    fn test_exposure_blend() {
        let cells = collage_layout("multiple_exposure", 3, 1000.0, 1000.0, 1, 0.0, 0.0, 0.0).unwrap();
        assert_eq!(cells[0].blend, "");
        assert_eq!(cells[1].blend, "screen");
        assert_eq!(cells[2].blend, "screen");
    }

    #[test]
    fn test_json() {
        let s = layout_json("mosaic", 4, 800.0, 1200.0, 9, 0.02, 0.01, 0.01).unwrap();
        let v: serde_json::Value = serde_json::from_str(&s).unwrap();
        assert_eq!(v.as_array().unwrap().len(), 4);
        assert!(layout_json("bogus", 2, 100.0, 100.0, 1, 0.0, 0.0, 0.0).is_err());
    }
}
