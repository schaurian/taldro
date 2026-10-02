//! A PDF invoice's text, bounded (receipt plan, Decided question 16).
//!
//! The bytes come from a caller and are hostile until proven otherwise. Every bound is checked
//! before the work it bounds:
//!
//! 1. `%PDF-` magic and at most [`PDF_MAX_BYTES`].
//! 2. Before `lopdf` parses anything, every `stream` keyword's data is inflated by our own reader
//!    with one shared budget, [`STREAM_CEILING`]. `lopdf` inflates object and cross-reference
//!    streams itself while loading, unbounded; this pass is what bounds those.
//! 3. `lopdf` loads (its parser caps bracket nesting at 100), at most [`PDF_MAX_PAGES`] pages, no
//!    encryption, no `Parent` cycle.
//! 4. Every stream is decoded again by us (ASCII85, ASCIIHex, and Flate through the bounded
//!    reader) and its `Filter` removed, so `pdf-extract` never decompresses anything; an image's
//!    data, a predictor and a stream under any other filter are dropped, never decoded.
//! 5. A form XObject that itself paints a form is refused, and the forms a page paints may not
//!    multiply the content past the ceiling: `pdf-extract` recurses into every `Do`.
//! 6. `pdf-extract` runs under `catch_unwind`; the async [`extract`] adds a semaphore of two, the
//!    blocking pool and five seconds.
//!
//! JavaScript, forms and embedded files are never executed: nothing here runs anything.

use std::io::Read;
use std::panic::AssertUnwindSafe;
use std::sync::LazyLock;
use std::time::Duration;

use lopdf::{Document, Object, ObjectId};

pub const PDF_MAX_BYTES: usize = 5 * 1024 * 1024;
pub const PDF_MAX_PAGES: usize = 10;
/// The sum of every inflated stream, over both passes' own budget each.
pub const STREAM_CEILING: u64 = 50 * 1024 * 1024;
/// Fewer non-space characters than this is a scan, not a text layer.
pub const MIN_TEXT: usize = 20;
/// More `stream` keywords than this is not an invoice.
const MAX_STREAMS: usize = 10_000;
const MAX_PARENT_DEPTH: usize = 64;
const DEADLINE: Duration = Duration::from_secs(5);

pub use crate::ai::receipt::TEXT_MAX_CHARS;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Extracted {
    pub text: String,
    /// The text was cut at [`TEXT_MAX_CHARS`].
    pub cut: bool,
}

/// Why there is no text: always the same answer to the caller (`422 receipt_no_text`); the
/// reason is for the log.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NoText(pub &'static str);

/// Inflate `data` with at most `budget` bytes out. `Err` when the budget is exceeded; a stream
/// that is not zlib or is cut short yields what came out before the error.
fn inflate(data: &[u8], budget: u64) -> Result<Vec<u8>, NoText> {
    let mut out = Vec::new();
    let mut reader = flate2::read::ZlibDecoder::new(data).take(budget.saturating_add(1));
    let _ = reader.read_to_end(&mut out);
    if out.len() as u64 > budget {
        return Err(NoText("a stream inflates past the ceiling"));
    }
    Ok(out)
}

/// ASCII85 (`ASCII85Decode`): never longer than its input. Stops at `~>` or at the first byte
/// that is not part of the alphabet.
fn ascii85(data: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(data.len());
    let mut group = [0u8; 5];
    let mut n = 0;
    for &c in data {
        match c {
            b'~' => break,
            c if c.is_ascii_whitespace() => continue,
            b'z' if n == 0 => out.extend_from_slice(&[0; 4]),
            b'!'..=b'u' => {
                group[n] = c - b'!';
                n += 1;
                if n == 5 {
                    let v = group.iter().fold(0u64, |a, &d| a * 85 + u64::from(d));
                    out.extend_from_slice(&(v as u32).to_be_bytes());
                    n = 0;
                }
            }
            _ => break,
        }
    }
    if n > 1 {
        for g in group.iter_mut().skip(n) {
            *g = 84;
        }
        let v = group.iter().fold(0u64, |a, &d| a * 85 + u64::from(d));
        out.extend_from_slice(&(v as u32).to_be_bytes()[..n - 1]);
    }
    out
}

/// ASCIIHex (`ASCIIHexDecode`): half its input. Stops at `>`.
fn ascii_hex(data: &[u8]) -> Vec<u8> {
    let digits: Vec<u8> = data
        .iter()
        .take_while(|&&c| c != b'>')
        .filter_map(|&c| (c as char).to_digit(16).map(|d| d as u8))
        .collect();
    digits
        .chunks(2)
        .map(|p| p[0] << 4 | p.get(1).copied().unwrap_or(0))
        .collect()
}

/// A stream's data through its filter chain, every inflate against `remaining`. `None`: a filter
/// this module does not decode -- the data is dropped, never decoded.
fn decode_chain(
    filters: &[Vec<u8>],
    data: &[u8],
    remaining: &mut u64,
) -> Result<Option<Vec<u8>>, NoText> {
    let mut cur = data.to_vec();
    for f in filters {
        cur = match f.as_slice() {
            b"ASCII85Decode" | b"A85" => ascii85(&cur),
            b"ASCIIHexDecode" | b"AHx" => ascii_hex(&cur),
            b"FlateDecode" | b"Fl" => {
                let out = inflate(&cur, *remaining)?;
                *remaining -= out.len() as u64;
                out
            }
            _ => return Ok(None),
        };
    }
    Ok(Some(cur))
}

/// Pass 2: every `stream` keyword's data, inflated against one budget, before `lopdf` sees it.
fn prescan(bytes: &[u8]) -> Result<(), NoText> {
    let mut remaining = STREAM_CEILING;
    let mut count = 0usize;
    let mut at = 0usize;
    while let Some(i) = find(&bytes[at..], b"stream") {
        let start = at + i + b"stream".len();
        at = start;
        let data = match bytes.get(start..) {
            Some(d) if d.starts_with(b"\r\n") => &d[2..],
            Some(d) if d.starts_with(b"\n") || d.starts_with(b"\r") => &d[1..],
            _ => continue,
        };
        count += 1;
        if count > MAX_STREAMS {
            return Err(NoText("too many streams"));
        }
        let out = inflate(data, remaining)?;
        remaining -= out.len() as u64;
        // The same data as ASCII85 around a deflate, the chain reportlab writes.
        let skipped = data
            .iter()
            .position(|c| !c.is_ascii_whitespace())
            .unwrap_or(0);
        if data[skipped..]
            .first()
            .is_some_and(|c| (b'!'..=b'u').contains(c) || *c == b'z')
        {
            let out = inflate(&ascii85(&data[skipped..]), remaining)?;
            remaining -= out.len() as u64;
        }
    }
    Ok(())
}

fn find(hay: &[u8], needle: &[u8]) -> Option<usize> {
    hay.windows(needle.len()).position(|w| w == needle)
}

/// The names of a stream's filters, in decoding order. `None`: not a name or a list of names.
fn filter_names(filter: Option<&Object>) -> Option<Vec<Vec<u8>>> {
    match filter {
        None | Some(Object::Null) => Some(vec![]),
        Some(Object::Name(n)) => Some(vec![n.clone()]),
        Some(Object::Array(a)) => a
            .iter()
            .map(|o| o.as_name().ok().map(<[u8]>::to_vec))
            .collect(),
        Some(_) => None,
    }
}

/// Pass 4: decode every stream ourselves and remove its filter.
fn defuse(doc: &mut Document) -> Result<(), NoText> {
    let mut remaining = STREAM_CEILING;
    for obj in doc.objects.values_mut() {
        let Object::Stream(stream) = obj else {
            continue;
        };
        let image = stream
            .dict
            .get(b"Subtype")
            .and_then(Object::as_name)
            .is_ok_and(|n| n == b"Image");
        let predictor = stream
            .dict
            .get(b"DecodeParms")
            .ok()
            .is_some_and(|p| !matches!(p, Object::Null));
        let filters = filter_names(stream.dict.get(b"Filter").ok());
        let decoded = match filters {
            _ if image || predictor => None,
            Some(f) if f.is_empty() => Some(std::mem::take(&mut stream.content)),
            Some(f) => decode_chain(&f, &stream.content, &mut remaining)?,
            None => None,
        };
        // A predictor, an image or a filter we do not decode: dropped, never decoded.
        stream.set_content(decoded.unwrap_or_default());
        stream.dict.remove(b"Filter");
        stream.dict.remove(b"DecodeParms");
    }
    Ok(())
}

fn count_do(content: &[u8]) -> u64 {
    content
        .windows(2)
        .enumerate()
        .filter(|(i, w)| {
            *w == b"Do"
                && (*i == 0 || content[i - 1].is_ascii_whitespace())
                && content.get(i + 2).is_none_or(|c| c.is_ascii_whitespace())
        })
        .count() as u64
}

/// Pass 5: a form that paints a form is refused; the forms the pages paint may not multiply the
/// content past the ceiling.
fn forms_are_bounded(doc: &Document) -> Result<(), NoText> {
    let mut largest_form = 0u64;
    for obj in doc.objects.values() {
        let Object::Stream(s) = obj else { continue };
        let form = s
            .dict
            .get(b"Subtype")
            .and_then(Object::as_name)
            .is_ok_and(|n| n == b"Form");
        if form {
            if count_do(&s.content) > 0 {
                return Err(NoText("a form paints a form"));
            }
            largest_form = largest_form.max(s.content.len() as u64);
        }
    }
    let mut painted = 0u64;
    for (_, page_id) in doc.get_pages() {
        for content in page_contents(doc, page_id) {
            painted = painted.saturating_add(count_do(content).saturating_mul(largest_form));
        }
    }
    if painted > STREAM_CEILING {
        return Err(NoText("forms multiply past the ceiling"));
    }
    Ok(())
}

fn page_contents(doc: &Document, page: ObjectId) -> Vec<&[u8]> {
    let mut out = Vec::new();
    let Ok(dict) = doc.get_dictionary(page) else {
        return out;
    };
    let ids: Vec<ObjectId> = match dict.get(b"Contents") {
        Ok(Object::Reference(id)) => vec![*id],
        Ok(Object::Array(a)) => a.iter().filter_map(|o| o.as_reference().ok()).collect(),
        _ => vec![],
    };
    for id in ids {
        if let Ok(Object::Stream(s)) = doc.get_object(id) {
            out.push(s.content.as_slice());
        }
    }
    out
}

/// `pdf-extract` reads inherited attributes by walking `Parent` recursively.
fn parents_are_acyclic(doc: &Document) -> Result<(), NoText> {
    for (_, page_id) in doc.get_pages() {
        let mut seen = std::collections::HashSet::new();
        let mut at = page_id;
        loop {
            if !seen.insert(at) || seen.len() > MAX_PARENT_DEPTH {
                return Err(NoText("a Parent cycle"));
            }
            let Ok(dict) = doc.get_dictionary(at) else {
                break;
            };
            match dict.get(b"Parent") {
                Ok(Object::Reference(id)) => at = *id,
                _ => break,
            }
        }
    }
    Ok(())
}

/// One line per printed line, whitespace inside a line collapsed, empty lines dropped.
fn tidy(raw: &str) -> String {
    raw.lines()
        .map(|l| l.split_whitespace().collect::<Vec<_>>().join(" "))
        .filter(|l| !l.is_empty())
        .collect::<Vec<_>>()
        .join("\n")
}

/// The text layer of a PDF, or why there is none. Pure and blocking; never panics.
pub fn extract_text(bytes: &[u8]) -> Result<Extracted, NoText> {
    if !bytes.starts_with(b"%PDF-") {
        return Err(NoText("not a PDF"));
    }
    if bytes.len() > PDF_MAX_BYTES {
        return Err(NoText("too large"));
    }
    prescan(bytes)?;
    let raw = std::panic::catch_unwind(AssertUnwindSafe(|| -> Result<String, NoText> {
        let mut doc = Document::load_mem(bytes).map_err(|_| NoText("not a readable PDF"))?;
        if doc.is_encrypted() {
            return Err(NoText("encrypted"));
        }
        let pages = doc.get_pages().len();
        if pages == 0 || pages > PDF_MAX_PAGES {
            return Err(NoText("page count"));
        }
        parents_are_acyclic(&doc)?;
        defuse(&mut doc)?;
        forms_are_bounded(&doc)?;
        let mut text = String::new();
        let mut out = pdf_extract::PlainTextOutput::new(&mut text);
        pdf_extract::output_doc(&doc, &mut out).map_err(|_| NoText("extraction failed"))?;
        Ok(text)
    }))
    .map_err(|_| NoText("extraction panicked"))??;
    let text = tidy(&raw);
    if text.chars().filter(|c| !c.is_whitespace()).count() < MIN_TEXT {
        return Err(NoText("no text layer"));
    }
    let cut = text.chars().count() > TEXT_MAX_CHARS;
    let text = if cut {
        text.chars().take(TEXT_MAX_CHARS).collect()
    } else {
        text
    };
    Ok(Extracted { text, cut })
}

/// At most two extractions at once: a hostile series cannot fill the blocking pool.
static PERMITS: LazyLock<tokio::sync::Semaphore> = LazyLock::new(|| tokio::sync::Semaphore::new(2));

/// [`extract_text`] off the runtime, two at a time, within five seconds. The permit travels into
/// the blocking task, so a task that outlives the deadline still holds it until it ends.
pub async fn extract(bytes: Vec<u8>) -> Result<Extracted, NoText> {
    let permit = PERMITS.acquire().await.map_err(|_| NoText("closed"))?;
    let task = tokio::task::spawn_blocking(move || {
        let _permit = permit;
        std::panic::catch_unwind(AssertUnwindSafe(|| extract_text(&bytes)))
            .unwrap_or(Err(NoText("extraction panicked")))
    });
    match tokio::time::timeout(DEADLINE, task).await {
        Ok(Ok(result)) => result,
        Ok(Err(_)) => Err(NoText("extraction task failed")),
        Err(_) => Err(NoText("extraction timed out")),
    }
}
