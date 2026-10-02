use base64::Engine;
use base64::engine::general_purpose::{STANDARD, STANDARD_NO_PAD};
use image::codecs::jpeg::JpegEncoder;
use image::metadata::Orientation;
use image::{DynamicImage, ImageDecoder, ImageError, ImageFormat, ImageReader, Limits};
use std::io::Cursor;

use crate::error::{AppError, AppResult};

pub const THUMB_SIDE: u32 = 256;
pub const THUMB_QUALITY: u8 = 80;

/// The largest image the API decodes: width times height, read from the header before a single
/// pixel is decoded. Anything larger is 413 `payload_too_large`.
///
/// Why 8 megapixels. The first-party app downscales to 2048 px on the long side before it
/// uploads, so its largest image is 2048 x 2048 = 4.2 MP, and 8 MP leaves it twice that. What a
/// decode costs is [`DECODE_BYTES_PER_PIXEL`] per pixel, so at 8 MP the costliest decode the API
/// admits holds at most 112 MB of pixels, 126 MiB with everything else it holds (see
/// [`Probe::cost_mib`]), which fits the process-wide budget of `capacity::BLOCKING_BUDGET_MIB`
/// (128 MiB). The limit it replaces, 12 000 px per side, let 144 MP through: a 446 KB PNG of
/// 12 000 x 9 000 decoded to 432 MB and OOM-killed a 256 MiB pod in one request.
pub const MAX_IMAGE_PIXELS: u64 = 8_000_000;

/// The most memory any accepted decode was measured to hold per pixel, rounded up. Peak resident
/// memory of `process` on a release build, one image per process, over every colour type the two
/// accepted decoders produce (spec section 12 has the table):
///
/// | Input | bytes/px |
/// |---|---|
/// | baseline JPEG, RGB or CMYK | 3.0-3.2 |
/// | PNG, 8-bit RGBA | 4.0-4.2 |
/// | progressive JPEG, 4:2:0 | 6.1 |
/// | PNG, 16-bit RGBA | 8.1-8.2 |
/// | progressive JPEG, 4:4:4 | 9.1 |
/// | progressive CMYK JPEG | 11.1 |
///
/// One number for all of them rather than one per format: which of these a file is (progressive
/// or baseline, which colour type, whether it has alpha) is decided by the decoder, and a
/// per-format estimate that misreads a header under-counts. A baseline JPEG, what the app sends,
/// is over-reserved nearly five times; at the app's 3 MP that is still only 45 MiB of the budget.
/// Fourteen leaves headroom above the highest measured (progressive CMYK JPEG, 11.1): WebP is no
/// longer accepted (see [`probe`]), which retired the only entries above it -- an animated lossy
/// WebP held 13.5 -- but the figure is kept where it was, so no accepted decode approaches it.
///
/// EXIF orientation adds nothing: the thumbnail is taken from the image as decoded and then
/// oriented, so no full-size copy is ever rotated. Rotating first cost a second full-size buffer
/// for a quarter turn and a third for a turn plus a flip -- 24 bytes/px for a 16-bit PNG.
pub const DECODE_BYTES_PER_PIXEL: u64 = 14;

/// What a decode holds besides its pixels, its input and its rows: the thumbnail (at most
/// 256 x 256 at 8 bytes a pixel, 0.5 MiB), its RGB copy and JPEG encoder, and the EXIF segment.
/// Measured: 0.6-0.7 MiB above the per-pixel figure at 4 MP.
const DECODE_OVERHEAD_BYTES: u64 = 1024 * 1024;

/// Allocation limit handed to the decoders for everything *but* the output buffer, whose size the
/// pixel budget already bounds: the PNG decoder's output row and its eagerly inflated ICC profile
/// and text chunks. A photo needs kilobytes: an 8 000 px row of 16-bit RGBA is 64 KB, and an
/// embedded ICC profile a few.
///
/// It keeps [`ROW_BUFFERS`] small for shapes no camera makes, since a row over it is refused
/// while the header is read. And it refuses an ICC profile that inflates a few hundred kilobytes
/// of upload into as much memory as the decoder was allowed: measured, 408 KB of PNG held 400 MiB
/// before this limit, 512 MiB being what the decoder was allowed then. Either is a 413.
///
/// It bounds only the PNG decoder: the `image` crate passes these limits to `PngDecoder`, but
/// constructs the JPEG and WebP decoders without them. For JPEG that is harmless -- its
/// allocation scales with pixels, which the pixel budget already bounds -- but a lossless WebP's
/// working memory is bounded by nothing the header reveals (its Huffman-group count is a 16-bit
/// value independent of the canvas size, up to 65 536 groups a few kilobytes each). That is why
/// [`probe`] refuses WebP outright rather than trusting this limit to hold it.
const DECODER_ALLOC_LIMIT: u64 = 1024 * 1024;

/// How many rows the decoders buffer besides the output, as a multiple of the widest row. The PNG
/// decoder keeps a window of raw rows while it unfilters: measured 6.1-6.6 rows on 16-bit RGBA
/// strips 500 000 px wide, which is nothing for a photo and most of the memory of a strip. JPEG
/// buffers a row of MCUs. Counted at 8 rows of 8 bytes a pixel, capped where a row is refused.
const ROW_BUFFERS: u64 = 8;

pub struct DecodedImage {
    pub mime: &'static str,
    pub bytes: Vec<u8>,
    pub thumb: Vec<u8>,
    pub width: u32,
    pub height: u32,
}

/// What the header of an accepted image says, read without decoding it.
#[derive(Debug)]
pub struct Probe {
    format: ImageFormat,
    pub mime: &'static str,
    /// As stored in the file, before EXIF orientation.
    pub width: u32,
    pub height: u32,
    pub orientation: Orientation,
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

/// Sniffs the format and reads the header: 415 for anything but JPEG or PNG, 413 when the image is
/// over [`MAX_IMAGE_PIXELS`]. Decodes no pixels, so it costs next to nothing whatever the header
/// claims -- which is the point: this runs before the memory budget is asked for anything.
///
/// WebP is sniffed and then refused with 415, even though `image` can decode it. A decode's
/// memory is bounded here by the pixel budget plus the decoders' [`DECODER_ALLOC_LIMIT`], and
/// that pair holds every JPEG and PNG: JPEG allocation scales with pixels, and the PNG decoder
/// honours the allocation limit. Neither holds a lossless WebP. The `image` crate constructs the
/// WebP decoder with no allocation limit, and image-webp's own limit guards only its metadata
/// chunks, not the lossless path: `read_huffman_codes` builds one Huffman group per distinct
/// meta-code value found in the entropy image, and that count is a 16-bit number bounded by
/// nothing the header reveals -- up to 65 536 groups, a few kilobytes each. So a small-canvas
/// crafted WebP passes the pixel budget, is charged a tiny permit, and then allocates hundreds of
/// megabytes: the one-request OOM this whole change closes, reopened for one format. Until the
/// library can bound it, WebP is not decoded at all. The first-party app uploads JPEG, so no real
/// client is affected; spec section 15 records the decision.
pub fn probe(bytes: &[u8]) -> AppResult<Probe> {
    let format = image::guess_format(bytes).map_err(|_| AppError::UnsupportedMediaType)?;
    let mime = match format {
        ImageFormat::Jpeg => "image/jpeg",
        ImageFormat::Png => "image/png",
        _ => return Err(AppError::UnsupportedMediaType),
    };
    let (width, height) = reader(bytes, format)
        .into_decoder()
        .map_err(decode_error)?
        .dimensions();
    if u64::from(width) * u64::from(height) > MAX_IMAGE_PIXELS {
        return Err(AppError::PayloadTooLarge);
    }
    Ok(Probe {
        format,
        mime,
        width,
        height,
        orientation: exif_orientation(bytes),
    })
}

impl Probe {
    pub fn pixels(&self) -> u64 {
        u64::from(self.width) * u64::from(self.height)
    }

    /// The memory budget this image's decode acquires, in MiB: its pixels at the measured worst
    /// case, the decoders' row buffers, its input (the JPEG decoder copies the file it reads),
    /// and the fixed overhead. For the app's 2048 x 1536 JPEG of 1 MiB that is 45 MiB. At the
    /// pixel budget, with the widest rows and the default `TALDRO_MAX_IMAGE_BYTES`, it is
    /// 112 MB + 8 MiB + 10 MiB + 1 MiB = 126 MiB, the most any decode can ask for.
    pub fn cost_mib(&self, input_len: usize) -> u32 {
        cost_mib(self.pixels(), u64::from(self.width), input_len as u64)
    }
}

fn cost_mib(pixels: u64, width: u64, input_len: u64) -> u32 {
    let rows = ROW_BUFFERS * (width * 8).min(DECODER_ALLOC_LIMIT);
    let bytes = pixels * DECODE_BYTES_PER_PIXEL + rows + input_len + DECODE_OVERHEAD_BYTES;
    u32::try_from(bytes.div_ceil(1024 * 1024)).unwrap_or(u32::MAX)
}

/// The largest [`Probe::cost_mib`] an image under `max_image_bytes` can have. `Config` refuses to
/// start when this does not fit the memory budget, since such an image could never be decoded.
pub fn max_cost_mib(max_image_bytes: usize) -> u32 {
    // Any width saturates the row term long before the widest image the format allows.
    cost_mib(
        MAX_IMAGE_PIXELS,
        u64::from(u32::MAX),
        max_image_bytes as u64,
    )
}

/// Decodes a probed image, orients it and builds the thumbnail. This is the part that allocates
/// the pixels: run it in `spawn_blocking`, holding the permits for [`Probe::cost_mib`].
pub fn decode(bytes: Vec<u8>, probe: &Probe) -> AppResult<DecodedImage> {
    // `into_decoder` and `from_decoder` rather than `ImageReader::decode`: that one also checks
    // the output buffer against `max_alloc`, which would make the limit on the decoders' working
    // memory a second, smaller pixel limit. The output buffer is bounded by `probe` instead.
    let decoder = reader(&bytes, probe.format)
        .into_decoder()
        .map_err(decode_error)?;
    if decoder.dimensions() != (probe.width, probe.height) {
        // The same bytes and the same decoder: unreachable unless the header is read differently
        // the second time, and then the budget was asked for the wrong image.
        return Err(AppError::BadRequest(
            "image cannot be decoded: its header is inconsistent".into(),
        ));
    }
    let full = DynamicImage::from_decoder(decoder).map_err(decode_error)?;
    // The thumbnail comes from the image as stored and is oriented afterwards, which is the same
    // picture as orienting first, without a second full-size buffer: `rotate90` copies every
    // pixel, and that copy was the largest single allocation of a rotated upload.
    let mut thumb_img = full.thumbnail(THUMB_SIDE, THUMB_SIDE);
    drop(full);
    thumb_img.apply_orientation(probe.orientation);
    let (width, height) = if swaps_sides(probe.orientation) {
        (probe.height, probe.width)
    } else {
        (probe.width, probe.height)
    };
    let mut thumb = Vec::new();
    let encoder = JpegEncoder::new_with_quality(&mut thumb, THUMB_QUALITY);
    thumb_img
        .to_rgb8()
        .write_with_encoder(encoder)
        .map_err(|e| AppError::Internal(anyhow::anyhow!("encoding thumbnail: {e}")))?;
    // What is stored is the upload without its metadata (`strip`): every route that stores a
    // photo comes through here, so none can keep a camera's GPS position.
    let bytes = super::strip::strip(&bytes, probe.format, probe.orientation)?;
    Ok(DecodedImage {
        mime: probe.mime,
        bytes,
        thumb,
        width,
        height,
    })
}

/// The whole image, decoded and oriented: what a person sees when they look at the photograph.
/// For the bulk route, which crops from it, so a box the provider drew on the displayed picture
/// lands on the same pixels here. Run it in `spawn_blocking`, holding the permits for
/// [`Probe::cost_mib`] -- it allocates the full bitmap, and a quarter turn a second one.
pub fn oriented(bytes: &[u8], probe: &Probe) -> AppResult<DynamicImage> {
    let decoder = reader(bytes, probe.format)
        .into_decoder()
        .map_err(decode_error)?;
    if decoder.dimensions() != (probe.width, probe.height) {
        return Err(AppError::BadRequest(
            "image cannot be decoded: its header is inconsistent".into(),
        ));
    }
    let mut img = DynamicImage::from_decoder(decoder).map_err(decode_error)?;
    img.apply_orientation(probe.orientation);
    Ok(img)
}

/// Probe and decode in one go, without the memory budget. For tests and measurement only: the
/// request path asks the budget for [`Probe::cost_mib`] between the two.
pub fn process(bytes: Vec<u8>) -> AppResult<DecodedImage> {
    let probe = probe(&bytes)?;
    decode(bytes, &probe)
}

fn reader(bytes: &[u8], format: ImageFormat) -> ImageReader<Cursor<&[u8]>> {
    let mut reader = ImageReader::with_format(Cursor::new(bytes), format);
    let mut limits = Limits::default();
    limits.max_alloc = Some(DECODER_ALLOC_LIMIT);
    reader.limits(limits);
    reader
}

/// A limit the decoder hit is the image being too large for the API, whatever the header said;
/// anything else is bytes that do not decode.
fn decode_error(e: ImageError) -> AppError {
    match e {
        ImageError::Limits(_) => AppError::PayloadTooLarge,
        e => AppError::BadRequest(format!("image cannot be decoded: {e}")),
    }
}

fn exif_orientation(bytes: &[u8]) -> Orientation {
    exif::Reader::new()
        .read_from_container(&mut Cursor::new(bytes))
        .ok()
        .and_then(|e| {
            e.get_field(exif::Tag::Orientation, exif::In::PRIMARY)
                .and_then(|f| f.value.get_uint(0))
        })
        // `try_from` first: a bare `as u8` would read 262 as 6.
        .and_then(|v| u8::try_from(v).ok())
        .and_then(Orientation::from_exif)
        .unwrap_or(Orientation::NoTransforms)
}

/// The quarter turns, with or without a flip: the stored width becomes the displayed height.
fn swaps_sides(orientation: Orientation) -> bool {
    matches!(
        orientation,
        Orientation::Rotate90
            | Orientation::Rotate270
            | Orientation::Rotate90FlipH
            | Orientation::Rotate270FlipH
    )
}

#[cfg(test)]
pub(crate) mod tests {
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

    /// A PNG whose IHDR claims `w` x `h` and whose image data is one empty zlib stream: valid up to
    /// the header, undecodable after it. Building it costs nothing whatever it claims, so it shows
    /// that `probe` never reaches the pixels.
    fn png_header_only(w: u32, h: u32) -> Vec<u8> {
        fn chunk(out: &mut Vec<u8>, kind: &[u8; 4], data: &[u8]) {
            out.extend_from_slice(&(data.len() as u32).to_be_bytes());
            out.extend_from_slice(kind);
            out.extend_from_slice(data);
            let mut crc_input = kind.to_vec();
            crc_input.extend_from_slice(data);
            out.extend_from_slice(&crc32(&crc_input).to_be_bytes());
        }
        fn crc32(data: &[u8]) -> u32 {
            let mut crc = 0xFFFF_FFFFu32;
            for &b in data {
                crc ^= u32::from(b);
                for _ in 0..8 {
                    crc = if crc & 1 == 1 {
                        (crc >> 1) ^ 0xEDB8_8320
                    } else {
                        crc >> 1
                    };
                }
            }
            !crc
        }
        let mut ihdr = Vec::new();
        ihdr.extend_from_slice(&w.to_be_bytes());
        ihdr.extend_from_slice(&h.to_be_bytes());
        ihdr.extend_from_slice(&[8, 6, 0, 0, 0]); // 8-bit RGBA, no interlace
        let mut out = b"\x89PNG\r\n\x1a\n".to_vec();
        chunk(&mut out, b"IHDR", &ihdr);
        chunk(
            &mut out,
            b"IDAT",
            &[0x78, 0x9C, 0x03, 0x00, 0x00, 0x00, 0x00, 0x01],
        );
        chunk(&mut out, b"IEND", &[]);
        out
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

    /// The pixel budget is read from the header. A header claiming 12 000 x 9 000, the image that
    /// OOM-killed the pod, is refused without decoding: its image data is not even valid, so
    /// reaching it would answer 400, not 413. One pixel past the budget is refused the same way,
    /// and exactly the budget gets as far as the pixels.
    #[test]
    fn the_pixel_budget_is_checked_from_the_header_before_decoding() {
        assert!(matches!(
            probe(&png_header_only(12_000, 9_000)),
            Err(AppError::PayloadTooLarge)
        ));
        // 8 000 001 = 13 267 x 603.
        assert!(matches!(
            probe(&png_header_only(13_267, 603)),
            Err(AppError::PayloadTooLarge)
        ));
        let at_budget = probe(&png_header_only(4_000, 2_000)).unwrap();
        assert_eq!(at_budget.pixels(), MAX_IMAGE_PIXELS);
        assert!(matches!(
            decode(png_header_only(4_000, 2_000), &at_budget),
            Err(AppError::BadRequest(_))
        ));
        // No per-side limit any more: a panorama wider than the old 12 000 px is fine when its
        // area is.
        assert_eq!(probe(&png_header_only(12_001, 600)).unwrap().width, 12_001);
    }

    /// A strip inside the pixel budget whose single row is over the decoders' working-memory
    /// limit (300 000 px of 8-bit RGBA is 1.2 MB a row, over 1 MiB): refused as a 413, not a
    /// 400, and from the header, since the decoder reserves its row buffer while reading it.
    #[test]
    fn a_decoder_limit_is_a_413() {
        let strip = png_header_only(300_000, 26);
        const { assert!(300_000 * 26 <= MAX_IMAGE_PIXELS) };
        assert!(matches!(probe(&strip), Err(AppError::PayloadTooLarge)));
        // A row just under the limit is read.
        assert!(probe(&png_header_only(260_000, 30)).is_ok());
    }

    #[test]
    fn the_largest_decode_fits_the_memory_budget() {
        let default_image_bytes = 10 * 1024 * 1024;
        assert_eq!(max_cost_mib(default_image_bytes), 126);
        assert!(max_cost_mib(default_image_bytes) <= crate::capacity::BLOCKING_BUDGET_MIB);
        // The pixels dominate a photo's cost; the rows only a strip's.
        let at_budget = probe(&png_header_only(4_000, 2_000)).unwrap();
        assert_eq!(at_budget.cost_mib(default_image_bytes), 119);
        assert_eq!(at_budget.cost_mib(0), 109);
        let strip = probe(&png_header_only(260_000, 30)).unwrap();
        assert_eq!(strip.cost_mib(0), 114);
        // The app's upload: 2048 x 1536, about a megabyte of JPEG.
        assert_eq!(cost_mib(2048 * 1536, 2048, 1024 * 1024), 45);
    }

    /// A 4x2 baseline JPEG with a minimal EXIF APP1 segment declaring orientation 6 (rotate 90°
    /// CW). After orientation the image is 2x4, so the thumbnail is taller than it is wide.
    fn jpeg_orientation6() -> Vec<u8> {
        let img: image::RgbImage = ImageBuffer::from_fn(4, 2, |_, _| Rgb([0u8, 255, 0]));
        let mut buf = Cursor::new(Vec::new());
        img.write_to(&mut buf, ImageFormat::Jpeg).unwrap();
        with_orientation6(&buf.into_inner())
    }

    /// Any baseline JPEG with the orientation-6 APP1 segment spliced in after its SOI marker.
    /// Shared with `ai::bulk`'s tests, which need a rotated photograph of their own.
    pub(crate) fn with_orientation6(jpeg: &[u8]) -> Vec<u8> {
        assert_eq!(&jpeg[..2], &[0xFF, 0xD8]);
        // APP1: marker, length 34, "Exif\0\0", TIFF header (II, 42, IFD at 8), one entry:
        // tag 0x0112 Orientation, type SHORT, count 1, value 6, then next-IFD 0.
        #[rustfmt::skip]
        let app1: [u8; 36] = [
            0xFF, 0xE1, 0x00, 0x22, b'E', b'x', b'i', b'f', 0x00, 0x00,
            b'I', b'I', 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00,
            0x01, 0x00,
            0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
        ];
        let mut out = Vec::with_capacity(jpeg.len() + app1.len());
        out.extend_from_slice(&jpeg[..2]);
        out.extend_from_slice(&app1);
        out.extend_from_slice(&jpeg[2..]);
        out
    }

    /// A well-formed 4x2 lossless WebP rewrapped as an extended (VP8X) file with an EXIF chunk.
    /// `image` decodes it happily; the API must refuse it all the same (see [`probe`]).
    fn extended_webp() -> Vec<u8> {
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

    /// Both accepted formats, each sniffed from its own bytes rather than from what a client
    /// claims. The JPEG carries EXIF orientation 6: orientation is read and the thumbnail is
    /// oriented along with the dimensions, so a landscape image thumbnails to a portrait.
    #[test]
    fn every_accepted_format_sniffs_to_its_own_mime() {
        for (bytes, mime, dims, thumb) in [
            (
                encoded(40, 20, ImageFormat::Png),
                "image/png",
                (40, 20),
                (256, 128),
            ),
            (
                encoded(40, 20, ImageFormat::Jpeg),
                "image/jpeg",
                (40, 20),
                (256, 128),
            ),
            (jpeg_orientation6(), "image/jpeg", (2, 4), (128, 256)),
        ] {
            let out = process(bytes).unwrap();
            assert_eq!(out.mime, mime);
            assert_eq!((out.width, out.height), dims, "{mime}");
            let t = image::load_from_memory(&out.thumb).unwrap();
            assert_eq!(t.dimensions(), thumb, "{mime} thumbnail");
        }
        let gif = b"GIF89a\x01\x00\x01\x00\x00\x00\x00;".to_vec();
        assert!(matches!(process(gif), Err(AppError::UnsupportedMediaType)));
    }

    /// WebP is sniffed and refused with 415 before any pixel is decoded, even though it is a
    /// well-formed image `image` would decode. The decode's memory cannot be bounded for lossless
    /// WebP with these library versions, so it is not decoded at all.
    #[test]
    fn a_well_formed_webp_is_refused_with_415() {
        let webp = extended_webp();
        assert_eq!(image::guess_format(&webp).unwrap(), ImageFormat::WebP);
        assert!(matches!(probe(&webp), Err(AppError::UnsupportedMediaType)));
        assert!(matches!(process(webp), Err(AppError::UnsupportedMediaType)));
        // A bare simple WebP (no VP8X wrapper) is refused the same way.
        assert!(matches!(
            process(encoded(8, 8, ImageFormat::WebP)),
            Err(AppError::UnsupportedMediaType)
        ));
    }

    /// Why WebP is refused rather than merely limited: the allocation limit `reader` hands the
    /// decoders is honoured only by the PNG decoder. The `image` crate constructs the JPEG and
    /// WebP decoders without it, so a limit of one byte -- which the output of an 8x8 image is far
    /// over -- stops the PNG decode and neither of the others. JPEG allocation still scales with
    /// pixels (bounded by the pixel budget); a lossless WebP's does not, so it is refused outright.
    #[test]
    fn only_the_png_decoder_honours_the_allocation_limit() {
        for (bytes, honoured) in [
            (png(8, 8), true),
            (encoded(8, 8, ImageFormat::Jpeg), false),
            (encoded(8, 8, ImageFormat::WebP), false),
        ] {
            let format = image::guess_format(&bytes).unwrap();
            let mut reader = ImageReader::with_format(Cursor::new(bytes.as_slice()), format);
            let mut limits = Limits::default();
            limits.max_alloc = Some(1);
            reader.limits(limits);
            let refused = reader
                .into_decoder()
                .and_then(DynamicImage::from_decoder)
                .is_err();
            assert_eq!(
                refused, honoured,
                "{format:?}: max_alloc honoured = {honoured}, but decode refused = {refused}"
            );
        }
    }

    #[test]
    fn orientation_swaps_sides_only_for_quarter_turns() {
        for (exif, swaps) in [
            (1, false),
            (2, false),
            (3, false),
            (4, false),
            (5, true),
            (6, true),
            (7, true),
            (8, true),
        ] {
            let o = Orientation::from_exif(exif).unwrap();
            assert_eq!(swaps_sides(o), swaps, "orientation {exif}");
        }
    }
}
