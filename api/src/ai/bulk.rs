//! Bulk intake: one photograph of a shelf becomes several drafts, each with a crop of its own.
//!
//! This is the pure core (issue #376, spec `2026-10-01-bulk-intake-design.md`): how the photograph
//! is prepared for the provider, how the provider's answer becomes at most `cap` drafts held to
//! every single-draft rule, and where each crop is cut. `ai_eval --bulk` measures exactly these
//! functions; the route reuses them unchanged.

use std::io::Cursor;
use std::time::Duration;

use image::DynamicImage;
use image::codecs::jpeg::JpegEncoder;
use image::imageops::FilterType;
use serde::Deserialize;

use crate::ai::draft::{self, AiDraft};
use crate::ai::prompt;
use crate::ai::provider::{Completion, Photo};
use crate::error::{AppError, AppResult};
use crate::images::decode::{self, Probe};

/// The most detections one answer may keep.
pub const MAX_DETECTIONS: u16 = 12;
/// Twelve drafts of a few dozen tokens each, with room to spare.
pub const MAX_TOKENS: u32 = 4096;
/// The long edge of the photograph the provider sees, and the crops are cut from.
pub const SENT_LONG_EDGE: u32 = 2048;
pub const SENT_QUALITY: u8 = 85;
/// The long edge of one crop.
pub const CROP_LONG_EDGE: u32 = 1024;
/// A crop whose short edge is below this is no picture of anything.
pub const CROP_MIN_SHORT_EDGE: u32 = 64;
/// 10 % of the box on every side.
pub const PAD_PERMILLE: u32 = 100;
pub const MAX_QUANTITY: i32 = 99;

/// How a provider's boxes are read: the prompt asks for thousandths; a model that answers in
/// pixels of the image it was sent is read with `Pixels` (Decided question 5).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BoxUnits {
    Thousandths,
    Pixels,
}

/// The photograph as it goes to the provider: oriented, at most [`SENT_LONG_EDGE`], JPEG.
pub struct Prepared {
    pub jpeg: Vec<u8>,
    pub width: u32,
    pub height: u32,
}

/// Decode, orient, shrink to at most [`SENT_LONG_EDGE`] (never enlarge), encode JPEG q85.
/// Blocking: run it in `spawn_blocking` under the budget's permits.
///
/// [`SENT_LONG_EDGE`] and not `TALDRO_AI_IMAGE_MAX_EDGE`: the crops are cut from what this
/// returns, and a receipt's small print has to stay legible.
pub fn prepare(bytes: &[u8], probe: &Probe) -> AppResult<Prepared> {
    shrink(bytes, probe, SENT_LONG_EDGE)
}

/// Decode, orient, shrink to at most `long_edge` (never enlarge), encode JPEG q85: the one way a
/// photograph is made smaller for a provider -- bulk, receipt, and a draft or find over
/// `TALDRO_AI_IMAGE_MAX_EDGE` (`ai::handlers::photo_for_provider`). Blocking: run it in
/// `spawn_blocking` under the budget's permits.
pub fn shrink(bytes: &[u8], probe: &Probe, long_edge: u32) -> AppResult<Prepared> {
    let img = decode::oriented(bytes, probe)?;
    let img = if img.width().max(img.height()) > long_edge {
        img.resize(long_edge, long_edge, FilterType::Triangle)
    } else {
        img
    };
    let (width, height) = (img.width(), img.height());
    let jpeg = encode(&img)?;
    Ok(Prepared {
        jpeg,
        width,
        height,
    })
}

fn encode(img: &DynamicImage) -> AppResult<Vec<u8>> {
    let mut out = Cursor::new(Vec::new());
    img.to_rgb8()
        .write_with_encoder(JpegEncoder::new_with_quality(&mut out, SENT_QUALITY))
        .map_err(|e| AppError::Internal(anyhow::anyhow!("encoding a bulk image: {e}")))?;
    Ok(out.into_inner())
}

/// What a provider is asked to produce.
#[derive(Debug, Deserialize)]
pub struct RawBulk {
    #[serde(default)]
    pub detections: Vec<RawDetection>,
    #[serde(default)]
    pub more: bool,
}

/// One detection: a single draft's fields, plus its count and its box.
#[derive(Debug, Deserialize)]
pub struct RawDetection {
    #[serde(flatten)]
    pub draft: draft::RawDraft,
    #[serde(default = "one")]
    pub quantity: i64,
    #[serde(default)]
    pub bbox: Option<Vec<f64>>,
}

fn one() -> i64 {
    1
}

/// One kept detection. `bbox` is in thousandths of the sent photograph, already checked.
pub struct Detected {
    pub draft: AiDraft,
    pub quantity: i32,
    pub bbox: Option<[u16; 4]>,
}

pub struct Normalised {
    pub detections: Vec<Detected>,
    pub more: bool,
}

/// The provider's answer, held to every single-draft rule, at most `cap` long.
///
/// The provider's order is kept (reading order, which the prompt asks for). A detection the draft
/// rules refuse is dropped and not counted -- it is not charged. Past the cap, `more` is set
/// whatever the provider said: there WAS more.
pub fn normalise(
    raw: RawBulk,
    cap: u16,
    units: BoxUnits,
    sent: (u32, u32),
    model: &str,
    generic: bool,
) -> Normalised {
    let mut more = raw.more;
    let mut out = Vec::new();
    for d in raw.detections {
        let quantity = i32::try_from(d.quantity.clamp(1, i64::from(MAX_QUANTITY))).unwrap_or(1);
        let bbox = d
            .bbox
            .as_deref()
            .and_then(|b| to_thousandths(b, units, sent));
        let Ok(mut draft) = draft::normalise(d.draft, model, generic) else {
            continue;
        };
        // D8: a bulk draft never carries a serial or a barcode, whatever the provider wrote.
        draft.serial = None;
        draft.barcode = None;
        draft.from_image.retain(|f| f != "serial" && f != "barcode");
        if out.len() == usize::from(cap) {
            more = true;
            break;
        }
        out.push(Detected {
            draft,
            quantity,
            bbox,
        });
    }
    Normalised {
        detections: out,
        more,
    }
}

/// A provider's box as thousandths, or `None`: exactly four finite numbers, each in `0..=1000`
/// after conversion, `x0 < x1` and `y0 < y1`. No clamping -- an overshoot is a box nobody drew.
pub fn to_thousandths(b: &[f64], units: BoxUnits, sent: (u32, u32)) -> Option<[u16; 4]> {
    let [x0, y0, x1, y1] = <[f64; 4]>::try_from(b).ok()?;
    if ![x0, y0, x1, y1].iter().all(|v| v.is_finite()) {
        return None;
    }
    let (sx, sy) = match units {
        BoxUnits::Thousandths => (1.0, 1.0),
        BoxUnits::Pixels => {
            if sent.0 == 0 || sent.1 == 0 {
                return None;
            }
            (1000.0 / f64::from(sent.0), 1000.0 / f64::from(sent.1))
        }
    };
    let t = |v: f64, s: f64| -> Option<u16> {
        let r = (v * s).round();
        (0.0..=1000.0).contains(&r).then_some(r as u16)
    };
    let out = [t(x0, sx)?, t(y0, sy)?, t(x1, sx)?, t(y1, sy)?];
    (out[0] < out[2] && out[1] < out[3]).then_some(out)
}

/// Where a crop is cut: the box in pixels of a `width` x `height` image, padded by
/// [`PAD_PERMILLE`] on every side and clamped to the image. `None` when what is left is below
/// [`CROP_MIN_SHORT_EDGE`] on its short side.
pub fn crop_rect(b: [u16; 4], w: u32, h: u32) -> Option<(u32, u32, u32, u32)> {
    let px = |t: u16, side: u32| (u64::from(t) * u64::from(side) / 1000) as i64;
    let (x0, y0, x1, y1) = (px(b[0], w), px(b[1], h), px(b[2], w), px(b[3], h));
    if x1 <= x0 || y1 <= y0 {
        return None;
    }
    let pad_x = (x1 - x0) * i64::from(PAD_PERMILLE) / 1000;
    let pad_y = (y1 - y0) * i64::from(PAD_PERMILLE) / 1000;
    let (cx0, cy0) = ((x0 - pad_x).max(0), (y0 - pad_y).max(0));
    let (cx1, cy1) = (
        (x1 + pad_x).min(i64::from(w)),
        (y1 + pad_y).min(i64::from(h)),
    );
    let (cw, ch) = ((cx1 - cx0) as u32, (cy1 - cy0) as u32);
    if cw.min(ch) < CROP_MIN_SHORT_EDGE {
        return None;
    }
    Some((cx0 as u32, cy0 as u32, cw, ch))
}

/// Cut `rect` from the decoded sent JPEG, shrink to at most [`CROP_LONG_EDGE`], encode JPEG q85.
/// Blocking.
pub fn cut(img: &DynamicImage, rect: (u32, u32, u32, u32)) -> AppResult<(Vec<u8>, u32, u32)> {
    let (x, y, w, h) = rect;
    let crop = img.crop_imm(x, y, w, h);
    let crop = if crop.width().max(crop.height()) > CROP_LONG_EDGE {
        crop.resize(CROP_LONG_EDGE, CROP_LONG_EDGE, FilterType::Triangle)
    } else {
        crop
    };
    let (cw, ch) = (crop.width(), crop.height());
    Ok((encode(&crop)?, cw, ch))
}

/// The bulk call, as a completion.
pub fn request<'a>(photo: &'a Photo, user: &'a str, timeout: Duration) -> Completion<'a> {
    Completion {
        system: prompt::BULK_SYSTEM,
        user,
        photo: Some(photo),
        schema: prompt::bulk_schema(),
        schema_name: "bulk",
        max_tokens: MAX_TOKENS,
        timeout: Some(timeout),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{ImageBuffer, ImageFormat, Rgb};

    fn raw(v: serde_json::Value) -> RawBulk {
        serde_json::from_value(v).expect("a bulk answer")
    }

    fn det(name: &str) -> serde_json::Value {
        serde_json::json!({ "name": name, "bbox": [100, 100, 300, 300] })
    }

    fn names(n: &Normalised) -> Vec<&str> {
        n.detections.iter().map(|d| d.draft.name.as_str()).collect()
    }

    fn norm(r: RawBulk, cap: u16) -> Normalised {
        normalise(r, cap, BoxUnits::Thousandths, (1000, 1000), "m", false)
    }

    /// MB1. Mutation: drop the `out.len() == cap` check -> 14 are kept.
    #[test]
    fn an_answer_over_the_cap_keeps_the_first_cap_and_says_more() {
        let all: Vec<String> = (1..=14).map(|i| format!("Thing {i}")).collect();
        let answer = || {
            raw(serde_json::json!({
                "detections": all.iter().map(|n| det(n)).collect::<Vec<_>>(),
                "more": false,
            }))
        };
        let n = norm(answer(), 12);
        assert_eq!(n.detections.len(), 12);
        assert_eq!(
            names(&n),
            all[..12].iter().map(String::as_str).collect::<Vec<_>>()
        );
        assert!(n.more, "there was more than the cap");
        let n = norm(answer(), 5);
        assert_eq!(n.detections.len(), 5);
        assert_eq!(
            names(&n),
            all[..5].iter().map(String::as_str).collect::<Vec<_>>()
        );
        assert!(n.more);
    }

    /// A detection without a name is dropped and does not take a place under the cap.
    /// Mutation: count before `draft::normalise` -> `more` turns true / a place is lost.
    #[test]
    fn a_detection_without_a_name_is_dropped_and_not_counted() {
        let n = norm(
            raw(serde_json::json!({
                "detections": [{"name": ""}, det("Mug"), det("Jar")],
                "more": false,
            })),
            2,
        );
        assert_eq!(names(&n), ["Mug", "Jar"]);
        assert!(!n.more);
    }

    /// MB2 (D8). Mutation: drop `draft.serial = None` -> `Some("SN1")`; `draft::normalise` keeps
    /// serials for single drafts, so nothing else nulls it.
    #[test]
    fn a_bulk_draft_never_carries_a_serial_or_barcode() {
        let n = norm(
            raw(serde_json::json!({
                "detections": [{
                    "name": "Drill",
                    "serial": "SN1",
                    "barcode": "4006381333931",
                    "from_image": ["name", "serial"],
                }],
                "more": false,
            })),
            12,
        );
        let d = &n.detections[0].draft;
        assert_eq!(d.serial, None);
        assert_eq!(d.barcode, None);
        assert_eq!(d.from_image, ["name"]);
    }

    #[test]
    fn quantity_is_clamped() {
        let n = norm(
            raw(serde_json::json!({
                "detections": [
                    {"name": "A", "quantity": 0},
                    {"name": "B", "quantity": 250},
                    {"name": "C"},
                ],
            })),
            12,
        );
        let q: Vec<i32> = n.detections.iter().map(|d| d.quantity).collect();
        assert_eq!(q, [1, 99, 1]);
    }

    #[test]
    fn boxes() {
        let t = |b: &[f64]| to_thousandths(b, BoxUnits::Thousandths, (1000, 1000));
        assert_eq!(t(&[100.0, 200.0, 300.0, 400.0]), Some([100, 200, 300, 400]));
        assert_eq!(t(&[300.0, 200.0, 100.0, 400.0]), None, "inverted");
        assert_eq!(t(&[0.0, 0.0, 0.0, 10.0]), None, "empty");
        assert_eq!(t(&[-1.0, 0.0, 10.0, 10.0]), None, "negative");
        assert_eq!(
            t(&[0.0, 0.0, 1001.0, 10.0]),
            None,
            "overshoot is not clamped"
        );
        assert_eq!(t(&[0.0, 0.0, 10.0]), None, "three numbers");
        assert_eq!(t(&[f64::NAN, 0.0, 10.0, 10.0]), None, "NaN");
        assert_eq!(
            to_thousandths(
                &[200.0, 100.0, 600.0, 500.0],
                BoxUnits::Pixels,
                (2000, 1000)
            ),
            Some([100, 100, 300, 500])
        );
        // And through normalise: a bad box is a detection without one, not a dropped detection.
        let n = norm(
            raw(serde_json::json!({"detections": [{"name": "A", "bbox": [5, 5, 1]}]})),
            12,
        );
        assert_eq!(n.detections.len(), 1);
        assert_eq!(n.detections[0].bbox, None);
    }

    /// MB3. Mutation: `PAD_PERMILLE = 0` -> the first rectangle is (100,100,200,200).
    #[test]
    fn a_crop_is_the_box_padded_by_a_tenth_and_clamped() {
        assert_eq!(
            crop_rect([100, 100, 300, 300], 1000, 1000),
            Some((80, 80, 240, 240))
        );
        assert_eq!(
            crop_rect([0, 0, 200, 200], 1000, 1000),
            Some((0, 0, 220, 220))
        );
        assert_eq!(
            crop_rect([0, 0, 50, 50], 1000, 1000),
            None,
            "55 px is below the floor"
        );
        assert_eq!(
            crop_rect([0, 0, 1000, 1000], 1000, 1000),
            Some((0, 0, 1000, 1000))
        );
    }

    /// MB5: the crop comes from the photograph as displayed. A 400x200 JPEG with a red block in its
    /// STORED top-left, tagged orientation 6 (90° clockwise): displayed, it is 200x400 with the
    /// block in the top-right.
    /// Mutation: `prepare` skips `apply_orientation` -> 400x200, and the crop is not red.
    #[test]
    fn a_rotated_photo_crops_the_same_rectangle() {
        let img: image::RgbImage = ImageBuffer::from_fn(400, 200, |x, y| {
            if x < 100 && y < 100 {
                Rgb([255, 0, 0])
            } else {
                Rgb([255, 255, 255])
            }
        });
        let mut buf = Cursor::new(Vec::new());
        img.write_to(&mut buf, ImageFormat::Jpeg).unwrap();
        let bytes = crate::images::decode::tests::with_orientation6(&buf.into_inner());
        let probe = decode::probe(&bytes).expect("probe");
        let sent = prepare(&bytes, &probe).expect("prepare");
        assert_eq!((sent.width, sent.height), (200, 400));
        let decoded = image::load_from_memory(&sent.jpeg).expect("the sent JPEG decodes");
        assert_eq!((decoded.width(), decoded.height()), (200, 400));
        // The block, displayed: x 100..200, y 0..100 -> thousandths [500, 0, 1000, 250]. Shrunk by
        // a tenth so the padding stays inside the block.
        let rect = crop_rect([550, 25, 950, 225], 200, 400).expect("a crop");
        let (jpeg, w, h) = cut(&decoded, rect).expect("cut");
        let crop = image::load_from_memory(&jpeg).unwrap().to_rgb8();
        assert_eq!((crop.width(), crop.height()), (w, h));
        let n = f64::from(w * h);
        let (mut r, mut g, mut b) = (0.0, 0.0, 0.0);
        for p in crop.pixels() {
            r += f64::from(p[0]);
            g += f64::from(p[1]);
            b += f64::from(p[2]);
        }
        let (r, g, b) = (r / n, g / n, b / n);
        assert!(
            r > 200.0 && g < 60.0 && b < 60.0,
            "mean {r:.0} {g:.0} {b:.0}"
        );
    }

    #[test]
    fn cut_shrinks_to_the_ceiling() {
        let img = DynamicImage::ImageRgb8(ImageBuffer::from_pixel(2048, 2048, Rgb([10, 20, 30])));
        let (jpeg, w, h) = cut(&img, (0, 0, 2048, 2048)).expect("cut");
        assert_eq!((w, h), (1024, 1024));
        let back = image::load_from_memory(&jpeg).unwrap();
        assert_eq!((back.width(), back.height()), (1024, 1024));
    }

    #[test]
    fn the_request_is_the_bulk_call() {
        let photo = Photo {
            mime: "image/jpeg",
            bytes: vec![1, 2, 3],
        };
        let user = prompt::bulk_user(12, &[]);
        let req = request(&photo, &user, Duration::from_secs(60));
        assert_eq!(req.schema_name, "bulk");
        assert_eq!(req.system, prompt::BULK_SYSTEM);
        assert_eq!(req.max_tokens, MAX_TOKENS);
        assert_eq!(req.timeout, Some(Duration::from_secs(60)));
    }
}
