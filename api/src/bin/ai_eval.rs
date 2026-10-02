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

use std::collections::HashSet;
use std::time::{Duration, Instant};

use taldro::ai::bulk::{self, BoxUnits, Detected, RawBulk};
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
    /// Bulk intake mode: score the bulk prompt against this manifest (`ai/eval/bulk/manifest.json`)
    /// instead of the single-draft set. `--photos` is then the directory the manifest's files are in.
    #[arg(long)]
    bulk: Option<PathBuf>,
    /// The bulk cap: at most this many detections are kept per photograph.
    #[arg(long, default_value_t = taldro::ai::bulk::MAX_DETECTIONS)]
    cap: u16,
    /// How the provider's boxes are read. The other reading is scored too and reported beside it.
    #[arg(long, default_value = "thousandths")]
    units: Units,
    /// Bulk mode: keep every raw answer here as `<file>.json`, and replay one instead of calling
    /// the provider when it is already there. A second scoring of the same answers -- the other
    /// box reading, a fixed truth -- then costs nothing.
    #[arg(long)]
    answers: Option<PathBuf>,
    /// Bulk mode: the local embedding model (multilingual-e5-small, as `scripts/
    /// fetch-embedding-model.sh` lays it out) the lenient score's name match reads.
    #[arg(long)]
    e5: Option<PathBuf>,
    /// The cosine at or above which two names are the same thing in the lenient score. The default
    /// is the calibrated one; see `--calibrate-names`.
    #[arg(long, default_value_t = NAME_COSINE_MIN)]
    name_threshold: f64,
    /// Calibrate the name threshold on the TRUTH alone, then exit: the positives are the synonym
    /// pairs in this file (`ai/eval/bulk/name-pairs.json`), the negatives every pair of different
    /// truth rows in one photograph of `--bulk`. No provider is called.
    #[arg(long)]
    calibrate_names: Option<PathBuf>,
}

/// One provider answer as it came back, kept so a run can be scored again without a call.
#[derive(serde::Serialize, serde::Deserialize)]
struct SavedAnswer {
    text: String,
    input_tokens: i64,
    output_tokens: i64,
    latency_ms: u128,
}

#[derive(Clone, Copy, Debug, clap::ValueEnum)]
enum Units {
    Thousandths,
    Pixels,
}

impl Units {
    fn box_units(self) -> BoxUnits {
        match self {
            Units::Thousandths => BoxUnits::Thousandths,
            Units::Pixels => BoxUnits::Pixels,
        }
    }
    fn other(self) -> Units {
        match self {
            Units::Thousandths => Units::Pixels,
            Units::Pixels => Units::Thousandths,
        }
    }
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
    if let Some(pairs) = &cli.calibrate_names {
        let manifest = cli
            .bulk
            .as_deref()
            .ok_or_else(|| anyhow::anyhow!("--calibrate-names needs --bulk <manifest>"))?;
        return calibrate_names(&cli, manifest, pairs);
    }
    let mut ai: AiConfig = taldro::config::ai_from_env()?.ok_or_else(|| {
        anyhow::anyhow!("set TALDRO_AI_PROVIDER and the rest of the TALDRO_AI_* block")
    })?;
    if let Some(model) = &cli.model {
        ai.model = model.clone();
    }
    let provider = taldro::ai::provider::build(&ai)?;
    if let Some(manifest) = &cli.bulk {
        return run_bulk(&cli, manifest, &ai, provider.as_ref()).await;
    }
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

// ---------------------------------------------------------------------------------------------
// Bulk intake (issue #376): one photograph, several things, each with a box.
// ---------------------------------------------------------------------------------------------

/// The calibration set: `ai/eval/bulk/manifest.json`.
#[derive(serde::Deserialize)]
struct Manifest {
    photos: Vec<ManifestPhoto>,
}

#[derive(serde::Deserialize)]
struct ManifestPhoto {
    file: String,
    /// `None` is "not yet written": the photo is skipped and the summary says so.
    things: Option<Vec<TruthThing>>,
}

/// One thing a careful person would catalogue, and where it is in the photo as displayed, in
/// thousandths.
#[derive(serde::Deserialize, Clone)]
struct TruthThing {
    name: String,
    #[serde(default = "one")]
    quantity: i32,
    #[serde(rename = "box")]
    box_: [u16; 4],
}

fn one() -> i32 {
    1
}

/// The two thresholds a draft must clear to be the truth's thing: its name and its place.
const MATCH_NAME_F1: f64 = 0.5;
const MATCH_IOU: f64 = 0.3;
/// A crop "contains" its thing when it covers this much of the truth's box.
const CROP_CONTAINS: f64 = 0.9;
/// What the bulk route gives one provider call.
const BULK_CALL_TIMEOUT: Duration = Duration::from_secs(60);

fn area(b: [u16; 4]) -> f64 {
    f64::from(b[2].saturating_sub(b[0])) * f64::from(b[3].saturating_sub(b[1]))
}

fn intersection(a: [u16; 4], b: [u16; 4]) -> f64 {
    let w = f64::from(a[2].min(b[2])) - f64::from(a[0].max(b[0]));
    let h = f64::from(a[3].min(b[3])) - f64::from(a[1].max(b[1]));
    if w <= 0.0 || h <= 0.0 { 0.0 } else { w * h }
}

fn iou(a: [u16; 4], b: [u16; 4]) -> f64 {
    let i = intersection(a, b);
    let u = area(a) + area(b) - i;
    if u <= 0.0 { 0.0 } else { i / u }
}

/// One-to-one, greedy by IoU: every (truth, draft) pair with name token F1 >= 0.5 and IoU >= 0.3,
/// best IoU first; each truth and each draft used once.
fn match_rows(truth: &[TruthThing], drafted: &[Detected]) -> Vec<(usize, usize, f64)> {
    match_with(truth, drafted, MATCH_NAME_F1)
}

/// The same matching on boxes alone. A DIAGNOSTIC, never the gate: it tells a model that found
/// the thing and named it differently from one that did not find it.
fn box_only_matches(truth: &[TruthThing], drafted: &[Detected]) -> usize {
    match_with(truth, drafted, f64::NEG_INFINITY).len()
}

fn match_with(
    truth: &[TruthThing],
    drafted: &[Detected],
    name_f1_min: f64,
) -> Vec<(usize, usize, f64)> {
    let mut pairs = Vec::new();
    for (t, tt) in truth.iter().enumerate() {
        for (d, dd) in drafted.iter().enumerate() {
            let Some(b) = dd.bbox else { continue };
            let iou = iou(tt.box_, b);
            if iou >= MATCH_IOU && token_f1(&tt.name, &dd.draft.name, None) >= name_f1_min {
                pairs.push((t, d, iou));
            }
        }
    }
    pairs.sort_by(|a, b| b.2.total_cmp(&a.2));
    let (mut ut, mut ud, mut out) = (HashSet::new(), HashSet::new(), Vec::new());
    for (t, d, iou) in pairs {
        if ut.insert(t) && ud.insert(d) {
            out.push((t, d, iou));
        }
    }
    out
}

/// One photograph, scored.
#[derive(Debug, Default, Clone, PartialEq)]
struct PhotoScore {
    truth: usize,
    drafted: usize,
    matches: usize,
    /// `min(|truth|, cap)`: a dense shelf that drafts `cap` right things scores full recall
    /// (Decided question 10).
    recall_denominator: usize,
    quantity_exact: usize,
    iou_sum: f64,
    crop_contains: usize,
}

impl PhotoScore {
    fn recall(&self) -> f64 {
        if self.recall_denominator == 0 {
            1.0
        } else {
            (self.matches as f64 / self.recall_denominator as f64).min(1.0)
        }
    }
    /// `None` when nothing was drafted for a photo with things in it: undefined, and left out of
    /// precision (its recall is 0). Nothing drafted for nothing is 1/1.
    fn precision(&self) -> Option<f64> {
        match (self.drafted, self.truth) {
            (0, 0) => Some(1.0),
            (0, _) => None,
            (d, _) => Some(self.matches as f64 / d as f64),
        }
    }
}

/// Score one photograph's drafts against its truth. `sent` is the size of the image the provider
/// saw, for the crop rectangle.
fn score_photo(
    truth: &[TruthThing],
    drafted: &[Detected],
    cap: u16,
    sent: (u32, u32),
) -> PhotoScore {
    let matches = match_rows(truth, drafted);
    let mut s = PhotoScore {
        truth: truth.len(),
        drafted: drafted.len(),
        matches: matches.len(),
        recall_denominator: truth.len().min(usize::from(cap)),
        ..PhotoScore::default()
    };
    for (t, d, iou) in matches {
        s.iou_sum += iou;
        if truth[t].quantity == drafted[d].quantity {
            s.quantity_exact += 1;
        }
        let Some(b) = drafted[d].bbox else { continue };
        if let Some((x, y, w, h)) = bulk::crop_rect(b, sent.0, sent.1) {
            let th = |px: u32, side: u32| -> u16 {
                (u64::from(px) * 1000 / u64::from(side.max(1))) as u16
            };
            let crop = [
                th(x, sent.0),
                th(y, sent.1),
                th(x + w, sent.0),
                th(y + h, sent.1),
            ];
            let tb = truth[t].box_;
            if area(tb) > 0.0 && intersection(crop, tb) / area(tb) >= CROP_CONTAINS {
                s.crop_contains += 1;
            }
        }
    }
    s
}

#[derive(Default)]
struct BulkTotals {
    photos: usize,
    failed: usize,
    skipped: Vec<String>,
    matches: usize,
    recall_denominator: usize,
    precision_matches: usize,
    precision_drafted: usize,
    drafted: usize,
    quantity_exact: usize,
    iou_sum: f64,
    crop_contains: usize,
    over_cap: usize,
    over_cap_honest: usize,
    other_matches: usize,
    box_only_matches: usize,
    other_iou_sum: f64,
    latencies_ms: Vec<u128>,
    input_tokens: i64,
    output_tokens: i64,
    cost_micro: i64,
    cost_known: bool,
}

impl BulkTotals {
    fn add(&mut self, s: &PhotoScore) {
        self.photos += 1;
        self.matches += s.matches;
        self.recall_denominator += s.recall_denominator;
        self.drafted += s.drafted;
        if s.precision().is_some() {
            if s.drafted == 0 {
                // Nothing drafted for nothing: 1/1.
                self.precision_matches += 1;
                self.precision_drafted += 1;
            } else {
                self.precision_matches += s.matches;
                self.precision_drafted += s.drafted;
            }
        }
        self.quantity_exact += s.quantity_exact;
        self.iou_sum += s.iou_sum;
        self.crop_contains += s.crop_contains;
    }
    fn recall(&self) -> f64 {
        self.matches as f64 / self.recall_denominator.max(1) as f64
    }
    fn precision(&self) -> f64 {
        self.precision_matches as f64 / self.precision_drafted.max(1) as f64
    }
}

fn percentile(sorted: &[u128], p: f64) -> u128 {
    if sorted.is_empty() {
        return 0;
    }
    let rank = ((p * sorted.len() as f64).ceil() as usize).clamp(1, sorted.len());
    sorted[rank - 1]
}

async fn run_bulk(
    cli: &Cli,
    manifest: &Path,
    ai: &AiConfig,
    provider: &dyn taldro::ai::provider::AiProvider,
) -> anyhow::Result<()> {
    let manifest: Manifest = serde_json::from_str(&std::fs::read_to_string(manifest)?)?;
    let cap = cli.cap;
    let units = cli.units;
    let user = taldro::ai::prompt::bulk_user(cap, &[]);
    let names = NameMatcher::load(cli, cli.name_threshold)?;
    let same = |t: &str, d: &str| names.same(t, d);
    let mut totals = BulkTotals {
        cost_known: true,
        ..BulkTotals::default()
    };
    let mut lenient = LenientTotals::default();
    println!(
        "photo\ttruth\tdrafted\tlenient_recall\tlenient_precision\tunit_recall\tmatches\trecall\tprecision\tquantity_exact\tmean_iou\tcrop_contains\tother_unit_matches\tother_unit_mean_iou\tmore\tlatency_ms\tinput_tokens\toutput_tokens\tcost_micro_usd"
    );
    let mut done = 0usize;
    for entry in &manifest.photos {
        let Some(truth) = &entry.things else {
            totals.skipped.push(entry.file.clone());
            continue;
        };
        if cli.limit.is_some_and(|n| done >= n) {
            break;
        }
        done += 1;
        let path = cli.photos.join(&entry.file);
        let bytes = match std::fs::read(&path) {
            Ok(b) => b,
            Err(e) => {
                eprintln!("{}: not readable ({e}); skipped", entry.file);
                totals.skipped.push(entry.file.clone());
                continue;
            }
        };
        let probe = taldro::images::decode::probe(&bytes).map_err(|_| {
            anyhow::anyhow!("{}: not a JPEG or PNG this API would accept", entry.file)
        })?;
        let sent = bulk::prepare(&bytes, &probe)
            .map_err(|e| anyhow::anyhow!("{}: prepare failed: {e:?}", entry.file))?;
        let photo = Photo {
            mime: "image/jpeg",
            bytes: sent.jpeg,
        };
        let saved = cli
            .answers
            .as_ref()
            .map(|dir| dir.join(format!("{}.json", entry.file)));
        let replay: Option<SavedAnswer> = saved
            .as_ref()
            .and_then(|p| std::fs::read_to_string(p).ok())
            .and_then(|t| serde_json::from_str(&t).ok());
        let (text, usage, latency) = if let Some(a) = replay {
            let usage = taldro::ai::provider::Usage {
                input_tokens: a.input_tokens,
                output_tokens: a.output_tokens,
            };
            (a.text, usage, a.latency_ms)
        } else {
            let started = Instant::now();
            let answer = provider
                .complete(bulk::request(&photo, &user, BULK_CALL_TIMEOUT))
                .await;
            let latency = started.elapsed().as_millis();
            let (text, usage) = match answer {
                Ok(pair) => pair,
                Err(e) => {
                    eprintln!(
                        "{}: the provider failed after {latency} ms: {e}",
                        entry.file
                    );
                    totals.failed += 1;
                    continue;
                }
            };
            if let Some(p) = &saved {
                std::fs::create_dir_all(p.parent().expect("a directory"))?;
                let keep = SavedAnswer {
                    text: text.clone(),
                    input_tokens: usage.input_tokens,
                    output_tokens: usage.output_tokens,
                    latency_ms: latency,
                };
                std::fs::write(p, serde_json::to_string(&keep)?)?;
            }
            (text, usage, latency)
        };
        totals.latencies_ms.push(latency);
        totals.input_tokens += usage.input_tokens;
        totals.output_tokens += usage.output_tokens;
        let cost = cost_micro_usd(usage, ai);
        match cost {
            Some(c) => totals.cost_micro += c,
            None => totals.cost_known = false,
        }
        let read = |u: Units| -> anyhow::Result<bulk::Normalised> {
            let raw: RawBulk = serde_json::from_str(&text)?;
            Ok(bulk::normalise(
                raw,
                cap,
                u.box_units(),
                (sent.width, sent.height),
                &ai.model,
                ai.generic,
            ))
        };
        let (norm, other) = match (read(units), read(units.other())) {
            (Ok(a), Ok(b)) => (a, b),
            (Err(e), _) | (_, Err(e)) => {
                eprintln!(
                    "{}: the answer is not a bulk answer ({e}): {}",
                    entry.file,
                    text.chars().take(300).collect::<String>()
                );
                totals.failed += 1;
                continue;
            }
        };
        let score = score_photo(truth, &norm.detections, cap, (sent.width, sent.height));
        let other_score = score_photo(truth, &other.detections, cap, (sent.width, sent.height));
        totals.add(&score);
        let len = score_lenient(truth, &norm.detections, cap, &same);
        lenient.add(&len);
        totals.other_matches += other_score.matches;
        totals.box_only_matches += box_only_matches(truth, &norm.detections);
        totals.other_iou_sum += other_score.iou_sum;
        if truth.len() > usize::from(cap) {
            totals.over_cap += 1;
            totals.over_cap_honest += usize::from(norm.more);
        }
        let mean = |sum: f64, n: usize| if n == 0 { 0.0 } else { sum / n as f64 };
        println!(
            "{}\t{}\t{}\t{:.3}\t{}\t{:.3}\t{}\t{:.3}\t{}\t{}\t{:.3}\t{}\t{}\t{:.3}\t{}\t{}\t{}\t{}\t{}",
            entry.file,
            score.truth,
            score.drafted,
            len.recall(),
            len.precision()
                .map_or("-".to_owned(), |p| format!("{p:.3}")),
            len.units_hit as f64 / len.units_total.max(1) as f64,
            score.matches,
            score.recall(),
            score
                .precision()
                .map_or("-".to_owned(), |p| format!("{p:.3}")),
            score.quantity_exact,
            mean(score.iou_sum, score.matches),
            score.crop_contains,
            other_score.matches,
            mean(other_score.iou_sum, other_score.matches),
            norm.more,
            latency,
            usage.input_tokens,
            usage.output_tokens,
            cost.map_or("-".to_owned(), |c| c.to_string()),
        );
        // What the ladder reads: the misses and the false positives of the LENIENT score, by name
        // and box.
        let (mt, md) = (&len.truth_hit, &len.drafts_hit);
        for (i, d) in norm.detections.iter().enumerate() {
            if !md.contains(&i) {
                eprintln!(
                    "{}\tFALSE\t{}\tx{}\t{:?}",
                    entry.file, d.draft.name, d.quantity, d.bbox
                );
            }
        }
        for (i, t) in truth.iter().enumerate() {
            if !mt.contains(&i) {
                eprintln!(
                    "{}\tMISS\t{}\tx{}\t{:?}",
                    entry.file, t.name, t.quantity, t.box_
                );
            }
        }
    }

    let mut lat = totals.latencies_ms.clone();
    lat.sort_unstable();
    let answered = totals.latencies_ms.len();
    eprintln!(
        "\n--- bulk: {} at cap {cap}, boxes read as {units:?}, {} photographs scored ---",
        ai.model, totals.photos
    );
    eprintln!("failed             {}", totals.failed);
    eprintln!(
        "skipped            {} ({})",
        totals.skipped.len(),
        totals.skipped.join(", ")
    );
    eprintln!(
        "LENIENT recall     {:.3}  ({} of {})  -- the gate",
        lenient.recall(),
        lenient.truth_hit,
        lenient.recall_denominator
    );
    eprintln!(
        "LENIENT precision  {:.3}  ({} of {} drafted rows, a split group counted once)",
        lenient.precision(),
        lenient.drafts_hit,
        lenient.drafted_rows
    );
    eprintln!(
        "unit recall        {:.3}  ({} of {} things, min(drafted, true) per match; diagnostic)",
        lenient.units_hit as f64 / lenient.units_total.max(1) as f64,
        lenient.units_hit,
        lenient.units_total
    );
    eprintln!(
        "name threshold     cosine >= {:.3} (multilingual-e5-small), or folded word F1 >= {MATCH_NAME_F1}",
        names.threshold
    );
    eprintln!(
        "micro recall       {:.3}  ({} of {})  -- strict, as in the plan",
        totals.recall(),
        totals.matches,
        totals.recall_denominator
    );
    eprintln!(
        "micro precision    {:.3}  ({} of {})",
        totals.precision(),
        totals.precision_matches,
        totals.precision_drafted
    );
    let m = totals.matches.max(1) as f64;
    eprintln!(
        "quantity exact     {:.3}  (over matches)",
        totals.quantity_exact as f64 / m
    );
    eprintln!(
        "mean IoU           {:.3}  (over matches)",
        totals.iou_sum / m
    );
    eprintln!(
        "crop contains      {:.3}  (over matches)",
        totals.crop_contains as f64 / m
    );
    eprintln!(
        "other unit ({:?})  {} matches, mean IoU {:.3}",
        units.other(),
        totals.other_matches,
        totals.other_iou_sum / totals.other_matches.max(1) as f64
    );
    eprintln!(
        "boxes alone        recall {:.3}, precision {:.3}  (diagnostic: IoU only, names ignored)",
        totals.box_only_matches as f64 / totals.recall_denominator.max(1) as f64,
        totals.box_only_matches as f64 / totals.drafted.max(1) as f64
    );
    eprintln!(
        "more honest        {} of {} photographs with more than {cap} things",
        totals.over_cap_honest, totals.over_cap
    );
    eprintln!(
        "latency p50 / p95  {} ms / {} ms",
        percentile(&lat, 0.5),
        percentile(&lat, 0.95)
    );
    eprintln!(
        "tokens / photo     {:.0} in, {:.0} out",
        totals.input_tokens as f64 / answered.max(1) as f64,
        totals.output_tokens as f64 / answered.max(1) as f64
    );
    if totals.cost_known {
        let usd = totals.cost_micro as f64 / 1e6;
        eprintln!(
            "cost               ${usd:.4} total, ${:.5} / photo, ${:.5} / detection",
            usd / answered.max(1) as f64,
            usd / totals.drafted.max(1) as f64
        );
    } else {
        eprintln!(
            "cost               unknown: set TALDRO_AI_PRICE_INPUT_PER_MTOK and TALDRO_AI_PRICE_OUTPUT_PER_MTOK"
        );
    }
    Ok(())
}

// ---------------------------------------------------------------------------------------------
// The lenient score (coordinator ruling on B0, 2026-10-02). The strict score above stays the
// plan's and is reported beside it; the gate reads this one.
//
// * Names: case and the English plural are folded word by word ("Teaspoons" = "teaspoon"), and two
//   names are the same thing when their folded word F1 is >= 0.5 OR their multilingual-e5-small
//   cosine is >= the calibrated threshold (`NAME_COSINE_MIN`, from `--calibrate-names` on the
//   truth alone). Boxes still have to overlap: IoU >= 0.3, as the plan defines.
// * Quantity (decision 8): identical things are ONE row with a count. A row is a hit when the
//   thing is right; its count adds `min(drafted, true)` units to the unit recall. A group the
//   model split into single rows (or single truth rows it drafted as one group) is ONE hit when
//   the split rows lie inside the group's box and their union overlaps it by IoU >= 0.3; the split
//   rows count as ONE drafted row for precision.
// ---------------------------------------------------------------------------------------------

/// Calibrated 2026-10-02 by `--calibrate-names` (ai/eval/results/2026-10-01-bulk.md): the lowest
/// cosine that at most 2% of the different-thing pairs in the truth reach.
const NAME_COSINE_MIN: f64 = 0.91;
/// A split row belongs to a group when this much of its own box lies inside the group's box.
const INSIDE_GROUP: f64 = 0.5;
/// The share of different-thing pairs the threshold may let through.
const NEGATIVE_PASS_RATE: f64 = 0.02;

/// One word with its case and English plural folded away. Both sides go through the same rule,
/// so a crude stem is enough: "knives" and "knife" are both "knif", "boxes" and "box" "box".
fn fold_word(w: &str) -> String {
    let mut w = w.to_lowercase();
    if w.len() > 4 && w.ends_with("ies") {
        w.truncate(w.len() - 3);
        w.push('y');
    } else if w.len() > 3 && w.ends_with("ves") {
        w.truncate(w.len() - 3);
        w.push('f');
    } else if w.len() > 3 && w.ends_with("es") {
        w.truncate(w.len() - 2);
    } else if w.len() > 2 && w.ends_with('s') && !w.ends_with("ss") {
        w.pop();
    }
    if w.ends_with("fe") {
        w.pop();
    }
    if w.len() > 3 && w.ends_with('e') {
        w.pop();
    }
    w
}

/// Bag-of-words F1 over folded words.
fn folded_f1(truth: &str, drafted: &str) -> f64 {
    let fold = |s: &str| words(s).iter().map(|w| fold_word(w)).collect::<Vec<_>>();
    let (truth, drafted) = (fold(truth), fold(drafted));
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
    if hits == 0.0 {
        return 0.0;
    }
    let (p, r) = (hits / drafted.len() as f64, hits / truth.len() as f64);
    2.0 * p * r / (p + r)
}

fn cosine(a: &[f32], b: &[f32]) -> f64 {
    let (mut ab, mut aa, mut bb) = (0.0f64, 0.0f64, 0.0f64);
    for (x, y) in a.iter().zip(b) {
        ab += f64::from(*x) * f64::from(*y);
        aa += f64::from(*x) * f64::from(*x);
        bb += f64::from(*y) * f64::from(*y);
    }
    if aa == 0.0 || bb == 0.0 {
        0.0
    } else {
        ab / (aa.sqrt() * bb.sqrt())
    }
}

/// The name half of the lenient match: folded words, or the local embedding model.
struct NameMatcher {
    embedder: taldro::ai::embed::bert::BertEmbedder,
    cache: std::cell::RefCell<std::collections::HashMap<String, Vec<f32>>>,
    threshold: f64,
}

impl NameMatcher {
    fn load(cli: &Cli, threshold: f64) -> anyhow::Result<NameMatcher> {
        let dir = cli.e5.as_deref().ok_or_else(|| {
            anyhow::anyhow!("the lenient score needs --e5 <multilingual-e5-small dir>")
        })?;
        Ok(NameMatcher {
            embedder: taldro::ai::embed::bert::BertEmbedder::load(dir)?,
            cache: Default::default(),
            threshold,
        })
    }

    /// Both names as e5 queries: a symmetric comparison of two short labels.
    fn vector(&self, name: &str) -> Vec<f32> {
        use taldro::ai::embed::Embedder;
        let key = name.trim().to_lowercase();
        if let Some(v) = self.cache.borrow().get(&key) {
            return v.clone();
        }
        let v = self
            .embedder
            .embed_query(&taldro::ai::embed::query_text(&key))
            .expect("the embedder runs");
        self.cache.borrow_mut().insert(key, v.clone());
        v
    }

    fn similarity(&self, a: &str, b: &str) -> f64 {
        cosine(&self.vector(a), &self.vector(b))
    }

    fn same(&self, truth: &str, drafted: &str) -> bool {
        folded_f1(truth, drafted) >= MATCH_NAME_F1
            || self.similarity(truth, drafted) >= self.threshold
    }
}

fn union(boxes: &[[u16; 4]]) -> [u16; 4] {
    let mut u = boxes[0];
    for b in &boxes[1..] {
        u = [
            u[0].min(b[0]),
            u[1].min(b[1]),
            u[2].max(b[2]),
            u[3].max(b[3]),
        ];
    }
    u
}

/// How much of `inner`'s own area lies inside `outer`.
fn inside(inner: [u16; 4], outer: [u16; 4]) -> f64 {
    let a = area(inner);
    if a <= 0.0 {
        0.0
    } else {
        intersection(inner, outer) / a
    }
}

#[derive(Debug, Default)]
struct LenientScore {
    truth: usize,
    recall_denominator: usize,
    /// Truth rows found.
    truth_hits: usize,
    /// Drafted rows that are a real thing, a split group counted once.
    draft_hits: usize,
    /// Drafted rows, a split group counted once.
    drafted_rows: usize,
    units_hit: i64,
    units_total: i64,
    truth_hit: HashSet<usize>,
    drafts_hit: HashSet<usize>,
}

impl LenientScore {
    fn recall(&self) -> f64 {
        if self.recall_denominator == 0 {
            1.0
        } else {
            (self.truth_hits as f64 / self.recall_denominator as f64).min(1.0)
        }
    }
    fn precision(&self) -> Option<f64> {
        match (self.drafted_rows, self.truth) {
            (0, 0) => Some(1.0),
            (0, _) => None,
            (d, _) => Some(self.draft_hits as f64 / d as f64),
        }
    }
}

fn score_lenient(
    truth: &[TruthThing],
    drafted: &[Detected],
    cap: u16,
    same: &dyn Fn(&str, &str) -> bool,
) -> LenientScore {
    let mut s = LenientScore {
        truth: truth.len(),
        recall_denominator: truth.len().min(usize::from(cap)),
        drafted_rows: drafted.len(),
        units_total: truth.iter().map(|t| i64::from(t.quantity)).sum(),
        ..LenientScore::default()
    };
    // Groups first where a count says so (decision 8), then one to one, then any group left.
    group_truth(&mut s, truth, drafted, same, true);
    group_drafts(&mut s, truth, drafted, same, true);
    // One to one, best IoU first.
    let mut pairs = Vec::new();
    for (t, tt) in truth.iter().enumerate() {
        for (d, dd) in drafted.iter().enumerate() {
            let Some(b) = dd.bbox else { continue };
            let iou = iou(tt.box_, b);
            if iou >= MATCH_IOU && same(&tt.name, &dd.draft.name) {
                pairs.push((t, d, iou));
            }
        }
    }
    pairs.sort_by(|a, b| b.2.total_cmp(&a.2));
    for (t, d, _) in pairs {
        if !s.truth_hit.contains(&t) && !s.drafts_hit.contains(&d) {
            s.truth_hit.insert(t);
            s.drafts_hit.insert(d);
            s.truth_hits += 1;
            s.draft_hits += 1;
            s.units_hit += i64::from(truth[t].quantity.min(drafted[d].quantity));
        }
    }
    group_truth(&mut s, truth, drafted, same, false);
    group_drafts(&mut s, truth, drafted, same, false);
    s
}

/// A truth group the model drafted as several rows: one hit, the rows counted once. With
/// `counted_only`, only truth rows with a quantity above one.
fn group_truth(
    s: &mut LenientScore,
    truth: &[TruthThing],
    drafted: &[Detected],
    same: &dyn Fn(&str, &str) -> bool,
    counted_only: bool,
) {
    for (t, tt) in truth.iter().enumerate() {
        if s.truth_hit.contains(&t) || (counted_only && tt.quantity < 2) {
            continue;
        }
        let parts: Vec<usize> = (0..drafted.len())
            .filter(|d| !s.drafts_hit.contains(d))
            .filter(|&d| {
                drafted[d]
                    .bbox
                    .is_some_and(|b| inside(b, tt.box_) >= INSIDE_GROUP)
                    && same(&tt.name, &drafted[d].draft.name)
            })
            .collect();
        if parts.len() < 2 {
            continue;
        }
        let boxes: Vec<[u16; 4]> = parts.iter().filter_map(|&d| drafted[d].bbox).collect();
        if iou(union(&boxes), tt.box_) < MATCH_IOU {
            continue;
        }
        let q: i64 = parts.iter().map(|&d| i64::from(drafted[d].quantity)).sum();
        s.truth_hit.insert(t);
        s.drafts_hit.extend(parts.iter().copied());
        s.truth_hits += 1;
        s.draft_hits += 1;
        s.drafted_rows -= parts.len() - 1;
        s.units_hit += q.min(i64::from(tt.quantity));
    }
}

/// Single truth rows the model drafted as one group: every row found, one drafted row. With
/// `counted_only`, only drafted rows with a quantity above one.
fn group_drafts(
    s: &mut LenientScore,
    truth: &[TruthThing],
    drafted: &[Detected],
    same: &dyn Fn(&str, &str) -> bool,
    counted_only: bool,
) {
    for (d, dd) in drafted.iter().enumerate() {
        let Some(db) = dd.bbox else { continue };
        if s.drafts_hit.contains(&d) || (counted_only && dd.quantity < 2) {
            continue;
        }
        let parts: Vec<usize> = (0..truth.len())
            .filter(|t| !s.truth_hit.contains(t))
            .filter(|&t| {
                inside(truth[t].box_, db) >= INSIDE_GROUP && same(&truth[t].name, &dd.draft.name)
            })
            .collect();
        if parts.len() < 2 {
            continue;
        }
        let boxes: Vec<[u16; 4]> = parts.iter().map(|&t| truth[t].box_).collect();
        if iou(union(&boxes), db) < MATCH_IOU {
            continue;
        }
        let q: i64 = parts.iter().map(|&t| i64::from(truth[t].quantity)).sum();
        s.truth_hit.extend(parts.iter().copied());
        s.drafts_hit.insert(d);
        s.truth_hits += parts.len();
        s.draft_hits += 1;
        s.units_hit += q.min(i64::from(dd.quantity));
    }
}

#[derive(Default)]
struct LenientTotals {
    truth_hit: usize,
    recall_denominator: usize,
    drafts_hit: usize,
    drafted_rows: usize,
    units_hit: i64,
    units_total: i64,
}

impl LenientTotals {
    fn add(&mut self, s: &LenientScore) {
        self.truth_hit += s.truth_hits.min(s.recall_denominator);
        self.recall_denominator += s.recall_denominator;
        if s.precision().is_some() {
            if s.drafted_rows == 0 {
                self.drafts_hit += 1;
                self.drafted_rows += 1;
            } else {
                self.drafts_hit += s.draft_hits;
                self.drafted_rows += s.drafted_rows;
            }
        }
        self.units_hit += s.units_hit;
        self.units_total += s.units_total;
    }
    fn recall(&self) -> f64 {
        self.truth_hit as f64 / self.recall_denominator.max(1) as f64
    }
    fn precision(&self) -> f64 {
        self.drafts_hit as f64 / self.drafted_rows.max(1) as f64
    }
}

/// `--calibrate-names`: the name threshold, from the truth alone. Positives: hand-written synonym
/// pairs for names in the truth (`name-pairs.json`). Negatives: every pair of DIFFERENT truth rows
/// in one photograph -- the confusion that matters, because only things in the same photograph
/// can share a box. The threshold is the lowest cosine (in steps of 0.005) that at most
/// `NEGATIVE_PASS_RATE` of the negatives reach.
fn calibrate_names(cli: &Cli, manifest: &Path, pairs: &Path) -> anyhow::Result<()> {
    #[derive(serde::Deserialize)]
    struct Pairs {
        positives: Vec<[String; 2]>,
    }
    let manifest: Manifest = serde_json::from_str(&std::fs::read_to_string(manifest)?)?;
    let pairs: Pairs = serde_json::from_str(&std::fs::read_to_string(pairs)?)?;
    let names = NameMatcher::load(cli, NAME_COSINE_MIN)?;
    let mut negatives = Vec::new();
    for photo in &manifest.photos {
        let Some(things) = &photo.things else {
            continue;
        };
        let mut distinct: Vec<String> = things
            .iter()
            .map(|t| t.name.trim().to_lowercase())
            .collect();
        distinct.sort();
        distinct.dedup();
        for i in 0..distinct.len() {
            for j in i + 1..distinct.len() {
                negatives.push((distinct[i].clone(), distinct[j].clone()));
            }
        }
    }
    let neg: Vec<f64> = negatives
        .iter()
        .map(|(a, b)| names.similarity(a, b))
        .collect();
    let pos: Vec<f64> = pairs
        .positives
        .iter()
        .map(|[a, b]| names.similarity(a, b))
        .collect();
    let rate =
        |v: &[f64], th: f64| v.iter().filter(|&&c| c >= th).count() as f64 / v.len().max(1) as f64;
    let mut threshold = 1.0;
    let mut step = 1000;
    while step >= 500 {
        let th = f64::from(step) / 1000.0;
        if rate(&neg, th) > NEGATIVE_PASS_RATE {
            break;
        }
        threshold = th;
        step -= 5;
    }
    let words_neg = negatives
        .iter()
        .filter(|(a, b)| folded_f1(a, b) >= MATCH_NAME_F1)
        .count();
    let words_pos = pairs
        .positives
        .iter()
        .filter(|[a, b]| folded_f1(a, b) >= MATCH_NAME_F1)
        .count();
    eprintln!("negatives (different things, same photo): {}", neg.len());
    eprintln!("positives (synonyms of truth names):      {}", pos.len());
    for th in [0.80, 0.85, 0.88, 0.90, 0.92, 0.95] {
        eprintln!(
            "cosine >= {th:.2}: negatives through {:.3}, positives found {:.3}",
            rate(&neg, th),
            rate(&pos, th)
        );
    }
    eprintln!("folded words alone: negatives through {words_neg}, positives found {words_pos}");
    let both = pairs
        .positives
        .iter()
        .filter(|[a, b]| folded_f1(a, b) >= MATCH_NAME_F1 || names.similarity(a, b) >= threshold)
        .count();
    eprintln!(
        "CALIBRATED threshold {threshold:.3}: negatives through {:.3}, positives found by words or cosine {both} of {}",
        rate(&neg, threshold),
        pos.len()
    );
    let mut worst: Vec<(f64, &(String, String))> =
        neg.iter().copied().zip(negatives.iter()).collect();
    worst.sort_by(|a, b| b.0.total_cmp(&a.0));
    for (c, (a, b)) in worst.iter().take(8) {
        eprintln!("  closest different things: {c:.3}  {a} / {b}");
    }
    let mut missed: Vec<(f64, &[String; 2])> =
        pos.iter().copied().zip(pairs.positives.iter()).collect();
    missed.sort_by(|a, b| a.0.total_cmp(&b.0));
    for (c, [a, b]) in missed.iter().take(8) {
        eprintln!("  farthest synonyms:        {c:.3}  {a} / {b}");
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
    fn thing(name: &str, b: [u16; 4]) -> TruthThing {
        TruthThing {
            name: name.to_owned(),
            quantity: 1,
            box_: b,
        }
    }

    /// Drafts built the way the route builds them: through `bulk::normalise`.
    fn drafts(rows: &[(&str, [u16; 4])]) -> Vec<Detected> {
        let raw: RawBulk = serde_json::from_value(serde_json::json!({
            "detections": rows.iter().map(|(n, b)| serde_json::json!({"name": n, "bbox": b})).collect::<Vec<_>>(),
        }))
        .unwrap();
        bulk::normalise(raw, 99, BoxUnits::Thousandths, (1000, 1000), "m", false).detections
    }

    /// MB4: one truth row matches at most one draft.
    /// Mutation: allow a truth row to match twice (drop `ut.insert(t) &&`) -> 2 matches.
    #[test]
    fn two_drafts_of_one_thing_count_once() {
        let truth = [thing("Mug", [100, 100, 300, 300])];
        let d = drafts(&[
            ("Mug", [100, 100, 300, 300]),
            ("Coffee mug", [110, 110, 300, 300]),
        ]);
        let s = score_photo(&truth, &d, 12, (1000, 1000));
        assert_eq!(s.matches, 1);
        assert!((s.precision().unwrap() - 0.5).abs() < 1e-9);
        assert!((s.recall() - 1.0).abs() < 1e-9);
    }

    /// The right name in the wrong place is not the thing, and the right place with the wrong
    /// name is not either. Mutation: drop the IoU threshold -> the IoU 0.2 draft matches.
    #[test]
    fn a_box_without_iou_is_no_match() {
        let truth = [thing("Mug", [0, 0, 100, 100])];
        // 100x100 against 500x100 sharing the first 100: IoU exactly 0.2.
        assert!((iou([0, 0, 100, 100], [0, 0, 500, 100]) - 0.2).abs() < 1e-9);
        let s = score_photo(
            &truth,
            &drafts(&[("Mug", [0, 0, 500, 100])]),
            12,
            (1000, 1000),
        );
        assert_eq!(s.matches, 0);
        assert_eq!(s.precision(), Some(0.0));
        // IoU 1/3 is over the line.
        assert_eq!(
            match_rows(&truth, &drafts(&[("Mug", [50, 0, 150, 100])])).len(),
            1
        );
        assert!(match_rows(&truth, &drafts(&[("Hammer", [0, 0, 100, 100])])).is_empty());
        // Names ignored, the box is enough: the diagnostic and only the diagnostic.
        assert_eq!(
            box_only_matches(&truth, &drafts(&[("Hammer", [0, 0, 100, 100])])),
            1
        );
    }

    /// Decided question 10: recall's denominator is `min(|truth|, cap)`.
    /// Mutation: divide by `|truth|` -> 12/20.
    #[test]
    fn recall_is_over_the_cap() {
        let truth: Vec<TruthThing> = (0..20u16)
            .map(|i| thing(&format!("Jar {i}"), [i * 50, 0, i * 50 + 40, 100]))
            .collect();
        let rows: Vec<(String, [u16; 4])> = (0..12u16)
            .map(|i| (format!("Jar {i}"), [i * 50, 0, i * 50 + 40, 100]))
            .collect();
        let rows: Vec<(&str, [u16; 4])> = rows.iter().map(|(n, b)| (n.as_str(), *b)).collect();
        let s = score_photo(&truth, &drafts(&rows), 12, (1000, 1000));
        assert_eq!(s.matches, 12);
        assert!((s.recall() - 1.0).abs() < 1e-9, "{}", s.recall());
        assert_eq!(s.precision(), Some(1.0));
        let mut t = BulkTotals::default();
        t.add(&s);
        assert!((t.recall() - 1.0).abs() < 1e-9);
    }

    #[test]
    fn percentiles_are_nearest_rank() {
        let v: Vec<u128> = (1..=20).collect();
        assert_eq!(percentile(&v, 0.5), 10);
        assert_eq!(percentile(&v, 0.95), 19);
        assert_eq!(percentile(&[], 0.5), 0);
    }
    #[test]
    fn plurals_and_case_fold() {
        for (a, b) in [
            ("Teaspoons", "teaspoon"),
            ("knives", "Knife"),
            ("boxes", "box"),
            ("glasses", "glass"),
            ("spices", "spice"),
            ("batteries", "battery"),
        ] {
            assert_eq!(fold_word(a), fold_word(b), "{a} / {b}");
        }
        assert_ne!(fold_word("glass"), fold_word("gas"));
        assert!((folded_f1("Teaspoon", "teaspoons") - 1.0).abs() < 1e-9);
        // The strict score does not fold: the lenient one is the change.
        assert_eq!(token_f1("Teaspoon", "teaspoons", None), 0.0);
    }

    fn by_words(t: &str, d: &str) -> bool {
        folded_f1(t, d) >= MATCH_NAME_F1
    }

    fn row(name: &str, quantity: i32, b: [u16; 4]) -> TruthThing {
        TruthThing {
            name: name.to_owned(),
            quantity,
            box_: b,
        }
    }

    /// Decision 8: one row with its count. Right thing, right count: one hit, all its units.
    /// Mutation: units from the truth's quantity alone -> 8 of 8 for a draft of 5.
    #[test]
    fn a_group_is_one_hit_and_its_count_is_units() {
        let truth = [row("Jar", 8, [0, 0, 800, 100])];
        let raw: RawBulk = serde_json::from_value(serde_json::json!({
            "detections": [{"name": "jars", "quantity": 5, "bbox": [0, 0, 790, 100]}]
        }))
        .unwrap();
        let d =
            bulk::normalise(raw, 12, BoxUnits::Thousandths, (1000, 1000), "m", false).detections;
        let s = score_lenient(&truth, &d, 12, &by_words);
        assert_eq!((s.truth_hits, s.draft_hits, s.drafted_rows), (1, 1, 1));
        assert_eq!((s.units_hit, s.units_total), (5, 8));
        assert_eq!(s.precision(), Some(1.0));
    }

    /// A group the model split into single rows is ONE hit, and the split rows are ONE drafted row.
    /// Mutation: drop `s.drafted_rows -= parts.len() - 1` -> precision 1/4.
    #[test]
    fn a_split_group_is_one_hit_and_one_drafted_row() {
        let truth = [
            row("Jar", 4, [0, 0, 400, 100]),
            row("Hammer", 1, [500, 500, 900, 900]),
        ];
        let rows: Vec<(&str, [u16; 4])> = vec![
            ("glass jar", [0, 0, 100, 100]),
            ("glass jar", [100, 0, 200, 100]),
            ("glass jar", [200, 0, 300, 100]),
            ("glass jar", [300, 0, 400, 100]),
        ];
        let s = score_lenient(&truth, &drafts(&rows), 12, &by_words);
        assert_eq!((s.truth_hits, s.draft_hits, s.drafted_rows), (1, 1, 1));
        assert_eq!(s.units_hit, 4);
        assert!((s.recall() - 0.5).abs() < 1e-9);
        // And the other way round: single truth rows drafted as one group.
        let truth = [
            row("Jar", 1, [0, 0, 100, 100]),
            row("Jar", 1, [100, 0, 200, 100]),
        ];
        let raw: RawBulk = serde_json::from_value(serde_json::json!({
            "detections": [{"name": "jars", "quantity": 2, "bbox": [0, 0, 200, 100]}]
        }))
        .unwrap();
        let d =
            bulk::normalise(raw, 12, BoxUnits::Thousandths, (1000, 1000), "m", false).detections;
        let s = score_lenient(&truth, &d, 12, &by_words);
        assert_eq!((s.truth_hits, s.draft_hits, s.drafted_rows), (2, 1, 1));
    }

    /// A name the words miss is still the thing when the names mean the same; the box still has to
    /// overlap. Mutation: ignore `same` in pass 1 -> the hammer matches the mug's box.
    #[test]
    fn a_synonym_matches_only_in_its_box() {
        let truth = [
            row("Spanners", 6, [0, 0, 100, 100]),
            row("Mug", 1, [500, 500, 600, 600]),
        ];
        let synonyms = |t: &str, d: &str| by_words(t, d) || (t == "Spanners" && d == "wrench set");
        let d = drafts(&[
            ("wrench set", [0, 0, 100, 100]),
            ("hammer", [500, 500, 600, 600]),
        ]);
        let s = score_lenient(&truth, &d, 12, &synonyms);
        assert_eq!((s.truth_hits, s.draft_hits), (1, 1));
        let s = score_lenient(
            &truth,
            &drafts(&[("wrench set", [500, 500, 600, 600])]),
            12,
            &synonyms,
        );
        assert_eq!(s.truth_hits, 0);
    }
}
