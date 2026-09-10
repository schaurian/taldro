use serde::{Deserialize, Serialize};
use sqlx::PgExecutor;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};

#[derive(
    Debug,
    Clone,
    Copy,
    PartialEq,
    Eq,
    PartialOrd,
    Ord,
    Serialize,
    Deserialize,
    sqlx::Type,
    utoipa::ToSchema,
)]
#[serde(rename_all = "lowercase")]
// The column is `text` with a check constraint, not a Postgres enum: without `type_name` the
// derive would declare the SQL type as `Role` and every checked decode (`query_scalar!`) would
// fail as incompatible with TEXT.
#[sqlx(type_name = "text", rename_all = "lowercase")]
pub enum Role {
    Viewer,
    Editor,
    Owner,
}

impl Role {
    pub fn as_str(self) -> &'static str {
        match self {
            Role::Viewer => "viewer",
            Role::Editor => "editor",
            Role::Owner => "owner",
        }
    }
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct InventorySummary {
    pub id: Uuid,
    pub name: String,
    pub role: Role,
    pub item_count: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

/// The inventories one member can see, name-ordered; `only` narrows the result to a single one.
///
/// This is the single home of the `InventorySummary` projection — in particular of what counts as
/// a live item. Every route that answers with an `InventorySummary` goes through here, so the
/// list and the detail route can never disagree.
pub async fn summaries(
    exec: impl PgExecutor<'_>,
    user_id: Uuid,
    only: Option<Uuid>,
) -> AppResult<Vec<InventorySummary>> {
    Ok(sqlx::query_as!(
        InventorySummary,
        r#"
        select i.id, i.name, m.role as "role: Role", i.created_at, i.updated_at,
               (select count(*) from items x where x.inventory_id = i.id and x.deleted_at is null) as "item_count!"
        from inventories i
        join memberships m on m.inventory_id = i.id and m.user_id = $1
        where $2::uuid is null or i.id = $2
        order by i.name, i.id
        "#,
        user_id,
        only
    )
    .fetch_all(exec)
    .await?)
}

/// The inventory as seen by one member. `NotFound("inventory")` when the user is not a member.
///
/// `memberships` is keyed on `(inventory_id, user_id)`, so narrowing by id yields at most one row;
/// the empty result — not `RowNotFound` — is what becomes the 404.
pub async fn summary(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    user_id: Uuid,
) -> AppResult<InventorySummary> {
    summaries(exec, user_id, Some(inventory_id))
        .await?
        .pop()
        .ok_or(AppError::NotFound("inventory"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roles_are_ordered() {
        assert!(Role::Viewer < Role::Editor);
        assert!(Role::Editor < Role::Owner);
        assert_eq!(serde_json::to_string(&Role::Owner).unwrap(), "\"owner\"");
    }
}
