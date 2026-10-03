//! The item-limit guard (plans design, *Item limits*; plan decided questions 13-18).
//!
//! One check, in the one extractor every inventory-scoped route takes (`Member`), for the reason
//! the read-only-token rule lives in `CurrentUser`: a new write route cannot forget it. What a
//! route may do over the limit is decided by [`ROUTES`], never by the handler. A published
//! inventory-scoped write missing from the table is a [`Class::Create`] -- the strictest class
//! that is not an exit -- and `every_inventory_write_in_the_document_is_in_the_route_table`
//! fails until somebody places it.
//!
//! **The writes that add items are counted twice.** `Member` counts on its own connection, before
//! the handler's transaction exists, so two creates in one pool can both read the last free slot
//! there. The three handlers that add items -- a create, a restore and an import -- therefore
//! count again inside their own transaction, under [`lock_pools`]: the second writer waits for the
//! first to commit and then counts what it wrote. That closes the race decided question 17 left
//! open. The import's two are [`check_import`], on a connection of its own, before a byte is
//! written, and [`check_import_again`] under the pool's lock just before it commits; a refusal
//! there rolls the whole import back. Both refuse for what the archive ADDS and both answer with
//! the same three numbers, so a client cannot tell which of them spoke.

use axum::http::Method;
use sqlx::PgConnection;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppResult};
use crate::plan::cover::{self, Limit};
use crate::plan::state::Plans;

/// What a route may do while its inventory is at or over the item limit.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Class {
    /// GET and HEAD: always. Export is one.
    Read,
    /// Always: deleting, the trash, members, invites, the ask and its threads, the inventory
    /// itself. Read-only with the exit door bolted is a trap, and a Teams customer over their seats
    /// must be able to fix it.
    Exit,
    /// Adds an item, or drafts one: refused AT the limit, so a pool lands exactly on it. A draft
    /// is here because an AI action spent on an item that cannot be saved is money for nothing.
    Create,
    /// Brings items back from the trash: refused at the limit, and re-counted by the handler after
    /// the restore, because a subtree can be many items.
    Restore,
    /// Changes what exists: refused only OVER the limit.
    Write,
}

/// Every inventory-scoped operation that is not a read, with its class. Kept equal to the
/// document by `every_inventory_write_in_the_document_is_in_the_route_table`.
pub const ROUTES: &[(&str, &str, Class)] = &[
    ("PATCH", "/api/v1/inventories/{inv}", Class::Write),
    ("DELETE", "/api/v1/inventories/{inv}", Class::Exit),
    ("POST", "/api/v1/inventories/{inv}/ai/ask", Class::Exit),
    ("POST", "/api/v1/inventories/{inv}/ai/draft", Class::Create),
    // Finding an item you already have, from a photograph (#342). An `Exit` and deliberately not
    // a `Create`: it saves nothing, and somebody at their item limit is exactly the person who
    // most needs to find what they already own rather than buy a second one. The refusal belongs
    // where the CREATE is, which is why `ai/draft` above carries it and this does not -- a draft
    // ends in a save, a find ends in a list. Absent from this table it would default to `Create`
    // and a full inventory could no longer be searched by photograph at all.
    ("POST", "/api/v1/inventories/{inv}/ai/find", Class::Exit),
    // Reading a receipt (#377) ends in creating items, as a draft does: a `Create`, so a full
    // inventory is refused before an AI action is spent on lines that cannot be saved.
    (
        "POST",
        "/api/v1/inventories/{inv}/ai/receipt",
        Class::Create,
    ),
    // Actions from Ask taldro (#460, Decided question 13). Confirm and undo write items, so they
    // are refused only OVER the limit, as `PATCH …/items/{id}` is; cancel writes nothing an item
    // limit counts. An undo that restores a trash re-counts under the lock as a restore does.
    (
        "POST",
        "/api/v1/inventories/{inv}/ai/proposals/{id}/confirm",
        Class::Write,
    ),
    (
        "POST",
        "/api/v1/inventories/{inv}/ai/proposals/{id}/cancel",
        Class::Exit,
    ),
    (
        "POST",
        "/api/v1/inventories/{inv}/ai/changes/{change}/undo",
        Class::Write,
    ),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/ai/threads",
        Class::Exit,
    ),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/ai/threads/{id}",
        Class::Exit,
    ),
    ("POST", "/api/v1/inventories/{inv}/invites", Class::Exit),
    // Where a new item goes (#374). An `Exit` for the reason `ai/find` is one: it reads, writes
    // nothing and spends nothing, and the refusal belongs where the CREATE is. Absent from this
    // table it would default to `Create`, and a full inventory's form would lose its suggestion
    // to a 403 that says nothing the create itself will not say.
    ("POST", "/api/v1/inventories/{inv}/placement", Class::Exit),
    // Is this already here (#378)? An `Exit` like placement: it reads and writes nothing, and a
    // full inventory is where telling somebody they already own the thing matters most. The
    // "Add n to it" it offers is the item PATCH, a `Write`, refused only over the limit.
    ("POST", "/api/v1/inventories/{inv}/duplicates", Class::Exit),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/invites/{id}",
        Class::Exit,
    ),
    // Label printers (docs/superpowers/plans/2026-09-28-label-printers.md, decided question 25).
    // Setting printers up and cancelling jobs add no item: exits, so an inventory over its limit
    // can still clear its queue. Printing may mint a tag, as `tags/generate` does: a write.
    (
        "POST",
        "/api/v1/inventories/{inv}/printers/pairings",
        Class::Exit,
    ),
    ("POST", "/api/v1/inventories/{inv}/printers", Class::Exit),
    (
        "PATCH",
        "/api/v1/inventories/{inv}/printers/{id}",
        Class::Exit,
    ),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/printers/{id}",
        Class::Exit,
    ),
    (
        "POST",
        "/api/v1/inventories/{inv}/printers/{id}/test",
        Class::Exit,
    ),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/printers/{id}/jobs",
        Class::Exit,
    ),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/printer-agents/{id}",
        Class::Exit,
    ),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/print-jobs/{job}",
        Class::Exit,
    ),
    (
        "POST",
        "/api/v1/inventories/{inv}/items/{id}/print",
        Class::Write,
    ),
    ("POST", "/api/v1/inventories/{inv}/items", Class::Create),
    (
        "PATCH",
        "/api/v1/inventories/{inv}/items/{id}",
        Class::Write,
    ),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/items/{id}",
        Class::Exit,
    ),
    (
        "POST",
        "/api/v1/inventories/{inv}/items/{id}/restore",
        Class::Restore,
    ),
    (
        "POST",
        "/api/v1/inventories/{inv}/items/{id}/tags/generate",
        Class::Write,
    ),
    (
        "PATCH",
        "/api/v1/inventories/{inv}/members/{user}",
        Class::Exit,
    ),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/members/{user}",
        Class::Exit,
    ),
    // Keeping a receipt adds no item: a `Write`, refused only over the limit. Deleting one is an
    // exit, so an inventory over its limit can still remove a document it does not want kept.
    ("POST", "/api/v1/inventories/{inv}/receipts", Class::Write),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/receipts/{id}",
        Class::Exit,
    ),
    ("DELETE", "/api/v1/inventories/{inv}/trash", Class::Exit),
    (
        "DELETE",
        "/api/v1/inventories/{inv}/trash/{id}",
        Class::Exit,
    ),
];

/// The class of one request. `template` is axum's matched path, `/api/v1` included.
pub fn classify(method: &Method, template: &str) -> Class {
    if *method == Method::GET || *method == Method::HEAD {
        return Class::Read;
    }
    ROUTES
        .iter()
        .find(|(m, t, _)| *m == method.as_str() && *t == template)
        .map_or(Class::Create, |(_, _, class)| *class)
}

/// The guard, as `Member` calls it: nothing for a read or an exit, and for everything else every
/// limit the inventory lives under.
pub async fn check(
    state: &AppState,
    method: &Method,
    template: &str,
    inventory_id: Uuid,
) -> AppResult<()> {
    let class = classify(method, template);
    if matches!(class, Class::Read | Class::Exit) {
        return Ok(());
    }
    let mut conn = state.pool.acquire().await?;
    let limits = cover::item_limits(
        &mut conn,
        &state.plans,
        inventory_id,
        OffsetDateTime::now_utc(),
    )
    .await?;
    check_limits(&mut conn, &limits, class).await
}

/// A creation or a restore is refused AT the limit, so a pool lands exactly on it and never past
/// it by normal use; any other write only OVER it. On its own this is a read: whoever needs the
/// answer to hold until a commit takes [`lock_pools`] first.
pub async fn check_limits(
    conn: &mut PgConnection,
    limits: &[Limit],
    class: Class,
) -> AppResult<()> {
    for Limit { limit, pool, .. } in limits {
        let used = cover::count_items(&mut *conn, pool, Some(*limit)).await?;
        let refused = match class {
            Class::Read | Class::Exit => false,
            Class::Create | Class::Restore => used >= u64::from(*limit),
            Class::Write => used > u64::from(*limit),
        };
        if refused {
            // The capped count stops at limit + 1; a refusal is rare, so it names the exact number.
            let used = cover::count_items(&mut *conn, pool, None).await?;
            return Err(AppError::PlanItemsExceeded {
                limit: *limit,
                used,
                adding: None,
            });
        }
    }
    Ok(())
}

/// The advisory-lock class the writes that add items to one pool queue on, keyed by
/// [`pool_key`]. Its own class: `1` is registration, `2` the AI ledger and the embeddings
/// backfill, `3` a customer's redemption, seats and allowance (`plan::PLAN_LOCK_CLASS`). A create
/// holds this for the few statements of its insert, and sharing class 3 would queue a customer's
/// redemption behind every item they save -- and put a second lock of that class inside the seat
/// gate's, in whatever order the two were taken.
pub const POOL_LOCK_CLASS: i32 = 4;

/// The lock key of one pool: the account it belongs to, folded to 32 bits, or `0` for the whole
/// server. A plan's pool is every inventory its holder owns under it, and a Free pool every
/// inventory its account owns with no plan in force, so every write to a pool -- whichever of its
/// inventories it lands in -- names the same account. Folded by hand rather than hashed with
/// `std`'s hasher, whose output is not promised across Rust releases: two replicas of different
/// builds during a rollout must agree on the key. Two accounts that fold alike only queue behind
/// each other.
fn pool_key(account: Option<Uuid>) -> i32 {
    let Some(account) = account else {
        return 0;
    };
    let bits = account.as_u128();
    let half = (bits ^ (bits >> 64)) as u64;
    let word = (half ^ (half >> 32)) as u32;
    i32::from_be_bytes(word.to_be_bytes())
}

/// Takes the lock of every pool in `limits` until the transaction ends, in key order: an
/// inventory no plan covers lives under each owner's Free pool, and two writers taking two such
/// locks in different orders would deadlock. Taken after the inventory's own lock
/// (`items::queries::lock_inventory`) and never before it, which is the order every caller keeps;
/// nothing that holds one of these waits on an account row or a customer lock. An import already
/// holds the importer's `users` row FOR KEY SHARE when it takes one -- the foreign keys of the
/// inventory and the membership it has just written -- which is the same order the other way
/// round: the account row before class 4, never after it.
pub async fn lock_pools(conn: &mut PgConnection, limits: &[Limit]) -> AppResult<()> {
    let mut keys: Vec<i32> = limits.iter().map(|l| pool_key(l.account)).collect();
    keys.sort_unstable();
    keys.dedup();
    for key in keys {
        sqlx::query!("select pg_advisory_xact_lock($1, $2)", POOL_LOCK_CLASS, key)
            .execute(&mut *conn)
            .await?;
    }
    Ok(())
}

/// The limits `inventory_id` lives under, with every pool among them locked until the
/// transaction ends. What a handler that adds items calls inside its transaction, before it
/// counts with [`check_limits`].
pub async fn lock(
    conn: &mut PgConnection,
    plans: &Plans,
    inventory_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<Vec<Limit>> {
    let limits = cover::item_limits(&mut *conn, plans, inventory_id, now).await?;
    lock_pools(&mut *conn, &limits).await?;
    Ok(limits)
}

/// An import is refused for what it would ADD: `used + adding` past a limit, with the three
/// numbers a client needs for one true sentence. `adding` is the archive's live items and nothing
/// else -- not its photographs, not its trash -- so the check does not move when the import stops
/// carrying photographs (#281).
///
/// This is the count BEFORE the transaction, so that an archive over the limit is refused before a
/// byte of it is written; it is a read, on its own connection, and nothing holds. What a pool
/// actually commits is decided by the second count the handler takes under the pool's lock (see
/// the module doc).
pub async fn check_import(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    adding: u64,
    now: OffsetDateTime,
) -> AppResult<()> {
    for Limit { limit, pool, .. } in cover::import_limits(&mut *conn, plans, user_id, now).await? {
        let used = cover::count_items(&mut *conn, &pool, None).await?;
        if used.saturating_add(adding) > u64::from(limit) {
            return Err(AppError::PlanItemsExceeded {
                limit,
                used,
                adding: Some(adding),
            });
        }
    }
    Ok(())
}

/// The import's count AGAIN, inside its own transaction and under its pool's lock
/// ([`lock`]), on the rows that are really there -- its own among them, because they are written
/// by then.
///
/// Refused only OVER the limit, as [`Class::Write`] is and as the restore's re-count is: a pool
/// may land exactly on its limit, never past it. `adding` is this import's live items, which the
/// count includes, so the refusal reports `used` without them -- the number that stands once the
/// rollback has happened, which is the number [`check_import`] would have reported had the pool
/// been this full when it ran. The two refusals are therefore the same document, and the route's
/// published 403 describes both.
pub async fn check_import_again(
    conn: &mut PgConnection,
    limits: &[Limit],
    adding: u64,
) -> AppResult<()> {
    for Limit { limit, pool, .. } in limits {
        if cover::count_items(&mut *conn, pool, Some(*limit)).await? <= u64::from(*limit) {
            continue;
        }
        // The capped count stops at limit + 1; a refusal is rare, so it names the exact number.
        let used = cover::count_items(&mut *conn, pool, None).await?;
        return Err(AppError::PlanItemsExceeded {
            limit: *limit,
            used: used.saturating_sub(adding),
            adding: Some(adding),
        });
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// GET and HEAD read; the table decides the rest; anything it does not know is a creation.
    /// Mutation: default an unknown write to `Class::Write` -> the last assertion fails.
    #[test]
    fn the_table_classifies_and_an_unknown_write_is_a_creation() {
        let at = |m: Method, t: &str| classify(&m, t);
        assert_eq!(
            at(Method::GET, "/api/v1/inventories/{inv}/items"),
            Class::Read
        );
        assert_eq!(
            at(Method::HEAD, "/api/v1/inventories/{inv}/items/{id}/image"),
            Class::Read
        );
        assert_eq!(
            at(Method::POST, "/api/v1/inventories/{inv}/items"),
            Class::Create
        );
        assert_eq!(
            at(Method::POST, "/api/v1/inventories/{inv}/ai/draft"),
            Class::Create
        );
        assert_eq!(
            at(Method::POST, "/api/v1/inventories/{inv}/ai/ask"),
            Class::Exit
        );
        assert_eq!(
            at(Method::PATCH, "/api/v1/inventories/{inv}/items/{id}"),
            Class::Write
        );
        assert_eq!(
            at(Method::DELETE, "/api/v1/inventories/{inv}/items/{id}"),
            Class::Exit
        );
        assert_eq!(
            at(Method::POST, "/api/v1/inventories/{inv}/items/{id}/restore"),
            Class::Restore
        );
        assert_eq!(
            at(
                Method::POST,
                "/api/v1/inventories/{inv}/ai/proposals/{id}/confirm"
            ),
            Class::Write
        );
        assert_eq!(
            at(
                Method::POST,
                "/api/v1/inventories/{inv}/ai/proposals/{id}/cancel"
            ),
            Class::Exit
        );
        assert_eq!(
            at(
                Method::POST,
                "/api/v1/inventories/{inv}/ai/changes/{change}/undo"
            ),
            Class::Write
        );
        assert_eq!(
            at(Method::PUT, "/api/v1/inventories/{inv}/something-new"),
            Class::Create
        );
    }

    /// One account is one key, whichever of its inventories a write lands in, and the whole
    /// server is its own; two accounts almost never share one.
    /// Mutation: fold only the low 64 bits (`bits as u64`) -> the two accounts below, which differ
    /// only in their high half, share a key.
    #[test]
    fn a_pool_key_names_the_account() {
        let a = Uuid::from_u128(0x0123_4567_89ab_cdef_0000_0000_0000_0001);
        let b = Uuid::from_u128(0x1111_2222_3333_4444_0000_0000_0000_0001);
        assert_eq!(pool_key(Some(a)), pool_key(Some(a)));
        assert_ne!(pool_key(Some(a)), pool_key(Some(b)));
        assert_eq!(pool_key(None), 0);
    }
}
