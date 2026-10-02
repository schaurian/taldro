//! What a stored photograph keeps of the file it came in (security audit L5).
//!
//! An item photo is stored as uploaded, so it used to keep everything the camera wrote into it:
//! GPS coordinates, the time, the device, its serial number, an embedded preview. The phone app
//! re-encodes before it uploads, but the web, a script with an API token, or anybody else sending
//! a camera original did not. Every member of the inventory -- a viewer included -- can download
//! the original, so a photo of a shelf told them where the house is.
//!
//! The bytes are rewritten without the metadata, never re-encoded: re-encoding would cost a second
//! full-size decode and a generation of JPEG loss on every upload. What stays is what decides how
//! the picture looks: the JFIF header, an ICC colour profile, Adobe's colour-transform marker, and
//! the image data. EXIF orientation, the one EXIF field that changes what a person sees, is put
//! back as a minimal EXIF segment holding that field and nothing else, so the original still
//! displays the right way up; the thumbnail was oriented from it already.

use image::ImageFormat;
use image::metadata::Orientation;

use crate::error::{AppError, AppResult};

/// The image without its metadata. `bytes` has already been decoded successfully as `format`.
pub fn strip(bytes: &[u8], format: ImageFormat, orientation: Orientation) -> AppResult<Vec<u8>> {
    let out = match format {
        ImageFormat::Jpeg => jpeg(bytes, orientation),
        ImageFormat::Png => png(bytes, orientation),
        _ => None,
    };
    out.ok_or_else(|| {
        AppError::BadRequest("image cannot be decoded: its file structure is malformed".into())
    })
}

/// A TIFF structure with IFD0 holding Orientation alone, little-endian.
fn orientation_tiff(orientation: Orientation) -> [u8; 26] {
    let v = orientation.to_exif();
    #[rustfmt::skip]
    let tiff = [
        b'I', b'I', 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00, // header, IFD0 at 8
        0x01, 0x00,                                      // one entry
        0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, v, 0x00, 0x00, 0x00, // 0x0112 SHORT 1 v
        0x00, 0x00, 0x00, 0x00,                          // no next IFD
    ];
    tiff
}

/// JPEG segments kept: APP0 (JFIF / JFXX), APP2 only when it is an ICC profile (an APP2 can also
/// be MPF, which indexes whole further images appended after the end marker), APP14 (Adobe, which
/// says whether the decoder must convert from YCCK), and every non-APP segment -- the tables, the
/// frame and the scans. Dropped: APP1 (EXIF and XMP), APP13 (IPTC), every other APPn, and COM.
/// Anything after the end-of-image marker goes too: that is where MPF images and vendor trailers
/// (with EXIF of their own) live.
fn jpeg(b: &[u8], orientation: Orientation) -> Option<Vec<u8>> {
    if b.get(..2)? != [0xFF, 0xD8] {
        return None;
    }
    let mut out = Vec::with_capacity(b.len());
    out.extend_from_slice(&[0xFF, 0xD8]);
    let mut orientation_written = orientation == Orientation::NoTransforms;
    let mut i = 2;
    loop {
        // A file that stops after a whole segment, with no end marker: it decoded, so it ends
        // properly here.
        if i >= b.len() {
            out.extend_from_slice(&[0xFF, 0xD9]);
            return Some(out);
        }
        // Fill bytes: any number of 0xFF may precede a marker.
        if *b.get(i)? != 0xFF {
            return None;
        }
        while *b.get(i)? == 0xFF {
            i += 1;
        }
        let marker = b[i];
        i += 1;
        match marker {
            0xD9 => {
                out.extend_from_slice(&[0xFF, 0xD9]);
                return Some(out);
            }
            // Standalone markers carry no length.
            0x01 | 0xD0..=0xD7 => {
                out.extend_from_slice(&[0xFF, marker]);
                continue;
            }
            _ => {}
        }
        let len = usize::from(u16::from_be_bytes([*b.get(i)?, *b.get(i + 1)?]));
        if len < 2 {
            return None;
        }
        let segment = b.get(i..i + len)?;
        let payload = &segment[2..];
        let keep = match marker {
            0xE0 | 0xEE => true,
            0xE2 => payload.starts_with(b"ICC_PROFILE\0"),
            0xE1 | 0xE3..=0xED | 0xEF | 0xFE => false,
            _ => true,
        };
        // The orientation segment goes after APP0, which JFIF requires to come first.
        if !orientation_written && marker != 0xE0 {
            let tiff = orientation_tiff(orientation);
            let seg_len = (2 + 6 + tiff.len()) as u16;
            out.extend_from_slice(&[0xFF, 0xE1]);
            out.extend_from_slice(&seg_len.to_be_bytes());
            out.extend_from_slice(b"Exif\0\0");
            out.extend_from_slice(&tiff);
            orientation_written = true;
        }
        if keep {
            out.extend_from_slice(&[0xFF, marker]);
            out.extend_from_slice(segment);
        }
        i += len;
        if marker == 0xDA {
            // Entropy-coded data runs to the next marker that is not a stuffed 0xFF00 or a
            // restart marker. A progressive file has several scans with tables between them, so
            // the loop goes on from there rather than copying the rest blindly.
            let start = i;
            loop {
                let next = b.get(i..)?.iter().position(|&x| x == 0xFF).map(|p| i + p);
                match next.map(|ff| (ff, b.get(ff + 1))) {
                    Some((ff, Some(0x00 | 0xD0..=0xD7))) => i = ff + 2,
                    // A marker, fill bytes included: the outer loop reads it.
                    Some((ff, Some(_))) => {
                        out.extend_from_slice(&b[start..ff]);
                        i = ff;
                        break;
                    }
                    // A file that ends inside its last scan: what decoded is kept, and it ends
                    // properly here.
                    Some((ff, None)) => {
                        out.extend_from_slice(&b[start..ff]);
                        out.extend_from_slice(&[0xFF, 0xD9]);
                        return Some(out);
                    }
                    None => {
                        out.extend_from_slice(&b[start..]);
                        out.extend_from_slice(&[0xFF, 0xD9]);
                        return Some(out);
                    }
                }
            }
        }
    }
}

/// PNG chunks dropped: the text chunks (where XMP, camera and software strings live), `eXIf`, and
/// `tIME`. Every other chunk is kept -- the critical ones and those that decide colour and
/// transparency. A non-trivial orientation is written back as a minimal `eXIf` before the first
/// `IDAT`, where the specification puts it.
fn png(b: &[u8], orientation: Orientation) -> Option<Vec<u8>> {
    const SIGNATURE: [u8; 8] = [0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A];
    if b.get(..8)? != SIGNATURE {
        return None;
    }
    let mut out = Vec::with_capacity(b.len());
    out.extend_from_slice(&SIGNATURE);
    let mut orientation_written = orientation == Orientation::NoTransforms;
    let mut i = 8;
    while i < b.len() {
        let len = u32::from_be_bytes(b.get(i..i + 4)?.try_into().ok()?) as usize;
        let kind: [u8; 4] = b.get(i + 4..i + 8)?.try_into().ok()?;
        let whole = b.get(i..i + 12 + len)?;
        if &kind == b"IDAT" && !orientation_written {
            let tiff = orientation_tiff(orientation);
            out.extend_from_slice(&(tiff.len() as u32).to_be_bytes());
            let start = out.len();
            out.extend_from_slice(b"eXIf");
            out.extend_from_slice(&tiff);
            let crc = crc32(&out[start..]);
            out.extend_from_slice(&crc.to_be_bytes());
            orientation_written = true;
        }
        if !matches!(&kind, b"tEXt" | b"zTXt" | b"iTXt" | b"eXIf" | b"tIME") {
            out.extend_from_slice(whole);
        }
        i += 12 + len;
        if &kind == b"IEND" {
            return Some(out);
        }
    }
    None
}

/// CRC-32 (IEEE), as PNG chunks use it. Bitwise: it runs over 30 bytes once per upload.
fn crc32(data: &[u8]) -> u32 {
    let mut c = 0xFFFF_FFFFu32;
    for &byte in data {
        c ^= u32::from(byte);
        for _ in 0..8 {
            c = if c & 1 != 0 {
                0xEDB8_8320 ^ (c >> 1)
            } else {
                c >> 1
            };
        }
    }
    !c
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn crc32_matches_the_png_iend_chunk() {
        assert_eq!(crc32(b"IEND"), 0xAE42_6082);
    }
}
