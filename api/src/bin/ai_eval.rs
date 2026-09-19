//! Measure a model on a set of photographs with known answers.
//!
//! THIS IS MEASUREMENT, NOT TRAINING. Nothing here collects examples, stores anything, or feeds
//! anything back into a model: it runs the shipped draft prompt over a directory of photographs
//! whose right answers somebody wrote down, and reports how often the model got them, what it
//! spent in tokens, and what that costs at the configured price list. The cost per draft this
//! prints is the number the price list waits for.
//!
//!     cargo run --bin ai_eval -- --photos ~/photos/eval
//!
//! Configuration is the API's own `TALDRO_AI_*` environment, so a run measures exactly what a
//! deployment would do. No database: the ledger is not written here, because nothing was served.
//!
//! The photo set is private and lives outside this repository; `ai/eval/README.md` says what one
//! looks like.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

use taldro::ai::draft::normalise;
use taldro::ai::ledger::cost_micro_usd;
use taldro::ai::provider::Photo;
use taldro::config::AiConfig;

#[derive(clap::Parser)]
#[command(
    name = "ai_eval",
    about = "Score the draft prompt over a directory of photographs"
)]
struct Cli {
    /// A directory of `NAME.jpg` / `NAME.png` files, each beside a `NAME.json` ground truth.
    #[arg(long)]
    photos: PathBuf,
    /// Overrides `TALDRO_AI_MODEL`, so one command can sweep several models over one set.
    #[arg(long)]
    model: Option<String>,
    /// Stop after this many photographs. A sweep costs real money; this is the brake.
    #[arg(long)]
    limit: Option<usize>,
}

/// The right answer for one photograph, as somebody wrote it down.
#[derive(serde::Deserialize)]
struct Truth {
    name: String,
    #[serde(default)]
    properties: BTreeMap<String, String>,
}

fn normalise_text(s: &str) -> String {
    s.trim()
        .to_lowercase()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn exact(truth: &str, drafted: &str) -> bool {
    normalise_text(truth) == normalise_text(drafted)
}

/// Bag-of-words F1 between the two names. "Cordless drill" and "drill, cordless" are the same
/// answer to a person and are not the same string, and a report that counted only exact matches
/// would rank a model by its word order.
fn token_f1(truth: &str, drafted: &str) -> f64 {
    let words = |s: &str| -> Vec<String> {
        normalise_text(s)
            .split(|c: char| !c.is_alphanumeric())
            .filter(|w| !w.is_empty())
            .map(str::to_owned)
            .collect()
    };
    let (truth, drafted) = (words(truth), words(drafted));
    if truth.is_empty() || drafted.is_empty() {
        return 0.0;
    }
    let mut remaining = truth.clone();
    let mut hits = 0.0;
    for word in &drafted {
        if let Some(i) = remaining.iter().position(|w| w == word) {
            remaining.remove(i);
            hits += 1.0;
        }
    }
    let precision = hits / drafted.len() as f64;
    let recall = hits / truth.len() as f64;
    if precision + recall == 0.0 {
        return 0.0;
    }
    2.0 * precision * recall / (precision + recall)
}

#[derive(Default, Clone, Copy)]
struct PropertyScore {
    /// Of the keys the truth names, how many the draft has.
    key_recall: f64,
    /// Of the keys both have, how many values agree.
    value_exact: f64,
    /// False when the truth names no property, so the photo is left out of the mean rather than
    /// scoring 100% for having nothing to get wrong.
    counted: bool,
}

/// Scored over the TRUTH's keys, never over the draft's: a model that emits five properties
/// nobody asked for must not outrank one that emits the two that matter.
fn property_score(
    truth: &BTreeMap<String, String>,
    drafted: &BTreeMap<String, String>,
) -> PropertyScore {
    if truth.is_empty() {
        return PropertyScore::default();
    }
    let mut found = 0.0;
    let mut right = 0.0;
    for (key, value) in truth {
        let key = key.trim().to_lowercase();
        if let Some(got) = drafted.get(&key) {
            found += 1.0;
            if exact(value, got) {
                right += 1.0;
            }
        }
    }
    PropertyScore {
        key_recall: found / truth.len() as f64,
        value_exact: if found == 0.0 { 0.0 } else { right / found },
        counted: true,
    }
}

#[derive(Default)]
struct Totals {
    drafted: u32,
    failed: u32,
    name_exact: f64,
    name_f1: f64,
    key_recall: f64,
    value_exact: f64,
    property_photos: f64,
    input_tokens: i64,
    output_tokens: i64,
    cost_micro: Option<i64>,
}

impl Totals {
    fn add(&mut self, input: i64, output: i64, cost: Option<i64>) {
        self.drafted += 1;
        self.input_tokens += input;
        self.output_tokens += output;
        // Unknown for one draft is unknown for the set: a mean over the priced half would be a
        // number nobody could act on and everybody would quote.
        self.cost_micro = match (self.cost_micro, cost) {
            (Some(total), Some(c)) => Some(total + c),
            (None, Some(c)) if self.drafted == 1 => Some(c),
            _ => None,
        };
    }
    fn mean_input(&self) -> f64 {
        self.input_tokens as f64 / self.drafted.max(1) as f64
    }
    fn mean_output(&self) -> f64 {
        self.output_tokens as f64 / self.drafted.max(1) as f64
    }
    fn mean_cost_usd(&self) -> Option<f64> {
        self.cost_micro
            .map(|total| total as f64 / self.drafted.max(1) as f64 / 1e6)
    }
}

fn photo_files(dir: &Path, limit: Option<usize>) -> anyhow::Result<Vec<PathBuf>> {
    let mut files: Vec<PathBuf> = std::fs::read_dir(dir)?
        .filter_map(Result::ok)
        .map(|e| e.path())
        .filter(|p| {
            matches!(
                p.extension()
                    .and_then(|e| e.to_str())
                    .map(str::to_lowercase)
                    .as_deref(),
                Some("jpg") | Some("jpeg") | Some("png")
            )
        })
        .collect();
    files.sort();
    if let Some(n) = limit {
        files.truncate(n);
    }
    Ok(files)
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let _ = dotenvy::dotenv();
    let cli = <Cli as clap::Parser>::parse();
    let mut ai: AiConfig = taldro::config::ai_from_env()?.ok_or_else(|| {
        anyhow::anyhow!("set TALDRO_AI_PROVIDER and the rest of the TALDRO_AI_* block")
    })?;
    if let Some(model) = cli.model {
        ai.model = model;
    }
    let provider = taldro::ai::provider::build(&ai)?;
    let files = photo_files(&cli.photos, cli.limit)?;
    anyhow::ensure!(
        !files.is_empty(),
        "no .jpg or .png files in {}",
        cli.photos.display()
    );

    println!(
        "photo\tname_exact\tname_f1\tkey_recall\tvalue_exact\tinput_tokens\toutput_tokens\tcost_micro_usd\tdrafted_name"
    );
    let mut totals = Totals::default();
    for file in files {
        let stem = file
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or("?")
            .to_owned();
        let truth_path = file.with_extension("json");
        let truth: Truth = match std::fs::read_to_string(&truth_path) {
            Ok(text) => serde_json::from_str(&text)?,
            Err(e) => {
                eprintln!("{stem}: no ground truth beside it ({e}); skipped");
                continue;
            }
        };
        let bytes = std::fs::read(&file)?;
        let probe = taldro::images::decode::probe(&bytes)
            .map_err(|_| anyhow::anyhow!("{stem}: not a JPEG or PNG this API would accept"))?;
        let photo = Photo {
            mime: probe.mime,
            bytes,
        };
        match provider.complete(taldro::ai::draft::request(&photo)).await {
            Ok((text, usage)) => {
                let raw = match taldro::ai::draft::parse(&text, usage) {
                    Ok(r) => r,
                    Err(e) => {
                        eprintln!("{stem}: {e}");
                        totals.failed += 1;
                        continue;
                    }
                };
                let draft = match normalise(raw, &ai.model, ai.generic) {
                    Ok(d) => d,
                    Err(reason) => {
                        eprintln!("{stem}: {reason}");
                        totals.failed += 1;
                        continue;
                    }
                };
                let name_exact = if exact(&truth.name, &draft.name) {
                    1.0
                } else {
                    0.0
                };
                let name_f1 = token_f1(&truth.name, &draft.name);
                let props = property_score(&truth.properties, &draft.properties);
                let cost = cost_micro_usd(usage, &ai);
                println!(
                    "{stem}\t{name_exact:.0}\t{name_f1:.3}\t{:.3}\t{:.3}\t{}\t{}\t{}\t{}",
                    props.key_recall,
                    props.value_exact,
                    usage.input_tokens,
                    usage.output_tokens,
                    cost.map_or("-".to_owned(), |c| c.to_string()),
                    draft.name,
                );
                totals.name_exact += name_exact;
                totals.name_f1 += name_f1;
                if props.counted {
                    totals.key_recall += props.key_recall;
                    totals.value_exact += props.value_exact;
                    totals.property_photos += 1.0;
                }
                totals.add(usage.input_tokens, usage.output_tokens, cost);
            }
            Err(e) => {
                eprintln!("{stem}: the provider failed: {e}");
                totals.failed += 1;
            }
        }
    }

    let n = totals.drafted.max(1) as f64;
    let props = totals.property_photos.max(1.0);
    eprintln!(
        "\n--- {} on {} photographs ---",
        ai.model,
        totals.drafted + totals.failed
    );
    eprintln!("drafted            {}", totals.drafted);
    eprintln!("failed             {}", totals.failed);
    eprintln!("name exact         {:.1}%", 100.0 * totals.name_exact / n);
    eprintln!("name token F1      {:.3}", totals.name_f1 / n);
    eprintln!(
        "property recall    {:.1}% (over {} photographs whose truth names one)",
        100.0 * totals.key_recall / props,
        totals.property_photos
    );
    eprintln!(
        "property value     {:.1}%",
        100.0 * totals.value_exact / props
    );
    eprintln!("mean input tokens  {:.0}", totals.mean_input());
    eprintln!("mean output tokens {:.0}", totals.mean_output());
    match totals.mean_cost_usd() {
        Some(usd) => eprintln!(
            "mean cost / draft  ${usd:.6}  (1000 drafts: ${:.2})",
            usd * 1000.0
        ),
        None => eprintln!(
            "mean cost / draft  unknown: set TALDRO_AI_PRICE_INPUT_PER_MTOK and TALDRO_AI_PRICE_OUTPUT_PER_MTOK"
        ),
    }
    Ok(())
}

// The test helper the unit tests below use.
#[cfg(test)]
fn map(pairs: &[(&str, &str)]) -> BTreeMap<String, String> {
    pairs
        .iter()
        .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Two names for the same thing rarely match character for character, so both figures are
    /// reported: exact, which is the honest hard number, and token F1, which is what tells a
    /// cheap model apart from a wrong one.
    /// Mutation: drop the factor of two from the harmonic mean ->
    /// `assert!((f1 - 0.8).abs() < 1e-9)` fails.
    #[test]
    fn a_name_is_scored_exactly_and_by_its_words() {
        assert!(exact("Cordless Drill", " cordless   drill "));
        assert!(!exact("Cordless drill", "drill"));
        assert!((token_f1("cordless drill", "cordless drill") - 1.0).abs() < 1e-9);
        assert!((token_f1("cordless drill", "drill") - 2.0 / 3.0).abs() < 1e-9);
        // two of three drafted words are right, two of two truth words are found: P=2/3, R=1,
        // F1 = 2 * (2/3) / (2/3 + 1) = 0.8
        let f1 = token_f1("cordless drill", "green cordless drill");
        assert!((f1 - 0.8).abs() < 1e-9, "{f1}");
        assert_eq!(token_f1("", "drill"), 0.0);
    }

    /// Property scoring is over the ground truth, never over the draft: a model that emits five
    /// properties nobody asked for must not score better than one that emits the two that matter.
    /// Mutation: divide by the draft's key count -> the recall assertion fails.
    #[test]
    fn properties_are_scored_against_the_truth_not_against_the_draft() {
        let truth = map(&[("brand", "Bosch"), ("colour", "green")]);
        let drafted = map(&[("brand", "bosch"), ("size", "18V"), ("weight", "1.2 kg")]);
        let score = property_score(&truth, &drafted);
        assert!(
            (score.key_recall - 0.5).abs() < 1e-9,
            "one of two keys found"
        );
        assert!(
            (score.value_exact - 1.0).abs() < 1e-9,
            "and its value matches, case aside"
        );
        let none = property_score(&truth, &map(&[]));
        assert_eq!(none.key_recall, 0.0);
        assert_eq!(none.value_exact, 0.0, "no key found is no value right");
        // A photo whose truth names no property scores neither way rather than scoring 100%.
        assert!(!property_score(&map(&[]), &drafted).counted);
    }

    /// The cost the report quotes is the ledger's arithmetic, not a second copy of it: one
    /// function, so a number in the docs and a number in `ai_usage` can never disagree.
    /// Mutation: compute the mean over the wrong denominator -> the assertion fails.
    #[test]
    fn the_means_are_over_the_drafts_that_succeeded() {
        let mut totals = Totals::default();
        totals.add(1000, 100, Some(3000));
        totals.add(2000, 200, Some(6000));
        totals.failed += 1;
        assert_eq!(totals.drafted, 2);
        assert!((totals.mean_input() - 1500.0).abs() < 1e-9);
        assert!((totals.mean_output() - 150.0).abs() < 1e-9);
        assert!((totals.mean_cost_usd().unwrap() - 0.0045).abs() < 1e-9);
    }
}
