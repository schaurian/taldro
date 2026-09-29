//! Brother QL media sensing (spec *Automatic label fit*, 1): the raster command reference's status
//! request, `ESC i S`, answered with 32 bytes. Read only while the queue is idle.

use std::path::PathBuf;
use std::time::Duration;

use crate::media::{Kind, Media};

/// Invalidate (200 × NUL), initialize (`ESC @`), status request (`ESC i S`). Nothing that prints.
pub const STATUS_REQUEST: &[u8] = &{
    let mut b = [0u8; 205];
    b[200] = 0x1b;
    b[201] = b'@';
    b[202] = 0x1b;
    b[203] = b'i';
    b[204] = b'S';
    b
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MediaType {
    None,
    Continuous,
    DieCut,
    Other(u8),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Status {
    pub model: u8,
    /// Error information 1 and 2 (bytes 8 and 9): no media, end of media, cutter jam, cover open, ….
    pub errors: u16,
    pub width_mm: u8,
    pub media_type: MediaType,
    pub length_mm: u8,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BadStatus;

pub fn parse(raw: &[u8]) -> Result<Status, BadStatus> {
    if raw.len() != 32 || raw[0] != 0x80 || raw[1] != 0x20 || raw[2] != 0x42 {
        return Err(BadStatus);
    }
    let media_type = match raw[11] {
        0x00 => MediaType::None,
        0x0a => MediaType::Continuous,
        0x0b => MediaType::DieCut,
        other => MediaType::Other(other),
    };
    Ok(Status {
        model: raw[4],
        errors: u16::from_le_bytes([raw[8], raw[9]]),
        width_mm: raw[10],
        media_type,
        length_mm: raw[17],
    })
}

impl Status {
    /// What is loaded, or `None` when nothing is, the kind is unknown, or the printer reports an
    /// error (then the reading is not trusted and the caller keeps the last one).
    pub fn media(&self) -> Option<Media> {
        if self.errors != 0 || self.width_mm == 0 {
            return None;
        }
        match self.media_type {
            MediaType::Continuous => Some(Media {
                width_mm: f32::from(self.width_mm),
                length_mm: None,
                kind: Kind::Continuous,
                margins: None,
            }),
            MediaType::DieCut if self.length_mm > 0 => Some(Media {
                width_mm: f32::from(self.width_mm),
                length_mm: Some(f32::from(self.length_mm)),
                kind: Kind::DieCut,
                margins: None,
            }),
            _ => None,
        }
    }
}

/// `O_NONBLOCK` on Linux (x86_64 and aarch64 alike).
const O_NONBLOCK: i32 = 0o4000;

/// Sends [`STATUS_REQUEST`] to `node` and reads the 32-byte reply, giving up after three seconds.
pub async fn probe(node: PathBuf) -> std::io::Result<Vec<u8>> {
    tokio::task::spawn_blocking(move || {
        use std::io::{Read, Write};
        use std::os::unix::fs::OpenOptionsExt;
        let mut f = std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .custom_flags(O_NONBLOCK)
            .open(&node)?;
        f.write_all(STATUS_REQUEST)?;
        let mut reply = Vec::with_capacity(32);
        let deadline = std::time::Instant::now() + Duration::from_secs(3);
        let mut buf = [0u8; 32];
        while reply.len() < 32 && std::time::Instant::now() < deadline {
            match f.read(&mut buf[..32 - reply.len()]) {
                Ok(n) => reply.extend_from_slice(&buf[..n]),
                Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {}
                Err(e) => return Err(e),
            }
            std::thread::sleep(Duration::from_millis(50));
        }
        Ok(reply)
    })
    .await
    .map_err(std::io::Error::other)?
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::media::{Kind, Media};

    fn recorded() -> Vec<u8> {
        let dir = concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures");
        let file = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .find(|p| {
                p.file_name()
                    .unwrap()
                    .to_string_lossy()
                    .starts_with("ql700-status-")
            })
            .expect("task 15 recorded the QL-700's status");
        let hex = std::fs::read_to_string(&file).unwrap();
        (0..64)
            .step_by(2)
            .map(|i| u8::from_str_radix(&hex.trim()[i..i + 2], 16).unwrap())
            .collect()
    }

    /// Mutation (MT5): swap `raw[10]` and `raw[17]` in `parse` -> a continuous roll reads its
    /// length byte (0) as its width and the width assertion fails.
    #[test]
    fn the_recorded_ql700_status_reads_as_its_roll() {
        let raw = recorded();
        let s = parse(&raw).unwrap();
        assert_eq!(
            s.errors, 0,
            "the printer reported an error while it was read"
        );
        let media = s.media().expect("a roll is loaded");
        assert_eq!(f32::from(raw[10]), media.width_mm);
        match raw[11] {
            0x0a => assert_eq!(
                media,
                Media {
                    width_mm: f32::from(raw[10]),
                    length_mm: None,
                    kind: Kind::Continuous,
                    margins: None,
                }
            ),
            0x0b => assert_eq!(media.length_mm, Some(f32::from(raw[17]))),
            other => panic!("media type {other:#04x}"),
        }
    }

    /// Built from the recorded status by changing the documented bytes.
    #[test]
    fn die_cut_no_media_and_errors_read_as_such() {
        let mut die = recorded();
        die[10] = 29;
        die[11] = 0x0b;
        die[17] = 90;
        assert_eq!(
            parse(&die).unwrap().media(),
            Some(Media {
                width_mm: 29.0,
                length_mm: Some(90.0),
                kind: Kind::DieCut,
                margins: None,
            })
        );
        let mut empty = recorded();
        empty[11] = 0x00;
        assert_eq!(parse(&empty).unwrap().media(), None);
        let mut cover = recorded();
        cover[9] = 0x10;
        assert_eq!(
            parse(&cover).unwrap().media(),
            None,
            "a status with an error is not a reading"
        );
    }

    #[test]
    fn anything_else_is_not_a_status() {
        assert!(parse(&[0u8; 32]).is_err());
        assert!(parse(&recorded()[..31]).is_err());
    }

    #[test]
    fn the_request_is_the_status_request_and_nothing_that_prints() {
        assert_eq!(STATUS_REQUEST.len(), 205);
        assert!(STATUS_REQUEST[..200].iter().all(|b| *b == 0));
        assert_eq!(&STATUS_REQUEST[200..], b"\x1b@\x1biS");
    }
}
