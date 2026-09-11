use base64::Engine;
use base64::engine::general_purpose::{STANDARD, STANDARD_NO_PAD};
use image::codecs::jpeg::JpegEncoder;
use image::{DynamicImage, ImageFormat, ImageReader, Limits};
use std::io::Cursor;

use crate::error::{AppError, AppResult};

pub const THUMB_SIDE: u32 = 256;
pub const THUMB_QUALITY: u8 = 80;
const MAX_DIMENSION: u32 = 12_000;

pub struct DecodedImage {
    pub mime: &'static str,
    pub bytes: Vec<u8>,
    pub thumb: Vec<u8>,
    pub width: u32,
    pub height: u32,
}

/// Decodes standard base64 (padded or not). Rejects before decoding when the encoded length
/// already implies more than `max_bytes`, and after decoding when the result is over it.
pub fn decode_base64(s: &str, max_bytes: usize) -> AppResult<Vec<u8>> {
    let s = s.trim();
    if s.len() / 4 * 3 > max_bytes + 3 {
        return Err(AppError::PayloadTooLarge);
    }
    let bytes = STANDARD
        .decode(s)
        .or_else(|_| STANDARD_NO_PAD.decode(s))
        .map_err(|_| AppError::BadRequest("image.base64 is not valid base64".into()))?;
    if bytes.len() > max_bytes {
        return Err(AppError::PayloadTooLarge);
    }
    Ok(bytes)
}

/// Sniffs the format, decodes, applies EXIF orientation, builds the thumbnail. CPU-bound: run in
/// `spawn_blocking`.
pub fn process(bytes: Vec<u8>) -> AppResult<DecodedImage> {
    let format = image::guess_format(&bytes).map_err(|_| AppError::UnsupportedMediaType)?;
    let mime = match format {
        ImageFormat::Jpeg => "image/jpeg",
        ImageFormat::Png => "image/png",
        ImageFormat::WebP => "image/webp",
        _ => return Err(AppError::UnsupportedMediaType),
    };
    let mut reader = ImageReader::with_format(Cursor::new(&bytes), format);
    let mut limits = Limits::default();
    limits.max_image_width = Some(MAX_DIMENSION);
    limits.max_image_height = Some(MAX_DIMENSION);
    limits.max_alloc = Some(512 * 1024 * 1024);
    reader.limits(limits);
    let decoded = reader
        .decode()
        .map_err(|e| AppError::BadRequest(format!("image cannot be decoded: {e}")))?;
    // Every accepted format can carry EXIF, and `exif_orientation` already answers 1 for bytes
    // that hold none, so no format is singled out here.
    let oriented = apply_orientation(decoded, exif_orientation(&bytes));
    let (width, height) = (oriented.width(), oriented.height());
    let thumb_img = oriented.thumbnail(THUMB_SIDE, THUMB_SIDE);
    let mut thumb = Vec::new();
    let encoder = JpegEncoder::new_with_quality(&mut thumb, THUMB_QUALITY);
    thumb_img
        .to_rgb8()
        .write_with_encoder(encoder)
        .map_err(|e| AppError::Internal(anyhow::anyhow!("encoding thumbnail: {e}")))?;
    Ok(DecodedImage {
        mime,
        bytes,
        thumb,
        width,
        height,
    })
}

fn exif_orientation(bytes: &[u8]) -> u32 {
    exif::Reader::new()
        .read_from_container(&mut Cursor::new(bytes))
        .ok()
        .and_then(|e| {
            e.get_field(exif::Tag::Orientation, exif::In::PRIMARY)
                .and_then(|f| f.value.get_uint(0))
        })
        .unwrap_or(1)
}

fn apply_orientation(img: DynamicImage, orientation: u32) -> DynamicImage {
    match orientation {
        2 => img.fliph(),
        3 => img.rotate180(),
        4 => img.flipv(),
        5 => img.rotate90().fliph(),
        6 => img.rotate90(),
        7 => img.rotate270().fliph(),
        8 => img.rotate270(),
        _ => img,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{GenericImageView, ImageBuffer, Rgb};

    fn encoded(w: u32, h: u32, format: ImageFormat) -> Vec<u8> {
        let img: image::RgbImage = ImageBuffer::from_fn(w, h, |_, _| Rgb([0u8, 255, 0]));
        let mut buf = Cursor::new(Vec::new());
        img.write_to(&mut buf, format).unwrap();
        buf.into_inner()
    }

    fn png(w: u32, h: u32) -> Vec<u8> {
        encoded(w, h, ImageFormat::Png)
    }

    #[test]
    fn base64_limits_and_errors() {
        assert!(matches!(
            decode_base64("!!", 10),
            Err(AppError::BadRequest(_))
        ));
        let ok = decode_base64(&STANDARD.encode(b"abc"), 10).unwrap();
        assert_eq!(ok, b"abc");
        assert!(matches!(
            decode_base64(&STANDARD.encode(vec![0u8; 100]), 10),
            Err(AppError::PayloadTooLarge)
        ));
        assert_eq!(
            decode_base64(&STANDARD_NO_PAD.encode(b"ab"), 10).unwrap(),
            b"ab"
        );
    }

    #[test]
    fn sniffs_and_thumbnails() {
        let out = process(png(1000, 500)).unwrap();
        assert_eq!(out.mime, "image/png");
        assert_eq!((out.width, out.height), (1000, 500));
        let t = image::load_from_memory(&out.thumb).unwrap();
        assert_eq!((t.width(), t.height()), (256, 128));
        assert!(matches!(
            process(b"nope".to_vec()),
            Err(AppError::UnsupportedMediaType)
        ));
    }

    /// A 4x2 lossless WebP rewrapped as an extended (VP8X) file whose EXIF chunk declares
    /// orientation 6. After orientation the image is 2x4.
    fn webp_orientation6() -> Vec<u8> {
        let simple = encoded(4, 2, ImageFormat::WebP);
        assert_eq!(&simple[..4], b"RIFF");
        assert_eq!(&simple[8..12], b"WEBP");
        let frame = &simple[12..];
        // TIFF header (II, 42, IFD at 8), 1 entry: tag 0x0112 Orientation, SHORT, count 1,
        // value 6, then next-IFD 0. The same payload a JPEG carries after "Exif\0\0".
        #[rustfmt::skip]
        let tiff: [u8; 26] = [
            b'I', b'I', 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00,
            0x01, 0x00,
            0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
        ];
        // VP8X: fourcc, payload length 10, flags (0x08 = EXIF present) and three reserved
        // bytes, then canvas width-1 and height-1 as 24-bit little endian.
        #[rustfmt::skip]
        let vp8x: [u8; 18] = [
            b'V', b'P', b'8', b'X', 0x0A, 0x00, 0x00, 0x00,
            0x08, 0x00, 0x00, 0x00,
            0x03, 0x00, 0x00,
            0x01, 0x00, 0x00,
        ];
        let mut body = b"WEBP".to_vec();
        body.extend_from_slice(&vp8x);
        body.extend_from_slice(frame);
        body.extend_from_slice(b"EXIF");
        body.extend_from_slice(&(tiff.len() as u32).to_le_bytes());
        body.extend_from_slice(&tiff);
        let mut out = b"RIFF".to_vec();
        out.extend_from_slice(&(body.len() as u32).to_le_bytes());
        out.extend_from_slice(&body);
        out
    }

    /// The three formats of the spec, each sniffed from its own bytes rather than from what a
    /// client claims. A format `image` itself supports but the API does not is a 415. The WebP
    /// carries EXIF orientation 6: orientation is read for every accepted format, not just JPEG.
    #[test]
    fn every_accepted_format_sniffs_to_its_own_mime() {
        for (bytes, mime, dims) in [
            (encoded(40, 20, ImageFormat::Png), "image/png", (40, 20)),
            (encoded(40, 20, ImageFormat::Jpeg), "image/jpeg", (40, 20)),
            (webp_orientation6(), "image/webp", (2, 4)),
        ] {
            let out = process(bytes).unwrap();
            assert_eq!(out.mime, mime);
            assert_eq!((out.width, out.height), dims, "{mime}");
            assert!(!out.thumb.is_empty(), "{mime}");
        }
        let gif = b"GIF89a\x01\x00\x01\x00\x00\x00\x00;".to_vec();
        assert!(matches!(process(gif), Err(AppError::UnsupportedMediaType)));
    }

    #[test]
    fn orientation_rotations() {
        let img = DynamicImage::ImageRgb8(ImageBuffer::from_fn(4, 2, |_, _| Rgb([1u8, 2, 3])));
        assert_eq!(apply_orientation(img.clone(), 6).dimensions(), (2, 4));
        assert_eq!(apply_orientation(img.clone(), 8).dimensions(), (2, 4));
        assert_eq!(apply_orientation(img.clone(), 3).dimensions(), (4, 2));
        assert_eq!(apply_orientation(img, 1).dimensions(), (4, 2));
    }
}
