//! The rows, judged and turned into the document the archive import already knows how to write.
//!
//! Judged twice, on purpose. Here, per row and without a database, through the same validators an
//! ordinary write uses -- so a dry run can name every bad row at once. Then again by
//! `import::replay` while it writes, which is the authority; a disagreement between the two is a
//! 422 naming the row rather than a wrong inventory.

use std::collections::{BTreeMap, HashMap};

use time::{Date, OffsetDateTime};
use uuid::Uuid;

use crate::error::{AppError, FieldError};
use crate::inventories::export::model::{FORMAT, VERSION};
use crate::inventories::import::document::{
    ImportDocument, ImportInventory, ImportItem, ImportPurchase,
};
use crate::inventories::import::sheet::columns::{CsvRowError, CsvTarget, Draft};
use crate::inventories::model::Numbering;
use crate::items::{numbers, purchase, queries, tags};
use crate::validate::{Validator, fold_key};

/// What the report shows of one row that will be imported.
#[derive(Debug, Clone, serde::Serialize, utoipa::ToSchema)]
pub struct CsvPreviewRow {
    pub row: u64,
    pub name: String,
    /// The place path it goes into, outermost first. Empty: the top level, or inside `inside`.
    pub location: Vec<String>,
    /// The name of the item (another row) it goes inside, from `HB.parent_import_ref`.
    pub inside: Option<String>,
    pub quantity: i32,
    pub number: Option<String>,
}

pub struct Plan {
    pub doc: ImportDocument,
    /// `doc.items[i]` came from this line of the file (a container: the first row that named it).
    pub lines: Vec<u64>,
    pub rows: usize,
    pub items: usize,
    pub containers: usize,
    pub errors: Vec<CsvRowError>,
    pub preview: Vec<CsvPreviewRow>,
}

/// How many rows the report previews.
pub const PREVIEW_ROWS: usize = 50;

pub struct Settings<'a> {
    pub inventory_name: &'a str,
    pub currency: Option<&'a str>,
    pub today: Date,
    pub now: OffsetDateTime,
}

/// One validated row, ready to become an item.
struct Valid {
    line: u64,
    name: String,
    description: String,
    quantity: i32,
    number: Option<String>,
    tags: Vec<String>,
    properties: BTreeMap<String, String>,
    purchase: Option<ImportPurchase>,
    location: Vec<String>,
    import_ref: Option<String>,
    parent_ref: Option<String>,
}

pub fn plan(drafts: Vec<Draft>, s: &Settings<'_>) -> Plan {
    let rows = drafts.len();
    let mut errors: Vec<CsvRowError> = Vec::new();
    let mut valid: Vec<Valid> = Vec::new();
    // One namespace for numbers and tags, as in `item_tags`: the string's key (`fold_key`, the
    // in-process twin of `taldro_tag_key`) to the row holding it, so `BOX` after `box` is the
    // row error the dry run shows and not a 422 from inside the transaction.
    let mut claimed: HashMap<String, u64> = HashMap::new();
    let mut refs: HashMap<String, u64> = HashMap::new();

    for mut d in drafts {
        let checked = validate(&mut d, s);
        if d.errors.is_empty()
            && let Some(v) = checked
        {
            // Cross-row rules, against the rows already accepted, in file order.
            let mut clash = Vec::new();
            for string in v.number.iter().chain(&v.tags) {
                if let Some(other) = claimed.get(&fold_key(string)) {
                    clash.push((
                        string.clone(),
                        format!("{string:?} is already used by row {other}"),
                    ));
                }
            }
            if let Some(n) = &v.number
                && v.tags.iter().any(|t| fold_key(t) == fold_key(n))
            {
                clash.push((
                    n.clone(),
                    format!("{n:?} is both this row's number and a tag"),
                ));
            }
            if let Some(r) = &v.import_ref
                && let Some(other) = refs.get(r)
            {
                let header = d.header_of.get(&CsvTarget::ImportRef).cloned();
                d.fail(
                    header.as_deref(),
                    &format!("{r:?} is already the id of row {other}"),
                );
            }
            for (string, message) in clash {
                let col = if v.number.as_deref() == Some(string.as_str()) {
                    CsvTarget::Number
                } else {
                    CsvTarget::Tags
                };
                let header = d.header_of.get(&col).cloned();
                d.fail(header.as_deref(), &message);
            }
            if d.errors.is_empty() {
                for string in v.number.iter().chain(&v.tags) {
                    claimed.insert(fold_key(string), v.line);
                }
                if let Some(r) = &v.import_ref {
                    refs.insert(r.clone(), v.line);
                }
                valid.push(v);
            }
        }
        errors.append(&mut d.errors);
    }

    // Nesting by `parent_ref`: each valid row to the valid row it names. A row in a loop is an
    // error and drops out; a row naming a row that is not here goes to its own location.
    let by_ref: HashMap<&str, usize> = valid
        .iter()
        .enumerate()
        .filter_map(|(i, v)| v.import_ref.as_deref().map(|r| (r, i)))
        .collect();
    let parent: Vec<Option<usize>> = valid
        .iter()
        .map(|v| v.parent_ref.as_deref().and_then(|r| by_ref.get(r).copied()))
        .collect();
    let looped = loops(&parent);
    for &i in &looped {
        errors.push(CsvRowError {
            row: valid[i].line,
            column: Some("HB.parent_import_ref".to_owned()),
            message: "is part of a loop: an item cannot be inside itself".to_owned(),
        });
    }
    errors.sort_by_key(|e| e.row);
    let mut keep = vec![true; valid.len()];
    for &i in &looped {
        keep[i] = false;
    }

    // The document: containers first, in the order the rows name them, then the rows.
    let mut items: Vec<ImportItem> = Vec::new();
    let mut lines: Vec<u64> = Vec::new();
    // A place is its name under its parent: one level of a path at a time, never the whole
    // prefix copied per level.
    let mut places: HashMap<(Option<Uuid>, String), Uuid> = HashMap::new();
    let row_ids: Vec<Uuid> = valid.iter().map(|_| Uuid::now_v7()).collect();
    let names: Vec<String> = valid.iter().map(|v| v.name.clone()).collect();
    let mut preview = Vec::new();
    let mut row_items: Vec<ImportItem> = Vec::new();
    let mut row_lines: Vec<u64> = Vec::new();
    for (i, v) in valid.into_iter().enumerate() {
        if !keep[i] {
            continue;
        }
        let nested = parent[i].filter(|&p| keep[p]);
        let parent_id = match nested {
            Some(p) => Some(row_ids[p]),
            None => {
                let mut up: Option<Uuid> = None;
                for segment in &v.location {
                    let id = *places.entry((up, segment.clone())).or_insert_with(|| {
                        let id = Uuid::now_v7();
                        items.push(item(id, up, segment.clone(), s.now));
                        lines.push(v.line);
                        id
                    });
                    up = Some(id);
                }
                up
            }
        };
        if preview.len() < PREVIEW_ROWS {
            preview.push(CsvPreviewRow {
                row: v.line,
                name: v.name.clone(),
                location: if nested.is_some() {
                    Vec::new()
                } else {
                    v.location.clone()
                },
                inside: nested.map(|p| names[p].clone()),
                quantity: v.quantity,
                number: v.number.clone(),
            });
        }
        let mut it = item(row_ids[i], parent_id, v.name, s.now);
        it.description = v.description;
        it.quantity = v.quantity;
        it.number = v.number;
        it.tags = v.tags;
        it.properties = v.properties;
        it.purchase = v.purchase;
        row_items.push(it);
        row_lines.push(v.line);
    }
    let containers = items.len();
    let kept = row_items.len();
    items.extend(row_items);
    lines.extend(row_lines);

    let doc = ImportDocument {
        format: FORMAT.to_owned(),
        version: VERSION,
        exported_at: s.now,
        exported_by: String::new(),
        inventory: ImportInventory {
            id: Uuid::now_v7(),
            name: s.inventory_name.to_owned(),
            numbering: Numbering::Auto,
            // The counter walks past every string the import claims, so 0 never reissues one.
            next_number: 0,
            reuse_numbers: false,
            created_at: s.now,
            default_warranty_months: 24,
        },
        members: Vec::new(),
        retired_numbers: Vec::new(),
        items,
    };
    Plan {
        doc,
        lines,
        rows,
        items: kept,
        containers,
        errors,
        preview,
    }
}

fn item(id: Uuid, parent_id: Option<Uuid>, name: String, now: OffsetDateTime) -> ImportItem {
    ImportItem {
        id,
        parent_id,
        name,
        description: String::new(),
        quantity: 1,
        number: None,
        tags: Vec::new(),
        properties: BTreeMap::new(),
        created_at: now,
        updated_at: now,
        // Never trashed: Homebox's "archived" is a property, because the trash is purged.
        deleted_at: None,
        image: None,
        purchase: None,
    }
}

/// Every index that sits on a loop of `parent`. Each index has at most one parent, so a walk from
/// each unvisited index either ends or meets its own path: linear, never recursive.
fn loops(parent: &[Option<usize>]) -> Vec<usize> {
    // 0 unvisited, 1 on the current walk, 2 finished.
    let mut state = vec![0u8; parent.len()];
    let mut out = Vec::new();
    for start in 0..parent.len() {
        let mut path = Vec::new();
        let mut at = Some(start);
        while let Some(i) = at {
            match state[i] {
                0 => {
                    state[i] = 1;
                    path.push(i);
                    at = parent[i];
                }
                1 => {
                    let from = path.iter().position(|&p| p == i).expect("on the path");
                    out.extend_from_slice(&path[from..]);
                    break;
                }
                _ => break,
            }
        }
        for p in path {
            state[p] = 2;
        }
    }
    out.sort_unstable();
    out
}

/// One row through taldro's own validators. `None` when a parse error already stands.
fn validate(d: &mut Draft, s: &Settings<'_>) -> Option<Valid> {
    if !d.errors.is_empty() {
        return None;
    }
    let headers = d.header_of.clone();
    let col = |t: CsvTarget| headers.get(&t).cloned().unwrap_or_default();
    let mut v = Validator::new();
    let name = v.text(
        &col(CsvTarget::Name),
        &d.name,
        queries::NAME_MIN,
        queries::NAME_MAX,
    );
    let description = v.long_text(
        &col(CsvTarget::Description),
        &d.description,
        queries::DESCRIPTION_MAX,
    );
    if !(queries::QUANTITY_MIN..=queries::QUANTITY_MAX).contains(&d.quantity) {
        v.fail(
            &col(CsvTarget::Quantity),
            &format!(
                "must be between {} and {}",
                queries::QUANTITY_MIN,
                queries::QUANTITY_MAX
            ),
        );
    }
    let location: Vec<String> = d
        .location
        .iter()
        .map(|seg| {
            v.text(
                &col(CsvTarget::Location),
                seg,
                queries::NAME_MIN,
                queries::NAME_MAX,
            )
        })
        .collect();
    let number = d.number.as_deref().map(|n| {
        v.text(
            &col(CsvTarget::Number),
            n,
            numbers::NUMBER_MIN,
            numbers::NUMBER_MAX,
        )
    });
    let tag_list = tags::validate_tags(&mut v, &d.tags);
    let properties = queries::validate_properties(&mut v, std::mem::take(&mut d.properties));
    let currency = d.currency.clone().or_else(|| s.currency.map(str::to_owned));
    let any_purchase = d.price_minor.is_some()
        || d.purchased_on.is_some()
        || d.shop.is_some()
        || d.warranty_until.is_some();
    let purchase = if !any_purchase {
        None
    } else if d.price_minor.is_some() && currency.is_none() {
        v.fail(
            &col(CsvTarget::Price),
            "has a price and no currency: choose the file's currency",
        );
        None
    } else {
        let write = purchase::PurchaseWrite {
            price_minor: d.price_minor,
            currency: d.price_minor.and(currency),
            purchased_on: d.purchased_on,
            shop: d.shop.clone(),
            warranty_until: d.warranty_until,
            warranty_source: d
                .warranty_until
                .map(|_| crate::ai::receipt::WarrantySource::Manual),
            receipt_id: None,
        };
        let p = purchase::validate(&mut v, "purchase", &write, s.today);
        Some(ImportPurchase {
            price_minor: p.price_minor,
            currency: p.currency,
            purchased_on: p.purchased_on,
            shop: p.shop,
            warranty_until: p.warranty_until,
            warranty_source: p.warranty_source,
            receipt: None,
        })
    };
    if let Err(AppError::Validation(found)) = v.finish() {
        for FieldError { field, message } in found {
            let column = column_of(d, &field);
            d.fail(Some(&column), &message);
        }
        return None;
    }
    Some(Valid {
        line: d.line,
        name,
        description,
        quantity: d.quantity,
        number,
        tags: tag_list,
        properties,
        purchase,
        location,
        import_ref: d.import_ref.take(),
        parent_ref: d.parent_ref.take(),
    })
}

/// The column a validator's field name stands for: the header it was given, the header behind a
/// `tags[i]` or a `purchase.*`, or the property's own key.
fn column_of(d: &Draft, field: &str) -> String {
    let header = |t: CsvTarget, fallback: &str| {
        d.header_of
            .get(&t)
            .cloned()
            .unwrap_or_else(|| fallback.to_owned())
    };
    if field == "tags" || field.starts_with("tags[") {
        return header(CsvTarget::Tags, "tags");
    }
    if let Some(key) = field.strip_prefix("properties.") {
        return key.to_owned();
    }
    match field.strip_prefix("purchase.") {
        Some("price_minor") => header(CsvTarget::Price, "price"),
        Some("currency") => header(CsvTarget::Currency, "currency"),
        Some("purchased_on") => header(CsvTarget::PurchasedOn, "purchased_on"),
        Some("shop") => header(CsvTarget::Shop, "shop"),
        Some("warranty_until" | "warranty_source") => {
            header(CsvTarget::WarrantyUntil, "warranty_until")
        }
        Some(other) => other.to_owned(),
        None => field.to_owned(),
    }
}

/// An error `replay` raised against `items[i]...`, renamed to the row it came from.
pub fn relabel(err: AppError, lines: &[u64]) -> AppError {
    match err {
        AppError::Validation(found) => AppError::Validation(
            found
                .into_iter()
                .map(|FieldError { field, message }| {
                    let row = field
                        .strip_prefix("items[")
                        .and_then(|rest| rest.split_once(']'))
                        .and_then(|(i, rest)| {
                            let i: usize = i.parse().ok()?;
                            Some((*lines.get(i)?, rest.trim_start_matches('.').to_owned()))
                        });
                    match row {
                        Some((line, rest)) => FieldError {
                            field: format!("row {line}: {rest}"),
                            message,
                        },
                        None => FieldError { field, message },
                    }
                })
                .collect(),
        ),
        other => other,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::inventories::import::sheet::columns::{self, Dialect};
    use crate::inventories::import::sheet::read;

    fn settings() -> Settings<'static> {
        Settings {
            inventory_name: "Home",
            currency: Some("EUR"),
            today: time::macros::date!(2026 - 12 - 25),
            now: time::macros::datetime!(2026-12-25 10:00 UTC),
        }
    }

    fn plan_of(csv: &str) -> Plan {
        let (header, rows) = read::rows(csv, b',', 1000).unwrap();
        let cols = columns::homebox(&header).unwrap();
        let drafts = rows
            .iter()
            .map(|r| columns::draft(r, &cols, Dialect::Homebox))
            .collect();
        plan(drafts, &settings())
    }

    /// Mutation: key `places` by the last segment instead of the whole path -> two `Shelf`s in
    /// different rooms become one container and `containers` is 3, not 4.
    #[test]
    fn each_distinct_location_path_is_made_once_and_nested() {
        let p = plan_of(
            "HB.name,HB.location\n\
             Drill,Home / Garage / Shelf\n\
             Saw,Home / Garage / Shelf\n\
             Book,Home / Study / Shelf\n",
        );
        assert!(p.errors.is_empty(), "{:?}", p.errors);
        assert_eq!(
            p.containers, 5,
            "Home, Garage, Garage/Shelf, Study, Study/Shelf"
        );
        assert_eq!(p.items, 3);
        let by_name = |n: &str| p.doc.items.iter().filter(|i| i.name == n).count();
        assert_eq!(by_name("Shelf"), 2, "a shelf per room");
        assert_eq!(by_name("Home"), 1);
        let drill = p.doc.items.iter().find(|i| i.name == "Drill").unwrap();
        let shelf = p
            .doc
            .items
            .iter()
            .find(|i| Some(i.id) == drill.parent_id)
            .unwrap();
        let garage = p
            .doc
            .items
            .iter()
            .find(|i| Some(i.id) == shelf.parent_id)
            .unwrap();
        assert_eq!(garage.name, "Garage");
    }

    /// Mutation: skip the `claimed` check -> the second `000-001` is accepted here and only
    /// fails inside the transaction.
    #[test]
    fn a_number_used_twice_is_an_error_on_the_second_row() {
        let p = plan_of("HB.name,HB.asset_id\nA,000-001\nB,000-001\nC,000-002\n");
        assert_eq!(p.errors.len(), 1, "{:?}", p.errors);
        assert_eq!(p.errors[0].row, 3);
        assert_eq!(p.errors[0].column.as_deref(), Some("HB.asset_id"));
        assert_eq!(p.items, 2);
    }

    /// The tag key across rows (security review 2026-12-25): the fullwidth spelling of a number an
    /// earlier row holds is the same number, and a row error here, where the dry run can show it.
    /// **MUST-RUN.** Mutation: `claimed.get(&fold_key(string))` -> `claimed.get(string)` -> the
    /// third row is accepted and only fails inside the transaction.
    #[test]
    fn a_number_in_another_width_is_an_error_on_the_later_row() {
        let p = plan_of(
            "HB.name,HB.asset_id\nA,000-001\nB,000-002\nC,\u{FF10}\u{FF10}\u{FF10}-\u{FF10}\u{FF10}\u{FF11}\n",
        );
        assert_eq!(p.errors.len(), 1, "{:?}", p.errors);
        assert_eq!(p.errors[0].row, 4);
        assert_eq!(p.items, 2);
    }

    #[test]
    fn parent_refs_nest_items_and_a_loop_is_an_error() {
        let p = plan_of(
            "HB.import_ref,HB.parent_import_ref,HB.name,HB.location\n\
             1,,Toolbox,Garage\n\
             2,1,Hammer,Garage\n\
             3,4,A,\n\
             4,3,B,\n",
        );
        let hammer = p.doc.items.iter().find(|i| i.name == "Hammer").unwrap();
        let toolbox = p.doc.items.iter().find(|i| i.name == "Toolbox").unwrap();
        assert_eq!(
            hammer.parent_id,
            Some(toolbox.id),
            "inside the toolbox, not the garage"
        );
        assert_eq!(
            p.errors.iter().map(|e| e.row).collect::<Vec<_>>(),
            vec![4, 5]
        );
        assert_eq!(p.items, 2);
        assert_eq!(p.preview[1].inside.as_deref(), Some("Toolbox"));
    }

    /// The invisible-character rule of `validate.rs` reaches a CSV cell, a location segment and
    /// a custom field key alike.
    #[test]
    fn invisible_characters_are_refused_in_names_places_and_keys() {
        let p = plan_of(
            "HB.name,HB.location,HB.field.Co\u{200B}lour\n\
             Lamp\u{200B},Home,red\n\
             Lamp,Ho\u{202E}me,red\n\
             Lamp,Home,red\n",
        );
        let rows: Vec<u64> = p.errors.iter().map(|e| e.row).collect();
        assert!(rows.contains(&2) && rows.contains(&3), "{:?}", p.errors);
        assert_eq!(p.items, 0, "the key is bad on every row");
    }

    #[test]
    fn a_price_needs_a_currency_and_a_future_purchase_is_refused() {
        let (header, rows) = read::rows(
            "HB.name,HB.purchase_price,HB.purchase_date\nA,12.5,2025-01-02\nB,1,2099-01-01\n",
            b',',
            10,
        )
        .unwrap();
        let cols = columns::homebox(&header).unwrap();
        let drafts: Vec<Draft> = rows
            .iter()
            .map(|r| columns::draft(r, &cols, Dialect::Homebox))
            .collect();
        let mut s = settings();
        s.currency = None;
        let p = plan(drafts, &s);
        assert_eq!(p.errors.len(), 2, "{:?}", p.errors);
        assert_eq!(p.errors[0].column.as_deref(), Some("HB.purchase_price"));
        let p = plan_of("HB.name,HB.purchase_price,HB.purchase_date\nA,12.5,2025-01-02\n");
        let bought = p.doc.items[0].purchase.as_ref().unwrap();
        assert_eq!(bought.price_minor, Some(1250));
        assert_eq!(bought.currency.as_deref(), Some("EUR"));
    }

    #[test]
    fn replay_errors_are_renamed_to_rows() {
        let e = relabel(
            AppError::field("items[1].tags", "is claimed twice"),
            &[2, 7],
        );
        match e {
            AppError::Validation(f) => assert_eq!(f[0].field, "row 7: tags"),
            other => panic!("{other:?}"),
        }
    }

    #[test]
    fn loops_finds_exactly_the_cycle() {
        assert_eq!(
            loops(&[None, Some(0), Some(3), Some(2), Some(3)]),
            vec![2, 3]
        );
        assert_eq!(loops(&[Some(0)]), vec![0]);
        assert!(loops(&[None, Some(0)]).is_empty());
    }
}
