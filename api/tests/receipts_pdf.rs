//! Receipt PDFs (#377): the text layer, bounded (receipt plan, Decided question 16). The fixtures
//! are made by `ai/eval/receipts/gen/receipts.py --fixtures api/tests/fixtures/receipts`.

use std::path::PathBuf;
use std::time::{Duration, Instant};

use rand::rngs::StdRng;
use rand::{RngExt, SeedableRng};
use taldro::receipts::pdf::{TEXT_MAX_CHARS, extract, extract_text};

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
