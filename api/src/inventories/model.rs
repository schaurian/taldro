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

/// Whether an inventory numbers the items it creates: `auto` gives every item created without a
/// number the next one from the counter, `off` numbers nothing unless a number is given.
// Stored as text with a check constraint, the same way `Role` is. No doc comments on the
// variants: utoipa would turn a plain string enum into a `oneOf` of one-value schemas.
#[derive(
    Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, sqlx::Type, utoipa::ToSchema,
)]
#[serde(rename_all = "lowercase")]
#[sqlx(type_name = "text", rename_all = "lowercase")]
pub enum Numbering {
    Auto,
    Off,
}

impl Numbering {
    pub fn as_str(self) -> &'static str {
        match self {
            Numbering::Auto => "auto",
            Numbering::Off => "off",
        }
    }
}

// The three numbering fields are on every response, and still declared optional in the document:
// the committed app and web clients build `InventorySummary` values of their own in tests and
// fixtures, and a required field would stop those compiling until they are rewritten. Once they
// carry the fields, `required = false` can go. A plain comment, not a doc comment, because utoipa
// would publish a doc comment as the schema's description.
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
    /// `auto` numbers every item created without a number; `off` numbers nothing.
    #[schema(required = false)]
    pub numbering: Numbering,
    /// The number the counter tries next: 0 is `000-000`, and 1 000 000 means every number is
    /// used. The counter skips any number the inventory already holds.
    #[schema(required = false, minimum = 0, maximum = 1000000)]
    pub next_number: i32,
    /// `false`: a purged item's number is retired and stays taken for good. `true`: purging frees
    /// it for a person to set again. The counter never goes back either way.
    #[schema(required = false)]
    pub reuse_numbers: bool,
    /// The warranty, in months, an item from a receipt gets when the receipt states none: 0
    /// (none) to 120, 24 unless the owner changed it (#377).
    #[schema(required = false, minimum = 0, maximum = 120)]
    pub default_warranty_months: i16,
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
    let rows = sqlx::query!(
        r#"
        select i.id, i.name, m.role as "role: Role", i.created_at, i.updated_at,
               (select count(*) from items x where x.inventory_id = i.id and x.deleted_at is null) as "item_count!",
               i.numbering as "numbering: Numbering", i.next_number, i.reuse_numbers,
               i.default_warranty_months
        from inventories i
        join memberships m on m.inventory_id = i.id and m.user_id = $1
        where $2::uuid is null or i.id = $2
        order by i.name, i.id
        "#,
        user_id,
        only
    )
    .fetch_all(exec)
    .await?;
    Ok(rows
        .into_iter()
        .map(|r| InventorySummary {
            id: r.id,
            name: r.name,
            role: r.role,
            item_count: r.item_count,
            created_at: r.created_at,
            updated_at: r.updated_at,
            numbering: r.numbering,
            next_number: r.next_number,
            reuse_numbers: r.reuse_numbers,
            default_warranty_months: r.default_warranty_months,
        })
        .collect())
}

/// The inventory as seen by one member. `NotFound("inventory")` when the user is not a member.
///
/// `memberships` is keyed on `(inventory_id, user_id)`, so narrowing by id yields at most one row;
/// the empty result — not `RowNotFound` — is what becomes the 404.
/// How many inventories `user_id` owns, against `limit`: `InventoryLimit` when one more would be
/// over it. Read without a lock -- the early answer an import gives before its body is read.
pub async fn check_inventory_limit(
    exec: impl PgExecutor<'_>,
    user_id: Uuid,
    limit: Option<u32>,
) -> AppResult<()> {
    let Some(limit) = limit else {
        return Ok(());
    };
    let owned = sqlx::query_scalar!(
        r#"select count(*) as "n!" from memberships where user_id = $1 and role = 'owner'"#,
        user_id
    )
    .fetch_one(exec)
    .await?;
    if owned >= i64::from(limit) {
        return Err(AppError::InventoryLimit { limit });
    }
    Ok(())
}

/// [`check_inventory_limit`] under the user's row lock, inside the transaction that is about to
/// make the inventory: two creates (or a create and an import) racing each other wait for one
/// another here, so the second one counts the first. `POST /inventories` and an import call it;
/// the demo's template and a registration's first inventory do not, and are not counted against
/// anybody's choice -- they are one inventory each.
pub async fn lock_inventory_limit(
    tx: &mut sqlx::PgTransaction<'_>,
    user_id: Uuid,
    limit: Option<u32>,
) -> AppResult<()> {
    if limit.is_none() {
        return Ok(());
    }
    sqlx::query!("select id from users where id = $1 for update", user_id)
        .fetch_optional(&mut **tx)
        .await?;
    check_inventory_limit(&mut **tx, user_id, limit).await
}

/// A new inventory with its owner, inside someone else's transaction.
///
/// Three callers need exactly this pair of inserts -- `POST /inventories`, the free inventory a
/// registration makes, and an import -- and they had three copies of it. One copy is the point:
/// "whoever made it owns it" is a rule, and a rule with three implementations is a rule with two
/// places to get it wrong.
pub async fn create_owned(
    tx: &mut sqlx::PgTransaction<'_>,
    owner: Uuid,
    name: &str,
    numbering: Numbering,
    next_number: i32,
    reuse_numbers: bool,
) -> AppResult<Uuid> {
    let id = Uuid::now_v7();
    sqlx::query!(
        "insert into inventories (id, name, numbering, next_number, reuse_numbers)
         values ($1, $2, $3, $4, $5)",
        id,
        name,
        numbering.as_str(),
        next_number,
        reuse_numbers
    )
    .execute(&mut **tx)
    .await?;
    sqlx::query!(
        "insert into memberships (inventory_id, user_id, role) values ($1, $2, $3)",
        id,
        owner,
        Role::Owner.as_str()
    )
    .execute(&mut **tx)
    .await?;
    Ok(id)
}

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
