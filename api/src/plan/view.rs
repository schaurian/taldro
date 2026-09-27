//! `GET /me/plan`: the plan an account is under, as the About line and Settings -> Plan show it.

use std::sync::Arc;

use sqlx::PgConnection;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::AppResult;
use crate::plan::cover::{self, Held};
use crate::plan::dto::{
    HeldPlanDto, ItemsDto, PlanDto, PlanMode, PlanName, PlanSource, PlanStatus, SeatCount, SeatsDto,
};
use crate::plan::key::{self, Plan};
use crate::plan::state::Plans;

/// `ai_counted` is whether this server counts AI at all: `false` without a provider and under
/// `TALDRO_AI_ACCESS=all`, where the instance pays its own bill and there is no allowance to
/// report (decided question 32).
pub async fn plan_view(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    now: OffsetDateTime,
    ai_counted: bool,
) -> AppResult<PlanDto> {
    let held = cover::held_by(&mut *conn, plans, user_id).await?;
    let listed: Vec<HeldPlanDto> = held.iter().map(|h| held_dto(h, now)).collect();
    let redeemable = plans.mode() == PlanMode::Account;
    // The plan this account is shown: the server's own in instance mode, else the strongest it
    // holds -- in force first, a lapsed one so the client can say whose plan expired -- else none.
    let (source, shown) = match plans.instance() {
        Some(key) => (PlanSource::Instance, Some((Arc::clone(key), None))),
        None => {
            match cover::strongest(&held, now).or_else(|| cover::strongest_lapsed(&held, now)) {
                Some(h) => (
                    PlanSource::Account,
                    Some((Arc::clone(&h.verified), Some(user_id))),
                ),
                None => (PlanSource::None, None),
            }
        }
    };
    let Some((verified, holder)) = shown else {
        return Ok(PlanDto {
            plan: PlanName::Free,
            source,
            status: PlanStatus::None,
            licensee: None,
            starts_at: None,
            expires_at: None,
            grace_until: None,
            key_id: None,
            redeemable,
            seats: None,
            items: free_items(conn, plans, user_id, now).await?,
            ai: None,
            held: listed,
        });
    };
    let c = &verified.claims;
    let (plan, seats, items, ai) = if cover::in_force(&verified, now) {
        // The plan's AI and, on Home, who uses it this period -- only where this server counts AI.
        // A holder there is a spender, which may be an account that has since been deleted: its
        // seat is one of `seats.used` for the rest of the period, as a removed member's is, and
        // nothing here names a holder, so the two render alike (#349).
        let (ai, holders) = if ai_counted {
            crate::plan::charge::plan_ai(&mut *conn, plans, &verified, user_id, now).await?
        } else {
            (None, Vec::new())
        };
        let pool = cover::plan_pool(&mut *conn, plans, holder, &c.jti, now).await?;
        let used = cover::count_items(&mut *conn, &pool, None).await?;
        let counts = if c.plan == Plan::Home {
            SeatCount::AiUsers
        } else {
            SeatCount::Members
        };
        let seats_used = match counts {
            SeatCount::Members => cover::count_writers(&mut *conn, &pool).await?,
            SeatCount::AiUsers => u64::try_from(holders.len()).unwrap_or(u64::MAX),
        };
        (
            PlanName::from(c.plan),
            Some(SeatsDto {
                of: c.seats,
                used: seats_used,
                counts,
            }),
            ItemsDto {
                limit: c.items,
                used,
                read_only: c.items > 0 && used > u64::from(c.items),
            },
            ai,
        )
    } else {
        // Lapsed, or not yet valid: Free, with the key's name and dates so a client can say why.
        (
            PlanName::Free,
            None,
            free_items(conn, plans, user_id, now).await?,
            None,
        )
    };
    Ok(PlanDto {
        plan,
        source,
        status: verified.status(now).into(),
        licensee: Some(c.name.clone()),
        starts_at: Some(c.nbf),
        expires_at: Some(c.exp),
        grace_until: key::grace_until(c).ok(),
        // The key's id, never the key: the key is the customer's to keep, and nothing needs it here.
        key_id: Some(c.jti.clone()),
        redeemable,
        seats,
        items,
        ai,
        held: listed,
    })
}

async fn free_items(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<ItemsDto> {
    let pool = cover::free_pool(&mut *conn, plans, user_id, now).await?;
    let used = cover::count_items(&mut *conn, &pool, None).await?;
    Ok(ItemsDto {
        limit: plans.free_items(),
        used,
        read_only: used > u64::from(plans.free_items()),
    })
}

fn held_dto(h: &Held, now: OffsetDateTime) -> HeldPlanDto {
    let c = &h.verified.claims;
    HeldPlanDto {
        key_id: c.jti.clone(),
        plan: c.plan.into(),
        licensee: c.name.clone(),
        status: h.verified.status(now).into(),
        expires_at: c.exp,
    }
}
