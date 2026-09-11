use serde::{Deserialize, Deserializer, Serialize};
use sqlx::types::Json;
use std::collections::BTreeMap;
use time::OffsetDateTime;
use uuid::Uuid;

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
        ItemDto {
            id: r.id,
            inventory_id: r.inventory_id,
            parent_id: r.parent_id,
            name: r.name,
            description: r.description,
            quantity: r.quantity,
            tags: r.tags,
            properties: r.properties.0,
            image,
            child_count: r.child_count,
            deleted_at: r.deleted_at,
            created_at: r.created_at,
            updated_at: r.updated_at,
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
    /// Standard base64 of the image file. JPEG, PNG or WebP; the format is sniffed from the bytes.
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
/// `parent_id` and `image` are outside the rule: `null` is a value for both, meaning the root and
/// no image, so a plain `Option` says everything they need.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct CreateItem {
    /// Required. `null` is a 422 on `name`, an absent field a 400.
    #[serde(deserialize_with = "patch_of_a_required_field")]
    #[schema(value_type = String)]
    pub name: Patch<String>,
    /// Defaults to `""` when absent; `null` is a 422.
    #[serde(default)]
    #[schema(value_type = String, required = false)]
    pub description: Patch<String>,
    /// Defaults to 1 when absent; `null` is a 422.
    #[serde(default)]
    #[schema(value_type = i32, required = false)]
    pub quantity: Patch<i32>,
    /// Absent or `null` both mean the root.
    pub parent_id: Option<Uuid>,
    /// Defaults to the empty set when absent; `null` is a 422.
    #[serde(default)]
    #[schema(value_type = Vec<String>, required = false)]
    pub tags: Patch<Vec<String>>,
    /// Defaults to the empty map when absent; `null` is a 422.
    #[serde(default)]
    #[schema(value_type = BTreeMap<String, String>, required = false)]
    pub properties: Patch<BTreeMap<String, String>>,
    /// Absent or `null` both mean no image.
    pub image: Option<ImageWrite>,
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
/// required fields, the same rule `CreateItem` follows, and only `parent_id` takes it as a
/// value. The schema therefore documents the five as optional but not nullable and
/// `parent_id` as both, so a generated client cannot send a `null` the API refuses.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct UpdateItem {
    #[serde(default)]
    #[schema(value_type = String, required = false)]
    pub name: Patch<String>,
    #[serde(default)]
    #[schema(value_type = String, required = false)]
    pub description: Patch<String>,
    #[serde(default)]
    #[schema(value_type = i32, required = false)]
    pub quantity: Patch<i32>,
    /// `null` moves the item to the root.
    #[serde(default)]
    #[schema(value_type = Option<Uuid>, nullable, required = false)]
    pub parent_id: Patch<Uuid>,
    #[serde(default)]
    #[schema(value_type = Vec<String>, required = false)]
    pub tags: Patch<Vec<String>>,
    #[serde(default)]
    #[schema(value_type = BTreeMap<String, String>, required = false)]
    pub properties: Patch<BTreeMap<String, String>>,
    /// `null` removes the image.
    #[serde(default)]
    #[schema(value_type = Option<ImageWrite>, nullable, required = false)]
    pub image: Patch<ImageWrite>,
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
