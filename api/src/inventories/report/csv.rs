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

/// A text cell, defused and quoted. A cell a spreadsheet would read as a formula gets a leading
/// `'` (CSV injection); every cell with a quote, a comma or a line break is quoted.
pub fn text_cell(s: &str) -> String {
    let defused = if s.starts_with(['=', '+', '-', '@', '\t', '\r']) {
        format!("'{s}")
    } else {
        s.to_owned()
    };
    number_cell(&defused)
}

/// A cell this module wrote itself (a number, a date): quoted if it has to be, never defused, so
/// a negative number stays a number.
fn number_cell(s: &str) -> String {
    if s.contains(['"', ',', '\n', '\r']) {
        format!("\"{}\"", s.replace('"', "\"\""))
    } else {
        s.to_owned()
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
    out.push_str("\r\n");
    row(
        &mut out,
        &HEADER.iter().map(|h| (*h).to_owned()).collect::<Vec<_>>(),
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

    /// Mutation (MR6): `text_cell` without the defusing branch -> `=HYPERLINK(...)` goes out as a
    /// live formula and the first assertion fails.
    #[test]
    fn a_formula_is_defused_and_quotes_are_doubled() {
        assert_eq!(text_cell("=HYPERLINK(\"x\")"), "\"'=HYPERLINK(\"\"x\"\")\"");
        assert_eq!(text_cell("-1"), "'-1");
        assert_eq!(text_cell("@cmd"), "'@cmd");
        assert_eq!(text_cell("a, b"), "\"a, b\"");
        assert_eq!(text_cell("Größe 3"), "Größe 3");
        assert_eq!(text_cell("line\nbreak"), "\"line\nbreak\"");
    }
}
