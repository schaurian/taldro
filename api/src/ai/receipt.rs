//! Receipt intake (#377): what a provider answers about a receipt, an invoice or an order
//! confirmation, and the one pure function that turns that untrusted text into lines a person
//! can review (`docs/superpowers/specs/2026-10-02-receipt-intake-design.md`, *What the model
//! returns, and what the server makes of it*).
//!
//! Money is read here and nowhere else. The model copies every amount **as printed**; the
//! document's decimal separator is decided from the total and the lines together, because a model
//! converting `1.299,00` to minor units is a silent hundredfold error.
//!
//! R0 (the calibration) added the pure half; P1 published the route; P2 implements it.

use std::collections::BTreeMap;

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Deserializer, Serialize};
use time::{Date, Month};
use uuid::Uuid;

use crate::AppState;
use crate::ai::ledger::{self, Kind};
use crate::ai::provider::{AiError, Completion, Photo, Usage};
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::duplicates::{DuplicateMatch, DuplicateProbe};
use crate::items::queries::{NAME_MAX, PROPERTY_VALUE_MAX};

/// At most this many lines are offered from one document (spec D3, D12; `INPUTS.max_lines`).
pub const MAX_LINES: usize = 40;
/// The output ceiling of one receipt call: forty lines of seven short fields fit several times.
pub const MAX_TOKENS: u32 = 4096;
/// A shop's name is cut here (the `receipts.shop` column's check).
pub const SHOP_MAX: usize = 120;
/// Pasted text longer than this is refused (422 on `source.text`); a PDF's text is cut here.
pub const TEXT_MAX_CHARS: usize = 20_000;

/// How a photo of a receipt is read on this server, decided by the calibration (Decided
/// question 5). `Header`: the shop, date, currency and total only, for the item it was opened
/// from; `Off`: photos are not read at all.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum ReceiptPhotoMode {
    Lines,
    Header,
    Off,
}

/// Which inputs ship, as the calibration measured them (`ai/eval/results/2026-10-02-receipts.md`).
/// A client offers exactly these and nothing else; a source that does not ship is a 422 on
/// `source`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, utoipa::ToSchema)]
pub struct ReceiptInputs {
    /// `lines`: a photo is read line by line. `header`: only the shop, date, currency and total,
    /// and only from an item (`item_id` required). `off`: photos are not read.
    pub photo: ReceiptPhotoMode,
    /// Whether a PDF with a text layer is read.
    pub pdf: bool,
    /// Whether pasted text (an order confirmation) is read.
    pub text: bool,
    /// At most this many lines come back from one document; more set `more`.
    pub max_lines: u16,
}

impl ReceiptInputs {
    /// Whether any input is read at all; `GET /server` says `receipts: false` otherwise.
    pub const fn ships_something(self) -> bool {
        !matches!(self.photo, ReceiptPhotoMode::Off) || self.pdf || self.text
    }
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
    #[serde(default, deserialize_with = "lines")]
    pub lines: Vec<RawLine>,
    #[serde(default, deserialize_with = "flag")]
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

/// The lines, however they came: `null` or anything but a list is none, a line written as a
/// bare string is a line of that name, and an entry that is neither is skipped -- one odd entry
/// does not cost the whole document.
fn lines<'de, D: Deserializer<'de>>(d: D) -> Result<Vec<RawLine>, D::Error> {
    let serde_json::Value::Array(entries) = serde_json::Value::deserialize(d)? else {
        return Ok(Vec::new());
    };
    Ok(entries
        .into_iter()
        .filter_map(|e| match e {
            serde_json::Value::String(name) => Some(RawLine {
                name,
                quantity: 1,
                ..RawLine::default()
            }),
            e @ serde_json::Value::Object(_) => serde_json::from_value(e).ok(),
            _ => None,
        })
        .collect())
}

/// `true`, `"true"`, or false.
fn flag<'de, D: Deserializer<'de>>(d: D) -> Result<bool, D::Error> {
    Ok(match serde_json::Value::deserialize(d)? {
        serde_json::Value::Bool(b) => b,
        serde_json::Value::String(s) => s.trim().eq_ignore_ascii_case("true"),
        _ => false,
    })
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

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum ReceiptDocument {
    Receipt,
    Order,
    Invoice,
    Other,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, utoipa::ToSchema)]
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

/// Where a warranty end came from: stated on the `document`, the inventory's `default` term, or
/// set by hand (`manual`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum WarrantySource {
    Document,
    Default,
    Manual,
}

impl WarrantySource {
    /// The word `item_purchases.warranty_source` stores.
    pub fn as_str(self) -> &'static str {
        match self {
            WarrantySource::Document => "document",
            WarrantySource::Default => "default",
            WarrantySource::Manual => "manual",
        }
    }

    pub fn from_db(s: &str) -> Option<WarrantySource> {
        match s {
            "document" => Some(WarrantySource::Document),
            "default" => Some(WarrantySource::Default),
            "manual" => Some(WarrantySource::Manual),
            _ => None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, utoipa::ToSchema)]
pub struct Warranty {
    /// `YYYY-MM-DD`.
    #[serde(with = "crate::validate::iso_date")]
    #[schema(value_type = String, format = Date)]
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
#[derive(Clone, Debug, Serialize, utoipa::ToSchema)]
pub struct ReceiptLine {
    /// The thing's name in the document's language, abbreviations expanded, card, loyalty, IBAN
    /// and e-mail shapes removed.
    pub name: String,
    /// `brand` and `model`, when printed.
    pub properties: BTreeMap<String, String>,
    pub quantity: i32,
    /// The line total divided by the quantity, in minor units of the receipt's currency.
    pub unit_price_minor: Option<i64>,
    /// In minor units of the receipt's currency; negative for a discount.
    pub line_total_minor: Option<i64>,
    pub kind: LineKind,
    /// Offered as an item: `item` and `consumable` lines.
    pub offered: bool,
    /// Ticked by default: `item` lines.
    pub ticked: bool,
    pub warranty: Option<Warranty>,
    /// An item of this inventory that is the same thing; offered lines only.
    pub duplicate: Option<DuplicateMatch>,
    /// Opened from an item (`item_id`): the line that is that item. At most one line.
    pub target: bool,
    /// Whether the client attaches this line to `duplicate` (or the target) by default instead
    /// of creating a new item.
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

/// The same calendar date `months` later, the day clamped to the target month's length: a
/// warranty bought on 31 January for one month ends on 28 (or 29) February, never in March.
pub fn warranty_end(on: Date, months: u32) -> Date {
    let zero_based = u32::from(u8::from(on.month()))
        .saturating_sub(1)
        .saturating_add(months);
    let year = on.year().saturating_add((zero_based / 12) as i32);
    let month = Month::try_from((zero_based % 12) as u8 + 1).unwrap_or(Month::January);
    let day = on.day().min(time::util::days_in_month(month, year));
    Date::from_calendar_date(year, month, day).unwrap_or(Date::MAX)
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

// ---------------------------------------------------------------------------------------------
// The route: `POST /inventories/{inv}/ai/receipt`.
// ---------------------------------------------------------------------------------------------

/// The document a receipt is read from, or stored as, tagged by `kind`: `image` carries `base64`
/// (and the advisory `mime`) as an item image does, `pdf` carries `base64`, `text` carries `text`.
///
/// Published as ONE object with `kind` and the three optional fields (`schema` below) rather than
/// the `oneOf` the derive would write: the Kotlin multiplatform generator flattens a `oneOf` into
/// a class whose every field is required and whose `kind` has one value, which no client can
/// send. The server still reads it as this enum, so a `kind` without its field is refused.
#[derive(Debug, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum ReceiptSource {
    Image(crate::items::model::ImageWrite),
    Pdf { base64: String },
    Text { text: String },
}

impl utoipa::PartialSchema for ReceiptSource {
    fn schema() -> utoipa::openapi::RefOr<utoipa::openapi::schema::Schema> {
        use utoipa::openapi::schema::{ObjectBuilder, Type};
        let string = |description: &str| {
            ObjectBuilder::new()
                .schema_type(Type::String)
                .description(Some(description))
        };
        ObjectBuilder::new()
            .schema_type(Type::Object)
            .description(Some(concat!(
                "The document, tagged by `kind`: `image` carries `base64` (a JPEG or PNG, and ",
                "the advisory `mime`), `pdf` carries `base64` (a PDF with a text layer, at most ",
                "5 MiB), `text` carries `text` (pasted, 1 to 20 000 characters). A `kind` ",
                "without its field is refused."
            )))
            .property(
                "kind",
                ObjectBuilder::new()
                    .schema_type(Type::String)
                    .enum_values(Some(["image", "pdf", "text"])),
            )
            .required("kind")
            .property(
                "base64",
                string("Standard base64 of the image or the PDF; `image` and `pdf` only."),
            )
            .property(
                "mime",
                string("Advisory only, `image` only; the server sniffs the bytes."),
            )
            .property("text", string("The pasted text; `text` only."))
            .build()
            .into()
    }
}

impl utoipa::ToSchema for ReceiptSource {}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ReceiptRequest {
    pub source: ReceiptSource,
    /// The item the receipt was opened from: its line becomes the `target`.
    #[serde(default)]
    #[schema(required = false)]
    pub item_id: Option<Uuid>,
    /// Where new items from this receipt go; absent or `null` is the root.
    #[serde(default)]
    #[schema(required = false)]
    pub parent_id: Option<Uuid>,
}

/// What a receipt reads as. Nothing is saved: the client writes the items it keeps, the
/// purchase on each, and (if it keeps the receipt) the document with `POST receipts`.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ReceiptAnswer {
    pub document: ReceiptDocument,
    pub shop: Option<String>,
    /// `YYYY-MM-DD`; `null` when the document's date was missing or not believable.
    #[serde(with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date)]
    pub purchased_on: Option<Date>,
    /// ISO 4217; `null` when the document does not say (a bare `$` is asked, not guessed).
    pub currency: Option<String>,
    /// In minor units of `currency`.
    pub total_minor: Option<i64>,
    /// Whether the lines add up to the total, within one minor unit per line.
    pub totals_agree: bool,
    /// In document order, at most `ai.receipt_inputs.max_lines`.
    pub lines: Vec<ReceiptLine>,
    /// The document had more lines than were read.
    pub more: bool,
    /// The AI actions this read spent: 1, whatever the document's length.
    pub actions: u32,
    /// The model id this came from, as configured.
    pub model: String,
    /// True when the apps should show the "generic model" label.
    pub generic: bool,
}

/// Read a receipt, an invoice or an order confirmation into lines to review. One AI action per
/// document; nothing is stored.
#[utoipa::path(post, path = "/inventories/{inv}/ai/receipt", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = ReceiptRequest,
    responses((status = 200, description = "The receipt's header and lines; nothing is saved until the client writes it", body = ReceiptAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID, the body is not valid JSON, or a base64 is not base64", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required. details.reason: ai_consent_required, ai_allowance_used or email_unverified, as on ai/draft", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or item_id, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body, the image or the PDF exceeds its byte limit, or the image is over 8 000 000 pixels (width times height)", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG", body = ErrorBody),
              (status = 422, description = "validation_failed: on source when its kind is not read on this server (ai.receipt_inputs), or the text is empty; on item_id when a photo needs one on this server (photo header mode). receipt_no_text: the PDF has no text layer (a scan), is over 10 pages, or could not be read; nothing is spent", body = ErrorBody),
              (status = 429, description = "rate_limited: more AI calls per minute than TALDRO_AI_DRAFTS_PER_MIN; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured on this server; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn read_receipt(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<ReceiptRequest>,
) -> AppResult<Json<ReceiptAnswer>> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    state
        .ai_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited {
            retry_after_seconds,
        })?;
    for id in [req.item_id, req.parent_id].into_iter().flatten() {
        crate::items::queries::ensure_live_item(&state.pool, m.inventory_id, id).await?;
    }
    // The person's permission before their document is even opened: `ledger::reserve` asks
    // again, but parsing a PDF is work an account that never allowed AI must not be able to buy.
    crate::ai::consent::require(&state.pool, m.user.id).await?;
    // Everything that can refuse the document, before anything is reserved: a scan, a source
    // this server does not read, an empty paste. A refusal here spends nothing.
    let prepared = prepare_source(&state, INPUTS, req.source, req.item_id).await?;

    let reservation =
        ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Receipt).await?;
    let user = crate::ai::prompt::receipt_user(INPUTS.max_lines.into(), prepared.text.as_deref());
    let timeout = crate::config::receipt_timeout(ai.timeout);
    let completion = request(prepared.photo.as_ref(), &user, timeout);
    let raw = match provider.complete(completion).await {
        Ok((raw, usage)) => {
            let answered = ledger::settle_answer(
                &state.pool,
                reservation.id,
                &raw,
                usage,
                ai,
                Ok::<RawReceipt, std::convert::Infallible>,
            )
            .await?;
            match answered {
                ledger::Answered::Answer(r) => r,
                ledger::Answered::Nothing(never) => match never {},
                ledger::Answered::Unparsed(e) => {
                    tracing::warn!(
                        error = %e,
                        answer = %crate::ai::provider::for_the_log(&raw),
                        provider = provider.name(),
                        "the provider read no receipt"
                    );
                    metrics::counter!("taldro_ai_failures_total").increment(1);
                    return Err(AppError::AiUpstream);
                }
            }
        }
        Err(e) => {
            tracing::warn!(error = %e, provider = provider.name(), model = provider.model(), "the AI provider failed");
            metrics::counter!("taldro_ai_failures_total").increment(1);
            ledger::settle_failure(&state.pool, reservation.id, &e, ai).await?;
            return Err(AppError::AiUpstream);
        }
    };

    let default_warranty_months = sqlx::query_scalar!(
        "select default_warranty_months from inventories where id = $1",
        m.inventory_id
    )
    .fetch_one(&state.pool)
    .await?;
    let ctx = NormaliseCtx {
        today: time::OffsetDateTime::now_utc().date(),
        default_warranty_months: u8::try_from(default_warranty_months.clamp(0, 120)).unwrap_or(0),
        max_lines: usize::from(INPUTS.max_lines),
        header_only: prepared.header_only,
    };
    let normal = normalise(raw, &ctx);
    let mut lines: Vec<ReceiptLine> = normal.lines.into_iter().map(ReceiptLine::from).collect();
    let offered: Vec<usize> = (0..lines.len()).filter(|&i| lines[i].offered).collect();
    let probes: Vec<DuplicateProbe> = offered
        .iter()
        .map(|&i| DuplicateProbe {
            name: lines[i].name.clone(),
            description: String::new(),
            properties: lines[i].properties.clone(),
            tags: vec![],
        })
        .collect();
    let results = crate::items::duplicates::check(&state, m.inventory_id, &probes).await?;
    for (&i, result) in offered.iter().zip(results) {
        lines[i].duplicate = result.matches.first().cloned();
    }
    apply_target(&mut lines, req.item_id);
    apply_attach_default(&mut lines);

    let source = prepared.source;
    metrics::counter!("taldro_ai_receipts_total", "source" => source, "document" => document_word(normal.header.document))
        .increment(1);
    metrics::histogram!("taldro_ai_receipt_lines").record(lines.len() as f64);
    Ok(Json(ReceiptAnswer {
        document: normal.header.document,
        shop: normal.header.shop,
        purchased_on: normal.header.purchased_on,
        currency: normal.header.currency,
        total_minor: normal.header.total_minor,
        totals_agree: normal.totals_agree,
        lines,
        more: normal.more || prepared.cut,
        actions: 1,
        model: provider.model().to_owned(),
        generic: ai.generic,
    }))
}

fn document_word(d: ReceiptDocument) -> &'static str {
    match d {
        ReceiptDocument::Receipt => "receipt",
        ReceiptDocument::Order => "order",
        ReceiptDocument::Invoice => "invoice",
        ReceiptDocument::Other => "other",
    }
}

/// Attached by default: the target, or a line whose duplicate has no purchase yet -- the receipt
/// for something already in the inventory. Runs after [`apply_target`].
pub fn apply_attach_default(lines: &mut [ReceiptLine]) {
    for l in lines.iter_mut() {
        l.attach_default = l.target
            || (l.offered
                && l.duplicate
                    .as_ref()
                    .is_some_and(|d| d.item.purchase.is_none()));
    }
}

/// Whether this server reads `source` (Decided question 5): its kind ships in `inputs`, and a
/// photo in header mode comes from an item. The handler calls it with [`INPUTS`].
pub fn check_source(
    inputs: ReceiptInputs,
    source: &ReceiptSource,
    item_id: Option<Uuid>,
) -> AppResult<()> {
    let ships = match source {
        ReceiptSource::Image(_) => inputs.photo != ReceiptPhotoMode::Off,
        ReceiptSource::Pdf { .. } => inputs.pdf,
        ReceiptSource::Text { .. } => inputs.text,
    };
    if !ships {
        return Err(AppError::field("source", "is not read on this server"));
    }
    if matches!(source, ReceiptSource::Image(_))
        && inputs.photo == ReceiptPhotoMode::Header
        && item_id.is_none()
    {
        return Err(AppError::field(
            "item_id",
            "is required for a photo on this server",
        ));
    }
    Ok(())
}

/// The document, ready for the provider.
struct Prepared {
    photo: Option<Photo>,
    text: Option<String>,
    /// The PDF's text was cut at [`TEXT_MAX_CHARS`]: the answer says `more`.
    cut: bool,
    header_only: bool,
    source: &'static str,
}

async fn prepare_source(
    state: &AppState,
    inputs: ReceiptInputs,
    source: ReceiptSource,
    item_id: Option<Uuid>,
) -> AppResult<Prepared> {
    check_source(inputs, &source, item_id)?;
    match source {
        ReceiptSource::Image(w) => {
            // The item photo's checks (415, the pixel 413), then the bulk route's orient and
            // shrink under the memory budget: what is sent is a JPEG of at most 2048 px.
            let max_bytes = state.config.max_image_bytes;
            let (bytes, probe) = tokio::task::spawn_blocking(move || {
                let bytes = crate::images::decode::decode_base64(&w.base64, max_bytes)?;
                let probe = crate::images::decode::probe(&bytes)?;
                Ok::<_, AppError>((bytes, probe))
            })
            .await
            .map_err(|e| AppError::Internal(e.into()))??;
            let permit = state
                .budget
                .acquire(probe.cost_mib(bytes.len()), "receipt photo")
                .await?;
            let prepared = tokio::task::spawn_blocking(move || {
                let _permit = permit;
                crate::ai::bulk::prepare(&bytes, &probe)
            })
            .await
            .map_err(|e| AppError::Internal(e.into()))??;
            Ok(Prepared {
                photo: Some(Photo {
                    mime: "image/jpeg",
                    bytes: prepared.jpeg,
                }),
                text: None,
                cut: false,
                header_only: inputs.photo == ReceiptPhotoMode::Header,
                source: "image",
            })
        }
        ReceiptSource::Pdf { base64 } => {
            let bytes = tokio::task::spawn_blocking(move || {
                crate::images::decode::decode_base64(&base64, crate::receipts::pdf::PDF_MAX_BYTES)
            })
            .await
            .map_err(|e| AppError::Internal(e.into()))??;
            let extracted = crate::receipts::pdf::extract(bytes).await.map_err(|why| {
                tracing::info!(reason = why.0, "a receipt PDF has no text to read");
                AppError::ReceiptNoText
            })?;
            Ok(Prepared {
                photo: None,
                text: Some(extracted.text),
                cut: extracted.cut,
                header_only: false,
                source: "pdf",
            })
        }
        ReceiptSource::Text { text } => {
            let mut v = crate::validate::Validator::new();
            crate::receipts::handlers::check_text(&mut v, "source.text", &text);
            v.finish()?;
            Ok(Prepared {
                photo: None,
                text: Some(text),
                cut: false,
                header_only: false,
                source: "text",
            })
        }
    }
}

#[cfg(test)]
mod warranty_tests {
    use super::warranty_end;
    use time::macros::date;

    /// A month is a calendar month, and a day the target month lacks clamps to its last day
    /// rather than rolling into the next one.
    /// Mutation: add thirty days per month instead -> the February assertion fails.
    #[test]
    fn a_warranty_month_is_a_calendar_month_and_a_short_month_clamps() {
        let on = date!(2026 - 01 - 31);
        assert_eq!(warranty_end(on, 0), on);
        assert_eq!(
            warranty_end(on, 1),
            date!(2026 - 02 - 28),
            "February has no 31st"
        );
        assert_eq!(warranty_end(on, 2), date!(2026 - 03 - 31));
        assert_eq!(warranty_end(on, 13), date!(2027 - 02 - 28));
        assert_eq!(
            warranty_end(date!(2028 - 01 - 31), 1),
            date!(2028 - 02 - 29)
        );
        assert_eq!(warranty_end(on, 24), date!(2028 - 01 - 31));
    }
}

#[cfg(test)]
mod lenient_tests {
    use super::RawReceipt;

    /// A local model's `null` list, `null` flag or bare-string line is still a receipt: before,
    /// any of them failed the whole document as `unparsed` (a 502).
    /// Mutation: `#[serde(default)]` back on `lines` and `more` (no `deserialize_with`) -> the
    /// first `from_str(..).expect` panics.
    #[test]
    fn null_lists_and_string_lines_still_read() {
        let r: RawReceipt =
            serde_json::from_str(r#"{"document":"invoice","lines":null,"more":null}"#)
                .expect("null lines and more");
        assert!(r.lines.is_empty());
        assert!(!r.more);
        let r: RawReceipt = serde_json::from_str(
            r#"{"lines":["Akku-Bohrschrauber", {"name":"Bits","quantity":2}, 7, null],"more":"true"}"#,
        )
        .expect("a string line");
        let names: Vec<(&str, i32)> = r
            .lines
            .iter()
            .map(|l| (l.name.as_str(), l.quantity))
            .collect();
        assert_eq!(names, vec![("Akku-Bohrschrauber", 1), ("Bits", 2)]);
        assert!(r.more);
        let r: RawReceipt = serde_json::from_str(r#"{"lines":{"name":"x"}}"#).expect("not a list");
        assert!(r.lines.is_empty());
    }
}
