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
                let base = format!(
                    "/api/v1/inventories/{}/items/{}/image?v={}",
                    r.inventory_id,
                    r.id,
                    updated_at.unix_timestamp()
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

/// Spec section 9: "Sending `null` for `name`, `description`, `quantity`, `tags` or `properties`
/// is a 422." An `Option<T>` cannot tell an absent field from an explicit `null`, so the four
/// optional fields are `Option<Option<T>>` — absent is `None`, `null` is `Some(None)` — and
/// `name` is an `Option` only `null` can empty, because a `deserialize_with` field is never
/// implicitly defaulted and a missing `name` therefore stays a deserialisation failure, hence a
/// 400. Task 7's `Patch<T>` draws the same distinction for `PATCH`, where absent also means
/// "leave alone" rather than "take the default".
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct CreateItem {
    /// Required. `null` is a 422 on `name`, an absent field a 400.
    #[serde(deserialize_with = "null_is_none")]
    #[schema(value_type = String)]
    pub name: Option<String>,
    /// Defaults to `""` when absent; `null` is a 422.
    #[serde(default, deserialize_with = "present_even_if_null")]
    #[schema(value_type = String, required = false)]
    pub description: Option<Option<String>>,
    /// Defaults to 1 when absent; `null` is a 422.
    #[serde(default, deserialize_with = "present_even_if_null")]
    #[schema(value_type = i32, required = false)]
    pub quantity: Option<Option<i32>>,
    /// Absent or `null` both mean the root.
    pub parent_id: Option<Uuid>,
    /// Defaults to the empty set when absent; `null` is a 422.
    #[serde(default, deserialize_with = "present_even_if_null")]
    #[schema(value_type = Vec<String>, required = false)]
    pub tags: Option<Option<Vec<String>>>,
    /// Defaults to the empty map when absent; `null` is a 422.
    #[serde(default, deserialize_with = "present_even_if_null")]
    #[schema(value_type = BTreeMap<String, String>, required = false)]
    pub properties: Option<Option<BTreeMap<String, String>>>,
}

/// `null` becomes `None` instead of failing deserialisation, so the handler can answer 422 and
/// name the field. Absence is still a `missing_field` error: serde drops its implicit default
/// for `Option` fields that carry a `deserialize_with`.
fn null_is_none<'de, D, T>(d: D) -> Result<Option<T>, D::Error>
where
    D: Deserializer<'de>,
    T: Deserialize<'de>,
{
    Option::<T>::deserialize(d)
}

/// A field that is there at all becomes `Some`, so `null` is `Some(None)` and a value is
/// `Some(Some(v))`; `#[serde(default)]` leaves an absent field `None`. Serde's own `Option`
/// handling collapses `null` and absent into the same `None`, which is the distinction the
/// 422 rule needs.
fn present_even_if_null<'de, D, T>(d: D) -> Result<Option<Option<T>>, D::Error>
where
    D: Deserializer<'de>,
    T: Deserialize<'de>,
{
    Ok(Some(Option::<T>::deserialize(d)?))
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

/// Distinguishes an absent JSON field from an explicit `null`. Use with `#[serde(default)]`.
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
#[derive(Debug, Default, Deserialize, utoipa::ToSchema)]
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
    }

    #[test]
    fn absent_null_and_value_are_three_different_things() {
        let absent: CreateItem = serde_json::from_str(r#"{"name": "X"}"#).unwrap();
        assert_eq!(absent.name.as_deref(), Some("X"));
        assert_eq!(absent.description, None);
        assert_eq!(absent.quantity, None);
        assert_eq!(absent.tags, None);
        assert_eq!(absent.properties, None);

        let nulled: CreateItem = serde_json::from_str(
            r#"{"name": null, "description": null, "quantity": null, "tags": null,
                "properties": null, "parent_id": null}"#,
        )
        .unwrap();
        assert_eq!(nulled.name, None);
        assert_eq!(nulled.description, Some(None));
        assert_eq!(nulled.quantity, Some(None));
        assert_eq!(nulled.tags, Some(None));
        assert_eq!(nulled.properties, Some(None));
        assert_eq!(nulled.parent_id, None);

        let given: CreateItem =
            serde_json::from_str(r#"{"name": "X", "quantity": 2, "tags": []}"#).unwrap();
        assert_eq!(given.quantity, Some(Some(2)));
        assert_eq!(given.tags, Some(Some(vec![])));

        // A missing `name` is a malformed body, not a validation failure.
        assert!(serde_json::from_str::<CreateItem>(r#"{"description": "x"}"#).is_err());
    }
}
