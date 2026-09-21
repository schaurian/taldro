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

use taldro::ai::draft::{BRAND_KEY, normalise};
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

impl Truth {
    /// The brand the truth names, if it names one: the `brand` property, key case aside.
    fn brand(&self) -> Option<&str> {
        brand_of(&self.properties)
    }
}

/// The `brand` property of a set of properties, key case aside, and only when it says something.
fn brand_of(properties: &BTreeMap<String, String>) -> Option<&str> {
    properties
        .iter()
        .find(|(k, _)| k.trim().eq_ignore_ascii_case(BRAND_KEY))
        .map(|(_, v)| v.as_str())
        .filter(|v| !v.trim().is_empty())
}

fn normalise_text(s: &str) -> String {
    s.trim()
        .to_lowercase()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

/// Two values that say the same thing, case and spacing aside. Property values are compared this
/// way; names are compared by their words, see [`same_name`].
fn exact(truth: &str, drafted: &str) -> bool {
    normalise_text(truth) == normalise_text(drafted)
}

/// The words of a name, lowercase, split at anything that is not a letter or a digit: "Black &
/// Decker" and "BLACK+DECKER" are the same two words.
fn words(s: &str) -> Vec<String> {
    normalise_text(s)
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| !w.is_empty())
        .map(str::to_owned)
        .collect()
}

/// Both names with the truth's brand taken out, word by word.
///
/// Owner ruling (#185, 2026-09-21): a draft puts the brand in the name when it helps tell things
/// apart, and the ground truth keeps a generic name with the brand as a property. Both are right,
/// so the name metrics ignore the brand: "Bosch cordless drill" against "Cordless drill" with
/// brand Bosch is the same name. The brand is the TRUTH's, and only whole words of it go, case
/// aside -- a draft that names the wrong maker keeps that maker in its name and loses for it, and
/// "Boschmann" is not "Bosch". A truth whose name is nothing but its brand is compared as written,
/// because stripping it would leave nothing to compare.
fn without_brand(truth: &str, drafted: &str, brand: Option<&str>) -> (Vec<String>, Vec<String>) {
    let (truth, drafted) = (words(truth), words(drafted));
    let brand = brand.map(words).unwrap_or_default();
    if brand.is_empty() {
        return (truth, drafted);
    }
    let strip = |name: &[String]| -> Vec<String> {
        name.iter()
            .filter(|w| !brand.contains(w))
            .cloned()
            .collect()
    };
    let stripped = strip(&truth);
    if stripped.is_empty() {
        return (truth, drafted);
    }
    (stripped, strip(&drafted))
}

/// The same name, word for word and in order, the truth's brand aside.
fn same_name(truth: &str, drafted: &str, brand: Option<&str>) -> bool {
    let (truth, drafted) = without_brand(truth, drafted, brand);
    truth == drafted
}

/// Bag-of-words F1 between the two names, the truth's brand aside. "Cordless drill" and "drill,
/// cordless" are the same answer to a person and are not the same string, and a report that
/// counted only exact matches would rank a model by its word order.
fn token_f1(truth: &str, drafted: &str, brand: Option<&str>) -> f64 {
    let (truth, drafted) = without_brand(truth, drafted, brand);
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

/// The brand, scored on its own: the one property the owner ruled on (#185).
#[derive(Debug, Default, Clone, Copy, PartialEq)]
struct BrandScore {
    /// The draft's brand is the truth's, word for word and case aside -- or neither has one.
    right: bool,
    /// The truth names a brand, so this photo counts towards "brand exact".
    counted: bool,
}

impl BrandScore {
    /// A draft that names a brand where the truth names none. The ground truth is unreviewed, so
    /// this is "a brand the truth does not have", which is not always an invented one.
    fn unexpected(&self) -> bool {
        !self.counted && !self.right
    }
}

/// Exact match of the `brand` property. A brand that is there but wrong is as wrong as a missing
/// one: a person who trusts it files the thing under somebody else's name.
fn brand_score(truth: Option<&str>, drafted: Option<&str>) -> BrandScore {
    BrandScore {
        right: match (truth, drafted) {
            (Some(t), Some(d)) => words(t) == words(d),
            (None, None) => true,
            _ => false,
        },
        counted: truth.is_some(),
    }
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
    /// Photos whose truth names a brand, and of those, how many drafts named the same one.
    brand_photos: u32,
    brand_right: u32,
    /// Photos whose truth names no brand, and of those, how many drafts named one anyway.
    no_brand_photos: u32,
    brand_unexpected: u32,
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
    fn add_brand(&mut self, score: BrandScore) {
        if score.counted {
            self.brand_photos += 1;
            self.brand_right += u32::from(score.right);
        } else {
            self.no_brand_photos += 1;
            self.brand_unexpected += u32::from(score.unexpected());
        }
    }
    /// Over the photos whose truth names a brand, never over all of them: a set of unbranded
    /// things would otherwise score a model 100% for leaving the brand out.
    fn brand_exact(&self) -> f64 {
        f64::from(self.brand_right) / f64::from(self.brand_photos.max(1))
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
        "photo\tname_exact\tname_f1\tkey_recall\tvalue_exact\tbrand\tinput_tokens\toutput_tokens\tcost_micro_usd\tdrafted_name\tdrafted_brand"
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
                let brand = truth.brand();
                let name_exact = if same_name(&truth.name, &draft.name, brand) {
                    1.0
                } else {
                    0.0
                };
                let name_f1 = token_f1(&truth.name, &draft.name, brand);
                let props = property_score(&truth.properties, &draft.properties);
                let drafted_brand = brand_of(&draft.properties);
                let brand_hit = brand_score(brand, drafted_brand);
                let cost = cost_micro_usd(usage, &ai);
                println!(
                    "{stem}\t{name_exact:.0}\t{name_f1:.3}\t{:.3}\t{:.3}\t{}\t{}\t{}\t{}\t{}\t{}",
                    props.key_recall,
                    props.value_exact,
                    u8::from(brand_hit.right),
                    usage.input_tokens,
                    usage.output_tokens,
                    cost.map_or("-".to_owned(), |c| c.to_string()),
                    draft.name,
                    drafted_brand.unwrap_or("-"),
                );
                totals.name_exact += name_exact;
                totals.name_f1 += name_f1;
                totals.add_brand(brand_hit);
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
    eprintln!(
        "brand exact        {:.1}% (over {} photographs whose truth names one)",
        100.0 * totals.brand_exact(),
        totals.brand_photos
    );
    eprintln!(
        "brand, truth none  {} of {} drafts name a brand the truth does not",
        totals.brand_unexpected, totals.no_brand_photos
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
        assert!(same_name("Cordless Drill", " cordless   drill ", None));
        assert!(!same_name("Cordless drill", "drill", None));
        assert!(
            !same_name("Cordless drill", "drill cordless", None),
            "exact is in order"
        );
        assert!(exact("Cordless Drill", " cordless   drill "));
        assert!((token_f1("cordless drill", "cordless drill", None) - 1.0).abs() < 1e-9);
        assert!((token_f1("cordless drill", "drill", None) - 2.0 / 3.0).abs() < 1e-9);
        // two of three drafted words are right, two of two truth words are found: P=2/3, R=1,
        // F1 = 2 * (2/3) / (2/3 + 1) = 0.8
        let f1 = token_f1("cordless drill", "green cordless drill", None);
        assert!((f1 - 0.8).abs() < 1e-9, "{f1}");
        assert_eq!(token_f1("", "drill", None), 0.0);
    }

    /// Owner ruling (#185, 2026-09-21): the brand in a drafted name is the convention, not a
    /// mistake, so a name that differs from the truth only by the truth's brand is the same name
    /// -- exactly, and by every word. Only the TRUTH's brand is taken out, only as whole words,
    /// case aside: a draft that names the wrong maker keeps it and pays for it.
    /// **MUST-RUN mutation:** stop taking the brand out of the DRAFTED name (return `drafted`
    /// unstripped from `without_brand`) -> `same_name("Cordless drill", "Bosch cordless drill",
    /// Some("Bosch"))` is false and the first assertion fails.
    /// Mutation: strip by substring (`brand.iter().any(|b| w.contains(b.as_str()))`) instead of
    /// whole words -> "Boschmann" is stripped and the whole-word assertion fails.
    #[test]
    fn a_name_that_differs_only_by_its_brand_scores_as_exact() {
        let bosch = Some("Bosch");
        assert!(
            same_name("Cordless drill", "Bosch cordless drill", bosch),
            "the brand in front is the owner's convention"
        );
        assert!(
            (token_f1("Cordless drill", "Bosch cordless drill", bosch) - 1.0).abs() < 1e-9,
            "and it costs no word either"
        );
        assert!(
            same_name("Cordless drill", "BOSCH Cordless Drill", bosch),
            "case aside"
        );
        assert!(
            same_name("Jigsaw", "Black+Decker jigsaw", Some("Black & Decker")),
            "a brand of two words is two words, whatever joins them"
        );
        // The same name without the ruling is not exact: this is what the ruling changed.
        assert!(!same_name("Cordless drill", "Bosch cordless drill", None));
        // Only whole words of the truth's brand, and only the truth's brand.
        assert!(
            !same_name("Cordless drill", "Boschmann cordless drill", bosch),
            "Boschmann is not Bosch"
        );
        assert!(
            !same_name("Cordless drill", "Makita cordless drill", bosch),
            "a wrong maker in the name is a wrong name"
        );
        let f1 = token_f1("Cordless drill", "Makita cordless drill", bosch);
        assert!(
            (f1 - 0.8).abs() < 1e-9,
            "Makita is one wrong word of three: {f1}"
        );
        // A ground truth that carries the brand in its own name scores the same both ways.
        assert!(same_name("Lego bricks", "Bricks", Some("Lego")));
        assert!(same_name("Lego bricks", "LEGO bricks", Some("Lego")));
        // A truth that is nothing but its brand is compared as written.
        assert!(same_name("Lego", "Lego", Some("Lego")));
        assert!((token_f1("Lego", "Lego", Some("Lego")) - 1.0).abs() < 1e-9);
    }

    /// The `brand` column: exact match of the `brand` property, case and joining characters
    /// aside. A wrong brand is wrong, a missing one is wrong, and a brand where the truth names
    /// none is counted apart -- the ground truth is unreviewed, so it may be the truth that
    /// missed a printed logo.
    /// **MUST-RUN mutation:** score presence instead of value (`(Some(_), Some(_)) => true`) ->
    /// Makita for Bosch is scored right and the wrong-brand assertion fails.
    /// Mutation: divide `brand_exact` by every photo instead of the branded ones -> the mean
    /// reads 1/4, not 1/2, and its assertion fails.
    #[test]
    fn a_wrong_brand_is_scored_wrong() {
        let right = brand_score(Some("Black & Decker"), Some("BLACK+DECKER"));
        assert!(right.right && right.counted);
        let wrong = brand_score(Some("Bosch"), Some("Makita"));
        assert!(!wrong.right, "a wrong brand is scored wrong");
        assert!(wrong.counted);
        let missing = brand_score(Some("Bosch"), None);
        assert!(!missing.right, "a missing brand is scored wrong");
        let neither = brand_score(None, None);
        assert!(neither.right && !neither.counted && !neither.unexpected());
        let unexpected = brand_score(None, Some("Bosch"));
        assert!(!unexpected.counted && unexpected.unexpected());

        let mut totals = Totals::default();
        for score in [right, wrong, neither, unexpected] {
            totals.add_brand(score);
        }
        assert_eq!((totals.brand_right, totals.brand_photos), (1, 2));
        assert!((totals.brand_exact() - 0.5).abs() < 1e-9);
        assert_eq!((totals.brand_unexpected, totals.no_brand_photos), (1, 2));

        // The truth's brand is read under its key whatever the key's case, and an empty one is
        // no brand at all.
        assert_eq!(brand_of(&map(&[("Brand", "Bosch")])), Some("Bosch"));
        assert_eq!(brand_of(&map(&[("brand", " ")])), None);
        assert_eq!(brand_of(&map(&[("colour", "green")])), None);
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
