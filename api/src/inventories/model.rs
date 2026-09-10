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
#[sqlx(rename_all = "lowercase")]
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

/// The inventory as seen by one member. `NotFound("inventory")` when the user is not a member.
pub async fn summary(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    user_id: Uuid,
) -> AppResult<InventorySummary> {
    sqlx::query_as!(
        InventorySummary,
        r#"
        select i.id, i.name, m.role as "role: Role", i.created_at, i.updated_at,
               (select count(*) from items x where x.inventory_id = i.id and x.deleted_at is null) as "item_count!"
        from inventories i
        join memberships m on m.inventory_id = i.id and m.user_id = $2
        where i.id = $1
        "#,
        inventory_id,
        user_id
    )
    .fetch_optional(exec)
    .await?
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
