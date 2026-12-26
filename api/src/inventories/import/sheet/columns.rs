//! Which column means what: Homebox's fixed headers, a generic spreadsheet's guessed or chosen
//! targets, and one row turned into a [`Draft`] through them.

use std::collections::{BTreeMap, HashSet};

use serde::{Deserialize, Serialize};
use time::Date;

use crate::error::{AppError, AppResult};
use crate::inventories::import::sheet::read;
use crate::items::queries::PROPERTY_VALUE_MAX;
use crate::items::tags::MAX_TAGS;

/// What a column becomes. One vocabulary for both formats, so the report can show a Homebox
/// file's columns the same way it shows a spreadsheet's.
#[derive(
    Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize, utoipa::ToSchema,
)]
#[serde(rename_all = "snake_case")]
pub enum CsvTarget {
    Name,
    /// A place path; every segment becomes a container item.
    Location,
    Description,
    /// Appended to the description after a blank line.
    Notes,
    Quantity,
    /// The item's number, e.g. `000-001`.
    Number,
    /// Scannable NFC/QR tags, `;`-separated, unique in the inventory.
    Tags,
    /// Labels, `;`-separated, kept as the property `Labels`.
    Labels,
    Price,
    Currency,
    PurchasedOn,
    Shop,
    WarrantyUntil,
    /// A property named after the column.
    Property,
    /// A property named after the column, set to `Yes` when the cell says yes.
    Flag,
    /// This row's id, for `parent_ref`.
    ImportRef,
    /// The `import_ref` of the item this row is inside.
    ParentRef,
    Ignore,
}

impl CsvTarget {
    /// The targets a row has at most one of.
    fn single(self) -> bool {
        !matches!(
            self,
            CsvTarget::Tags
                | CsvTarget::Labels
                | CsvTarget::Property
                | CsvTarget::Flag
                | CsvTarget::Ignore
        )
    }

    pub fn parse(word: &str) -> Option<CsvTarget> {
        serde_json::from_value(serde_json::Value::String(word.trim().to_owned())).ok()
    }
}

/// One column: its header, what it becomes, and -- for a property or a flag -- the key.
#[derive(Debug, Clone)]
pub struct Column {
    pub header: String,
    pub target: CsvTarget,
    pub key: String,
    /// Homebox writes `0` for a price nobody entered.
    pub zero_is_empty: bool,
}

/// How the cells of one format are read.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Dialect {
    Homebox,
    Generic,
}

impl Dialect {
    fn location_separator(self) -> char {
        match self {
            Dialect::Homebox => '/',
            Dialect::Generic => '>',
        }
    }
}

fn column(header: &str, target: CsvTarget, key: &str) -> Column {
    Column {
        header: header.to_owned(),
        target,
        key: key.to_owned(),
        zero_is_empty: false,
    }
}

/// Homebox's headers (`reporting/io_row.go`, `ExportCSVRow`), each to its target. A header this
/// list does not know is ignored, as Homebox's own reader ignores it.
pub fn homebox(header: &[String]) -> AppResult<Vec<Column>> {
    if !header.iter().any(|h| h == "HB.name") {
        return Err(AppError::field(
            "format",
            "is not a Homebox export: there is no HB.name column",
        ));
    }
    Ok(header
        .iter()
        .map(|h| {
            let (target, key) = match h.as_str() {
                "HB.name" => (CsvTarget::Name, ""),
                "HB.location" => (CsvTarget::Location, ""),
                "HB.description" => (CsvTarget::Description, ""),
                "HB.notes" => (CsvTarget::Notes, ""),
                "HB.quantity" => (CsvTarget::Quantity, ""),
                "HB.asset_id" => (CsvTarget::Number, ""),
                "HB.labels" | "HB.tags" => (CsvTarget::Labels, "Labels"),
                "HB.purchase_price" => (CsvTarget::Price, ""),
                "HB.purchase_from" => (CsvTarget::Shop, ""),
                "HB.purchase_date" | "HB.purchase_time" => (CsvTarget::PurchasedOn, ""),
                "HB.warranty_expires" => (CsvTarget::WarrantyUntil, ""),
                "HB.import_ref" => (CsvTarget::ImportRef, ""),
                "HB.parent_import_ref" => (CsvTarget::ParentRef, ""),
                "HB.manufacturer" => (CsvTarget::Property, "Manufacturer"),
                "HB.model_number" => (CsvTarget::Property, "Model number"),
                "HB.serial_number" => (CsvTarget::Property, "Serial number"),
                "HB.warranty_details" => (CsvTarget::Property, "Warranty details"),
                "HB.sold_to" => (CsvTarget::Property, "Sold to"),
                "HB.sold_price" => (CsvTarget::Property, "Sold price"),
                "HB.sold_date" | "HB.sold_time" => (CsvTarget::Property, "Sold on"),
                "HB.sold_notes" => (CsvTarget::Property, "Sold notes"),
                "HB.insured" => (CsvTarget::Flag, "Insured"),
                "HB.archived" => (CsvTarget::Flag, "Archived"),
                "HB.lifetime_warranty" => (CsvTarget::Flag, "Lifetime warranty"),
                other => match other.strip_prefix("HB.field.") {
                    Some(name) => (CsvTarget::Property, name),
                    None => (CsvTarget::Ignore, ""),
                },
            };
            let mut c = column(h, target, key);
            c.zero_is_empty = matches!(h.as_str(), "HB.purchase_price" | "HB.sold_price");
            c
        })
        .collect())
}

/// A generic header's best guess. Spreadsheets mean labels by "tags", so that is `labels`: a
/// taldro tag is a scannable code and only an explicit choice makes a column one.
pub fn guess(header: &str) -> CsvTarget {
    let h: String = header
        .trim()
        .to_lowercase()
        .replace(['_', '-'], " ")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ");
    match h.as_str() {
        "" => CsvTarget::Ignore,
        "name" | "item" | "item name" | "title" | "thing" => CsvTarget::Name,
        "location" | "place" | "room" | "where" | "path" | "location path" => CsvTarget::Location,
        "description" | "desc" => CsvTarget::Description,
        "notes" | "note" | "comment" | "comments" => CsvTarget::Notes,
        "quantity" | "qty" | "count" | "amount" => CsvTarget::Quantity,
        "number" | "asset id" | "asset" | "item number" => CsvTarget::Number,
        "tags" | "labels" | "label" | "category" | "categories" => CsvTarget::Labels,
        "price" | "purchase price" | "cost" => CsvTarget::Price,
        "currency" => CsvTarget::Currency,
        "purchase date" | "purchased" | "purchased on" | "bought" | "bought on" | "date" => {
            CsvTarget::PurchasedOn
        }
        "shop" | "store" | "vendor" | "seller" | "purchased from" | "purchase from" => {
            CsvTarget::Shop
        }
        "warranty" | "warranty until" | "warranty expires" | "warranty end" => {
            CsvTarget::WarrantyUntil
        }
        _ => CsvTarget::Property,
    }
}

/// A generic file's columns: the client's `columns` list when it sent one, the guesses when not.
pub fn generic(header: &[String], chosen: Option<&str>) -> AppResult<Vec<Column>> {
    let targets: Vec<CsvTarget> = match chosen {
        None => header.iter().map(|h| guess(h)).collect(),
        Some(list) => {
            let words: Vec<&str> = list.split(',').collect();
            if words.len() != header.len() {
                return Err(AppError::field(
                    "columns",
                    &format!("names {} targets for {} columns", words.len(), header.len()),
                ));
            }
            let mut out = Vec::with_capacity(words.len());
            for w in words {
                match CsvTarget::parse(w) {
                    Some(t) => out.push(t),
                    None => {
                        return Err(AppError::field(
                            "columns",
                            &format!("{:?} is not a column target", w.trim()),
                        ));
                    }
                }
            }
            out
        }
    };
    let columns: Vec<Column> = header
        .iter()
        .zip(targets)
        .map(|(h, t)| {
            let key = match t {
                CsvTarget::Labels => "Labels",
                _ => h.as_str(),
            };
            column(h, t, key)
        })
        .collect();
    let mut seen: Vec<CsvTarget> = Vec::new();
    for c in &columns {
        if c.target.single() {
            if seen.contains(&c.target) {
                return Err(AppError::field(
                    "columns",
                    &format!(
                        "{:?} is chosen for more than one column",
                        target_word(c.target)
                    ),
                ));
            }
            seen.push(c.target);
        }
    }
    if !seen.contains(&CsvTarget::Name) {
        return Err(AppError::field(
            "columns",
            "has no name column: choose which column holds each item's name",
        ));
    }
    Ok(columns)
}

pub fn target_word(t: CsvTarget) -> String {
    serde_json::to_value(t)
        .ok()
        .and_then(|v| v.as_str().map(str::to_owned))
        .unwrap_or_default()
}

/// One problem with one row: the file's line number (the header is line 1), the column it is in
/// when it is in one, and the sentence.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct CsvRowError {
    pub row: u64,
    pub column: Option<String>,
    pub message: String,
}

/// A row, read through the columns: every cell parsed, every value still unvalidated against
/// taldro's own rules (that is `build`'s job, through the validators every write uses).
#[derive(Debug, Default)]
pub struct Draft {
    pub line: u64,
    pub name: String,
    pub location: Vec<String>,
    pub description: String,
    pub quantity: i32,
    pub number: Option<String>,
    pub tags: Vec<String>,
    pub properties: BTreeMap<String, String>,
    pub price_minor: Option<i64>,
    pub currency: Option<String>,
    pub purchased_on: Option<Date>,
    pub shop: Option<String>,
    pub warranty_until: Option<Date>,
    pub import_ref: Option<String>,
    pub parent_ref: Option<String>,
    pub errors: Vec<CsvRowError>,
    /// Which header each value came from, for the error a validator raises later.
    pub header_of: BTreeMap<CsvTarget, String>,
}

impl Draft {
    pub fn fail(&mut self, column: Option<&str>, message: &str) {
        self.errors.push(CsvRowError {
            row: self.line,
            column: column.map(str::to_owned),
            message: message.to_owned(),
        });
    }
}

/// One row through the columns.
pub fn draft(row: &read::Row, columns: &[Column], dialect: Dialect) -> Draft {
    let mut d = Draft {
        line: row.line,
        quantity: 1,
        ..Draft::default()
    };
    if row.cells.len() != columns.len() {
        d.fail(
            None,
            &format!(
                "has {} cells and the header has {}",
                row.cells.len(),
                columns.len()
            ),
        );
        return d;
    }
    let mut notes = String::new();
    let mut labels: Vec<String> = Vec::new();
    let mut seen_tags: HashSet<String> = HashSet::new();
    let mut seen_labels: HashSet<String> = HashSet::new();
    for (c, raw) in columns.iter().zip(&row.cells) {
        let cell = match dialect {
            Dialect::Homebox => read::unquote_formula(raw),
            Dialect::Generic => raw.as_str(),
        };
        let t = cell.trim();
        let h = Some(c.header.as_str());
        d.header_of.insert(c.target, c.header.clone());
        if t.is_empty() {
            continue;
        }
        match c.target {
            CsvTarget::Ignore => {}
            // Not trimmed here: the validator trims and counts, as on every other write.
            CsvTarget::Name => d.name = cell.to_owned(),
            CsvTarget::Location => {
                d.location = read::path(t, dialect.location_separator());
                if d.location.len() > read::MAX_PATH_DEPTH {
                    d.location.clear();
                    d.fail(h, &format!("has more than {} levels", read::MAX_PATH_DEPTH));
                }
            }
            CsvTarget::Description => d.description = cell.to_owned(),
            CsvTarget::Notes => notes = cell.to_owned(),
            CsvTarget::Quantity => match read::quantity(t) {
                Ok(q) => d.quantity = q,
                Err(m) => d.fail(h, &m),
            },
            CsvTarget::Number => {
                let none = dialect == Dialect::Homebox && (t == "000-000" || t == "0");
                if !none {
                    d.number = Some(t.to_owned());
                }
            }
            // Counted and capped before anything else looks at them: the validators' limits
            // (100 tags, 4096 characters a property) come later, after work that grows with
            // the list.
            CsvTarget::Tags => {
                for tag in read::list(t, MAX_TAGS) {
                    if seen_tags.insert(tag.clone()) {
                        d.tags.push(tag);
                    }
                }
                if d.tags.len() > MAX_TAGS {
                    d.tags.clear();
                    d.fail(h, &format!("has more than {MAX_TAGS} tags"));
                }
            }
            CsvTarget::Labels => {
                if t.chars().count() > PROPERTY_VALUE_MAX {
                    d.fail(
                        h,
                        &format!("is longer than {PROPERTY_VALUE_MAX} characters"),
                    );
                    continue;
                }
                for l in read::list(t, PROPERTY_VALUE_MAX) {
                    if seen_labels.insert(l.clone()) {
                        labels.push(l);
                    }
                }
            }
            CsvTarget::Price => {
                let parsed = match dialect {
                    Dialect::Homebox => read::float_minor(t),
                    Dialect::Generic => read::price_minor(t),
                };
                match parsed {
                    Ok(0) if c.zero_is_empty => {}
                    Ok(p) => d.price_minor = Some(p),
                    Err(m) => d.fail(h, &m),
                }
            }
            CsvTarget::Currency => d.currency = Some(t.to_uppercase()),
            CsvTarget::PurchasedOn | CsvTarget::WarrantyUntil => {
                let parsed = match dialect {
                    Dialect::Homebox => read::homebox_date(t),
                    Dialect::Generic => read::date(t),
                };
                match (parsed, c.target) {
                    (Ok(on), CsvTarget::PurchasedOn) => d.purchased_on = Some(on),
                    (Ok(on), _) => d.warranty_until = Some(on),
                    (Err(m), _) => d.fail(h, &m),
                }
            }
            CsvTarget::Shop => d.shop = Some(cell.to_owned()),
            CsvTarget::ImportRef => d.import_ref = Some(t.to_owned()),
            CsvTarget::ParentRef => d.parent_ref = Some(t.to_owned()),
            CsvTarget::Property => {
                if c.zero_is_empty && read::float_minor(t) == Ok(0) {
                    continue;
                }
                add_property(&mut d.properties, &c.key, cell);
            }
            CsvTarget::Flag => match read::truthy(t) {
                Some(true) => add_property(&mut d.properties, &c.key, "Yes"),
                Some(false) => {}
                None => add_property(&mut d.properties, &c.key, cell),
            },
        }
    }
    if !notes.trim().is_empty() {
        d.description = if d.description.trim().is_empty() {
            notes
        } else {
            format!("{}\n\n{notes}", d.description.trim_end())
        };
    }
    if !labels.is_empty() {
        add_property(&mut d.properties, "Labels", &labels.join("; "));
    }
    if d.name.trim().is_empty() && d.errors.is_empty() {
        let col = d.header_of.get(&CsvTarget::Name).cloned();
        d.fail(col.as_deref(), "is empty: every item needs a name");
    }
    d
}

/// A repeated key -- Homebox writes a custom field once per value -- is one property with the
/// values joined, never a second key that a later one silently overwrites.
fn add_property(props: &mut BTreeMap<String, String>, key: &str, value: &str) {
    match props.get_mut(key) {
        Some(existing) => {
            existing.push_str("; ");
            existing.push_str(value);
        }
        None => {
            props.insert(key.to_owned(), value.to_owned());
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hdr(cols: &[&str]) -> Vec<String> {
        cols.iter().map(|s| (*s).to_owned()).collect()
    }

    fn row(cells: &[&str]) -> read::Row {
        read::Row {
            line: 2,
            cells: cells.iter().map(|s| (*s).to_owned()).collect(),
        }
    }

    /// Mutation: map `HB.labels` to `CsvTarget::Tags` -> labels shared by two items collide as
    /// scannable tags; here the property is missing and the tags are set.
    #[test]
    fn homebox_labels_are_a_property_and_never_scannable_tags() {
        let h = hdr(&["HB.name", "HB.labels", "HB.location"]);
        let cols = homebox(&h).unwrap();
        let d = draft(
            &row(&["Drill", "Tools; Power", "Home / Garage"]),
            &cols,
            Dialect::Homebox,
        );
        assert!(d.errors.is_empty(), "{:?}", d.errors);
        assert!(d.tags.is_empty(), "a label is not a scannable tag");
        assert_eq!(
            d.properties.get("Labels").map(String::as_str),
            Some("Tools; Power")
        );
        assert_eq!(d.location, vec!["Home", "Garage"]);
    }

    #[test]
    fn homebox_zero_price_and_zero_asset_id_mean_none_and_custom_fields_join() {
        let h = hdr(&[
            "HB.name",
            "HB.purchase_price",
            "HB.asset_id",
            "HB.field.Colour",
            "HB.field.Colour",
            "HB.insured",
            "HB.archived",
            "HB.notes",
            "HB.description",
            "HB.url",
        ]);
        let cols = homebox(&h).unwrap();
        let d = draft(
            &row(&[
                "Lamp",
                "0",
                "000-000",
                "red",
                "blue",
                "true",
                "false",
                "'=hidden",
                "Desk lamp",
                "http://hb/x",
            ]),
            &cols,
            Dialect::Homebox,
        );
        assert!(d.errors.is_empty(), "{:?}", d.errors);
        assert_eq!(d.price_minor, None);
        assert_eq!(d.number, None);
        assert_eq!(
            d.properties.get("Colour").map(String::as_str),
            Some("red; blue")
        );
        assert_eq!(d.properties.get("Insured").map(String::as_str), Some("Yes"));
        assert!(!d.properties.contains_key("Archived"));
        assert_eq!(d.description, "Desk lamp\n\n=hidden");
    }

    #[test]
    fn a_file_without_hb_name_is_not_a_homebox_export() {
        assert!(homebox(&hdr(&["Name", "Location"])).is_err());
    }

    #[test]
    fn generic_headers_are_guessed_and_tags_mean_labels() {
        let h = hdr(&[
            "Item Name",
            "Location",
            "Qty",
            "Tags",
            "Purchase Price",
            "Colour",
            "",
        ]);
        let cols = generic(&h, None).unwrap();
        let t: Vec<CsvTarget> = cols.iter().map(|c| c.target).collect();
        assert_eq!(
            t,
            vec![
                CsvTarget::Name,
                CsvTarget::Location,
                CsvTarget::Quantity,
                CsvTarget::Labels,
                CsvTarget::Price,
                CsvTarget::Property,
                CsvTarget::Ignore
            ]
        );
    }

    /// Mutation: drop the `single()` duplicate check -> two name columns are accepted.
    #[test]
    fn chosen_columns_are_checked() {
        let h = hdr(&["a", "b"]);
        assert!(generic(&h, Some("name,name")).is_err(), "two name columns");
        assert!(
            generic(&h, Some("name")).is_err(),
            "one target for two columns"
        );
        assert!(generic(&h, Some("name,wat")).is_err(), "an unknown target");
        assert!(generic(&h, Some("property,ignore")).is_err(), "no name");
        let ok = generic(&h, Some("name, tags")).unwrap();
        assert_eq!(ok[1].target, CsvTarget::Tags);
    }

    #[test]
    fn a_row_with_the_wrong_number_of_cells_is_one_error() {
        let cols = generic(&hdr(&["name", "qty"]), None).unwrap();
        let d = draft(&row(&["only one"]), &cols, Dialect::Generic);
        assert_eq!(d.errors.len(), 1);
        let d = draft(&row(&["", "2"]), &cols, Dialect::Generic);
        assert_eq!(d.errors.len(), 1, "a missing name is an error");
        let d = draft(&row(&["x", "1.5"]), &cols, Dialect::Generic);
        assert_eq!(d.errors[0].column.as_deref(), Some("qty"));
    }

    /// MUST-RUN (limits, adversary H1). A path past [`read::MAX_PATH_DEPTH`] levels is a row
    /// error, in both dialects, and leaves no location behind for the plan to build.
    /// Mutation: drop the depth check in `draft` -> the 33-level row drafts cleanly.
    #[test]
    fn a_location_deeper_than_the_cap_is_a_row_error() {
        let levels = |n: usize, sep: &str| {
            (0..n)
                .map(|i| format!("L{i}"))
                .collect::<Vec<_>>()
                .join(sep)
        };
        let g = generic(&hdr(&["Name", "Location"]), None).unwrap();
        let ok = draft(
            &row(&["x", &levels(read::MAX_PATH_DEPTH, " > ")]),
            &g,
            Dialect::Generic,
        );
        assert!(ok.errors.is_empty(), "{:?}", ok.errors);
        assert_eq!(ok.location.len(), read::MAX_PATH_DEPTH);
        let deep = draft(&row(&["x", &levels(10_000, ">")]), &g, Dialect::Generic);
        assert_eq!(deep.errors.len(), 1, "{:?}", deep.errors);
        assert_eq!(deep.errors[0].column.as_deref(), Some("Location"));
        assert!(deep.errors[0].message.contains("more than 32 levels"));
        assert!(deep.location.is_empty());
        let hb = homebox(&hdr(&["HB.name", "HB.location"])).unwrap();
        let deep = draft(&row(&["x", &levels(33, "/")]), &hb, Dialect::Homebox);
        assert_eq!(deep.errors.len(), 1, "{:?}", deep.errors);
    }

    /// MUST-RUN (limits, adversary H2). Tags past 100 and a labels cell past 4096 characters are
    /// row errors in `draft`, before the list is deduplicated or joined -- across columns too.
    /// Mutations: drop the tag-count check -> 101 tags draft cleanly; drop the labels length
    /// check -> the long labels cell drafts cleanly.
    #[test]
    fn tags_and_labels_past_their_limits_are_row_errors() {
        let tags = |from: usize, n: usize| {
            (from..from + n)
                .map(|i| format!("T{i}"))
                .collect::<Vec<_>>()
                .join(";")
        };
        let one = generic(&hdr(&["Name", "Scan tags"]), Some("name,tags")).unwrap();
        let ok = draft(&row(&["x", &tags(0, 100)]), &one, Dialect::Generic);
        assert!(ok.errors.is_empty(), "{:?}", ok.errors);
        assert_eq!(ok.tags.len(), 100);
        let over = draft(&row(&["x", &tags(0, 100_000)]), &one, Dialect::Generic);
        assert_eq!(over.errors.len(), 1, "{:?}", over.errors);
        assert!(over.errors[0].message.contains("more than 100 tags"));
        let two = generic(&hdr(&["Name", "A", "B"]), Some("name,tags,tags")).unwrap();
        let split = draft(
            &row(&["x", &tags(0, 60), &tags(60, 60)]),
            &two,
            Dialect::Generic,
        );
        assert_eq!(
            split.errors.len(),
            1,
            "tags count across columns: {:?}",
            split.errors
        );

        let labels = generic(&hdr(&["Name", "Labels"]), Some("name,labels")).unwrap();
        let long = draft(&row(&["x", &"ab;".repeat(1366)]), &labels, Dialect::Generic);
        assert_eq!(long.errors.len(), 1, "{:?}", long.errors);
        assert!(long.errors[0].message.contains("longer than 4096"));
        let fine = draft(&row(&["x", &"ab;".repeat(1365)]), &labels, Dialect::Generic);
        assert!(fine.errors.is_empty(), "{:?}", fine.errors);
    }
}
