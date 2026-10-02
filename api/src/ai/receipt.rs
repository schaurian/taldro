//! Receipt intake (#377): what a provider answers about a receipt, an invoice or an order
//! confirmation, and the one pure function that turns that untrusted text into lines a person
//! can review (`docs/superpowers/specs/2026-10-02-receipt-intake-design.md`, *What the model
//! returns, and what the server makes of it*).
//!
//! Money is read here and nowhere else. The model copies every amount **as printed**; the
//! document's decimal separator is decided from the total and the lines together, because a model
//! converting `1.299,00` to minor units is a silent hundredfold error.
//!
//! R0 (the calibration) adds this module unrouted: `ai_eval --receipts` is its only caller until
//! the contract (P1) lands.

use std::collections::BTreeMap;

use serde::{Deserialize, Deserializer, Serialize};
use time::{Date, Month};
use uuid::Uuid;

use crate::ai::provider::{AiError, Completion, Photo, Usage};
use crate::items::duplicates::DuplicateMatch;
use crate::items::queries::{NAME_MAX, PROPERTY_VALUE_MAX};

/// At most this many lines are offered from one document (spec D3, D12; `INPUTS.max_lines`).
pub const MAX_LINES: usize = 40;
/// The output ceiling of one receipt call: forty lines of seven short fields fit several times.
pub const MAX_TOKENS: u32 = 4096;
/// A shop's name is cut here (the `receipts.shop` column's check).
pub const SHOP_MAX: usize = 120;
/// Pasted text is cut here before it is sent.
pub const TEXT_MAX_CHARS: usize = 20_000;

/// How a photo of a receipt is read on this server, decided by the calibration (Decided
/// question 5). `Header`: the shop, date, currency and total only, for the item it was opened
/// from; `Off`: photos are not read at all.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum ReceiptPhotoMode {
    Lines,
    Header,
    Off,
}

/// Which inputs ship, as the calibration measured them (`ai/eval/results/2026-10-02-receipts.md`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub struct ReceiptInputs {
    pub photo: ReceiptPhotoMode,
    pub pdf: bool,
    pub text: bool,
    pub max_lines: u16,
}

/// R0's verdict (Decided question 5; ai/eval/results/2026-10-02-receipts.md).
pub const INPUTS: ReceiptInputs = ReceiptInputs {
    // Not measured: no photographed receipts (the QL-700 prints were skipped, the roll is 29 mm),
    // so photos do not ship. Rendered images passed the header bar as a diagnostic only.
    photo: ReceiptPhotoMode::Off,
    pdf: true,
    text: true,
    max_lines: MAX_LINES as u16,
};

// ---------------------------------------------------------------------------------------------
// The raw answer.
// ---------------------------------------------------------------------------------------------

/// What a provider is asked to produce: `prompt::receipt_schema()`'s shape. Every field is read
/// leniently, because a local model told only by the prompt answers numbers where strings were
/// asked for and the other way round.
#[derive(Debug, Default, Deserialize)]
pub struct RawReceipt {
    #[serde(default, deserialize_with = "text")]
    pub document: String,
    #[serde(default, deserialize_with = "opt_text")]
    pub shop: Option<String>,
    #[serde(default, deserialize_with = "opt_text")]
    pub purchased_on: Option<String>,
    #[serde(default, deserialize_with = "opt_text")]
    pub currency: Option<String>,
    #[serde(default, deserialize_with = "opt_text")]
    pub total: Option<String>,
    #[serde(default)]
    pub lines: Vec<RawLine>,
    #[serde(default)]
    pub more: bool,
}

#[derive(Debug, Default, Deserialize)]
pub struct RawLine {
    #[serde(default, deserialize_with = "text")]
    pub name: String,
    #[serde(default, deserialize_with = "opt_text")]
    pub brand: Option<String>,
    #[serde(default, deserialize_with = "opt_text")]
    pub model: Option<String>,
    #[serde(default = "one", deserialize_with = "int_or_one")]
    pub quantity: i32,
    #[serde(default, deserialize_with = "opt_text")]
    pub line_total: Option<String>,
    #[serde(default, deserialize_with = "text")]
    pub kind: String,
    #[serde(default, deserialize_with = "opt_int")]
    pub warranty_months: Option<i32>,
}

fn one() -> i32 {
    1
}

/// A string, a number written as its decimal text, or nothing.
fn opt_text<'de, D: Deserializer<'de>>(d: D) -> Result<Option<String>, D::Error> {
    Ok(match serde_json::Value::deserialize(d)? {
        serde_json::Value::String(s) => Some(s),
        serde_json::Value::Number(n) => Some(n.to_string()),
        _ => None,
    })
}

fn text<'de, D: Deserializer<'de>>(d: D) -> Result<String, D::Error> {
    Ok(opt_text(d)?.unwrap_or_default())
}

/// An integer, a whole float, or digits in a string; anything else is nothing.
fn opt_int<'de, D: Deserializer<'de>>(d: D) -> Result<Option<i32>, D::Error> {
    Ok(match serde_json::Value::deserialize(d)? {
        serde_json::Value::Number(n) => n
            .as_i64()
            .or_else(|| n.as_f64().filter(|f| f.fract() == 0.0).map(|f| f as i64))
            .and_then(|v| i32::try_from(v).ok()),
        serde_json::Value::String(s) => s.trim().parse().ok(),
        _ => None,
    })
}

fn int_or_one<'de, D: Deserializer<'de>>(d: D) -> Result<i32, D::Error> {
    Ok(opt_int(d)?.unwrap_or(1))
}

/// What came back, as a receipt answer. An answer that is not the JSON the schema asked for is an
/// upstream failure, billed (the draft's `parse`).
pub fn parse(raw: &str, usage: Usage) -> Result<RawReceipt, AiError> {
    serde_json::from_str(raw).map_err(|e| AiError::Upstream {
        message: format!(
            "the provider's answer is not a receipt ({e}): {}",
            crate::ai::provider::for_the_log(raw)
        ),
        usage: Some(usage),
    })
}

/// The receipt call, as a completion: a photo with the fixed user turn, or a document's text in
/// the user turn.
pub fn request<'a>(
    photo: Option<&'a Photo>,
    user: &'a str,
    timeout: std::time::Duration,
) -> Completion<'a> {
    Completion {
        system: crate::ai::prompt::RECEIPT_SYSTEM,
        user,
        photo,
        schema: crate::ai::prompt::receipt_schema(),
        schema_name: "receipt",
        max_tokens: MAX_TOKENS,
        timeout: Some(timeout),
    }
}

// ---------------------------------------------------------------------------------------------
// The normalised answer.
// ---------------------------------------------------------------------------------------------

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum ReceiptDocument {
    Receipt,
    Order,
    Invoice,
    Other,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum LineKind {
    Item,
    Consumable,
    Food,
    Packaging,
    Service,
    Fee,
    Deposit,
    Voucher,
    Discount,
}

impl LineKind {
    /// The nine words of the schema's enum. A word outside them is a `fee`: never offered.
    pub fn from_word(w: &str) -> LineKind {
        match w.trim().to_lowercase().as_str() {
            "item" => LineKind::Item,
            "consumable" => LineKind::Consumable,
            "food" => LineKind::Food,
            "packaging" => LineKind::Packaging,
            "service" => LineKind::Service,
            "deposit" => LineKind::Deposit,
            "voucher" => LineKind::Voucher,
            "discount" => LineKind::Discount,
            _ => LineKind::Fee,
        }
    }

    /// Offered as an item: a durable thing (ticked) or a consumable (unticked).
    pub fn offered(self) -> bool {
        matches!(self, LineKind::Item | LineKind::Consumable)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum WarrantySource {
    Document,
    Default,
    Manual,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub struct Warranty {
    #[serde(with = "crate::validate::iso_date")]
    pub until: Date,
    pub source: WarrantySource,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct ReceiptHeader {
    pub document: ReceiptDocument,
    pub shop: Option<String>,
    #[serde(with = "crate::validate::iso_date::option")]
    pub purchased_on: Option<Date>,
    pub currency: Option<String>,
    pub total_minor: Option<i64>,
}

/// A line as `normalise` leaves it: [`ReceiptLine`] without what needs the database.
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct NormalLine {
    pub name: String,
    /// `brand` and `model`, when printed.
    pub properties: BTreeMap<String, String>,
    pub quantity: i32,
    pub unit_price_minor: Option<i64>,
    pub line_total_minor: Option<i64>,
    pub kind: LineKind,
    pub offered: bool,
    pub ticked: bool,
    pub warranty: Option<Warranty>,
    /// The term the document states for this line ([`stated_months`]); kept apart from
    /// `warranty`, which also needs a purchase date.
    #[serde(skip)]
    pub stated_months: Option<u32>,
}

/// One line of the review, as the client gets it.
#[derive(Clone, Debug, Serialize)]
pub struct ReceiptLine {
    pub name: String,
    pub properties: BTreeMap<String, String>,
    pub quantity: i32,
    pub unit_price_minor: Option<i64>,
    pub line_total_minor: Option<i64>,
    pub kind: LineKind,
    pub offered: bool,
    pub ticked: bool,
    pub warranty: Option<Warranty>,
    pub duplicate: Option<DuplicateMatch>,
    pub target: bool,
    pub attach_default: bool,
}

impl From<NormalLine> for ReceiptLine {
    fn from(l: NormalLine) -> ReceiptLine {
        ReceiptLine {
            name: l.name,
            properties: l.properties,
            quantity: l.quantity,
            unit_price_minor: l.unit_price_minor,
            line_total_minor: l.line_total_minor,
            kind: l.kind,
            offered: l.offered,
            ticked: l.ticked,
            warranty: l.warranty,
            duplicate: None,
            target: false,
            attach_default: false,
        }
    }
}

#[derive(Clone, Copy, Debug)]
pub struct NormaliseCtx {
    pub today: Date,
    pub default_warranty_months: u8,
    pub max_lines: usize,
    pub header_only: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Normalised {
    pub header: ReceiptHeader,
    pub lines: Vec<NormalLine>,
    pub totals_agree: bool,
    pub more: bool,
}

// ---------------------------------------------------------------------------------------------
// Amounts (Decided question 10, exact).
// ---------------------------------------------------------------------------------------------

/// 2 for every currency but these; an amount is in units of 10^-minor_digits.
pub fn minor_digits(currency: Option<&str>) -> u32 {
    match currency {
        Some("JPY" | "KRW" | "ISK" | "CLP" | "VND") => 0,
        _ => 2,
    }
}

/// The amount without a leading or trailing currency code or symbol and surrounding space.
fn core(s: &str) -> &str {
    s.trim_matches(|c: char| {
        c.is_alphabetic() || c.is_whitespace() || matches!(c, '€' | '£' | '$' | '¥')
    })
}

/// The decimal separator of the document: the one the total and most amounts agree on. An
/// amount votes for `,` or `.` when that character is followed by exactly two digits at its end
/// (after a trailing minus is dropped). The total votes twice. A tie goes to the total's vote,
/// then to `,`.
pub fn decimal_separator(total: Option<&str>, amounts: &[&str]) -> char {
    fn vote(s: &str) -> Option<char> {
        let t = core(s).trim_end_matches('-').trim_end();
        let b = t.as_bytes();
        if b.len() >= 3 && b[b.len() - 1].is_ascii_digit() && b[b.len() - 2].is_ascii_digit() {
            match b[b.len() - 3] {
                b',' => return Some(','),
                b'.' => return Some('.'),
                _ => {}
            }
        }
        None
    }
    let (mut comma, mut dot) = (0u32, 0u32);
    let total_vote = total.and_then(vote);
    for (v, w) in amounts
        .iter()
        .map(|a| (vote(a), 1))
        .chain(total_vote.map(|v| (Some(v), 2)))
    {
        match v {
            Some(',') => comma += w,
            Some('.') => dot += w,
            _ => {}
        }
    }
    if comma > dot {
        ','
    } else if dot > comma {
        '.'
    } else {
        total_vote.unwrap_or(',')
    }
}

/// An amount as printed ("1.299,00", "1'299.00", "1 299,00", "12,5", "-3,00", "3,00-", "€ 12",
/// "12,99 EUR") in minor units. A leading or trailing currency code or symbol goes; a letter left
/// inside ("2 x 3,00") is `None`; spaces and apostrophes go; the separator that is not `sep` is a
/// thousands mark and goes; after `sep` come 1..=minor digits (padded right). A leading or
/// trailing minus negates. Anything else is `None`, never a guess.
pub fn parse_amount(s: &str, sep: char, minor: u32) -> Option<i64> {
    let t = core(s);
    if t.chars().any(char::is_alphabetic) {
        return None;
    }
    let negative = t.starts_with('-') || t.ends_with('-');
    let thousands = if sep == ',' { '.' } else { ',' };
    let kept: String = t
        .chars()
        .filter(|c| c.is_ascii_digit() || *c == sep)
        .filter(|c| *c != thousands)
        .collect();
    let (int, frac) = match kept.split_once(sep) {
        Some((i, f)) => (i, f),
        None => (kept.as_str(), ""),
    };
    if int.is_empty() && frac.is_empty() {
        return None;
    }
    if frac.contains(sep) || frac.len() as u32 > minor || (minor == 0 && !frac.is_empty()) {
        return None;
    }
    let int: i64 = if int.is_empty() { 0 } else { int.parse().ok()? };
    let frac_val: i64 = if frac.is_empty() {
        0
    } else {
        format!("{frac:0<w$}", w = minor as usize).parse().ok()?
    };
    let v = int.checked_mul(10i64.pow(minor))?.checked_add(frac_val)?;
    if v > 99_999_999_999 {
        return None;
    }
    Some(if negative { -v } else { v })
}

/// Unit price = line total / quantity, rounded half to even, in minor units.
pub fn unit_price(line_total: i64, quantity: i32) -> i64 {
    let q = i64::from(quantity.max(1));
    let (d, r) = (line_total / q, line_total % q);
    match (2 * r).cmp(&q) {
        std::cmp::Ordering::Less => d,
        std::cmp::Ordering::Greater => d + 1,
        std::cmp::Ordering::Equal => {
            if d % 2 == 0 {
                d
            } else {
                d + 1
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The number scrub (Decided question 11, exact).
// ---------------------------------------------------------------------------------------------

const LONG_RUN: usize = 12;

/// Removes from a name, brand or model every word that is part of: a run of LONG_RUN or more
/// digits (spaces and dashes between digit groups ignored), a masked card number (two or more of
/// `*`, `X`, `x`, `•` followed by up to four digits, in one word or two), an IBAN (two letters,
/// two digits, then letters/digits, 15 to 34 characters across consecutive words), or an e-mail
/// address. Whitespace is collapsed. The result may be empty.
pub fn scrub(input: &str) -> String {
    let words: Vec<&str> = input.split_whitespace().collect();
    let mut keep = vec![true; words.len()];
    let digits = |w: &str| w.chars().filter(char::is_ascii_digit).count();
    let digit_group = |w: &str| !w.is_empty() && w.chars().all(|c| c.is_ascii_digit() || c == '-');
    let longest_run = |w: &str| {
        w.split(|c: char| !(c.is_ascii_digit() || c == '-'))
            .map(digits)
            .max()
            .unwrap_or(0)
    };
    let mask = |w: &str| {
        w.chars()
            .take_while(|c| matches!(c, '*' | 'X' | 'x' | '•'))
            .count()
            >= 2
            && w.chars()
                .skip_while(|c| matches!(c, '*' | 'X' | 'x' | '•'))
                .all(|c| c.is_ascii_digit())
    };
    let iban_head = |w: &str| {
        let b = w.as_bytes();
        b.len() >= 4
            && b[0].is_ascii_uppercase()
            && b[1].is_ascii_uppercase()
            && b[2].is_ascii_digit()
            && b[3].is_ascii_digit()
            && w.chars().all(|c| c.is_ascii_alphanumeric())
    };
    let mut i = 0;
    while i < words.len() {
        let w = words[i];
        if longest_run(w) >= LONG_RUN
            || mask(w)
            || (w.contains('@') && w[w.find('@').unwrap_or(0)..].contains('.'))
        {
            keep[i] = false;
            if mask(w)
                && i + 1 < words.len()
                && words[i + 1].len() <= 4
                && digit_group(words[i + 1])
            {
                keep[i + 1] = false;
            }
        }
        // Digit groups across words.
        let mut j = i;
        let mut n = 0;
        while j < words.len() && digit_group(words[j]) {
            n += digits(words[j]);
            j += 1;
        }
        if n >= LONG_RUN {
            for k in keep.iter_mut().take(j).skip(i) {
                *k = false;
            }
        }
        // An IBAN across words.
        if iban_head(w) {
            let (mut j, mut len) = (i + 1, w.len());
            while j < words.len()
                && words[j].len() <= 4
                && words[j].chars().all(|c| c.is_ascii_alphanumeric())
            {
                len += words[j].len();
                j += 1;
            }
            if (15..=34).contains(&len) {
                for k in keep.iter_mut().take(j).skip(i) {
                    *k = false;
                }
            }
        }
        i += 1;
    }
    words
        .iter()
        .zip(keep)
        .filter(|(_, k)| *k)
        .map(|(w, _)| *w)
        .collect::<Vec<_>>()
        .join(" ")
}

// ---------------------------------------------------------------------------------------------
// Currency, dates, warranty (Decided question 12).
// ---------------------------------------------------------------------------------------------

/// ISO 4217 from a code or a symbol. `$` (no country) and `kr` (three countries) are asked.
pub fn currency_of(code_or_symbol: &str) -> Option<&'static str> {
    let t = code_or_symbol.trim();
    match t {
        "€" => return Some("EUR"),
        "£" => return Some("GBP"),
        "zł" | "zl" | "Zł" => return Some("PLN"),
        "Kč" | "kč" => return Some("CZK"),
        "Fr." | "SFr." => return Some("CHF"),
        _ => {}
    }
    if t.chars().count() == 3 && t.chars().all(|c| c.is_ascii_alphabetic()) {
        let up = t.to_ascii_uppercase();
        return KNOWN_CODES.iter().copied().find(|c| *c == up);
    }
    None
}

/// The codes a household receipt plausibly carries. A three-letter word outside this list is not
/// a currency (`kr.`, `Stk`, `EAN`), so it is asked rather than invented.
const KNOWN_CODES: &[&str] = &[
    "EUR", "GBP", "USD", "CHF", "PLN", "CZK", "SEK", "DKK", "NOK", "HUF", "RON", "BGN", "ISK",
    "JPY", "KRW", "CNY", "HKD", "SGD", "AUD", "NZD", "CAD", "MXN", "BRL", "CLP", "VND", "INR",
    "TRY", "ZAR", "ILS", "AED", "THB",
];

/// `YYYY-MM-DD`, `DD.MM.YYYY`, `DD.MM.YY`, `DD/MM/YYYY` (European order; `MM/DD/YYYY` is never
/// guessed), inside 1990-01-01 ..= today; otherwise `None` and the review asks.
pub fn parse_date(s: &str, today: Date) -> Option<Date> {
    let s = s.trim();
    let nums: Vec<&str> = s.split(['-', '.', '/']).map(str::trim).collect();
    if nums.len() != 3
        || nums
            .iter()
            .any(|n| n.is_empty() || !n.chars().all(|c| c.is_ascii_digit()))
    {
        return None;
    }
    let (y, m, d) = if nums[0].len() == 4 && s.contains('-') {
        (nums[0], nums[1], nums[2])
    } else if nums[2].len() == 4 || (nums[2].len() == 2 && s.contains('.')) {
        (nums[2], nums[1], nums[0])
    } else {
        return None;
    };
    let mut year: i32 = y.parse().ok()?;
    if y.len() == 2 {
        year += 2000;
    }
    let month = Month::try_from(m.parse::<u8>().ok()?).ok()?;
    let date = Date::from_calendar_date(year, month, d.parse().ok()?).ok()?;
    let earliest = Date::from_calendar_date(1990, Month::January, 1).ok()?;
    (earliest..=today).contains(&date).then_some(date)
}

/// The same calendar date `months` later, the day clamped to the target month's length
/// (`plan::period::add_months`'s rule).
pub fn warranty_end(on: Date, months: u32) -> Date {
    crate::plan::period::add_months(on.midnight().assume_utc(), months).date()
}

/// The term the document states, only for an `item` line and only 1..=120 months.
pub fn stated_months(kind: LineKind, months: Option<i32>) -> Option<u32> {
    match months {
        Some(m) if kind == LineKind::Item && (1..=120).contains(&m) => Some(m as u32),
        _ => None,
    }
}

/// A line's warranty: stated → `document`; else a purchase date and a default above 0 →
/// `default`; else none. Only item lines carry one.
pub fn warranty_for(
    kind: LineKind,
    stated: Option<u32>,
    on: Option<Date>,
    default_months: u8,
) -> Option<Warranty> {
    if kind != LineKind::Item {
        return None;
    }
    let on = on?;
    match stated {
        Some(m) => Some(Warranty {
            until: warranty_end(on, m),
            source: WarrantySource::Document,
        }),
        None if default_months > 0 => Some(Warranty {
            until: warranty_end(on, u32::from(default_months)),
            source: WarrantySource::Default,
        }),
        None => None,
    }
}

fn cut(s: &str, max: usize) -> String {
    s.chars().take(max).collect::<String>().trim().to_owned()
}

fn scrubbed(s: Option<&str>, max: usize) -> Option<String> {
    s.map(|v| cut(&scrub(v), max)).filter(|v| !v.is_empty())
}

fn document_of(w: &str) -> ReceiptDocument {
    match w.trim().to_lowercase().as_str() {
        "receipt" => ReceiptDocument::Receipt,
        "order" => ReceiptDocument::Order,
        "invoice" => ReceiptDocument::Invoice,
        _ => ReceiptDocument::Other,
    }
}

/// Whether the lines add up to the total: Σ non-discount line totals − Σ |discount| against the
/// total, within one minor unit per line. No total: nothing to disagree with.
pub fn totals_agree(lines: &[(LineKind, Option<i64>)], total: Option<i64>) -> bool {
    let Some(total) = total else { return true };
    let sum: i64 = lines
        .iter()
        .filter_map(|(k, t)| {
            t.map(|t| {
                if *k == LineKind::Discount {
                    -t.abs()
                } else {
                    t
                }
            })
        })
        .sum();
    (sum - total).abs() <= lines.len() as i64
}

/// The untrusted answer, made into lines a person reviews. Pure.
pub fn normalise(raw: RawReceipt, ctx: &NormaliseCtx) -> Normalised {
    let currency = raw
        .currency
        .as_deref()
        .and_then(currency_of)
        .map(str::to_owned);
    let minor = minor_digits(currency.as_deref());
    let amounts: Vec<&str> = raw
        .lines
        .iter()
        .filter_map(|l| l.line_total.as_deref())
        .collect();
    // A currency without a minor unit has no decimal separator: whichever mark it prints is a
    // thousands mark ("1,299" yen), so the other one is passed as the separator.
    let sep = if minor == 0 {
        let comma = amounts
            .iter()
            .chain(raw.total.as_deref().iter())
            .any(|a| a.contains(','));
        if comma { '.' } else { ',' }
    } else {
        decimal_separator(raw.total.as_deref(), &amounts)
    };
    let total_minor = raw
        .total
        .as_deref()
        .and_then(|t| parse_amount(t, sep, minor))
        .filter(|t| *t >= 0);
    let purchased_on = raw
        .purchased_on
        .as_deref()
        .and_then(|d| parse_date(d, ctx.today));
    let header = ReceiptHeader {
        document: document_of(&raw.document),
        shop: scrubbed(raw.shop.as_deref(), SHOP_MAX),
        purchased_on,
        currency,
        total_minor,
    };
    if ctx.header_only {
        return Normalised {
            header,
            lines: vec![],
            totals_agree: true,
            more: false,
        };
    }

    let mut parsed: Vec<(LineKind, Option<i64>)> = Vec::new();
    let mut lines: Vec<NormalLine> = Vec::new();
    for l in raw.lines {
        let kind = LineKind::from_word(&l.kind);
        let line_total = l
            .line_total
            .as_deref()
            .and_then(|t| parse_amount(t, sep, minor))
            .filter(|t| *t >= 0 || kind == LineKind::Discount);
        parsed.push((kind, line_total));
        let name = cut(&scrub(&l.name), NAME_MAX);
        if name.is_empty() {
            metrics::counter!("taldro_ai_receipt_lines_dropped_total").increment(1);
            continue;
        }
        let quantity = l.quantity.clamp(1, 999);
        let unit_price_minor = line_total
            .filter(|t| *t >= 0)
            .map(|t| unit_price(t, quantity));
        let mut properties = BTreeMap::new();
        if let Some(b) = scrubbed(l.brand.as_deref(), PROPERTY_VALUE_MAX) {
            properties.insert("brand".to_owned(), b);
        }
        if let Some(m) = scrubbed(l.model.as_deref(), PROPERTY_VALUE_MAX) {
            properties.insert("model".to_owned(), m);
        }
        let stated = stated_months(kind, l.warranty_months);
        // The same article on two lines -- same name, same unit price -- is one row.
        let key = name.to_lowercase();
        if let Some(prev) = lines.iter_mut().find(|p| {
            p.unit_price_minor.is_some()
                && p.unit_price_minor == unit_price_minor
                && p.name.to_lowercase() == key
        }) {
            prev.quantity = (prev.quantity + quantity).min(999);
            prev.line_total_minor = match (prev.line_total_minor, line_total) {
                (Some(a), Some(b)) => Some(a + b),
                _ => None,
            };
            prev.stated_months = prev.stated_months.or(stated);
            prev.warranty = warranty_for(
                prev.kind,
                prev.stated_months,
                purchased_on,
                ctx.default_warranty_months,
            );
            continue;
        }
        lines.push(NormalLine {
            name,
            properties,
            quantity,
            unit_price_minor,
            line_total_minor: line_total,
            kind,
            offered: kind.offered(),
            ticked: kind == LineKind::Item,
            warranty: warranty_for(kind, stated, purchased_on, ctx.default_warranty_months),
            stated_months: stated,
        });
    }
    let agree = totals_agree(&parsed, total_minor);
    let mut more = raw.more;
    if lines.len() > ctx.max_lines {
        lines.truncate(ctx.max_lines);
        more = true;
    }
    Normalised {
        header,
        lines,
        totals_agree: agree,
        more,
    }
}

/// The D5 target (Decided question 6). With `item_id`: the offered line whose duplicate is that
/// item, else the only offered line, is the target -- ticked and attached by default -- and every
/// other line is unticked. Without one, nothing is a target.
pub fn apply_target(lines: &mut [ReceiptLine], item_id: Option<Uuid>) {
    for l in lines.iter_mut() {
        l.target = false;
        l.attach_default = false;
    }
    let Some(item_id) = item_id else { return };
    let by_duplicate = lines
        .iter()
        .position(|l| l.offered && l.duplicate.as_ref().is_some_and(|d| d.item.id == item_id));
    let target = by_duplicate.or_else(|| {
        let offered: Vec<usize> = lines
            .iter()
            .enumerate()
            .filter(|(_, l)| l.offered)
            .map(|(i, _)| i)
            .collect();
        (offered.len() == 1).then(|| offered[0])
    });
    for (i, l) in lines.iter_mut().enumerate() {
        if Some(i) == target {
            l.target = true;
            l.ticked = true;
            l.attach_default = true;
        } else {
            l.ticked = false;
        }
    }
}
