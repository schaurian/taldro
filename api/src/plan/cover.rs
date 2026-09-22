//! Which plan covers an inventory, and what that plan's pools hold.
//!
//! The pure half decides (`resolve`); the database half loads what it decides over. Nothing here
//! is cached but the signature checks (`Plans::verify`): coverage is two indexed lookups, and a
//! cache of it would need invalidating on every redemption, release, role change and membership
//! (plan decided question 12).

use std::sync::Arc;

use sqlx::PgConnection;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::AppResult;
use crate::plan::key::{Status, Verified};
use crate::plan::state::Plans;

/// A live claim, verified, and the account holding it.
#[derive(Debug, Clone)]
pub struct Held {
    pub holder: Uuid,
    pub verified: Arc<Verified>,
}

/// What covers an inventory.
#[derive(Debug, Clone)]
pub enum Cover {
    /// A plan in force: active, or in its grace. `holder` is `None` in instance mode.
    Plan {
        verified: Arc<Verified>,
        holder: Option<Uuid>,
    },
    /// Nothing in force, and a plan that lapsed: the inventory is Free, and AI says why.
    Expired {
        verified: Arc<Verified>,
    },
    Free,
}

/// Active or in grace. "In grace nothing changes."
pub fn in_force(v: &Verified, now: OffsetDateTime) -> bool {
    matches!(v.status(now), Status::Active | Status::Grace)
}

/// The spec's rank: plan (`Plan`'s derived order is Home < Teams < Enterprise), then the later
/// `exp`, then `jti` so that two equal keys still give one answer.
fn rank(h: &Held) -> (crate::plan::key::Plan, OffsetDateTime, &str) {
    (
        h.verified.claims.plan,
        h.verified.claims.exp,
        h.verified.claims.jti.as_str(),
    )
}

/// The strongest plan in force among `held`.
pub fn strongest(held: &[Held], now: OffsetDateTime) -> Option<&Held> {
    held.iter()
        .filter(|h| in_force(&h.verified, now))
        .max_by(|a, b| rank(a).cmp(&rank(b)))
}

/// The strongest plan among `held` that lapsed: whose expiry a client names.
pub fn strongest_lapsed(held: &[Held], now: OffsetDateTime) -> Option<&Held> {
    held.iter()
        .filter(|h| h.verified.status(now) == Status::Lapsed)
        .max_by(|a, b| rank(a).cmp(&rank(b)))
}

/// Which plan covers an inventory whose owners hold `held`: in instance mode the operator's key
/// and nothing else; otherwise the strongest in force, else the strongest lapsed as `Expired`,
/// else Free. A key not yet valid covers nothing.
pub fn resolve(instance: Option<&Arc<Verified>>, held: &[Held], now: OffsetDateTime) -> Cover {
    if let Some(key) = instance {
        return match key.status(now) {
            Status::Active | Status::Grace => Cover::Plan {
                verified: Arc::clone(key),
                holder: None,
            },
            Status::Lapsed => Cover::Expired {
                verified: Arc::clone(key),
            },
            Status::NotYetValid => Cover::Free,
        };
    }
    if let Some(h) = strongest(held, now) {
        return Cover::Plan {
            verified: Arc::clone(&h.verified),
            holder: Some(h.holder),
        };
    }
    match strongest_lapsed(held, now) {
        Some(h) => Cover::Expired {
            verified: Arc::clone(&h.verified),
        },
        None => Cover::Free,
    }
}

/// `(holder, key)` rows into verified claims. A key this build no longer verifies -- its kid was
/// retired -- covers nothing; that is logged by holder and reason, never by key.
fn verified_rows(plans: &Plans, rows: impl IntoIterator<Item = (Uuid, String)>) -> Vec<Held> {
    rows.into_iter()
        .filter_map(|(holder, key)| match plans.verify(&key) {
            Ok(verified) => Some(Held { holder, verified }),
            Err(e) => {
                tracing::warn!(%holder, reason = e.reason(), "a stored plan key no longer verifies; it covers nothing");
                None
            }
        })
        .collect()
}

/// The owners of one inventory, and the live claims they hold. Instance mode reads no claims: the
/// operator's key covers everything, and a claim left over from account mode is inert.
pub async fn owners_and_claims(
    conn: &mut PgConnection,
    plans: &Plans,
    inventory_id: Uuid,
) -> AppResult<(Vec<Uuid>, Vec<Held>)> {
    let rows = sqlx::query!(
        r#"select o.user_id as "owner!", c.key as "key?"
             from memberships o
             left join plan_claims c on c.user_id = o.user_id and c.released_at is null
            where o.inventory_id = $1 and o.role = 'owner'"#,
        inventory_id
    )
    .fetch_all(&mut *conn)
    .await?;
    let mut owners: Vec<Uuid> = rows.iter().map(|r| r.owner).collect();
    owners.sort();
    owners.dedup();
    if plans.instance().is_some() {
        return Ok((owners, Vec::new()));
    }
    let held = verified_rows(
        plans,
        rows.into_iter().filter_map(|r| r.key.map(|k| (r.owner, k))),
    );
    Ok((owners, held))
}

pub async fn inventory_cover(
    conn: &mut PgConnection,
    plans: &Plans,
    inventory_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<(Vec<Uuid>, Cover)> {
    let (owners, held) = owners_and_claims(conn, plans, inventory_id).await?;
    Ok((owners, resolve(plans.instance(), &held, now)))
}

/// Every inventory `user_id` owns, each with what covers it -- one statement for all of them.
pub async fn owned_covers(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<Vec<(Uuid, Cover)>> {
    let rows = sqlx::query!(
        r#"select m.inventory_id as "inventory_id!", o.user_id as "owner!", c.key as "key?"
             from memberships m
             join memberships o on o.inventory_id = m.inventory_id and o.role = 'owner'
             left join plan_claims c on c.user_id = o.user_id and c.released_at is null
            where m.user_id = $1 and m.role = 'owner'
            order by m.inventory_id"#,
        user_id
    )
    .fetch_all(&mut *conn)
    .await?;
    let instance = plans.instance();
    let mut out = Vec::new();
    for group in rows.chunk_by(|a, b| a.inventory_id == b.inventory_id) {
        let held = if instance.is_some() {
            Vec::new()
        } else {
            verified_rows(
                plans,
                group
                    .iter()
                    .filter_map(|r| r.key.clone().map(|k| (r.owner, k))),
            )
        };
        out.push((group[0].inventory_id, resolve(instance, &held, now)));
    }
    Ok(out)
}

/// The caller's own live claims, oldest first. None in instance mode.
pub async fn held_by(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
) -> AppResult<Vec<Held>> {
    if plans.instance().is_some() {
        return Ok(Vec::new());
    }
    let keys = sqlx::query_scalar!(
        "select key from plan_claims where user_id = $1 and released_at is null order by redeemed_at",
        user_id
    )
    .fetch_all(&mut *conn)
    .await?;
    Ok(verified_rows(plans, keys.into_iter().map(|k| (user_id, k))))
}

/// A set of inventories whose items count against one limit.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Pool {
    /// Instance mode: every inventory on the server.
    Everything,
    Inventories(Vec<Uuid>),
}

/// A limit a write must fit, and the pool it counts. `limit` is never 0: unlimited is no `Limit`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Limit {
    pub limit: u32,
    pub pool: Pool,
    /// Whose pool it is: the plan's holder, or the account whose Free pool it is; `None` for the
    /// whole server under the operator's key. The writes that add items to one pool queue on this
    /// (`plan::guard::lock_pools`), so it names the pool rather than the inventory written to.
    pub account: Option<Uuid>,
}

/// What a plan covers: every inventory its holder owns that this very key is the cover of. A
/// co-owner's stronger plan takes an inventory out.
pub async fn plan_pool(
    conn: &mut PgConnection,
    plans: &Plans,
    holder: Option<Uuid>,
    jti: &str,
    now: OffsetDateTime,
) -> AppResult<Pool> {
    let Some(holder) = holder else {
        return Ok(Pool::Everything);
    };
    let owned = owned_covers(conn, plans, holder, now).await?;
    Ok(Pool::Inventories(
        owned
            .into_iter()
            .filter(
                |(_, c)| matches!(c, Cover::Plan { verified, .. } if verified.claims.jti == jti),
            )
            .map(|(id, _)| id)
            .collect(),
    ))
}

/// An account's Free pool: every inventory it owns that no plan in force covers.
pub async fn free_pool(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<Pool> {
    let owned = owned_covers(conn, plans, user_id, now).await?;
    Ok(Pool::Inventories(
        owned
            .into_iter()
            .filter(|(_, c)| !matches!(c, Cover::Plan { .. }))
            .map(|(id, _)| id)
            .collect(),
    ))
}

/// The limits a write to this inventory must fit: the covering plan's own, or -- with nothing in
/// force -- the Free limit of EACH owner's Free pool, so a fresh co-owner never unlocks an
/// inventory (decided question 10). Empty means unlimited.
pub async fn item_limits(
    conn: &mut PgConnection,
    plans: &Plans,
    inventory_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<Vec<Limit>> {
    let (owners, cover) = inventory_cover(conn, plans, inventory_id, now).await?;
    match cover {
        Cover::Plan { verified, holder } => {
            if verified.claims.items == 0 {
                return Ok(Vec::new());
            }
            let pool = plan_pool(conn, plans, holder, &verified.claims.jti, now).await?;
            Ok(vec![Limit {
                limit: verified.claims.items,
                pool,
                account: holder,
            }])
        }
        Cover::Expired { .. } | Cover::Free => {
            let mut limits = Vec::with_capacity(owners.len());
            for owner in owners {
                limits.push(Limit {
                    limit: plans.free_items(),
                    pool: free_pool(conn, plans, owner, now).await?,
                    account: Some(owner),
                });
            }
            Ok(limits)
        }
    }
}

/// The limits a NEW inventory owned by `user_id` alone will live under: the caller's own plan in
/// force (its pool), the operator's in instance mode, else the caller's Free pool.
pub async fn import_limits(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<Vec<Limit>> {
    let held = held_by(&mut *conn, plans, user_id).await?;
    match resolve(plans.instance(), &held, now) {
        Cover::Plan { verified, holder } => {
            if verified.claims.items == 0 {
                return Ok(Vec::new());
            }
            let pool = plan_pool(conn, plans, holder, &verified.claims.jti, now).await?;
            Ok(vec![Limit {
                limit: verified.claims.items,
                pool,
                account: holder,
            }])
        }
        Cover::Expired { .. } | Cover::Free => Ok(vec![Limit {
            limit: plans.free_items(),
            pool: free_pool(conn, plans, user_id, now).await?,
            account: Some(user_id),
        }]),
    }
}

/// Non-trashed items in the pool -- the number `GET /inventories` shows as `item_count`, summed.
/// With a `cap`, the count stops at `cap + 1`: a write path never scans more than the limit plus
/// one index entry (plans design, *Item limits*).
pub async fn count_items(conn: &mut PgConnection, pool: &Pool, cap: Option<u32>) -> AppResult<u64> {
    let n: i64 = match (pool, cap) {
        (Pool::Everything, Some(cap)) => {
            sqlx::query_scalar!(
                r#"select count(*) as "n!" from (select 1 from items where deleted_at is null limit $1) t"#,
                i64::from(cap) + 1
            )
            .fetch_one(&mut *conn)
            .await?
        }
        (Pool::Everything, None) => {
            sqlx::query_scalar!(r#"select count(*) as "n!" from items where deleted_at is null"#)
                .fetch_one(&mut *conn)
                .await?
        }
        (Pool::Inventories(ids), Some(cap)) => {
            sqlx::query_scalar!(
                r#"select count(*) as "n!" from
                 (select 1 from items where inventory_id = any($1) and deleted_at is null limit $2) t"#,
                ids.as_slice(),
                i64::from(cap) + 1
            )
            .fetch_one(&mut *conn)
            .await?
        }
        (Pool::Inventories(ids), None) => {
            sqlx::query_scalar!(
                r#"select count(*) as "n!" from items where inventory_id = any($1) and deleted_at is null"#,
                ids.as_slice()
            )
            .fetch_one(&mut *conn)
            .await?
        }
    };
    Ok(u64::try_from(n).unwrap_or(0))
}

/// Distinct members who can write (owner or editor) in the pool: a Teams seat each, counted once
/// however many of the plan's inventories they are in. Viewers are free.
pub async fn count_writers(conn: &mut PgConnection, pool: &Pool) -> AppResult<u64> {
    let n: i64 = match pool {
        Pool::Everything => {
            sqlx::query_scalar!(
                r#"select count(distinct user_id) as "n!" from memberships where role in ('owner', 'editor')"#
            )
            .fetch_one(&mut *conn)
            .await?
        }
        Pool::Inventories(ids) => {
            sqlx::query_scalar!(
                r#"select count(distinct user_id) as "n!" from memberships
                where role in ('owner', 'editor') and inventory_id = any($1)"#,
                ids.as_slice()
            )
            .fetch_one(&mut *conn)
            .await?
        }
    };
    Ok(u64::try_from(n).unwrap_or(0))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::plan::key::{Claims, Plan, Verifier, verify};
    use crate::plan::testing::TestSigner;
    use time::Duration;

    fn held(s: &TestSigner, holder: Uuid, plan: Plan, edit: impl FnOnce(&mut Claims)) -> Held {
        let mut c = s.claims(plan);
        edit(&mut c);
        let v = verify(&s.sign(&c), &Verifier::new(s.public_keys())).expect("a test key");
        Held {
            holder,
            verified: Arc::new(v),
        }
    }

    fn lapse(c: &mut Claims) {
        c.nbf -= Duration::days(800);
        c.exp = c.nbf + Duration::days(365);
    }

    fn now() -> OffsetDateTime {
        OffsetDateTime::now_utc()
    }

    /// The strongest plan in force covers: by rank (Enterprise > Teams > Home), then by the later
    /// `exp`. A lapsed Teams outranks nothing: it is Free now.
    /// MUST-RUN mutation: `min_by` for `max_by` in `strongest` -> the first assertion names the
    /// Home holder. `strongest` is the only place rank is compared.
    #[test]
    fn the_strongest_plan_in_force_covers() {
        let s = TestSigner::new();
        let (a, b) = (Uuid::now_v7(), Uuid::now_v7());
        let home = held(&s, a, Plan::Home, |_| {});
        let teams = held(&s, b, Plan::Teams, |_| {});
        assert_eq!(
            strongest(&[home.clone(), teams], now()).map(|h| h.holder),
            Some(b)
        );
        let lapsed_teams = held(&s, b, Plan::Teams, lapse);
        assert_eq!(
            strongest(&[home.clone(), lapsed_teams], now()).map(|h| h.holder),
            Some(a)
        );
        let later = held(&s, b, Plan::Home, |c| c.exp += Duration::days(30));
        assert_eq!(
            strongest(&[home, later], now()).map(|h| h.holder),
            Some(b),
            "same rank: the later exp"
        );
    }

    /// Nothing in force: a lapse is `Expired` (Free, and AI says why), nothing at all is `Free`,
    /// a key not yet valid covers nothing, and a key in grace covers exactly as before.
    /// MUST-RUN mutation: `in_force` accepts `Status::Lapsed` too -> the first assertion finds
    /// `Cover::Plan`. `in_force` is the only gate between a key's term and what it covers.
    #[test]
    fn a_lapse_is_expired_and_nothing_is_free() {
        let s = TestSigner::new();
        let a = Uuid::now_v7();
        assert!(matches!(
            resolve(None, &[held(&s, a, Plan::Teams, lapse)], now()),
            Cover::Expired { .. }
        ));
        assert!(matches!(resolve(None, &[], now()), Cover::Free));
        let future = held(&s, a, Plan::Teams, |c| c.nbf += Duration::days(30));
        assert!(matches!(resolve(None, &[future], now()), Cover::Free));
        let grace = held(&s, a, Plan::Teams, |c| {
            c.nbf -= Duration::days(400);
            c.exp = OffsetDateTime::now_utc() - Duration::days(3);
        });
        assert!(
            matches!(resolve(None, &[grace], now()), Cover::Plan { .. }),
            "in grace nothing changes"
        );
    }

    /// Instance mode: the operator's key covers everything and account-mode claims do not count;
    /// its lapse is `Expired`, its not-yet-valid is `Free`.
    /// Mutation: skip the instance branch of `resolve` -> the first assertion finds the claim.
    #[test]
    fn an_instance_key_wins_over_every_claim() {
        let s = TestSigner::new();
        let a = Uuid::now_v7();
        let instance = held(&s, a, Plan::Teams, |_| {}).verified;
        let claim = held(&s, a, Plan::Enterprise, |_| {});
        assert!(matches!(
            resolve(Some(&instance), std::slice::from_ref(&claim), now()),
            Cover::Plan { holder: None, .. }
        ));
        let lapsed = held(&s, a, Plan::Teams, lapse).verified;
        assert!(matches!(
            resolve(Some(&lapsed), std::slice::from_ref(&claim), now()),
            Cover::Expired { .. }
        ));
        let future = held(&s, a, Plan::Teams, |c| {
            c.nbf += Duration::days(30);
            c.exp += Duration::days(30);
        })
        .verified;
        assert!(matches!(
            resolve(Some(&future), &[claim], now()),
            Cover::Free
        ));
    }
}
