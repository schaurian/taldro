//! Receipt PDFs (#377): the text layer, bounded (receipt plan, Decided question 16). The fixtures
//! are made by `ai/eval/receipts/gen/receipts.py --fixtures api/tests/fixtures/receipts`.

use std::path::PathBuf;
use std::time::{Duration, Instant};

use rand::rngs::StdRng;
use rand::{RngExt, SeedableRng};
use taldro::receipts::pdf::{NoText, TEXT_MAX_CHARS, extract, extract_text};

fn fixture(name: &str) -> Vec<u8> {
    let p = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("tests/fixtures/receipts")
        .join(name);
    std::fs::read(&p).unwrap_or_else(|e| panic!("{}: {e}", p.display()))
}

#[test]
fn a_text_invoice_reads() {
    let de = extract_text(&fixture("invoice-de.pdf")).expect("text");
    assert!(de.text.contains("ElektroWelt"), "{}", de.text);
    assert!(de.text.contains("1.299,00"), "{}", de.text);
    assert!(de.text.contains("28.09.2026"), "{}", de.text);
    assert!(!de.cut);
    let en = extract_text(&fixture("invoice-en.pdf")).expect("text");
    assert!(en.text.contains("Hargreaves & Co"), "{}", en.text);
    assert!(en.text.contains("249.99"), "{}", en.text);
}

#[test]
fn a_scan_is_no_text() {
    assert!(extract_text(&fixture("scan.pdf")).is_err());
}

/// MR4 (must-run): `bomb.pdf`'s one content stream is ~50 KB and inflates to ~52 MB of valid
/// text operators. With `STREAM_CEILING` at `u64::MAX` the inflate succeeds, the text is real and
/// long, and this returns `Ok` (cut): the ceiling is the only refusal.
#[test]
fn a_deflate_bomb_is_no_text() {
    let bomb = fixture("bomb.pdf");
    assert!(bomb.len() < 64 * 1024);
    assert!(extract_text(&bomb).is_err());
}

/// MR7: `MAX_PAGES` 1000 reads the eleven pages.
#[test]
fn eleven_pages_are_no_text() {
    assert!(extract_text(&fixture("eleven-pages.pdf")).is_err());
}

#[test]
fn deep_nesting_is_no_text_not_a_stack_overflow() {
    assert!(extract_text(&fixture("deep.pdf")).is_err());
}

#[test]
fn javascript_is_never_run() {
    let r = extract_text(&fixture("js.pdf"));
    if let Ok(e) = r {
        assert!(!e.text.contains("app.alert"), "{}", e.text);
        assert!(!e.text.contains("RECEIPT-JS-MARKER"), "{}", e.text);
    }
}

#[test]
fn not_a_pdf_is_no_text() {
    assert!(extract_text(b"GIF89a not a pdf at all, but long enough").is_err());
    assert!(extract_text(b"%PDF-1.4\n garbage garbage garbage").is_err());
    let mut big = b"%PDF-1.4\n".to_vec();
    big.resize(5 * 1024 * 1024 + 1, b' ');
    assert!(extract_text(&big).is_err());
}

#[test]
fn over_twenty_thousand_chars_is_cut() {
    let e = extract_text(&fixture("long.pdf")).expect("text");
    assert!(e.cut);
    assert_eq!(e.text.chars().count(), TEXT_MAX_CHARS);
}

#[tokio::test]
async fn the_async_wrapper_answers_the_same() {
    assert!(extract(fixture("invoice-de.pdf")).await.is_ok());
    assert!(extract(fixture("scan.pdf")).await.is_err());
}

// ---------------------------------------------------------------------------------------------
// Crafted PDFs (labels/printing/receipts hunt, 2026-12-25): what `lopdf` itself inflates while
// loading -- object streams and cross-reference streams -- must be charged before it does.
// ---------------------------------------------------------------------------------------------

const INVOICE_TEXT: &str = "Rechnung ElektroWelt Akku-Bohrschrauber 129,00 EUR Summe 129,00 EUR";

/// Raw deflate of `mib` MiB of zeros without compressing them: one MiB's sync-flushed block
/// (it starts with a literal and only looks back one byte, so it can follow anything), repeated,
/// then an empty final block.
fn zeros_deflate(mib: usize) -> Vec<u8> {
    use flate2::{Compress, Compression, FlushCompress};
    let mut c = Compress::new(Compression::fast(), false);
    let mut block = Vec::with_capacity(64 << 10);
    c.compress_vec(&vec![0u8; 1 << 20], &mut block, FlushCompress::Sync)
        .unwrap();
    assert_eq!(c.total_in(), 1 << 20);
    let mut out = Vec::with_capacity(block.len() * mib + 2);
    for _ in 0..mib {
        out.extend_from_slice(&block);
    }
    out.extend_from_slice(&[0x03, 0x00]);
    out
}

/// The same as a zlib stream, checksum and all.
fn zeros_zlib(mib: usize) -> Vec<u8> {
    let n = (mib as u64) << 20;
    let adler = ((n % 65521) << 16 | 1) as u32;
    let mut out = vec![0x78, 0x01];
    out.extend(zeros_deflate(mib));
    out.extend_from_slice(&adler.to_be_bytes());
    out
}

fn zlib(data: &[u8]) -> Vec<u8> {
    use std::io::Write;
    let mut e = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::best());
    e.write_all(data).unwrap();
    e.finish().unwrap()
}

/// A stream object's body: `dict` (without `Length` unless `length` says otherwise), the
/// `stream` keyword followed by `after_keyword`, the data.
fn stream(dict: &str, after_keyword: &str, data: &[u8], length: Option<&str>) -> Vec<u8> {
    let length = length.map_or_else(|| data.len().to_string(), str::to_owned);
    let mut b = format!("<< {dict} /Length {length} >>\nstream{after_keyword}").into_bytes();
    b.extend_from_slice(data);
    b.extend_from_slice(b"\nendstream");
    b
}

/// A one-page PDF whose page says [`INVOICE_TEXT`], with `extra` as objects 6, 7, ... and a
/// classic cross-reference table. `trailer_extra` goes into the trailer; `startxref` overrides
/// where the table is said to be (an object number among `extra`).
fn crafted(extra: &[Vec<u8>], trailer_extra: &str, startxref_at: Option<usize>) -> Vec<u8> {
    let content = format!("BT /F1 12 Tf 72 760 Td ({INVOICE_TEXT}) Tj ET");
    let mut objects: Vec<Vec<u8>> = vec![
        b"<< /Type /Catalog /Pages 2 0 R >>".to_vec(),
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_vec(),
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>".to_vec(),
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>".to_vec(),
        stream("", "\n", content.as_bytes(), None),
    ];
    objects.extend(extra.iter().cloned());
    let mut out = b"%PDF-1.5\n%\xe2\xe3\xcf\xd3\n".to_vec();
    let mut offsets = Vec::new();
    for (i, body) in objects.iter().enumerate() {
        offsets.push(out.len());
        out.extend(format!("{} 0 obj\n", i + 1).into_bytes());
        out.extend_from_slice(body);
        out.extend_from_slice(b"\nendobj\n");
    }
    let xref = out.len();
    out.extend(format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1).into_bytes());
    for o in &offsets {
        out.extend(format!("{o:010} 00000 n \n").into_bytes());
    }
    let start = startxref_at.map_or(xref, |n| offsets[n - 1]);
    out.extend(
        format!(
            "trailer\n<< /Size {} /Root 1 0 R {trailer_extra} >>\nstartxref\n{start}\n%%EOF\n",
            objects.len() + 1
        )
        .into_bytes(),
    );
    out
}

fn refused(r: Result<taldro::receipts::pdf::Extracted, NoText>) -> &'static str {
    match r {
        Err(NoText(why)) => why,
        Ok(e) => panic!("read, not refused: {}", e.text),
    }
}

/// The builder makes a PDF that reads, so every refusal below is the bound's, not the fixture's.
/// The object stream in it is small and its decode fits.
#[test]
fn a_crafted_invoice_reads() {
    let objstm = stream(
        "/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode",
        "\n",
        &zlib(b"9 0 << /Note (inside an object stream) >>"),
        None,
    );
    let e = extract_text(&crafted(&[objstm], "", None)).expect("text");
    assert!(e.text.contains("ElektroWelt"), "{}", e.text);
}

/// An object stream that is raw deflate behind two junk bytes: zlib fails on the header, and
/// `lopdf` retries as raw deflate from the third byte. The old pre-pass counted the failed zlib as
/// zero bytes and let `lopdf` inflate 100 MiB.
/// Mutation (MUST-RUN, memory): drop the raw-deflate retry in `inflate` -> both the pre-pass and
/// the load filter count zero, the document reads, and `refused` panics "read, not refused".
#[test]
fn a_raw_deflate_object_stream_behind_junk_is_charged() {
    let mut data = b"xx".to_vec();
    data.extend(zeros_deflate(100));
    let objstm = stream(
        "/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode",
        "\n",
        &data,
        None,
    );
    let why = refused(extract_text(&crafted(&[objstm], "", None)));
    assert!(why.contains("ceiling"), "{why}");
}

/// An object stream after `stream ` + CRLF (a space before the line break, which `lopdf`
/// accepts) whose `Length` is indirect, so nothing can measure it before `lopdf` resolves it:
/// the load filter charges it before `lopdf` expands it, and refuses. 600 MiB that, unbounded,
/// is the process's peak; bounded, the peak stays near the 50 MiB budget.
/// Mutation (MUST-RUN, memory): `filter: None` in `load` -> `lopdf` inflates 600 MiB, the document
/// reads, and `refused` panics "read, not refused" (the peak assertion would fail next).
#[test]
fn an_object_stream_with_an_indirect_length_is_charged_before_it_is_expanded() {
    let data = zeros_zlib(600);
    let objstm = stream(
        "/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode",
        " \r\n",
        &data,
        Some("7 0 R"),
    );
    let length = data.len().to_string().into_bytes();
    let pdf = crafted(&[objstm, length], "", None);
    assert!(pdf.len() < 4 * 1024 * 1024, "{}", pdf.len());
    let before = peak_rss_kib();
    let why = refused(extract_text(&pdf));
    assert!(why.contains("object stream"), "{why}");
    let grew_mib = (peak_rss_kib().saturating_sub(before)) / 1024;
    assert!(grew_mib < 200, "the peak grew by {grew_mib} MiB");
}

/// The process's peak resident set (`VmHWM`), KiB. nextest runs every test in its own process.
fn peak_rss_kib() -> u64 {
    std::fs::read_to_string("/proc/self/status")
        .ok()
        .and_then(|s| {
            s.lines()
                .find_map(|l| l.strip_prefix("VmHWM:"))
                .and_then(|v| v.trim().trim_end_matches("kB").trim().parse().ok())
        })
        .unwrap_or(0)
}

/// A cross-reference stream is decoded by `lopdf` while it reads the cross-reference chain --
/// before any object, so no load filter sees it. Twice deflated, its first layer is ~100 KiB
/// (what the old pre-pass counted) and its second 100 MiB.
/// Mutation (MUST-RUN, memory): `return Ok(())` at the top of `prescan` -> `lopdf` inflates it, the
/// table is nonsense, and the reason is "not a readable PDF", not the ceiling.
#[test]
fn a_twice_deflated_cross_reference_stream_is_charged() {
    let xref = stream(
        "/Type /XRef /Size 8 /W [1 2 1] /Filter [/FlateDecode /FlateDecode]",
        "\n",
        &zlib(&zeros_zlib(100)),
        None,
    );
    let why = refused(extract_text(&crafted(&[xref], "", Some(6))));
    assert!(why.contains("ceiling"), "{why}");
}

/// A PNG predictor's rows are allocated from `DecodeParms` alone: 100 M columns is 200 MB of
/// rows in `lopdf` for a stream of a few bytes.
/// Mutation: `predictor_rows` returns 0 -> the object stream is expanded and the document reads.
#[test]
fn a_predictor_asking_for_gigantic_rows_is_charged() {
    let objstm = stream(
        "/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode /DecodeParms << /Predictor 12 /Columns 100000000 >>",
        "\n",
        &zlib(b"\x02\x00"),
        None,
    );
    let why = refused(extract_text(&crafted(&[objstm], "", None)));
    assert!(why.contains("ceiling"), "{why}");
}

/// `lopdf` loads an encrypted document by a path that expands object streams without the load
/// filter, so the name is refused before loading, however it is spelled.
/// Mutation: drop the `names_encrypt` check in `prescan` -> the bogus encryption dictionary fails
/// the load and the reason is "not a readable PDF".
#[test]
fn an_encrypt_entry_is_refused_before_loading() {
    let why = refused(extract_text(&crafted(&[], "/Encr#79pt 9 0 R", None)));
    assert_eq!(why, "encrypted");
}

/// The old pre-pass decoded ASCII85 from every `stream` keyword to the end of the file: 10 000
/// keywords before 5 MB of ASCII85 was hours of work. Now nothing is decoded that is not an
/// object `lopdf` could parse.
/// Mutation: none applies to the new pass; run against the old `prescan` it times out here.
#[test]
fn many_stream_keywords_before_ascii85_are_quick() {
    let mut pdf = b"%PDF-1.4\n".to_vec();
    for _ in 0..10_001 {
        pdf.extend_from_slice(b"stream\n");
    }
    pdf.resize(4 * 1024 * 1024, b'!');
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        let _ = tx.send(extract_text(&pdf).is_err());
    });
    let refused = rx
        .recv_timeout(Duration::from_secs(30))
        .expect("answered within 30 s");
    assert!(refused);
}

fn mutate(rng: &mut StdRng, src: &[u8]) -> Vec<u8> {
    let mut b = src.to_vec();
    match rng.random_range(0..5) {
        0 => {
            for _ in 0..rng.random_range(1..20) {
                let i = rng.random_range(0..b.len());
                b[i] = rng.random();
            }
        }
        1 => b.truncate(rng.random_range(5..b.len())),
        2 => {
            let (s, l) = (rng.random_range(0..b.len()), rng.random_range(1..512));
            let e = (s + l).min(b.len());
            let chunk = b[s..e].to_vec();
            let at = rng.random_range(0..b.len());
            b.splice(at..at, chunk);
        }
        3 => {
            let (s, l) = (rng.random_range(0..b.len()), rng.random_range(1..512));
            let e = (s + l).min(b.len());
            b.drain(s..e);
        }
        _ => {
            let text = String::from_utf8_lossy(&b).into_owned();
            if let Some(i) = text.find("/Length ") {
                let end = i
                    + 8
                    + text[i + 8..]
                        .find(|c: char| !c.is_ascii_digit())
                        .unwrap_or(0);
                if end <= b.len() {
                    b.splice(i + 8..end, b"2147483648".iter().copied());
                }
            }
        }
    }
    b
}

fn corpus() -> Vec<Vec<u8>> {
    [
        "invoice-de.pdf",
        "invoice-en.pdf",
        "js.pdf",
        "eleven-pages.pdf",
        "deep.pdf",
    ]
    .iter()
    .map(|n| fixture(n))
    .collect()
}

fn run_mutants(n: usize) {
    let mut rng = StdRng::seed_from_u64(377);
    let corpus = corpus();
    for i in 0..n {
        let src = &corpus[i % corpus.len()];
        let m = mutate(&mut rng, src);
        let started = Instant::now();
        let _ = extract_text(&m); // Ok or NoText; a panic fails the test
        assert!(
            started.elapsed() < Duration::from_secs(5),
            "mutant {i} took {:?}",
            started.elapsed()
        );
    }
}

/// Decided question 17: a seeded mutation test in place of a fuzz target.
#[test]
fn mutants_never_panic() {
    run_mutants(2_000);
}

#[test]
#[ignore = "50 000 mutants, for the adversary"]
fn mutants_never_panic_long() {
    run_mutants(50_000);
}
