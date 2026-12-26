//! A PDF invoice's text, bounded (receipt plan, Decided question 16).
//!
//! The bytes come from a caller and are hostile until proven otherwise. Every bound is checked
//! before the work it bounds:
//!
//! 1. `%PDF-` magic and at most [`PDF_MAX_BYTES`].
//! 2. Before `lopdf` loads, every object its parser could find anywhere in the file is parsed by
//!    that parser and its stream's decode charged, exactly as `lopdf` runs it, to one budget,
//!    [`STREAM_CEILING`]: `lopdf` decodes cross-reference streams while it reads the
//!    cross-reference chain, unbounded. Object streams, which it expands while loading, are
//!    charged again by a load filter that sees their resolved `Length`, and one that does not fit
//!    is never expanded. A name `/Encrypt` refuses the document here: the encrypted load path
//!    skips the filter.
//! 3. `lopdf` loads (its parser caps bracket nesting at 100), at most [`PDF_MAX_PAGES`] pages, no
//!    encryption, no `Parent` cycle.
//! 4. Every stream is decoded again by us (ASCII85, ASCIIHex, and Flate through the bounded
//!    reader) and its `Filter` removed, so `pdf-extract` never decompresses anything; an image's
//!    data, a predictor and a stream under any other filter are dropped, never decoded.
//! 5. A form XObject that itself paints a form is refused, and the forms a page paints may not
//!    multiply the content past the ceiling: `pdf-extract` recurses into every `Do`.
//! 6. `pdf-extract` runs under `catch_unwind`; the async [`extract`] adds a semaphore of two
//!    (waited on for at most five seconds), the blocking pool and five seconds.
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
/// More indirect objects than this is not an invoice.
const MAX_OBJECTS: usize = 10_000;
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

/// Inflate `data` with at most `budget` bytes out, the way `lopdf` does: zlib, and when that
/// fails before producing anything, raw deflate from the third byte on (its "corrupt checksum"
/// fallback). `Err` when the budget is exceeded; a stream that is cut short yields what came out
/// before the error.
fn inflate(data: &[u8], budget: u64) -> Result<Vec<u8>, NoText> {
    let mut out = Vec::new();
    let zlib = flate2::read::ZlibDecoder::new(data)
        .take(budget.saturating_add(1))
        .read_to_end(&mut out);
    if zlib.is_err() && out.is_empty() && data.len() > 2 {
        let _ = flate2::read::DeflateDecoder::new(&data[2..])
            .take(budget.saturating_add(1))
            .read_to_end(&mut out);
    }
    if out.len() as u64 > budget {
        return Err(NoText("a stream inflates past the ceiling"));
    }
    Ok(out)
}

/// A writer that refuses to grow past its budget: LZW through `weezl` without an unbounded `Vec`.
struct Capped {
    out: Vec<u8>,
    budget: u64,
    over: bool,
}

impl std::io::Write for Capped {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        if (self.out.len() + buf.len()) as u64 > self.budget {
            self.over = true;
            return Err(std::io::Error::other("past the ceiling"));
        }
        self.out.extend_from_slice(buf);
        Ok(buf.len())
    }
    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

/// `LZWDecode` as `lopdf` decodes it, with at most `budget` bytes out.
fn lzw(data: &[u8], early_change: bool, budget: u64) -> Result<Vec<u8>, NoText> {
    use weezl::{BitOrder, decode::Decoder};
    let mut decoder = if early_change {
        Decoder::with_tiff_size_switch(BitOrder::Msb, 8)
    } else {
        Decoder::new(BitOrder::Msb, 8)
    };
    let mut sink = Capped {
        out: Vec::new(),
        budget,
        over: false,
    };
    // A malformed code ends the data, as in `lopdf`; only the ceiling refuses.
    let _ = decoder.into_stream(&mut sink).decode_all(data);
    if sink.over {
        return Err(NoText("a stream inflates past the ceiling"));
    }
    Ok(sink.out)
}

/// What `lopdf`'s PNG predictor allocates for one stream: two rows of `Columns` x `Colors` x
/// `BitsPerComponent`, whatever the data -- a `DecodeParms` alone can ask for gigabytes.
fn predictor_rows(params: Option<&lopdf::Dictionary>) -> u64 {
    let Some(p) = params else { return 0 };
    let get = |k: &[u8], d: i64| p.get(k).and_then(Object::as_i64).unwrap_or(d);
    if !(10..=15).contains(&get(b"Predictor", 1)) {
        return 0;
    }
    let columns = get(b"Columns", 1).max(1) as u128;
    let colors = get(b"Colors", 1).max(1) as u128;
    let bits = get(b"BitsPerComponent", 8).max(8) as u128;
    let row = (colors * bits / 8).saturating_mul(columns);
    u64::try_from(row.saturating_mul(2)).unwrap_or(u64::MAX)
}

fn charge(remaining: &mut u64, n: u64) -> Result<(), NoText> {
    *remaining = remaining
        .checked_sub(n)
        .ok_or(NoText("a stream inflates past the ceiling"))?;
    Ok(())
}

/// What `lopdf`'s `Stream::decompressed_content` would allocate for `stream`, charged to
/// `remaining` stage by stage: its filter chain in its order, the zlib-then-raw-deflate inflate,
/// LZW, ASCII85, and the predictor's rows. A filter `lopdf` does not decode ends its chain there,
/// as it does in `lopdf`. `Err` the moment the budget is gone: nothing past it is decoded.
fn charge_lopdf_decode(stream: &lopdf::Stream, remaining: &mut u64) -> Result<(), NoText> {
    let Ok(filters) = stream.filters() else {
        return Ok(());
    };
    let params = stream
        .dict
        .get(b"DecodeParms")
        .and_then(Object::as_dict)
        .ok();
    let early_change = params
        .and_then(|p| p.get(b"EarlyChange").ok())
        .and_then(|p| p.as_i64().ok())
        .is_none_or(|v| v != 0);
    let mut cur = std::borrow::Cow::Borrowed(stream.content.as_slice());
    for f in filters {
        let out = match f {
            b"FlateDecode" => {
                charge(remaining, predictor_rows(params))?;
                inflate(&cur, *remaining)?
            }
            b"LZWDecode" => {
                charge(remaining, predictor_rows(params))?;
                lzw(&cur, early_change, *remaining)?
            }
            b"ASCII85Decode" => ascii85(&cur),
            _ => return Ok(()),
        };
        charge(remaining, out.len() as u64)?;
        cur = std::borrow::Cow::Owned(out);
    }
    Ok(())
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
            b"FlateDecode" | b"Fl" => inflate(&cur, *remaining)?,
            _ => return Ok(None),
        };
        // Every stage's output is charged, ASCII85's too: a `z` is four bytes out of one in.
        charge(remaining, cur.len() as u64)?;
    }
    Ok(Some(cur))
}

/// Every place `lopdf`'s parser could find an indirect object: a run of digits (its longest
/// suffix that is a `u32`) that is followed by space, a generation number, space and `obj`.
/// "Space" is `lopdf`'s: whitespace and `%` comments. Linear: a run is looked at once, and a
/// comment's end is remembered while the scan is still inside it.
fn object_offsets(bytes: &[u8]) -> Vec<(usize, u32, u16)> {
    let mut eol_memo = (0usize, 0usize);
    let mut skip_space = |mut i: usize| -> usize {
        while let Some(&c) = bytes.get(i) {
            if b" \t\n\r\0\x0C".contains(&c) {
                i += 1;
            } else if c == b'%' {
                if !(eol_memo.0..=eol_memo.1).contains(&i) || eol_memo.1 == 0 {
                    let end = bytes[i..]
                        .iter()
                        .position(|&c| c == b'\r' || c == b'\n')
                        .map_or(bytes.len(), |p| i + p);
                    eol_memo = (i, end);
                }
                if eol_memo.1 >= bytes.len() {
                    // `lopdf`'s comment needs its line break.
                    return bytes.len();
                }
                i = eol_memo.1;
            } else {
                break;
            }
        }
        i
    };
    let digits = |i: usize| bytes[i..].iter().take_while(|c| c.is_ascii_digit()).count();
    let mut out = Vec::new();
    let mut i = 0;
    while i < bytes.len() {
        if !bytes[i].is_ascii_digit() {
            i += 1;
            continue;
        }
        let run_end = i + digits(i);
        let g_start = skip_space(run_end);
        let g_len = if g_start > run_end {
            digits(g_start)
        } else {
            0
        };
        if g_len > 0 {
            let after = skip_space(g_start + g_len);
            let generation = std::str::from_utf8(&bytes[g_start..g_start + g_len])
                .ok()
                .and_then(|g| g.parse::<u16>().ok());
            if let Some(generation) = generation
                && bytes[after..].starts_with(b"obj")
            {
                // An offset inside the run parses a shorter number with the same body; the body
                // is what is charged, so the longest suffix that is a `u32` stands for them all.
                if let Some((start, n)) =
                    (run_end.saturating_sub(10).max(i)..run_end).find_map(|start| {
                        std::str::from_utf8(&bytes[start..run_end])
                            .ok()
                            .and_then(|n| n.parse::<u32>().ok())
                            .map(|n| (start, n))
                    })
                {
                    out.push((start, n, generation));
                }
            }
        }
        i = run_end;
    }
    out
}

/// A name spelled `Encrypt` anywhere, `#xx` escapes decoded as `lopdf` decodes them. An
/// encrypted document is loaded by a path of `lopdf`'s that expands object streams without the
/// load filter, so it is refused before loading -- it would be refused after anyway.
fn names_encrypt(bytes: &[u8]) -> bool {
    let regular = |c: u8| !b" \t\n\r\0\x0C()<>[]{}/%".contains(&c);
    let mut i = 0;
    while let Some(p) = bytes[i..].iter().position(|&c| c == b'/') {
        let mut j = i + p + 1;
        let mut name = Vec::new();
        while let Some(&c) = bytes.get(j) {
            if c == b'#'
                && let Some(h) = bytes
                    .get(j + 1..j + 3)
                    .and_then(|h| std::str::from_utf8(h).ok())
                    .and_then(|h| u8::from_str_radix(h, 16).ok())
            {
                name.push(h);
                j += 3;
            } else if c != b'#' && regular(c) {
                name.push(c);
                j += 1;
            } else {
                break;
            }
            if name.len() > 7 {
                break;
            }
        }
        if name == b"Encrypt" {
            return true;
        }
        i = (i + p + 1).max(j.min(bytes.len()));
        if i >= bytes.len() {
            break;
        }
    }
    false
}

/// Pass 2, before `lopdf` loads anything. `lopdf` decodes a cross-reference stream while it reads
/// the cross-reference chain -- any stream at an offset the file names -- and nothing bounds it.
/// So every object `lopdf` could parse anywhere in the file is parsed here by `lopdf`'s own parser,
/// with the same (empty) reference table it has at that point, and every stream's decode is
/// charged against one budget exactly as `lopdf` would run it. Object streams with an indirect
/// `Length` are charged again by the load filter ([`object_stream_gate`]).
fn prescan(bytes: &[u8]) -> Result<(), NoText> {
    if names_encrypt(bytes) {
        return Err(NoText("encrypted"));
    }
    let offsets = object_offsets(bytes);
    if offsets.len() > MAX_OBJECTS {
        return Err(NoText("too many objects"));
    }
    let mut reader = lopdf::Reader {
        buffer: bytes,
        document: Document::new(),
        encryption_state: None,
        raw_objects: std::collections::BTreeMap::new(),
        password: None,
        strict: false,
    };
    let mut remaining = STREAM_CEILING;
    // Overlapping objects could each claim the rest of the file as their stream; what the parser
    // copies is bounded too.
    let mut copied = 0u64;
    for (offset, n, generation) in offsets {
        let Ok(offset) = u32::try_from(offset) else {
            return Err(NoText("too large"));
        };
        let mut table = lopdf::xref::Xref::new(0, lopdf::xref::XrefType::CrossReferenceTable);
        table.insert(n, lopdf::xref::XrefEntry::Normal { offset, generation });
        reader.document.reference_table = table;
        let Ok(Object::Stream(stream)) =
            reader.get_object((n, generation), &mut std::collections::HashSet::new())
        else {
            continue;
        };
        copied += stream.content.len() as u64;
        if copied > 2 * bytes.len() as u64 {
            return Err(NoText("overlapping streams"));
        }
        charge_lopdf_decode(&stream, &mut remaining)?;
    }
    Ok(())
}

thread_local! {
    /// The load filter's budget and verdict. `lopdf`'s `FilterFunc` is a plain `fn`, and without
    /// its `rayon` feature (off here) the load runs on the calling thread.
    static LOAD_BUDGET: std::cell::Cell<u64> = const { std::cell::Cell::new(0) };
    static LOAD_REFUSED: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
}

/// The load filter: `lopdf` calls it on every object before it expands an object stream, with
/// the stream's `Length` resolved. An object stream whose decode does not fit the budget is
/// dropped unexpanded and the document refused after the load.
fn object_stream_gate(id: ObjectId, object: &mut Object) -> Option<(ObjectId, Object)> {
    if let Object::Stream(s) = object
        && s.dict.has_type(b"ObjStm")
    {
        let mut remaining = LOAD_BUDGET.get();
        if charge_lopdf_decode(s, &mut remaining).is_err() {
            LOAD_REFUSED.set(true);
            return None;
        }
        LOAD_BUDGET.set(remaining);
    }
    Some((id, object.clone()))
}

/// `lopdf`'s load with [`object_stream_gate`] under a fresh budget.
fn load(bytes: &[u8]) -> Result<Document, NoText> {
    LOAD_BUDGET.set(STREAM_CEILING);
    LOAD_REFUSED.set(false);
    let options = lopdf::LoadOptions {
        filter: Some(object_stream_gate),
        ..Default::default()
    };
    let doc = Document::load_mem_with_options(bytes, options);
    if LOAD_REFUSED.get() {
        return Err(NoText("an object stream inflates past the ceiling"));
    }
    doc.map_err(|_| NoText("not a readable PDF"))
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
    let raw = std::panic::catch_unwind(AssertUnwindSafe(|| -> Result<String, NoText> {
        prescan(bytes)?;
        let mut doc = load(bytes)?;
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

/// [`extract_text`] off the runtime, two at a time, within five seconds -- and a caller waits at
/// most five seconds for one of the two, so two hostile documents cannot queue every other
/// receipt behind them. The permit travels into the blocking task, so a task that outlives the
/// deadline still holds it until it ends.
pub async fn extract(bytes: Vec<u8>) -> Result<Extracted, NoText> {
    let permit = tokio::time::timeout(DEADLINE, PERMITS.acquire())
        .await
        .map_err(|_| NoText("every extraction slot is busy"))?
        .map_err(|_| NoText("closed"))?;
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

#[cfg(test)]
mod tests {
    use super::*;

    /// Two slow documents hold both slots: a third caller is told so within the deadline instead
    /// of waiting behind them (a valid PDF used to wait 60 s and more).
    /// Mutation: `PERMITS.acquire().await` without the `timeout` -> the outer 30 s elapse and
    /// `expect("answered within 30 s")` panics.
    #[tokio::test]
    async fn a_full_house_answers_busy_instead_of_waiting() {
        let _a = PERMITS.acquire().await.unwrap();
        let _b = PERMITS.acquire().await.unwrap();
        let r = tokio::time::timeout(Duration::from_secs(30), extract(b"%PDF-1.4\n".to_vec()))
            .await
            .expect("answered within 30 s");
        assert_eq!(r, Err(NoText("every extraction slot is busy")));
    }

    /// `lopdf`'s parser finds `1 0 obj` after a comment as well as after spaces, and from the
    /// start of a number's run; a run inside a comment is scanned without rescanning the comment.
    #[test]
    fn object_offsets_follow_lopdfs_grammar() {
        let b = b"%PDF-1.4\n12 %c\n0 %d\nobj 7 0obj 3 4 %no line break";
        let found: Vec<(u32, u16)> = object_offsets(b).iter().map(|&(_, n, g)| (n, g)).collect();
        assert_eq!(found, vec![(12, 0), (7, 0)]);
    }

    /// `/Encrypt` however it is spelled, and nothing that only starts like it.
    #[test]
    fn the_encrypt_name_is_found_through_escapes() {
        assert!(names_encrypt(b"<< /Encrypt 5 0 R >>"));
        assert!(names_encrypt(b"<</Encr#79pt 5 0 R>>"));
        assert!(!names_encrypt(b"<< /Encrypted 5 0 R /Encryp >>"));
    }
}
