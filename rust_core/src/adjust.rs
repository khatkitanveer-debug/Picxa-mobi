// adjust.rs — Pro Light & Tone color-science engine.
//
// Display-referred pipeline used by real editors, in execution order:
//   1. Exposure      — EV-stop gain applied in linear light (sRGB round-trip)
//   2. Whites/Blacks — endpoint remap (clipping points)
//   3. Shadows/Highlights — luminance-masked multiplicative recovery
//      (hue-preserving gains, no additive halos)
//   4. Brightness / fill light
//   5. Contrast      — smooth S-curve around mid-gray (tanh shaped)
//   6. Dehaze        — dark-channel prior atmospheric haze removal
//   7. Temperature   — Kelvin-style multiplicative WB shift
//      Tint           — green/magenta multiplicative shift
//   8. Clarity       — multi-scale (two-band) luminance local contrast
//      with a dead-zone so flat areas and noise stay untouched
//   9. Vibrance      — saturation boost weighted by current saturation and
//      a skin-tone protection mask; Saturation — uniform
//  10. Vignette      — amount/radius/feather/roundness (p-norm shape)
//
// Every slider arrives in the -100..100 domain. Every stage is gated on an
// epsilon so a fully-zero parameter set is a bit-exact identity pass.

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
    pub whites: f32,
    pub blacks: f32,
    pub fill_light: f32,
    pub vignette: f32,
    pub vignette_radius: f32,
    pub vignette_feather: f32,
    pub vignette_roundness: f32,
    pub dehaze: f32,
    // ---- filmic color-science extensions ----
    pub structure: f32,     // wide-band local contrast (mid-frequency detail)
    pub matte: f32,         // lifted matte blacks 0..100
    pub split_warmth: f32,  // split-toning: + warm highlights / cool shadows
    pub rolloff: f32,       // soft highlight shoulder 0..100
    pub grain: f32,         // subtle film grain 0..100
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
            whites: 0.0,
            blacks: 0.0,
            fill_light: 0.0,
            vignette: 0.0,
            vignette_radius: 0.0,
            vignette_feather: 0.0,
            vignette_roundness: 0.0,
            dehaze: 0.0,
            structure: 0.0,
            matte: 0.0,
            split_warmth: 0.0,
            rolloff: 0.0,
            grain: 0.0,
        }
    }
}

impl AdjustParams {
    pub fn from_json(s: &str) -> Result<Self, String> {
        serde_json::from_str(s).map_err(|e| format!("bad adjust json: {e}"))
    }
}

// --------------------------------------------------------------------- LUTs

/// sRGB EOTF: 8-bit display value -> linear light [0,1].
#[inline]
fn srgb_to_lin(v: u8) -> f32 {
    let c = v as f32 / 255.0;
    if c <= 0.04045 {
        c / 12.92
    } else {
        ((c + 0.055) / 1.055).powf(2.4)
    }
}

fn lin_to_srgb_table() -> Vec<u8> {
    // 4096-step table over [0,1] linear; accurate to < 0.5/255 of 8-bit.
    const N: usize = 4096;
    let mut t = vec![0u8; N + 1];
    for i in 0..=N {
        let c = i as f32 / N as f32;
        let s = if c <= 0.0031308 {
            c * 12.92
        } else {
            1.055 * c.powf(1.0 / 2.4) - 0.055
        };
        t[i] = (s * 255.0 + 0.5).clamp(0.0, 255.0) as u8;
    }
    t
}

// -------------------------------------------------------------- tone stages

#[inline]
fn remap_endpoints(x: f32, in_black: f32, in_white: f32) -> f32 {
    let span = (in_white - in_black).max(60.0);
    (x - in_black) * 255.0 / span
}

/// Smooth symmetric S-curve around 128 (tanh shaped), identity-neutral blend.
#[inline]
fn contrast_scurve(x: f32, amount: f32) -> f32 {
    if amount >= 0.0 {
        let a = 1.6f32;
        let n = (x - 128.0) / 128.0;
        let shaped = 128.0 + 128.0 * (n * a).tanh() / a.tanh();
        x + (shaped - x) * amount
    } else {
        // negative contrast: linear compression toward mid-gray
        let k = 1.0 - 0.55 * (-amount);
        128.0 + (x - 128.0) * k
    }
}

/// Hue-preserving multiplicative gain masked by luminance band.
#[inline]
fn band_gain(r: &mut f32, g: &mut f32, b: &mut f32, gain: f32) {
    *r *= gain;
    *g *= gain;
    *b *= gain;
}

// -------------------------------------------------------------- dark channel

/// Dark-channel prior haze removal (He et al., single scale, box smoothed).
fn dehaze_map(img: &Img, amount: f32) -> (Vec<f32>, f32) {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = img.as_raw();
    let mut dark = vec![255.0f32; w * h];
    for i in 0..w * h {
        let r = src[i * 4] as f32;
        let g = src[i * 4 + 1] as f32;
        let b = src[i * 4 + 2] as f32;
        dark[i] = r.min(g).min(b);
    }
    let radius = ((w.min(h) as f32) / 50.0).round().clamp(4.0, 40.0) as usize;
    let blurred = crate::box_blur_f32(&dark, w, h, radius);

    // atmospheric light A: 98th percentile of the blurred dark channel
    let mut hist = vec![0u32; 256];
    for v in &blurred {
        hist[(*v).clamp(0.0, 255.0) as usize] += 1;
    }
    let total = (w * h) as u32;
    let mut acc = 0u32;
    let mut p98 = 255.0f32;
    for (bin, cnt) in hist.iter().enumerate() {
        acc += cnt;
        if acc as f32 >= 0.98 * total as f32 {
            p98 = bin as f32;
            break;
        }
    }
    let a_light = (p98 * 0.92).clamp(40.0, 250.0);

    // transmission t = 1 - omega * dark/A (omega scales with slider)
    let omega = 0.75 + 0.2 * amount; // stronger slider -> denser haze removed
    let t0 = 0.125f32;
    let map = blurred
        .iter()
        .map(|v| (1.0 - omega * (*v / a_light)).clamp(t0, 1.0))
        .collect();
    (map, a_light)
}

// ------------------------------------------------------------------ engine

pub fn apply_adjust(img: &mut Img, p: &AdjustParams) {
    let (w, h) = (img.width() as usize, img.height() as usize);

    // ----- stage pre-computation (full-image passes) -----
    let exposure_f = 2.0f32.powf(p.exposure / 50.0); // -100..100 -> -2..+2 EV
    let do_exposure = p.exposure.abs() > 0.01;
    let lin_table = lin_to_srgb_table();
    let lin_lut: Vec<f32> = (0u8..=255).map(srgb_to_lin).collect();

    let in_black = p.blacks * 0.55;
    let in_white = 255.0 - p.whites * 0.55;
    let do_endpoints = p.whites.abs() > 0.01 || p.blacks.abs() > 0.01;

    let hl = p.highlights / 100.0;
    let sh = p.shadows / 100.0;

    let bright_add = p.brightness / 100.0 * 55.0; // calibrated: no hard clip at +100
    let do_brightness = p.brightness.abs() > 0.01;
    let fill = p.fill_light / 100.0 * 55.0;
    let do_fill = p.fill_light.abs() > 0.01;
    let con = p.contrast / 100.0;
    let do_contrast = con.abs() > 0.01;

    let do_dehaze = p.dehaze.abs() > 0.01;
    let haze = if do_dehaze {
        Some(dehaze_map(img, (p.dehaze / 100.0).abs()))
    } else {
        None
    };
    let dehaze_amount = (p.dehaze / 100.0).clamp(-1.0, 1.0);

    let temp = p.temperature / 100.0;
    let do_temp = temp.abs() > 0.005;
    let tint = p.tint / 100.0;
    let do_tint = tint.abs() > 0.005;

    // clarity: two-band local contrast references
    let clarity = p.clarity / 100.0;
    let do_clarity = clarity.abs() > 0.01;
    let (ref_fine, ref_wide): (Option<Vec<f32>>, Option<Vec<f32>>) = if do_clarity {
        let min_dim = w.min(h) as f32;
        let rf = crate::box_blur_f32(&luma_plane(img), w, h, ((min_dim / 60.0).round() as usize).max(2));
        let rw = crate::box_blur_f32(&luma_plane(img), w, h, ((min_dim / 18.0).round() as usize).max(3));
        (Some(rf), Some(rw))
    } else {
        (None, None)
    };

    let sat_f = 1.0 + p.saturation / 140.0; // calibrated: +100 stays photo-safe
    let do_sat = (sat_f - 1.0).abs() > 0.005;
    let vib_f = p.vibrance / 100.0;
    let do_vib = vib_f.abs() > 0.01;

    let vig = p.vignette / 100.0;
    let do_vig = vig.abs() > 0.01;
    let vig_start = 0.9 - (p.vignette_radius / 100.0).clamp(0.0, 1.0) * 0.75; // 0.9..0.15
    let vig_feather = (0.06 + (p.vignette_feather / 100.0).clamp(0.0, 1.0) * 0.75).max(0.02);
    let p_norm = 2.0 + (p.vignette_roundness / 100.0).clamp(0.0, 1.0) * 2.5; // 2=circle .. 4.5=square-ish
    let (cx, cy) = ((w as f32) / 2.0, (h as f32) / 2.0);
    let norm_at = |dx: f32, dy: f32| (dx.abs().powf(p_norm) + dy.abs().powf(p_norm)).powf(1.0 / p_norm);
    let max_d = norm_at(cx, cy).max(1.0);

    // filmic: structure (wide-band mid-frequency local contrast)
    let structure = p.structure / 100.0;
    let do_structure = structure.abs() > 0.01;
    let ref_structure: Option<Vec<f32>> = if do_structure {
        let min_dim = w.min(h) as f32;
        Some(crate::box_blur_f32(&luma_plane(img), w, h, ((min_dim / 28.0).round() as usize).max(3)))
    } else {
        None
    };

    // filmic: matte black lift + soft highlight shoulder + split tone + grain
    let do_matte = p.matte.abs() > 0.01;
    let matte_floor = (p.matte / 100.0).clamp(0.0, 1.0) * 0.10 * 255.0;
    let do_rolloff = p.rolloff.abs() > 0.01;
    let roll_knee = 0.62f32;
    let roll_soft = (p.rolloff / 100.0).clamp(0.0, 1.0) * 2.6 + 0.05;
    let split = p.split_warmth / 100.0;
    let do_split = split.abs() > 0.01;
    let grain_amt = (p.grain / 100.0).clamp(0.0, 1.0);
    let do_grain = grain_amt > 0.01;

    // ----- per-pixel pipeline -----
    let (w_u32, h_u32) = (img.width(), img.height());
    let mut raw = std::mem::replace(img, Img::new(1, 1)).into_raw();
    let row_len = w * 4;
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

            // 1. exposure in linear light (sRGB round-trip through LUTs)
            if do_exposure {
                let lr = lin_lut[row[i] as usize] * exposure_f;
                let lg = lin_lut[row[i + 1] as usize] * exposure_f;
                let lb = lin_lut[row[i + 2] as usize] * exposure_f;
                let n = lin_table.len() - 1;
                r = lin_table[(lr.clamp(0.0, 1.0) * n as f32) as usize] as f32;
                g = lin_table[(lg.clamp(0.0, 1.0) * n as f32) as usize] as f32;
                b = lin_table[(lb.clamp(0.0, 1.0) * n as f32) as usize] as f32;
            }

            // 2. whites / blacks endpoint remap
            if do_endpoints {
                r = remap_endpoints(r, in_black, in_white).clamp(0.0, 255.0);
                g = remap_endpoints(g, in_black, in_white).clamp(0.0, 255.0);
                b = remap_endpoints(b, in_black, in_white).clamp(0.0, 255.0);
            }

            // 3. highlights / shadows: smooth luminance masks, hue-safe gains
            let lum01 = luma(r, g, b) / 255.0;
            if hl.abs() > 0.01 {
                let m = smoothstep(0.4, 1.0, lum01);
                band_gain(&mut r, &mut g, &mut b, 1.0 + hl * 0.65 * m);
            }
            if sh.abs() > 0.01 {
                let m = smoothstep(0.6, 0.0, lum01);
                band_gain(&mut r, &mut g, &mut b, 1.0 + sh * 0.65 * m);
            }

            // 4. brightness / fill light
            if do_brightness {
                r += bright_add;
                g += bright_add;
                b += bright_add;
            }
            if do_fill {
                let m = (1.0 - luma(r, g, b) / 255.0).powf(1.6);
                let d = fill * m;
                r += d;
                g += d;
                b += d;
            }

            // 5. contrast: S-curve around mid-gray
            if do_contrast {
                r = contrast_scurve(r, con).clamp(0.0, 255.0);
                g = contrast_scurve(g, con).clamp(0.0, 255.0);
                b = contrast_scurve(b, con).clamp(0.0, 255.0);
            }

            // 5b. filmic soft highlight shoulder (filmic roll-off)
            if do_rolloff {
                for v in [&mut r, &mut g, &mut b] {
                    let n = *v / 255.0;
                    if n > roll_knee {
                        let t = (n - roll_knee) / (1.0 - roll_knee);
                        let compressed = t / (1.0 + roll_soft * t);
                        let norm = 1.0 / (1.0 + roll_soft);
                        *v = (roll_knee + (1.0 - roll_knee) * (compressed / norm)) * 255.0;
                    }
                }
            }

            // 5c. matte lifted blacks
            if do_matte {
                r = matte_floor + r * (1.0 - matte_floor / 255.0);
                g = matte_floor + g * (1.0 - matte_floor / 255.0);
                b = matte_floor + b * (1.0 - matte_floor / 255.0);
            }

            // 6. dehaze: dark-channel recovery / fog addition
            if let Some((ref map, a_light)) = haze {
                let t = map[y * w + x];
                let af = a_light;
                if dehaze_amount > 0.0 {
                    let k = dehaze_amount;
                    // blend recovered image J = (I - A(1-t))/t by slider amount
                    let jr = ((r - af * (1.0 - t)) / t).clamp(0.0, 255.0);
                    let jg = ((g - af * (1.0 - t)) / t).clamp(0.0, 255.0);
                    let jb = ((b - af * (1.0 - t)) / t).clamp(0.0, 255.0);
                    r += (jr - r) * k;
                    g += (jg - g) * k;
                    b += (jb - b) * k;
                } else {
                    // negative: add haze (atmospheric fog)
                    let f = (-dehaze_amount) * 0.5;
                    let hr = af * (1.0 - t);
                    r += (hr - r) * f;
                    g += (hr - g) * f;
                    b += (hr - b) * f;
                }
            }

            // 7. white balance: temperature (amber/blue) + tint (green/magenta)
            if do_temp {
                r *= 1.0 + temp * 0.28;
                g *= 1.0 - temp * 0.06;
                b *= 1.0 - temp * 0.28;
            }
            if do_tint {
                g *= 1.0 - tint * 0.18;
                r *= 1.0 + tint * 0.09;
                b *= 1.0 + tint * 0.09;
            }

            // 7b. split-toning: warm highlights / cool shadows (+), inverse (-)
            if do_split {
                let lum01 = luma(r, g, b) / 255.0;
                let wh = smoothstep(0.50, 1.0, lum01);
                let ws = smoothstep(0.52, 0.0, lum01);
                let hi_push = split * 0.45;
                let sh_push = -split * 0.35;
                r += (hi_push * wh + sh_push * ws) * 26.0;
                b += (-hi_push * wh - sh_push * ws) * 26.0;
                g += (hi_push * wh + sh_push * ws) * 7.0;
            }

            // 8. clarity: two-band local contrast with dead-zone
            if do_clarity {
                let lum = orig_lum;
                let d_fine = lum - ref_fine.as_ref().unwrap()[y * w + x];
                let d_wide = lum - ref_wide.as_ref().unwrap()[y * w + x];
                let detail = d_fine * 0.65 + d_wide * 0.35;
                // dead-zone: ignore tiny (noise-level) differences
                let dz = smoothstep(2.0, 14.0, detail.abs());
                let k = clarity * 0.85 * dz;
                r += detail * k;
                g += detail * k;
                b += detail * k;
            }

            // 8b. structure: wide-band mid-frequency detail (no fine noise)
            if do_structure {
                let lum = orig_lum;
                let detail = lum - ref_structure.as_ref().unwrap()[y * w + x];
                let dz = smoothstep(4.0, 20.0, detail.abs());
                let k = structure * 0.75 * dz;
                r += detail * k;
                g += detail * k;
                b += detail * k;
            }

            // 9. color: skin-protecting vibrance + saturation
            let gray = luma(r, g, b);
            if do_sat {
                r = gray + (r - gray) * sat_f;
                g = gray + (g - gray) * sat_f;
                b = gray + (b - gray) * sat_f;
            }
            if do_vib {
                let mx = r.max(g).max(b);
                let mn = r.min(g).min(b);
                let cur_sat = ((mx - mn) / 255.0).clamp(0.0, 1.0);
                // skin-tone protection: warm hue, r dominant, moderate saturation
                let skin = if r > 95.0 && g > 40.0 && b > 20.0 && r > g && r > b
                    && (r - g.min(b)) > 15.0 && cur_sat < 0.6
                {
                    1.0f32
                } else {
                    0.0
                };
                let boost = 1.0 + vib_f * (1.0 - cur_sat) * 0.9 * (1.0 - 0.65 * skin);
                r = gray + (r - gray) * boost;
                g = gray + (g - gray) * boost;
                b = gray + (b - gray) * boost;
            }

            // 10. vignette: p-norm shape, radius + feather control
            if do_vig {
                let dx = (x as f32 - cx) / max_d;
                let dy = (y as f32 - cy) / max_d;
                let d = norm_at(dx, dy);
                let mask = smoothstep(vig_start, (vig_start + vig_feather).min(1.2), d);
                if vig > 0.0 {
                    let fall = 1.0 - vig * mask.powf(1.4);
                    r *= fall;
                    g *= fall;
                    b *= fall;
                } else {
                    let lift = (-vig) * mask.powf(1.4) * 0.55 * 255.0;
                    r += lift;
                    g += lift;
                    b += lift;
                }
            }

            row[i] = clamp_u8(r);
            row[i + 1] = clamp_u8(g);
            row[i + 2] = clamp_u8(b);
            // 11. subtle film grain, luminance-attenuated (after clamping base)
            if do_grain {
                let n1 = crate::hash_prng(x as u32, y as u32, 4231) - 0.5;
                let n2 = crate::hash_prng(y as u32, x as u32, 9137) - 0.5;
                let noise = (n1 + n2) * 0.5 * 26.0 * grain_amt;
                let lum01 = luma(row[i] as f32, row[i + 1] as f32, row[i + 2] as f32) / 255.0;
                let atten = (1.0 - (lum01 - 0.5).abs() * 1.2).max(0.2);
                let d = noise * atten;
                row[i] = clamp_u8(row[i] as f32 + d);
                row[i + 1] = clamp_u8(row[i + 1] as f32 + d);
                row[i + 2] = clamp_u8(row[i + 2] as f32 + d);
            }
        }
    });
    *img = Img::from_raw(w_u32, h_u32, raw).expect("pixel buffer size preserved");
}

/// Luminance plane of an RGBA image (0..255 floats).
fn luma_plane(img: &Img) -> Vec<f32> {
    let (w, h) = (img.width() as usize, img.height() as usize);
    let src = img.as_raw();
    let mut plane = vec![0.0f32; w * h];
    for i in 0..w * h {
        plane[i] = luma(src[i * 4] as f32, src[i * 4 + 1] as f32, src[i * 4 + 2] as f32);
    }
    plane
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
        // center must be blown toward white. +2 EV in linear light maps
        // sRGB 128 -> ~239 (128->0.216 lin -> x4 -> 0.938 sRGB), so we assert
        // the correct physically-linear result, not a naive 128*4 clamp.
        assert!(
            img.get_pixel(2, 2).0[0] >= 230,
            "center must be blown out toward white"
        );
        assert!(img.get_pixel(0, 0).0[0] < 255);
    }

    #[test]
    fn test_parse() {
        let p = AdjustParams::from_json(r#"{"contrast": 20, "vignette": -30}"#).unwrap();
        assert_eq!(p.contrast, 20.0);
        assert_eq!(p.vignette, -30.0);
        assert!(AdjustParams::from_json("bad").is_err());
    }

    #[test]
    fn test_filmic_params_parse_and_identity() {
        let p = AdjustParams::from_json(
            r#"{"structure": 25, "matte": 40, "split_warmth": 30, "rolloff": 35, "grain": 18}"#,
        )
        .unwrap();
        assert_eq!(p.structure, 25.0);
        assert_eq!(p.matte, 40.0);
        assert_eq!(p.split_warmth, 30.0);
        assert_eq!(p.rolloff, 35.0);
        assert_eq!(p.grain, 18.0);
        // all-zero including filmic fields -> identity
        let buf = vec![99u8; 8 * 8 * 4];
        let mut img = crate::rgba_to_image(&buf, 8, 8).unwrap();
        apply_adjust(&mut img, &AdjustParams::from_json("{}").unwrap());
        assert_eq!(img.get_pixel(2, 2).0[0], 99);
    }

    #[test]
    fn test_matte_raises_blacks_and_grain_deterministic() {
        let buf = vec![4u8; 8 * 8 * 4];
        let mut img = crate::rgba_to_image(&buf, 8, 8).unwrap();
        let mut p = AdjustParams::default();
        p.matte = 60.0;
        apply_adjust(&mut img, &p);
        assert!(img.get_pixel(1, 1).0[0] > 4, "matte must lift pure blacks");

        let mut a = crate::rgba_to_image(&vec![120u8; 16 * 16 * 4], 16, 16).unwrap();
        let mut b = crate::rgba_to_image(&vec![120u8; 16 * 16 * 4], 16, 16).unwrap();
        let mut gp = AdjustParams::default();
        gp.grain = 50.0;
        apply_adjust(&mut a, &gp);
        apply_adjust(&mut b, &gp);
        assert_eq!(a.get_pixel(3, 3).0, b.get_pixel(3, 3).0, "grain must be deterministic");
    }

    #[test]
    fn test_extreme_sliders_stay_photo_safe() {
        // 50%..100% ranges must never fully clip the photo to flat black/white
        let mut buf = vec![0u8; 16 * 16 * 4];
        for i in 0..256 {
            let v = (i * 255 / 256) as u8;
            buf[i * 4] = v;
            buf[i * 4 + 1] = v;
            buf[i * 4 + 2] = v;
            buf[i * 4 + 3] = 255;
        }
        let mut img = crate::rgba_to_image(&buf, 16, 16).unwrap();
        let mut p = AdjustParams::default();
        p.contrast = 100.0;
        p.saturation = 100.0;
        p.vibrance = 100.0;
        p.exposure = 100.0;
        p.highlights = 100.0;
        p.shadows = 100.0;
        p.structure = 100.0;
        p.split_warmth = 100.0;
        p.rolloff = 100.0;
        apply_adjust(&mut img, &p);
        // some tonal separation must survive the loudest slider push
        let mut min_v = 255u8;
        let mut max_v = 0u8;
        for i in 0..256 {
            let v = img.get_pixel((i % 16) as u32, (i / 16) as u32).0[0];
            min_v = min_v.min(v);
            max_v = max_v.max(v);
        }
        assert!(max_v - min_v > 40, "tone range collapsed: {}..{}", min_v, max_v);
    }

    #[test]
    fn test_new_params_parse_and_identity() {
        let p = AdjustParams::from_json(
            r#"{"whites": 40, "blacks": -20, "dehaze": 35, "vignette_radius": 50,
                "vignette_feather": 60, "vignette_roundness": 30}"#,
        )
        .unwrap();
        assert_eq!(p.whites, 40.0);
        assert_eq!(p.dehaze, 35.0);
        // all-zero with new fields only -> identity
        let buf = vec![137u8; 8 * 8 * 4];
        let mut img = crate::rgba_to_image(&buf, 8, 8).unwrap();
        apply_adjust(&mut img, &AdjustParams::from_json("{}").unwrap());
        assert_eq!(img.get_pixel(3, 3).0[0], 137);
    }

    #[test]
    fn test_dehaze_increases_local_contrast() {
        // synthetic fog: gradient + white veil
        let w = 32usize;
        let h = 32usize;
        let mut buf = vec![0u8; w * h * 4];
        for y in 0..h {
            for x in 0..w {
                let v = (x * 255 / w) as u8;
                let veiled = (v as f32 * 0.35 + 200.0 * 0.65) as u8;
                let i = (y * w + x) * 4;
                buf[i] = veiled;
                buf[i + 1] = veiled;
                buf[i + 2] = veiled;
                buf[i + 3] = 255;
            }
        }
        let mut img = crate::rgba_to_image(&buf, w as u32, h as u32).unwrap();
        let before = img.get_pixel(0, 0).0[0];
        let after_src = img.get_pixel(w as u32 - 1, 0).0[0];
        let mut p = AdjustParams::default();
        p.dehaze = 80.0;
        apply_adjust(&mut img, &p);
        let dark_after = img.get_pixel(0, 0).0[0];
        let bright_after = img.get_pixel(w as u32 - 1, 0).0[0];
        assert!(dark_after < before, "dehaze must darken the veiled dark side");
        assert!(
            bright_after - dark_after > after_src - before,
            "dehaze must expand tonal range"
        );
    }

    #[test]
    fn test_whites_blacks_endpoints() {
        let mut p = AdjustParams::default();
        p.whites = 100.0;
        p.blacks = 100.0;
        let buf = vec![200u8; 4 * 4 * 4];
        let mut img = crate::rgba_to_image(&buf, 4, 4).unwrap();
        apply_adjust(&mut img, &p);
        // 200 with whites=100, blacks=100 -> (200-55)/(255-55-? ) ... must exceed 200
        assert!(img.get_pixel(1, 1).0[0] > 200);
    }
}
