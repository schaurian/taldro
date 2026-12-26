//! The file, read: bytes to text, text to rows, and the cell parsers every column shares.
//!
//! Everything here is pure. A cell parser answers `Err(sentence)`, and the caller files that
//! sentence against the row and the column it came from.

use std::collections::HashSet;

use time::{Date, Month};

use crate::error::{AppError, AppResult};

/// The bytes as text. UTF-8 only, with or without a byte-order mark: a spreadsheet that saved
/// Windows-1252 would otherwise arrive as mojibake in every name with an umlaut, silently.
pub fn decode(bytes: &[u8]) -> AppResult<&str> {
    let bytes = bytes.strip_prefix(b"\xEF\xBB\xBF").unwrap_or(bytes);
    let text = std::str::from_utf8(bytes).map_err(|_| {
        AppError::field(
            "file",
            "is not UTF-8 text: save it as \"CSV UTF-8\" and try again",
        )
    })?;
    if text.trim().is_empty() {
        return Err(AppError::field("file", "is empty"));
    }
    Ok(text)
}

/// The separator, read off the header line: whichever of `,` `;` TAB occurs most outside quotes,
/// a comma on a tie. Homebox writes commas and reads TABs too; a spreadsheet in a German locale
/// writes semicolons.
pub fn separator(text: &str) -> u8 {
    let mut counts = [0usize; 3];
    let mut quoted = false;
    for c in text.chars() {
        match c {
            '"' => quoted = !quoted,
            '\n' | '\r' if !quoted => break,
            ',' if !quoted => counts[0] += 1,
            ';' if !quoted => counts[1] += 1,
            '\t' if !quoted => counts[2] += 1,
            _ => {}
        }
    }
    let [comma, semi, tab] = counts;
    if tab > comma && tab >= semi {
        b'\t'
    } else if semi > comma {
        b';'
    } else {
        b','
    }
}

/// One row of the file: the line it starts on (the header is line 1) and its cells.
pub struct Row {
    pub line: u64,
    pub cells: Vec<String>,
}

/// The most cells a line may have, the header's included. A row is drafted cell by cell into a
/// column, so this bounds the work and the memory a single line can ask for.
pub const MAX_CSV_COLUMNS: usize = 512;

/// The header and every non-blank row after it. A blank row -- every cell empty, which is what a
/// spreadsheet leaves below the data -- is dropped, not counted and not an error. At most
/// `max_rows`: past that the file is refused whole, before any row is mapped.
pub fn rows(text: &str, sep: u8, max_rows: usize) -> AppResult<(Vec<String>, Vec<Row>)> {
    let mut reader = csv::ReaderBuilder::new()
        .delimiter(sep)
        .has_headers(false)
        .flexible(true)
        .from_reader(text.as_bytes());
    let mut header: Option<Vec<String>> = None;
    let mut out = Vec::new();
    let mut record = csv::StringRecord::new();
    let mut seen_bytes = 0usize;
    let mut seen_lines = 0u64;
    loop {
        let more = reader
            .read_record(&mut record)
            .map_err(|e| AppError::field("file", &format!("could not be read as CSV: {e}")))?;
        if !more {
            break;
        }
        // The line a person sees in an editor. The reader's own line count skips blank lines, so
        // it is counted here from the byte offset, incrementally: one pass over the text in all.
        let at = record.position().map_or(seen_bytes, |p| {
            usize::try_from(p.byte()).unwrap_or(seen_bytes)
        });
        let mut at = at.min(text.len()).max(seen_bytes);
        // The reader reports where it started looking, which is before any blank lines it skipped.
        while at < text.len() && matches!(text.as_bytes()[at], b'\n' | b'\r') {
            at += 1;
        }
        seen_lines += text.as_bytes()[seen_bytes..at]
            .iter()
            .filter(|&&b| b == b'\n')
            .count() as u64;
        seen_bytes = at;
        let line = seen_lines + 1;
        if record.len() > MAX_CSV_COLUMNS {
            return Err(AppError::field(
                "file",
                &format!(
                    "has a line with more than {MAX_CSV_COLUMNS} cells (line {line}): \
                     check that it is a CSV and that its separator is the one it uses"
                ),
            ));
        }
        let cells: Vec<String> = record.iter().map(str::to_owned).collect();
        match header {
            None => header = Some(cells.into_iter().map(|h| h.trim().to_owned()).collect()),
            Some(_) => {
                if cells.iter().all(|c| c.trim().is_empty()) {
                    continue;
                }
                if out.len() >= max_rows {
                    return Err(AppError::field(
                        "file",
                        &format!("has more than {max_rows} rows: split it into smaller files"),
                    ));
                }
                out.push(Row { line, cells });
            }
        }
    }
    let header = header.ok_or_else(|| AppError::field("file", "is empty"))?;
    if out.is_empty() {
        return Err(AppError::field(
            "file",
            "has a header and no rows: there is nothing to import",
        ));
    }
    Ok((header, out))
}

/// Homebox's formula guard, undone: it writes `'=SUM(1)` for a text cell that starts with
/// `= + - @ TAB CR`, and strips the quote again on read (`restoreCSVCell`).
pub fn unquote_formula(cell: &str) -> &str {
    match cell.strip_prefix('\'') {
        Some(rest)
            if rest
                .trim_start_matches('\'')
                .starts_with(['=', '+', '-', '@', '\t', '\r']) =>
        {
            rest
        }
        _ => cell,
    }
}

/// A whole number of things. Empty is one; `2.0` is two; `1.5` is a sentence, because taldro
/// counts whole things and rounding someone's count is worse than asking.
pub fn quantity(raw: &str) -> Result<i32, String> {
    let t = raw.trim();
    if t.is_empty() {
        return Ok(1);
    }
    let whole = match t.split_once(['.', ',']) {
        Some((int, frac)) if !frac.is_empty() && frac.bytes().all(|b| b == b'0') => int,
        Some(_) => return Err("must be a whole number".to_owned()),
        None => t,
    };
    whole
        .parse::<i64>()
        .ok()
        .and_then(|n| i32::try_from(n).ok())
        .ok_or_else(|| "must be a whole number".to_owned())
}

/// A price in minor units (two decimals). Lenient about how a person wrote it -- `12.50`,
/// `12,50`, `1.234,56`, `1,234.56`, `€ 12.50`, `12.50 EUR` -- and strict about what it is: never
/// negative, never more than two decimals.
pub fn price_minor(raw: &str) -> Result<i64, String> {
    let t = raw.trim();
    if t.contains('-') {
        return Err("must not be negative".to_owned());
    }
    let kept: String = t
        .chars()
        .filter(|c| c.is_ascii_digit() || *c == '.' || *c == ',')
        .collect();
    if !kept.bytes().any(|b| b.is_ascii_digit()) {
        return Err("is not a price".to_owned());
    }
    // Which separator is the decimal one: the last one written, unless it is followed by exactly
    // three digits and is the only kind present -- `1,234` and `1.234` are a thousand and some.
    let last = kept.rfind(['.', ',']);
    let decimal = last.filter(|&at| {
        let sep = kept.as_bytes()[at];
        let other = if sep == b'.' { ',' } else { '.' };
        let after = kept.len() - at - 1;
        let same_kind = kept.bytes().filter(|&b| b == sep).count();
        kept.contains(other) || (same_kind == 1 && after != 3)
    });
    let (int, frac) = match decimal {
        Some(at) => (&kept[..at], &kept[at + 1..]),
        None => (&kept[..], ""),
    };
    let int: String = int.chars().filter(char::is_ascii_digit).collect();
    if frac.len() > 2 || frac.contains(['.', ',']) {
        return Err("must have at most two decimals".to_owned());
    }
    let frac = format!("{frac:0<2}");
    let units: i64 = if int.is_empty() {
        0
    } else {
        int.parse().map_err(|_| "is too large".to_owned())?
    };
    units
        .checked_mul(100)
        .and_then(|u| u.checked_add(frac.parse::<i64>().unwrap_or(0)))
        .ok_or_else(|| "is too large".to_owned())
}

/// Homebox's price cell: a Go `float64` written with `FormatFloat('f', -1)`, so always a dot.
/// Rounded to the cent, because a float that was 19.99 can be written back as 19.990000000000002.
pub fn float_minor(raw: &str) -> Result<i64, String> {
    let v: f64 = raw
        .trim()
        .parse()
        .map_err(|_| "is not a number".to_owned())?;
    if !v.is_finite() {
        return Err("is not a number".to_owned());
    }
    if v < 0.0 {
        return Err("must not be negative".to_owned());
    }
    let minor = (v * 100.0).round();
    if minor > 9.0e15 {
        return Err("is too large".to_owned());
    }
    Ok(minor as i64)
}

/// A calendar date. `YYYY-MM-DD` and RFC 3339 (the date part), `YYYY/MM/DD`, `DD.MM.YYYY`, and
/// `a/b/YYYY` only when it cannot be misread: one of `a`, `b` above 12. `03/04/2020` is the 3rd
/// of April in half the world and the 4th of March in the other half, and a guessed warranty date
/// is worse than a question.
pub fn date(raw: &str) -> Result<Date, String> {
    let t = raw.trim();
    let bad = || format!("{t:?} is not a date: write it as YYYY-MM-DD");
    let num = |s: &str| s.trim().parse::<u32>().ok();
    let ymd = |y: u32, m: u32, d: u32| -> Result<Date, String> {
        let month = u8::try_from(m).ok().and_then(|m| Month::try_from(m).ok());
        match (i32::try_from(y).ok(), month, u8::try_from(d).ok()) {
            (Some(y), Some(m), Some(d)) => Date::from_calendar_date(y, m, d).map_err(|_| bad()),
            _ => Err(bad()),
        }
    };
    // RFC 3339 and ISO: the first ten characters are the date.
    let head = t.get(..10).unwrap_or(t);
    let parts: Vec<&str> = head.split(['-', '/', '.']).collect();
    if parts.len() != 3 {
        return Err(bad());
    }
    let (a, b, c) = (parts[0], parts[1], parts[2]);
    if t.len() > 10 && !(t.as_bytes()[10] == b'T' || t.as_bytes()[10] == b' ') {
        return Err(bad());
    }
    if a.len() == 4 {
        return match (num(a), num(b), num(c)) {
            (Some(y), Some(m), Some(d)) => ymd(y, m, d),
            _ => Err(bad()),
        };
    }
    if c.len() != 4 || t.len() > 10 {
        return Err(bad());
    }
    let (Some(x), Some(y2), Some(year)) = (num(a), num(b), num(c)) else {
        return Err(bad());
    };
    if head.contains('.') {
        return ymd(year, y2, x);
    }
    match (x > 12, y2 > 12) {
        (true, false) => ymd(year, y2, x),
        (false, true) => ymd(year, x, y2),
        _ => Err(format!(
            "{t:?} could be read two ways: write it as YYYY-MM-DD"
        )),
    }
}

/// Homebox's own date reader: `YYYY-MM-DD`, `MM/DD/YYYY` (always month first, as Go's layout
/// `01/02/2006` says), `YYYY/MM/DD`, RFC 3339.
pub fn homebox_date(raw: &str) -> Result<Date, String> {
    let t = raw.trim();
    let parts: Vec<&str> = t.split('/').collect();
    if parts.len() == 3 && parts[2].len() == 4 {
        let n = |s: &str| s.parse::<u8>().ok();
        let year = parts[2].parse::<i32>().ok();
        if let (Some(m), Some(d), Some(y)) = (n(parts[0]), n(parts[1]), year)
            && let Ok(month) = Month::try_from(m)
            && let Ok(on) = Date::from_calendar_date(y, month, d)
        {
            return Ok(on);
        }
        return Err(format!("{t:?} is not a date"));
    }
    date(t)
}

/// A yes. Anything that is neither a yes nor a no is kept as written by the caller.
pub fn truthy(raw: &str) -> Option<bool> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "true" | "yes" | "y" | "1" | "x" | "ja" | "✓" => Some(true),
        "" | "false" | "no" | "n" | "0" | "nein" => Some(false),
        _ => None,
    }
}

/// A list cell, `a; b ;c`, trimmed, empties dropped, first occurrence kept. At most `max + 1`
/// distinct entries: the caller refuses a cell that reaches `max + 1`, so reading on would only
/// spend memory on a row that is already refused (an 8 MiB cell is a million entries).
pub fn list(raw: &str, max: usize) -> Vec<String> {
    let mut seen: HashSet<&str> = HashSet::new();
    let mut out: Vec<String> = Vec::new();
    for part in raw.split(';').map(str::trim).filter(|p| !p.is_empty()) {
        if out.len() > max {
            break;
        }
        if seen.insert(part) {
            out.push(part.to_owned());
        }
    }
    out
}

/// The most levels a location path may have. Each level is a container the import makes.
pub const MAX_PATH_DEPTH: usize = 32;

/// A location path, `Garage > Shelf 2 > Box A` (or Homebox's `Home / Garage`), trimmed, empty
/// segments dropped. At most [`MAX_PATH_DEPTH`]` + 1` segments, for the same reason as [`list`].
pub fn path(raw: &str, sep: char) -> Vec<String> {
    raw.split(sep)
        .map(str::trim)
        .filter(|p| !p.is_empty())
        .take(MAX_PATH_DEPTH + 1)
        .map(str::to_owned)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use time::macros::date;

    #[test]
    fn the_separator_is_the_one_the_header_uses_most() {
        assert_eq!(separator("a,b,c\n1;2;3;4;5"), b',');
        assert_eq!(separator("Name;Ort;Preis\n"), b';');
        assert_eq!(separator("a\tb\tc"), b'\t');
        assert_eq!(
            separator("\"a;b\",c\n"),
            b',',
            "a quoted separator does not count"
        );
    }

    /// Mutation: drop the BOM strip in `decode` -> the first header is "\u{feff}HB.name" and
    /// this assertion fails.
    #[test]
    fn a_byte_order_mark_is_not_part_of_the_first_header() {
        let text = decode(b"\xEF\xBB\xBFHB.name,HB.location\nA,B\n").unwrap();
        let (header, rows) = rows(text, b',', 10).unwrap();
        assert_eq!(header[0], "HB.name");
        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].line, 2);
    }

    #[test]
    fn latin1_bytes_are_a_sentence_not_mojibake() {
        assert!(decode(b"Name\nK\xe4se\n").is_err());
    }

    #[test]
    fn blank_rows_are_dropped_and_the_row_cap_is_a_refusal() {
        let (_, r) = rows("n\na\n,\n\nb\n", b',', 10).unwrap();
        assert_eq!(r.len(), 2);
        assert_eq!(r[1].line, 5);
        assert!(rows("n\na\nb\nc\n", b',', 2).is_err());
        assert!(rows("n\n", b',', 2).is_err(), "a header alone is refused");
    }

    #[test]
    fn quantities_are_whole() {
        assert_eq!(quantity(""), Ok(1));
        assert_eq!(quantity(" 3 "), Ok(3));
        assert_eq!(quantity("2.0"), Ok(2));
        assert!(quantity("1.5").is_err());
        assert!(quantity("lots").is_err());
    }

    /// Mutation: treat the last separator as decimal always (drop the three-digit rule) ->
    /// `1,234` is 1.234 -> fails.
    #[test]
    fn prices_read_the_way_people_write_them() {
        assert_eq!(price_minor("12.50"), Ok(1250));
        assert_eq!(price_minor("12,5"), Ok(1250));
        assert_eq!(price_minor("1.234,56"), Ok(123_456));
        assert_eq!(price_minor("1,234.56"), Ok(123_456));
        assert_eq!(price_minor("1,234"), Ok(123_400));
        assert_eq!(price_minor("€ 7"), Ok(700));
        assert_eq!(price_minor("0"), Ok(0));
        assert!(price_minor("-3").is_err());
        assert!(
            price_minor("1.999").is_ok(),
            "1.999 is a thousand nine hundred ninety-nine"
        );
        assert!(price_minor("1.2345").is_err());
        assert!(price_minor("abc").is_err());
        assert_eq!(float_minor("19.990000000000002"), Ok(1999));
        assert!(float_minor("-1").is_err());
    }

    /// Mutation: accept `a/b/YYYY` month-first when both are <= 12 -> the ambiguous case parses.
    #[test]
    fn dates_that_could_be_read_two_ways_are_refused() {
        assert_eq!(date("2024-03-04"), Ok(date!(2024 - 03 - 04)));
        assert_eq!(date("2024-03-04T10:00:00Z"), Ok(date!(2024 - 03 - 04)));
        assert_eq!(date("2024/03/04"), Ok(date!(2024 - 03 - 04)));
        assert_eq!(date("04.03.2024"), Ok(date!(2024 - 03 - 04)));
        assert_eq!(date("13/03/2024"), Ok(date!(2024 - 03 - 13)));
        assert_eq!(date("03/13/2024"), Ok(date!(2024 - 03 - 13)));
        assert!(date("03/04/2024").is_err());
        assert!(date("2024-02-30").is_err());
        assert!(date("yesterday").is_err());
        assert_eq!(homebox_date("03/04/2024"), Ok(date!(2024 - 03 - 04)));
    }

    #[test]
    fn homebox_formula_quotes_come_off_and_nothing_else_does() {
        assert_eq!(unquote_formula("'=SUM(A1)"), "=SUM(A1)");
        assert_eq!(unquote_formula("'-5"), "-5");
        assert_eq!(unquote_formula("'tis"), "'tis");
        assert_eq!(unquote_formula("plain"), "plain");
    }

    #[test]
    fn lists_and_paths_trim_and_drop_empties() {
        assert_eq!(list(" L1 ; L2;;L1 ", 100), vec!["L1", "L2"]);
        assert_eq!(
            path("Path /To/ Location 2", '/'),
            vec!["Path", "To", "Location 2"]
        );
        assert_eq!(path("Garage > Shelf 2 > ", '>'), vec!["Garage", "Shelf 2"]);
    }

    /// MUST-RUN (limits, adversary H1/H2). A list or a path stops one past its cap: an 8 MiB
    /// cell of `a;b;c;...` or `a/b/c/...` is a refused row, not a million strings first.
    /// Mutations: drop the `break` in `list` -> 1000 entries; drop the `take` in `path` -> 100.
    #[test]
    fn lists_and_paths_stop_one_past_their_cap() {
        let many: Vec<String> = (0..1000).map(|i| format!("t{i}")).collect();
        assert_eq!(list(&many.join(";"), 100).len(), 101);
        assert_eq!(
            list(&"a;".repeat(5000), 100),
            vec!["a"],
            "duplicates are not counted"
        );
        assert_eq!(
            path(&many[..100].join(" / "), '/').len(),
            MAX_PATH_DEPTH + 1
        );
    }

    /// MUST-RUN (limits, adversary H3). A line wider than [`MAX_CSV_COLUMNS`] -- the header or
    /// any row -- refuses the file. Mutation: drop the width check -> both wide files are read.
    #[test]
    fn a_line_wider_than_the_column_cap_refuses_the_file() {
        let header = |n: usize| {
            (0..n)
                .map(|i| format!("c{i}"))
                .collect::<Vec<_>>()
                .join(",")
        };
        let fine = format!(
            "{}\n{}\n",
            header(MAX_CSV_COLUMNS),
            "x,".repeat(MAX_CSV_COLUMNS - 1)
        );
        assert_eq!(rows(&fine, b',', 10).unwrap().0.len(), MAX_CSV_COLUMNS);
        let wide_header = format!("{}\nx\n", header(MAX_CSV_COLUMNS + 1));
        let wide_row = format!("Name\n{}\n", "x,".repeat(MAX_CSV_COLUMNS));
        for text in [wide_header, wide_row] {
            let Err(AppError::Validation(f)) = rows(&text, b',', 10) else {
                panic!("a line past the cap is refused");
            };
            assert_eq!(f[0].field, "file");
            assert!(f[0].message.contains("more than 512 cells"), "{f:?}");
        }
    }
}
