//! The report as CSV (spec "CSV"): UTF-8 with a BOM, RFC 4180 quoting by hand, a `Total` row per
//! currency after each section and the report's totals at the end.

use super::model::{Line, Report, Totals, decimal};

pub const HEADER: [&str; 16] = [
    "Room",
    "Location",
    "Name",
    "Number",
    "Brand",
    "Model",
    "Serial",
    "Quantity",
    "Purchased on",
    "Age (years)",
    "Unit price",
    "Currency",
    "Value",
    "Warranty until",
    "Receipt",
    "Photo",
];

/// `s` with a `'` before every character a spreadsheet would start a formula with (`=`, `+`, `-`,
/// `@`, a tab, a carriage return), wherever a cell can start: at the beginning, and after a `;`, a
/// tab or a line break -- the separators a spreadsheet in another locale, or one that ignores the
/// quotes, splits on (CSV injection).
fn defuse(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    let mut at_start = true;
    for c in s.chars() {
        if at_start && matches!(c, '=' | '+' | '-' | '@' | '\t' | '\r') {
            out.push('\'');
        }
        out.push(c);
        at_start = matches!(c, ';' | '\t' | '\n' | '\r');
    }
    out
}

/// A text cell: defused, and always quoted, quotes doubled.
pub fn text_cell(s: &str) -> String {
    format!("\"{}\"", defuse(s).replace('"', "\"\""))
}

/// A cell this module wrote itself (a number, a date): defused like any other, unquoted so a
/// spreadsheet reads it as a number. Prices and quantities are never negative.
fn number_cell(s: &str) -> String {
    let d = defuse(s);
    if d.contains(['"', ',', ';', '\n', '\r']) {
        format!("\"{}\"", d.replace('"', "\"\""))
    } else {
        d
    }
}

fn row(out: &mut String, cells: &[String]) {
    out.push_str(&cells.join(","));
    out.push_str("\r\n");
}

fn opt(s: &Option<String>) -> String {
    s.as_deref().map(text_cell).unwrap_or_default()
}

fn line_row(room: &str, l: &Line) -> Vec<String> {
    vec![
        text_cell(room),
        text_cell(&l.location.join(" › ")),
        text_cell(&l.name),
        opt(&l.number),
        opt(&l.brand),
        opt(&l.model),
        opt(&l.serial),
        l.quantity.to_string(),
        l.purchased_on.map(|d| d.to_string()).unwrap_or_default(),
        l.age_months
            .map(|m| format!("{:.1}", f64::from(m) / 12.0))
            .unwrap_or_default(),
        l.unit_price
            .as_ref()
            .map(|m| decimal(m.minor, &m.currency))
            .unwrap_or_default(),
        l.unit_price
            .as_ref()
            .map(|m| text_cell(&m.currency))
            .unwrap_or_default(),
        l.value
            .as_ref()
            .map(|m| decimal(m.minor, &m.currency))
            .unwrap_or_default(),
        l.warranty_until.map(|d| d.to_string()).unwrap_or_default(),
        l.receipt.text().to_owned(),
        if l.has_photo { "yes" } else { "no" }.to_owned(),
    ]
}

fn total_rows(out: &mut String, room: &str, label: &str, t: &Totals) {
    let label = format!("{label} ({} items; {} not valued)", t.items, t.not_valued);
    if t.by_currency.is_empty() {
        let mut cells = vec![String::new(); HEADER.len()];
        cells[0] = text_cell(room);
        cells[2] = text_cell(&label);
        row(out, &cells);
    }
    for (currency, minor) in &t.by_currency {
        let mut cells = vec![String::new(); HEADER.len()];
        cells[0] = text_cell(room);
        cells[2] = text_cell(&label);
        cells[11] = text_cell(currency);
        cells[12] = decimal(*minor, currency);
        row(out, &cells);
    }
}

pub fn write(r: &Report) -> Vec<u8> {
    let mut out = String::from("\u{feff}");
    let generated = r
        .generated_at
        .to_offset(time::UtcOffset::UTC)
        .format(&time::format_description::well_known::Rfc3339)
        .unwrap_or_default();
    row(
        &mut out,
        &[text_cell("Insurance report"), text_cell(&r.inventory)],
    );
    row(
        &mut out,
        &[
            text_cell("Scope"),
            text_cell(&r.scope),
            text_cell("Generated"),
            number_cell(&generated),
        ],
    );
    if let Some(n) = r.truncated_at {
        row(
            &mut out,
            &[
                text_cell("Note"),
                text_cell(&format!(
                    "This scope holds more than {n} items; only the first {n} are in this report. Report one box at a time for the rest."
                )),
            ],
        );
    }
    out.push_str("\r\n");
    row(
        &mut out,
        &HEADER.iter().map(|h| text_cell(h)).collect::<Vec<_>>(),
    );
    for s in &r.sections {
        for l in &s.lines {
            row(&mut out, &line_row(&s.title, l));
        }
        total_rows(&mut out, &s.title, "Total", &s.totals);
    }
    total_rows(&mut out, "", "Report total", &r.totals);
    out.into_bytes()
}

#[cfg(test)]
mod tests {
    use super::*;

    /// M5: every text cell is quoted; a formula start is defused at the start and after `;`.
    /// Mutation (MR6): `defuse` returning `s.to_owned()` -> `=HYPERLINK(...)` goes out live and
    /// the first assertion fails. Mutation (MR16): `at_start = false` after every character -> the
    /// `;=` case fails.
    #[test]
    fn a_formula_is_defused_everywhere_and_every_text_cell_is_quoted() {
        assert_eq!(text_cell("=HYPERLINK(\"x\")"), "\"'=HYPERLINK(\"\"x\"\")\"");
        assert_eq!(text_cell("-1"), "\"'-1\"");
        assert_eq!(text_cell("@cmd"), "\"'@cmd\"");
        assert_eq!(text_cell("a, b"), "\"a, b\"");
        assert_eq!(text_cell("Größe 3"), "\"Größe 3\"");
        assert_eq!(
            text_cell("Bosch;=cmd|' /C calc'!A0"),
            "\"Bosch;'=cmd|' /C calc'!A0\""
        );
        assert_eq!(text_cell("a\n+b"), "\"a\n'+b\"");
        assert_eq!(text_cell("\tx"), "\"'\tx\"");
        assert_eq!(
            text_cell("1-2"),
            "\"1-2\"",
            "a dash inside a cell is no formula"
        );
        assert_eq!(number_cell("129.00"), "129.00");
    }
}
