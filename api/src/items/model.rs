use serde::{Deserialize, Deserializer, Serialize};
use sqlx::types::Json;
use std::collections::BTreeMap;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::items::purchase::{Purchase, PurchaseWrite};
use crate::items::{queries, tags};

/// One row of `items_view`.
pub struct ItemRow {
    pub id: Uuid,
    pub inventory_id: Uuid,
    pub parent_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub quantity: i32,
    pub properties: Json<BTreeMap<String, String>>,
    pub deleted_at: Option<OffsetDateTime>,
    pub deletion_id: Option<Uuid>,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub tags: Vec<String>,
    pub child_count: i64,
    pub image_mime: Option<String>,
    pub image_size: Option<i32>,
    pub image_width: Option<i32>,
    pub image_height: Option<i32>,
    pub image_updated_at: Option<OffsetDateTime>,
    pub number: Option<String>,
    // The purchase (#377, migration 0021), appended to the view.
    pub has_purchase: bool,
    pub purchase_price_minor: Option<i64>,
    pub purchase_currency: Option<String>,
    pub purchase_purchased_on: Option<time::Date>,
    pub purchase_shop: Option<String>,
    pub purchase_warranty_until: Option<time::Date>,
    pub purchase_warranty_source: Option<String>,
    pub purchase_receipt_id: Option<Uuid>,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct ImageInfo {
    pub url: String,
    pub thumb_url: String,
    pub mime: String,
    pub size: i32,
    pub width: i32,
    pub height: i32,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct ItemDto {
    pub id: Uuid,
    pub inventory_id: Uuid,
    pub parent_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub quantity: i32,
    /// The item's number: `000-042` from the inventory's counter, a custom one someone set, or
    /// `null`. Unique in the inventory together with the tags, and never one of `tags`.
    pub number: Option<String>,
    /// The item's tags. The number is not among them.
    pub tags: Vec<String>,
    pub properties: BTreeMap<String, String>,
    pub image: Option<ImageInfo>,
    pub child_count: i64,
    #[serde(with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    // What it cost and its warranty (#377); `null` when nobody recorded a purchase. Always sent,
    // and declared optional for the reason `InventorySummary`'s numbering fields are: the clients
    // build `ItemDto` values of their own in tests. A plain comment so the schema has no
    // description of its own.
    #[schema(required = false)]
    pub purchase: Option<Purchase>,
}

impl From<ItemRow> for ItemDto {
    fn from(r: ItemRow) -> Self {
        let image = match (
            r.image_mime,
            r.image_size,
            r.image_width,
            r.image_height,
            r.image_updated_at,
        ) {
            (Some(mime), Some(size), Some(width), Some(height), Some(updated_at)) => {
                // Nanoseconds, so that two writes inside the same second do not produce the
                // same cache-busted URL for different bytes (the ETag matches this resolution).
                let base = format!(
                    "/api/v1/inventories/{}/items/{}/image?v={}",
                    r.inventory_id,
                    r.id,
                    updated_at.unix_timestamp_nanos()
                );
                Some(ImageInfo {
                    thumb_url: format!("{base}&size=thumb"),
                    url: base,
                    mime,
                    size,
                    width,
                    height,
                    updated_at,
                })
            }
            _ => None,
        };
        let purchase = crate::items::purchase::PurchaseColumns {
            has_purchase: r.has_purchase,
            price_minor: r.purchase_price_minor,
            currency: r.purchase_currency,
            purchased_on: r.purchase_purchased_on,
            shop: r.purchase_shop,
            warranty_until: r.purchase_warranty_until,
            warranty_source: r.purchase_warranty_source,
            receipt_id: r.purchase_receipt_id,
        }
        .into_purchase(r.inventory_id);
        ItemDto {
            id: r.id,
            inventory_id: r.inventory_id,
            parent_id: r.parent_id,
            name: r.name,
            description: r.description,
            quantity: r.quantity,
            number: r.number,
            tags: r.tags,
            properties: r.properties.0,
            image,
            child_count: r.child_count,
            deleted_at: r.deleted_at,
            created_at: r.created_at,
            updated_at: r.updated_at,
            purchase,
        }
    }
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct PathEntry {
    pub id: Uuid,
    pub name: String,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ItemDetail {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last.
    pub path: Vec<PathEntry>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ItemsPage {
    pub items: Vec<ItemDto>,
    pub next_cursor: Option<Uuid>,
}

/// An image to store on an item. The bytes decide the format: `mime` is what the client believes
/// it is sending and is never stored.
#[derive(Debug, Clone, Deserialize, utoipa::ToSchema)]
pub struct ImageWrite {
    /// Standard base64 of the image file. JPEG or PNG; the format is sniffed from the bytes.
    pub base64: String,
    /// Advisory only; the server stores the sniffed type.
    pub mime: Option<String>,
}

/// Spec section 9: "Sending `null` for `name`, `description`, `quantity`, `tags` or `properties`
/// is a 422." An `Option<T>` cannot tell an absent field from an explicit `null`, so those five
/// use the same `Patch<T>` as `UpdateItem` and the same `Patch::required` to answer the rule —
/// one encoding for both DTOs. What differs is the meaning of `Absent`: here it takes the
/// documented default, in `UpdateItem` it leaves the column alone.
///
/// `name` is the exception that needs a `deserialize_with`. Serde offers a missing field to
/// `Patch`'s `Option`-based impl, which answers `visit_none` and would make an absent `name`
/// indistinguishable from `"name": null`; a field carrying a `deserialize_with` is never
/// implicitly defaulted, so a missing `name` stays a deserialisation failure, hence a 400.
///
/// `parent_id`, `image` and `number` are outside the rule: `null` is a value for all three,
/// meaning the root, no image and no custom number, so a plain `Option` says everything they need.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct CreateItem {
    /// Required. Trimmed, 1 to 200 characters, no control characters. `null` is a 422 on `name`,
    /// an absent field a 400.
    #[serde(deserialize_with = "patch_of_a_required_field")]
    #[schema(value_type = String, min_length = 1, max_length = 200)]
    pub name: Patch<String>,
    /// Defaults to `""` when absent; `null` is a 422. Up to 10 000 characters, control
    /// characters kept.
    #[serde(default)]
    #[schema(value_type = String, required = false, max_length = 10000)]
    pub description: Patch<String>,
    /// Defaults to 1 when absent; `null` is a 422.
    #[serde(default)]
    #[schema(value_type = i32, required = false, minimum = 0, maximum = 1000000)]
    pub quantity: Patch<i32>,
    /// Absent or `null` both mean the root.
    pub parent_id: Option<Uuid>,
    /// Defaults to the empty set when absent; `null` is a 422.
    #[serde(default)]
    #[schema(schema_with = tags_schema, required = false)]
    pub tags: Patch<Vec<String>>,
    /// Defaults to the empty map when absent; `null` is a 422.
    #[serde(default)]
    #[schema(schema_with = properties_schema, required = false)]
    pub properties: Patch<BTreeMap<String, String>>,
    /// Absent or `null` both mean no image.
    pub image: Option<ImageWrite>,
    /// A custom number. Absent or `null`: the inventory's counter gives the item the next number
    /// (`000-000` to `999-999`) when the inventory's `numbering` is `auto`, and nothing does when
    /// it is `off`. Trimmed, 1 to 64 characters, no control characters. It shares the tags'
    /// namespace and their rules: another live item's number or tag is a 409 `tag_taken`, a
    /// trashed item's moves to this item, and the number of a purged item is a 409
    /// `number_retired` unless the inventory reuses numbers.
    #[schema(min_length = 1, max_length = 64)]
    pub number: Option<String>,
    /// The item's purchase (#377). Absent or `null`: none.
    #[serde(default)]
    #[schema(required = false)]
    pub purchase: Option<PurchaseWrite>,
}

/// Spec section 9's tag rule and spec section 10's tag count, as one array schema.
///
/// Written by hand rather than left to `value_type = Vec<String>` plus `max_items`, because
/// utoipa's field attributes bound the array and never its items: the "1 to 128 characters" half
/// of the rule has no field attribute at all, and it is the half a client trips over first.
fn tags_schema() -> utoipa::openapi::schema::Array {
    utoipa::openapi::schema::ArrayBuilder::new()
        .items(
            utoipa::openapi::schema::Object::builder()
                .schema_type(utoipa::openapi::schema::Type::String)
                .min_length(Some(tags::TAG_MIN))
                .max_length(Some(tags::TAG_MAX))
                .build(),
        )
        .max_items(Some(tags::MAX_TAGS))
        .description(Some(concat!(
            "Trimmed and stored as sent, 1 to 128 characters each, no control characters, ",
            "at most 100 per item. Unique per inventory, together with item numbers: a tag ",
            "another live item holds as a tag or a number is a 409 `tag_taken`; one a trashed ",
            "item holds moves to this item, and the trashed item keeps its place in the trash ",
            "without it; the number of a purged item is a 409 `number_retired` unless the ",
            "inventory reuses numbers. The item's own number is not a tag."
        )))
        .build()
}

/// Spec section 9's property rule and spec section 10's key, value and count limits, as one
/// object schema. Hand-written for the same reason `tags_schema` is: `max_properties` and
/// `propertyNames` are not field attributes, and the key and value bounds live in neither the
/// map's key type nor its value type.
fn properties_schema() -> utoipa::openapi::schema::Object {
    utoipa::openapi::schema::ObjectBuilder::new()
        .schema_type(utoipa::openapi::schema::Type::Object)
        .property_names(Some(
            utoipa::openapi::schema::Object::builder()
                .schema_type(utoipa::openapi::schema::Type::String)
                .min_length(Some(queries::PROPERTY_KEY_MIN))
                .max_length(Some(queries::PROPERTY_KEY_MAX))
                .build(),
        ))
        .additional_properties(Some(
            utoipa::openapi::schema::Object::builder()
                .schema_type(utoipa::openapi::schema::Type::String)
                .max_length(Some(queries::PROPERTY_VALUE_MAX)),
        ))
        .max_properties(Some(queries::MAX_PROPERTIES))
        .description(Some(concat!(
            "A flat object of string keys to string values. Keys are trimmed, 1 to 64 ",
            "characters, and reject control characters; values are up to 4096 characters, ",
            "may be empty, and keep the control characters they are sent. At most 100 keys."
        )))
        .build()
}

/// `Patch<T>` for a field serde must refuse to default. `Patch`'s own impl reads a missing field
/// as `Null` — serde hands one to `deserialize_option`, which `Option<T>` answers with `None` —
/// and a required field has to fail instead. Naming a `deserialize_with` is what turns that off;
/// the body is the derived impl.
fn patch_of_a_required_field<'de, D, T>(d: D) -> Result<Patch<T>, D::Error>
where
    D: Deserializer<'de>,
    T: Deserialize<'de>,
{
    Patch::deserialize(d)
}

#[derive(Deserialize)]
pub struct ItemPath {
    pub inv: Uuid,
    pub id: Uuid,
}

#[derive(Debug, Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Query)]
pub struct ListQuery {
    /// `root`, an item id, or omitted for every live item.
    pub parent: Option<String>,
    /// Case-insensitive substring of name or description.
    pub q: Option<String>,
    /// 1 to 1000, default 100.
    #[param(minimum = 1, maximum = 1000)]
    pub limit: Option<i64>,
    /// Id of the last item of the previous page.
    pub cursor: Option<Uuid>,
}

/// Distinguishes an absent JSON field from an explicit `null`. Use with `#[serde(default)]`:
/// without one serde still offers a missing field to this impl, which reads it as `Null`. A field
/// that must be present therefore needs a `deserialize_with` to fail instead — see
/// `CreateItem::name`.
#[derive(Debug, Clone, Default)]
pub enum Patch<T> {
    #[default]
    Absent,
    Null,
    Value(T),
}

impl<'de, T: Deserialize<'de>> Deserialize<'de> for Patch<T> {
    fn deserialize<D: serde::Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        Option::<T>::deserialize(d).map(|o| match o {
            Some(v) => Patch::Value(v),
            None => Patch::Null,
        })
    }
}

impl<T> Patch<T> {
    /// `Absent` → `None`, `Null` → `None` plus a validation error on `field`, `Value(v)` → `Some(v)`.
    pub fn required(self, v: &mut crate::validate::Validator, field: &str) -> Option<T> {
        match self {
            Patch::Absent => None,
            Patch::Null => {
                v.fail(field, "must not be null");
                None
            }
            Patch::Value(x) => Some(x),
        }
    }
}

/// Every field is optional: absent leaves the column alone. `null` is a 422 on the five
/// required fields -- `name`, `description`, `quantity`, `tags` and `properties` -- the same rule
/// `CreateItem` follows. `parent_id`, `image` and `number` are the three that take `null` as a
/// value, moving the item to the root, removing the image and removing the number; section 9
/// names all three, and `CreateItem` says the same of the same three. The schema therefore
/// documents the five as optional but not nullable and those three as optional and nullable, so a
/// generated client cannot send a `null` the API refuses, nor be told a `null` the API accepts is
/// forbidden.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct UpdateItem {
    /// Trimmed, 1 to 200 characters, no control characters.
    #[serde(default)]
    #[schema(value_type = String, required = false, min_length = 1, max_length = 200)]
    pub name: Patch<String>,
    /// Up to 10 000 characters, control characters kept.
    #[serde(default)]
    #[schema(value_type = String, required = false, max_length = 10000)]
    pub description: Patch<String>,
    #[serde(default)]
    #[schema(value_type = i32, required = false, minimum = 0, maximum = 1000000)]
    pub quantity: Patch<i32>,
    /// Added to the current quantity in the same statement, so two people adding at once both
    /// count. Not together with `quantity`. The result must stay within 0 to 1 000 000.
    #[serde(default)]
    #[schema(value_type = i32, required = false, minimum = -1000000, maximum = 1000000)]
    pub quantity_delta: Patch<i32>,
    /// `null` moves the item to the root.
    #[serde(default)]
    #[schema(value_type = Option<Uuid>, nullable, required = false)]
    pub parent_id: Patch<Uuid>,
    /// Replaces the previous set wholesale. The item's number is not a tag and stays as it is.
    #[serde(default)]
    #[schema(schema_with = tags_schema, required = false)]
    pub tags: Patch<Vec<String>>,
    /// Replaces the previous map wholesale.
    #[serde(default)]
    #[schema(schema_with = properties_schema, required = false)]
    pub properties: Patch<BTreeMap<String, String>>,
    /// `null` removes the image.
    #[serde(default)]
    #[schema(value_type = Option<ImageWrite>, nullable, required = false)]
    pub image: Patch<ImageWrite>,
    /// A value replaces the item's number with this custom one, under the rules `CreateItem`
    /// gives; the previous number is free again. `null` removes the number. Absent leaves it.
    #[serde(default)]
    #[schema(value_type = Option<String>, nullable, required = false, min_length = 1, max_length = 64)]
    pub number: Patch<String>,
    /// A value replaces the item's purchase as a whole (never merged), `null` deletes it, absent
    /// leaves it (#377).
    #[serde(default)]
    #[schema(value_type = Option<PurchaseWrite>, nullable, required = false)]
    pub purchase: Patch<PurchaseWrite>,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn patch_distinguishes_absent_null_and_value() {
        let u: UpdateItem = serde_json::from_str(r#"{"name": null, "quantity": 2}"#).unwrap();
        assert!(matches!(u.name, Patch::Null));
        assert!(matches!(u.quantity, Patch::Value(2)));
        assert!(matches!(u.description, Patch::Absent));
        assert!(matches!(u.image, Patch::Absent));

        let u: UpdateItem = serde_json::from_str(r#"{"image": null}"#).unwrap();
        assert!(
            matches!(u.image, Patch::Null),
            "an explicit null removes it"
        );
        let u: UpdateItem = serde_json::from_str(r#"{"image": {"base64": "AA=="}}"#).unwrap();
        assert!(matches!(&u.image, Patch::Value(w) if w.base64 == "AA==" && w.mime.is_none()));
        assert!(
            matches!(u.number, Patch::Absent),
            "absent leaves the number"
        );

        let u: UpdateItem = serde_json::from_str(r#"{"number": null}"#).unwrap();
        assert!(
            matches!(u.number, Patch::Null),
            "an explicit null clears it"
        );
        let u: UpdateItem = serde_json::from_str(r#"{"number": "A-1"}"#).unwrap();
        assert!(matches!(&u.number, Patch::Value(n) if n == "A-1"));
    }

    #[test]
    fn absent_null_and_value_are_three_different_things() {
        let absent: CreateItem = serde_json::from_str(r#"{"name": "X"}"#).unwrap();
        assert!(matches!(&absent.name, Patch::Value(n) if n == "X"));
        assert!(matches!(absent.description, Patch::Absent));
        assert!(matches!(absent.quantity, Patch::Absent));
        assert!(matches!(absent.tags, Patch::Absent));
        assert!(matches!(absent.properties, Patch::Absent));
        assert!(absent.image.is_none());

        let nulled: CreateItem = serde_json::from_str(
            r#"{"name": null, "description": null, "quantity": null, "tags": null,
                "properties": null, "parent_id": null, "image": null}"#,
        )
        .unwrap();
        assert!(matches!(nulled.name, Patch::Null));
        assert!(matches!(nulled.description, Patch::Null));
        assert!(matches!(nulled.quantity, Patch::Null));
        assert!(matches!(nulled.tags, Patch::Null));
        assert!(matches!(nulled.properties, Patch::Null));
        assert_eq!(nulled.parent_id, None);
        assert!(nulled.image.is_none(), "a null image is simply no image");

        let given: CreateItem =
            serde_json::from_str(r#"{"name": "X", "quantity": 2, "tags": []}"#).unwrap();
        assert!(matches!(given.quantity, Patch::Value(2)));
        assert!(matches!(&given.tags, Patch::Value(t) if t.is_empty()));

        // A missing `name` is a malformed body, not a validation failure.
        assert!(serde_json::from_str::<CreateItem>(r#"{"description": "x"}"#).is_err());
    }
}
