//! `inventory.json`, read.
//!
//! These are the `Deserialize` mirrors of `export::model`'s `Serialize` structs, and they are
//! separate types on purpose: the export's are what this server *writes* and may gain a field in
//! a later version, while these are what it *accepts* and may not gain one silently.
//!
//! `deny_unknown_fields` everywhere is not strictness for its own sake.
//! `api/tests/fixtures/export.schema.json` -- the schema the export is published under and
//! validated against -- says `additionalProperties: false` at every level, so this is that
//! published contract restated where it can be enforced, with a per-field message and without a
//! JSON-Schema validator in the request path.

use serde::Deserialize;
use std::collections::BTreeMap;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::inventories::export::model::{FORMAT, VERSION};

/// The oldest export version this server still imports: version 1 has no purchases.
const OLDEST_VERSION: u32 = 1;
use crate::inventories::import::entry::MANIFEST;
use crate::inventories::model::{Numbering, Role};

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ImportDocument {
    pub format: String,
    pub version: u32,
    #[serde(with = "time::serde::rfc3339")]
    pub exported_at: OffsetDateTime,
    pub exported_by: String,
    pub inventory: ImportInventory,
    /// Read and then dropped: no address is exported, so there is nobody on another server to
    /// attach a membership to. The importer becomes the sole owner and the clients say so.
    pub members: Vec<ImportMember>,
    pub retired_numbers: Vec<String>,
    pub items: Vec<ImportItem>,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ImportInventory {
    /// The id it had on the server it came from. Never reused: the new inventory gets a fresh
    /// `Uuid::now_v7`, because two servers importing each other's archives would otherwise
    /// collide on a primary key.
    pub id: Uuid,
    pub name: String,
    pub numbering: Numbering,
    pub next_number: i32,
    pub reuse_numbers: bool,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    /// Optional inside version 2: an archive written before the field was exported has none, and
    /// gets the column's default. Wider than the column on purpose, so an out-of-range value is a
    /// 422 from `replay` naming the field rather than a serde error about an integer type.
    #[serde(default = "default_warranty_months")]
    pub default_warranty_months: i64,
}

/// The `inventories.default_warranty_months` column default (migration 0021).
fn default_warranty_months() -> i64 {
    24
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ImportMember {
    pub display_name: String,
    pub role: Role,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ImportItem {
    /// The archive's id. Used only to resolve `parent_id` and `image` within this archive; the
    /// row gets a fresh one.
    pub id: Uuid,
    pub parent_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub quantity: i32,
    pub number: Option<String>,
    pub tags: Vec<String>,
    pub properties: BTreeMap<String, String>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
    pub image: Option<String>,
    /// Version 2 (#377): the item's purchase, or null. Absent in a version-1 file.
    #[serde(default)]
    pub purchase: Option<ImportPurchase>,
}

/// `export::model::ExportPurchase`, read. Validated by `items::purchase::validate` in `replay`,
/// and written with no receipt: the archive's receipt is a separate upload.
#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ImportPurchase {
    pub price_minor: Option<i64>,
    pub currency: Option<String>,
    #[serde(default, with = "crate::validate::iso_date::option")]
    pub purchased_on: Option<time::Date>,
    pub shop: Option<String>,
    #[serde(default, with = "crate::validate::iso_date::option")]
    pub warranty_until: Option<time::Date>,
    pub warranty_source: Option<crate::ai::receipt::WarrantySource>,
    /// `receipts/<receipt id>.<ext>` in the archive, or null.
    pub receipt: Option<String>,
}

/// The version gate: what `format` and `version` say, judged, before anything else in a document
/// is believed. `Ok(())` means "this is a version-1 or version-2 taldro export"; nothing else does.
fn gate(format: Option<&str>, version: Option<u32>) -> AppResult<()> {
    if format != Some(FORMAT) {
        return Err(AppError::field(
            "format",
            "is not a taldro export: the file does not say `taldro-export`",
        ));
    }
    match version {
        Some(v) if (OLDEST_VERSION..=VERSION).contains(&v) => Ok(()),
        Some(v) if v > VERSION => Err(AppError::field(
            "version",
            &format!(
                "says {v}: this file was made by a newer version of taldro than this server \
                 runs, which understands version {VERSION}"
            ),
        )),
        // A version below 1, or none at all. There is no earlier format, so this is not an old
        // taldro export -- it is something wearing the name.
        _ => Err(AppError::field(
            "format",
            "is not a taldro export: its version is not one this format ever had",
        )),
    }
}

/// The manifest, or the one 422 that says why not.
///
/// **Parsed once** on the path that matters. It used to be parsed twice -- a permissive `Gate`
/// read for the two version fields, then the whole mirror -- which on a 64 MiB manifest meant
/// building the document's worth of allocations twice on a pod whose memory budget did not cover
/// it once. A document that parses whole carries its own `format` and `version`, so the gate can
/// read them from the result. Only a document that FAILED the full parse needs the permissive
/// read, and it needs it for exactly one reason: to say "this file is from the future" rather than
/// "this file has a field I do not know", which is the same sentence and the same order as before.
pub fn parse(bytes: &[u8]) -> AppResult<ImportDocument> {
    /// Just enough to read the two fields the gate needs out of a document the full mirror
    /// refused. `deny_unknown_fields` is deliberately absent here: a future version is allowed to
    /// carry anything, and this is the read that has to survive it.
    #[derive(Deserialize)]
    struct Gate {
        format: Option<String>,
        version: Option<u32>,
    }

    match serde_json::from_slice::<ImportDocument>(bytes) {
        Ok(doc) => {
            gate(Some(&doc.format), Some(doc.version))?;
            Ok(doc)
        }
        Err(whole) => {
            // The document is not one of ours. Which sentence it earns depends on whether it is a
            // taldro export at all, so the cheap read runs -- on the failure path only.
            let head: Gate = serde_json::from_slice(bytes)
                .map_err(|e| AppError::field(MANIFEST, &format!("is not readable as JSON: {e}")))?;
            gate(head.format.as_deref(), head.version)?;
            Err(AppError::field(
                MANIFEST,
                &format!("is not a valid taldro export: {whole}"),
            ))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn head(version: u32) -> String {
        format!(
            r#"{{"format":"taldro-export","version":{version},
                "exported_at":"2026-09-18T10:00:00Z","exported_by":"Owner",
                "inventory":{{"id":"018f4b2c-0000-7000-8000-000000000001","name":"Home",
                  "numbering":"auto","next_number":3,"reuse_numbers":false,
                  "created_at":"2026-09-01T10:00:00Z"}},
                "members":[{{"display_name":"Owner","role":"owner"}}],
                "retired_numbers":[],"items":[]}}"#
        )
    }

    #[test]
    fn a_version_one_export_parses_whole() {
        let doc = parse(head(1).as_bytes()).expect("a v1 export parses");
        assert_eq!(doc.inventory.name, "Home");
        assert_eq!(doc.inventory.next_number, 3);
        assert!(doc.items.is_empty());
        assert_eq!(doc.members.len(), 1);
    }

    /// The two field names the clients branch on. `version` is "this file is from the future" and
    /// `format` is "this is not one of ours"; a client that cannot tell them apart cannot say the
    /// one sentence that helps.
    #[test]
    fn a_future_version_is_named_version_and_a_stranger_is_named_format() {
        let err = parse(head(3).as_bytes()).expect_err("version 3 is refused");
        let fields = field_names(&err);
        assert_eq!(fields, vec!["version"], "a future version is `version`");
        assert!(
            message_of(&err, "version").contains("newer version of taldro"),
            "the sentence has to say what to do about it, got {:?}",
            message_of(&err, "version")
        );

        let other = head(1).replace("taldro-export", "some-other-tool");
        let err = parse(other.as_bytes()).expect_err("another tool's file is refused");
        assert_eq!(field_names(&err), vec!["format"]);

        let zero = head(0);
        assert_eq!(
            field_names(&parse(zero.as_bytes()).unwrap_err()),
            vec!["format"]
        );
    }

    /// `api/tests/fixtures/export.schema.json` says `additionalProperties: false` everywhere.
    /// `deny_unknown_fields` is that sentence in Rust, and this is what stops someone relaxing it
    /// later without noticing they relaxed the published contract with it.
    #[test]
    fn an_unknown_field_anywhere_is_refused() {
        for doctored in [
            head(1).replace(r#""members":"#, r#""surprise":1,"members":"#),
            head(1).replace(r#""name":"Home""#, r#""name":"Home","surprise":1"#),
        ] {
            assert!(
                parse(doctored.as_bytes()).is_err(),
                "an unknown field is a contract this server has not published"
            );
        }
    }

    #[test]
    fn a_body_that_is_not_json_at_all_is_a_named_422_and_never_a_panic() {
        for bytes in [
            &b""[..],
            b"{",
            b"[]",
            b"null",
            b"\xff\xfe\x00",
            b"{\"format\":1}",
        ] {
            let err = parse(bytes).expect_err("garbage is refused");
            assert!(
                field_names(&err).iter().any(|f| f == MANIFEST),
                "an unreadable manifest is reported against its own entry name, got {:?}",
                field_names(&err)
            );
        }
    }

    /// Only a shape check here; the item's *values* are validated by the same `Validator` an
    /// ordinary write uses, in `replay`.
    #[test]
    fn an_item_carries_everything_the_export_writes() {
        let one = head(1).replace(
            r#""items":[]"#,
            r#""items":[{"id":"018f4b2c-0000-7000-8000-000000000002","parent_id":null,
                "name":"Box A","description":"","quantity":1,"number":"000-001",
                "tags":["blue"],"properties":{"colour":"blue"},
                "created_at":"2026-09-01T10:00:00Z","updated_at":"2026-09-02T10:00:00Z",
                "deleted_at":null,"image":"images/018f4b2c-0000-7000-8000-000000000002.png"}]"#,
        );
        let doc = parse(one.as_bytes()).expect("the item parses");
        let item = &doc.items[0];
        assert_eq!(item.name, "Box A");
        assert_eq!(item.number.as_deref(), Some("000-001"));
        assert_eq!(item.tags, vec!["blue".to_owned()]);
        assert_eq!(
            item.properties.get("colour").map(String::as_str),
            Some("blue")
        );
        assert!(item.deleted_at.is_none());
        assert_eq!(
            item.image.as_deref(),
            Some("images/018f4b2c-0000-7000-8000-000000000002.png")
        );
    }

    fn field_names(err: &AppError) -> Vec<String> {
        match err {
            AppError::Validation(errors) => errors.iter().map(|e| e.field.clone()).collect(),
            other => panic!("expected Validation, got {other:?}"),
        }
    }

    fn message_of(err: &AppError, field: &str) -> String {
        match err {
            AppError::Validation(errors) => errors
                .iter()
                .find(|e| e.field == field)
                .map(|e| e.message.clone())
                .unwrap_or_default(),
            other => panic!("expected Validation, got {other:?}"),
        }
    }
}
