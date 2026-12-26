//! The report as data: which items are rows, in which section, at what value. Pure -- the handler
//! reads the rows, this decides everything, and `csv` and `pdf` only lay it out -- so every rule
//! here is tested without a database or a clock.

use std::collections::{BTreeMap, HashMap};

use time::{Date, OffsetDateTime};
use uuid::Uuid;

/// The section a top-level item with nothing inside it goes to (spec "Grouping").
pub const LOOSE: &str = "Not in a room";

/// One live item in scope, as the handler reads it.
#[derive(Debug, Clone, Default)]
pub struct ItemRow {
    pub id: Uuid,
    pub parent_id: Option<Uuid>,
    pub name: String,
    pub quantity: i32,
    pub properties: BTreeMap<String, String>,
    pub number: Option<String>,
    pub has_image: bool,
    pub has_purchase: bool,
    pub price_minor: Option<i64>,
    pub currency: Option<String>,
    pub purchased_on: Option<Date>,
    pub warranty_until: Option<Date>,
    pub has_receipt: bool,
}

/// What the receipt column says. `NotShown` for a reader who may not open receipts (spec
/// "Receipt"): never `No` for a receipt that exists but is not theirs to see.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptCell {
    Yes,
    No,
    NotShown,
}

impl ReceiptCell {
    pub fn text(self) -> &'static str {
        match self {
            ReceiptCell::Yes => "yes",
            ReceiptCell::No => "no",
            ReceiptCell::NotShown => "not shown",
        }
    }
}

/// An amount in minor units of one currency. `i128`: `PRICE_MAX` times a quantity of `i32::MAX`
/// does not fit an `i64`, and a total of many of those fits even less.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Money {
    pub minor: i128,
    pub currency: String,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Line {
    pub id: Uuid,
    /// The containers between the section's room and the item, outermost first.
    pub location: Vec<String>,
    pub name: String,
    pub number: Option<String>,
    pub brand: Option<String>,
    pub model: Option<String>,
    pub serial: Option<String>,
    pub quantity: i32,
    pub purchased_on: Option<Date>,
    /// Whole months from the purchase to the report's date.
    pub age_months: Option<i32>,
    pub unit_price: Option<Money>,
    /// `unit_price` × `quantity`.
    pub value: Option<Money>,
    pub warranty_until: Option<Date>,
    pub receipt: ReceiptCell,
    pub has_photo: bool,
}

/// Totals per currency -- never summed across currencies -- and how many rows have no price.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Totals {
    pub by_currency: BTreeMap<String, i128>,
    pub items: usize,
    pub not_valued: usize,
}

impl Totals {
    fn add(&mut self, line: &Line) {
        self.items += 1;
        match &line.value {
            Some(v) => *self.by_currency.entry(v.currency.clone()).or_default() += v.minor,
            None => self.not_valued += 1,
        }
    }

    fn merge(&mut self, other: &Totals) {
        self.items += other.items;
        self.not_valued += other.not_valued;
        for (c, v) in &other.by_currency {
            *self.by_currency.entry(c.clone()).or_default() += v;
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Section {
    pub title: String,
    pub lines: Vec<Line>,
    pub totals: Totals,
}

#[derive(Debug, Clone)]
pub struct Report {
    pub inventory: String,
    /// "Whole inventory", or the box's path.
    pub scope: String,
    pub generated_at: OffsetDateTime,
    pub sections: Vec<Section>,
    pub totals: Totals,
}

const BRAND: &[&str] = &["brand", "make", "manufacturer", "marke", "hersteller"];
const MODEL: &[&str] = &["model", "modell", "modelnumber", "modelno", "type", "typ"];
const SERIAL: &[&str] = &[
    "serial",
    "serialnumber",
    "serialno",
    "sn",
    "seriennummer",
    "seriennr",
];

/// A property key reduced to what the alias lists compare: lower case, letters and digits only.
fn key(k: &str) -> String {
    k.chars()
        .filter(|c| c.is_alphanumeric())
        .flat_map(char::to_lowercase)
        .collect()
}

/// The value of the first alias, in the list's order, that some non-empty property matches.
fn pick(props: &BTreeMap<String, String>, aliases: &[&str]) -> Option<String> {
    let by_key: HashMap<String, &String> = props
        .iter()
        .filter(|(_, v)| !v.trim().is_empty())
        .map(|(k, v)| (key(k), v))
        .collect();
    aliases
        .iter()
        .find_map(|a| by_key.get(*a))
        .map(|v| v.trim().to_owned())
}

/// Whole months from `from` to `to`; never negative.
pub fn age_months(from: Date, to: Date) -> i32 {
    let mut m = (to.year() - from.year()) * 12
        + (i32::from(u8::from(to.month())) - i32::from(u8::from(from.month())));
    if to.day() < from.day() {
        m -= 1;
    }
    m.max(0)
}

/// `2 y 3 mo`, `5 mo`, `0 mo`.
pub fn age_text(months: i32) -> String {
    match (months / 12, months % 12) {
        (0, m) => format!("{m} mo"),
        (y, 0) => format!("{y} y"),
        (y, m) => format!("{y} y {m} mo"),
    }
}

/// `1234.50` -- the plain decimal a spreadsheet reads, in the currency's minor digits.
pub fn decimal(minor: i128, currency: &str) -> String {
    let digits = crate::ai::receipt::minor_digits(Some(currency));
    if digits == 0 {
        return minor.to_string();
    }
    let scale = 10i128.pow(digits);
    let sign = if minor < 0 { "-" } else { "" };
    let a = minor.abs();
    format!(
        "{sign}{}.{:0width$}",
        a / scale,
        a % scale,
        width = digits as usize
    )
}

/// `1,234.50 EUR` -- for people.
pub fn money_text(m: &Money) -> String {
    let plain = decimal(m.minor, &m.currency);
    let (int, frac) = plain
        .split_once('.')
        .map_or((plain.as_str(), None), |(i, f)| (i, Some(f)));
    let mut grouped = String::new();
    for (i, ch) in int.chars().enumerate() {
        if i > 0 && (int.len() - i) % 3 == 0 && ch != '-' && !grouped.ends_with('-') {
            grouped.push(',');
        }
        grouped.push(ch);
    }
    match frac {
        Some(f) => format!("{grouped}.{f} {}", m.currency),
        None => format!("{grouped} {}", m.currency),
    }
}

fn line(row: &ItemRow, location: Vec<String>, receipts_visible: bool, today: Date) -> Line {
    let unit_price = match (row.price_minor, &row.currency) {
        (Some(p), Some(c)) => Some(Money {
            minor: i128::from(p),
            currency: c.clone(),
        }),
        _ => None,
    };
    let value = unit_price.as_ref().map(|u| Money {
        minor: u.minor * i128::from(row.quantity),
        currency: u.currency.clone(),
    });
    Line {
        id: row.id,
        location,
        name: row.name.clone(),
        number: row.number.clone(),
        brand: pick(&row.properties, BRAND),
        model: pick(&row.properties, MODEL),
        serial: pick(&row.properties, SERIAL),
        quantity: row.quantity,
        purchased_on: row.purchased_on,
        age_months: row.purchased_on.map(|d| age_months(d, today)),
        unit_price,
        value,
        warranty_until: row.warranty_until,
        receipt: if !receipts_visible {
            ReceiptCell::NotShown
        } else if row.has_receipt {
            ReceiptCell::Yes
        } else {
            ReceiptCell::No
        },
        has_photo: row.has_image,
    }
}

/// Builds the report from every live item in scope.
///
/// `root`: `None` for the whole inventory, whose sections are its top-level items; `Some(box)` for
/// one box, which is then the one section, titled `scope`. Every row is visited once, depth first,
/// children by name; a container without a purchase is a place, not a row (spec "Rows").
pub fn build(
    inventory: String,
    scope: String,
    root: Option<Uuid>,
    rows: Vec<ItemRow>,
    receipts_visible: bool,
    generated_at: OffsetDateTime,
) -> Report {
    let today = generated_at.to_offset(time::UtcOffset::UTC).date();
    let by_id: HashMap<Uuid, &ItemRow> = rows.iter().map(|r| (r.id, r)).collect();
    let mut children: HashMap<Option<Uuid>, Vec<&ItemRow>> = HashMap::new();
    for r in &rows {
        // A row whose parent is not in scope is a top of the scope: the box itself, or a room.
        let parent = r.parent_id.filter(|p| by_id.contains_key(p));
        children.entry(parent).or_default().push(r);
    }
    for list in children.values_mut() {
        list.sort_by(|a, b| {
            a.name
                .to_lowercase()
                .cmp(&b.name.to_lowercase())
                .then(a.id.cmp(&b.id))
        });
    }

    // Depth first below (and including) `top`; `path` is the containers between the section's
    // room and the item.
    fn walk(
        item: &ItemRow,
        path: &mut Vec<String>,
        children: &HashMap<Option<Uuid>, Vec<&ItemRow>>,
        out: &mut Vec<Line>,
        visible: bool,
        today: Date,
        is_top: bool,
    ) {
        let kids = children
            .get(&Some(item.id))
            .map(Vec::as_slice)
            .unwrap_or(&[]);
        if kids.is_empty() || item.has_purchase {
            out.push(line(item, path.clone(), visible, today));
        }
        if !is_top {
            path.push(item.name.clone());
        }
        for k in kids {
            walk(k, path, children, out, visible, today, false);
        }
        if !is_top {
            path.pop();
        }
    }

    let tops: Vec<&ItemRow> = children.get(&None).cloned().unwrap_or_default();
    let mut sections = Vec::new();
    let mut loose = Vec::new();
    for top in tops {
        let has_kids = children.contains_key(&Some(top.id));
        if root.is_none() && !has_kids {
            loose.push(line(top, Vec::new(), receipts_visible, today));
            continue;
        }
        let mut lines = Vec::new();
        walk(
            top,
            &mut Vec::new(),
            &children,
            &mut lines,
            receipts_visible,
            today,
            true,
        );
        let title = if root.is_some() {
            scope.clone()
        } else {
            top.name.clone()
        };
        sections.push(Section {
            title,
            lines,
            totals: Totals::default(),
        });
    }
    if !loose.is_empty() {
        sections.push(Section {
            title: LOOSE.to_owned(),
            lines: loose,
            totals: Totals::default(),
        });
    }
    let mut totals = Totals::default();
    for s in &mut sections {
        for l in &s.lines {
            s.totals.add(l);
        }
        totals.merge(&s.totals);
    }
    Report {
        inventory,
        scope,
        generated_at,
        sections,
        totals,
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use time::macros::{date, datetime};

    pub fn row(name: &str, parent: Option<Uuid>) -> ItemRow {
        ItemRow {
            id: Uuid::new_v4(),
            parent_id: parent,
            name: name.to_owned(),
            quantity: 1,
            ..ItemRow::default()
        }
    }

    pub fn priced(mut r: ItemRow, minor: i64, currency: &str) -> ItemRow {
        r.has_purchase = true;
        r.price_minor = Some(minor);
        r.currency = Some(currency.to_owned());
        r
    }

    fn report(rows: Vec<ItemRow>, root: Option<Uuid>) -> Report {
        build(
            "Home".into(),
            "Whole inventory".into(),
            root,
            rows,
            true,
            datetime!(2026-12-25 10:00 UTC),
        )
    }

    fn names(s: &Section) -> Vec<&str> {
        s.lines.iter().map(|l| l.name.as_str()).collect()
    }

    /// Rooms are sections, depth first, children by name; a pure container is a place, not a row;
    /// a loose top-level item goes to the last section.
    /// Mutation (MR1): drop `|| item.has_purchase` in `walk` -> the priced cabinet disappears and
    /// the Kitchen names differ. Mutation (MR2): push loose items into their own section instead
    /// of `loose` -> the section titles differ.
    #[test]
    fn rooms_are_sections_and_boxes_are_locations() {
        let kitchen = row("Kitchen", None);
        let cabinet = priced(row("Cabinet", Some(kitchen.id)), 30000, "EUR");
        let shelf = row("Shelf", Some(kitchen.id));
        let mixer = row("Mixer", Some(shelf.id));
        let bowl = row("bowl", Some(cabinet.id));
        let bike = row("Bike", None);
        let r = report(
            vec![
                bike.clone(),
                mixer.clone(),
                kitchen.clone(),
                shelf,
                cabinet,
                bowl,
            ],
            None,
        );
        let titles: Vec<&str> = r.sections.iter().map(|s| s.title.as_str()).collect();
        assert_eq!(titles, ["Kitchen", LOOSE]);
        assert_eq!(names(&r.sections[0]), ["Cabinet", "bowl", "Mixer"]);
        assert_eq!(r.sections[0].lines[1].location, ["Cabinet"]);
        assert_eq!(r.sections[0].lines[2].location, ["Shelf"]);
        assert_eq!(names(&r.sections[1]), ["Bike"]);
        assert_eq!(r.totals.items, 4, "every row once");
    }

    /// Mutation (MR3): `minor: u.minor` (no `* quantity`) -> 2 × 129.00 totals 129.00.
    /// Mutation (MR4): one `by_currency` key for every currency -> the USD entry is missing.
    #[test]
    fn totals_are_price_times_quantity_per_currency() {
        let room = row("Office", None);
        let mut chairs = priced(row("Chair", Some(room.id)), 12900, "EUR");
        chairs.quantity = 2;
        let lamp = priced(row("Lamp", Some(room.id)), 5000, "USD");
        let desk = row("Desk", Some(room.id));
        let r = report(vec![room, chairs, lamp, desk], None);
        let t = &r.sections[0].totals;
        assert_eq!(t.by_currency.get("EUR"), Some(&25800));
        assert_eq!(t.by_currency.get("USD"), Some(&5000));
        assert_eq!(t.not_valued, 1);
        assert_eq!(r.totals, *t);
    }

    #[test]
    fn a_huge_value_does_not_overflow() {
        let room = row("Vault", None);
        let mut gold = priced(
            row("Gold", Some(room.id)),
            crate::items::purchase::PRICE_MAX,
            "EUR",
        );
        gold.quantity = i32::MAX;
        let r = report(vec![room, gold], None);
        assert_eq!(
            r.totals.by_currency["EUR"],
            i128::from(crate::items::purchase::PRICE_MAX) * i128::from(i32::MAX)
        );
    }

    /// With a box, the box is the one section and is itself a row only with a purchase.
    #[test]
    fn a_box_scope_is_one_section() {
        let b = row("Box 3", Some(Uuid::new_v4()));
        let inner = row("Inner", Some(b.id));
        let cable = row("Cable", Some(inner.id));
        let r = build(
            "Home".into(),
            "Garage › Box 3".into(),
            Some(b.id),
            vec![b, inner, cable],
            true,
            datetime!(2026-12-25 10:00 UTC),
        );
        assert_eq!(r.sections.len(), 1);
        assert_eq!(r.sections[0].title, "Garage › Box 3");
        assert_eq!(names(&r.sections[0]), ["Cable"]);
        assert_eq!(r.sections[0].lines[0].location, ["Inner"]);
    }

    /// Mutation (MR5): `receipt: if row.has_receipt {Yes} else {No}` ignoring `receipts_visible`
    /// -> the viewer's cell reads `yes`.
    #[test]
    fn a_viewer_sees_not_shown_never_no() {
        let mut r = row("Drill", None);
        r.has_receipt = true;
        let hidden = build(
            "H".into(),
            "S".into(),
            None,
            vec![r.clone()],
            false,
            datetime!(2026-12-25 0:00 UTC),
        );
        assert_eq!(hidden.sections[0].lines[0].receipt, ReceiptCell::NotShown);
        let shown = build(
            "H".into(),
            "S".into(),
            None,
            vec![r],
            true,
            datetime!(2026-12-25 0:00 UTC),
        );
        assert_eq!(shown.sections[0].lines[0].receipt, ReceiptCell::Yes);
    }

    #[test]
    fn brand_model_and_serial_come_from_aliased_properties() {
        let mut r = row("Drill", None);
        r.properties = BTreeMap::from([
            ("Hersteller".into(), "Bosch".into()),
            ("Model".into(), " PSR 18 ".into()),
            ("Serial Number".into(), "SN-4711".into()),
            ("sn".into(), "".into()),
        ]);
        let l = &report(vec![r], None).sections[0].lines[0];
        assert_eq!(l.brand.as_deref(), Some("Bosch"));
        assert_eq!(l.model.as_deref(), Some("PSR 18"));
        assert_eq!(l.serial.as_deref(), Some("SN-4711"));
    }

    #[test]
    fn age_is_whole_months() {
        assert_eq!(age_months(date!(2024 - 03 - 15), date!(2026 - 12 - 25)), 33);
        assert_eq!(age_months(date!(2024 - 03 - 26), date!(2026 - 12 - 25)), 32);
        assert_eq!(age_months(date!(2027 - 01 - 01), date!(2026 - 12 - 25)), 0);
        assert_eq!(age_text(33), "2 y 9 mo");
        assert_eq!(age_text(24), "2 y");
        assert_eq!(age_text(5), "5 mo");
    }

    #[test]
    fn money_is_formatted_in_the_currency_digits() {
        assert_eq!(decimal(123450, "EUR"), "1234.50");
        assert_eq!(decimal(5, "EUR"), "0.05");
        assert_eq!(decimal(1200, "JPY"), "1200");
        let m = |minor, c: &str| Money {
            minor,
            currency: c.into(),
        };
        assert_eq!(money_text(&m(123456789, "EUR")), "1,234,567.89 EUR");
        assert_eq!(money_text(&m(12900, "EUR")), "129.00 EUR");
        assert_eq!(money_text(&m(1200, "JPY")), "1,200 JPY");
    }
}
