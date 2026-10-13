//! Who pays for an AI action (plans design, *The taste and the unlimited list*; plan decided
//! questions 21-24), and a plan's ledger as its allowance reads it.

use std::sync::Arc;

use sqlx::PgConnection;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::AppResult;
use crate::plan::allowance::{self, Slot, Spend};
use crate::plan::cover::{self, Cover, Held};
use crate::plan::dto::{AiSeatDto, AllowanceDto, PlanAiDto};
use crate::plan::key::{self, Claims, Verified};
use crate::plan::period;
use crate::plan::state::Plans;

/// Who pays for an action.
#[derive(Debug, Clone)]
pub enum Charge {
    /// A plan in force: its allowance -- or `plan_no_ai` when it sells none.
    Plan(Arc<Verified>),
    /// The plan that would pay lapsed: `plan_expired`, and no taste (decided question 24).
    Expired { expired_at: OffsetDateTime },
    /// No plan: the taste, on a `taste` server.
    Free,
}

/// A plan whose AI is counted per person (Home).
pub fn per_person(v: &Verified) -> bool {
    v.claims.ai.is_some_and(|ai| !ai.pooled)
}

/// Which plan pays for an action by `user_id` in an inventory whose owners hold `owners_held` --
/// or, asked without an inventory, among the actor's own claims. The plan that covers pays,
/// except that when it is someone else's per-person plan and the actor holds one among the same
/// claims, the actor's own does (decided question 21).
pub fn choose(
    instance: Option<&Arc<Verified>>,
    owners_held: &[Held],
    user_id: Uuid,
    now: OffsetDateTime,
) -> Charge {
    match cover::resolve(instance, owners_held, now) {
        Cover::Plan { verified, holder } => {
            if holder != Some(user_id) && per_person(&verified) {
                let mine: Vec<Held> = owners_held
                    .iter()
                    .filter(|h| h.holder == user_id && per_person(&h.verified))
                    .cloned()
                    .collect();
                if let Some(own) = cover::strongest(&mine, now) {
                    return Charge::Plan(Arc::clone(&own.verified));
                }
            }
            Charge::Plan(verified)
        }
        Cover::Expired { verified } => Charge::Expired {
            expired_at: verified.claims.exp,
        },
        Cover::Free => Charge::Free,
    }
}

pub async fn target(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    inventory_id: Option<Uuid>,
    now: OffsetDateTime,
) -> AppResult<Charge> {
    let held = match inventory_id {
        Some(inventory_id) => {
            cover::owners_and_claims(&mut *conn, plans, inventory_id)
                .await?
                .1
        }
        None => cover::held_by(&mut *conn, plans, user_id).await?,
    };
    Ok(choose(plans.instance(), &held, user_id, now))
}

/// Does `earlier` run straight into `later`, so that their periods are one series?
///
/// Two conditions, and both are about what the customer actually bought (PR 2's open edges,
/// decided by this lane):
///
/// - **A lapse ends the rollover.** The walk counts PERIODS and not calendar months, so a chain
///   with a gap in it would slide the last periods before the gap into the window of the first
///   period after it: a customer who let a plan lapse in June and came back in December would
///   find June's unused actions waiting. "A lapse falls back to Free" means the allowance is over,
///   so a key that starts after the previous one's grace has run out begins a fresh series.
/// - **A change of pooling ends it too.** `balance` takes ONE `pooled` flag -- the charged key's
///   -- for the whole chain, so a Teams pool of `seats x per_seat` rolling into a Home key would
///   be handed to one person as their own bucket. A pooled grant and a per-person grant are not
///   the same thing and never roll into one another.
fn continues(earlier: &Claims, later: &Claims) -> bool {
    let pooling = |c: &Claims| c.ai.map(|ai| ai.pooled);
    pooling(earlier) == pooling(later)
        && key::grace_until(earlier).is_ok_and(|until| later.nbf <= until)
}

/// The suffix of `chain` that is one unbroken series ending at its last key: sorted as
/// [`allowance::timeline`] sorts it, then cut at the first break walking backwards. Pure, so the
/// rule above is a unit test rather than a database one.
fn unbroken(mut chain: Vec<Claims>) -> Vec<Claims> {
    chain.sort_by(|a, b| (a.nbf, &a.jti).cmp(&(b.nbf, &b.jti)));
    let mut first = chain.len().saturating_sub(1);
    while first > 0 && continues(&chain[first - 1], &chain[first]) {
        first -= 1;
    }
    chain.split_off(first)
}

/// The customer's keys on this server that started before `v`, and `v`: the chain the allowance
/// walks, so a renewal carries the rollover (decided question 26). In instance mode `v` alone --
/// the server keeps no record of the key it replaced. A lapse or a change of pooling cuts the
/// chain: see [`continues`].
pub async fn chain(conn: &mut PgConnection, plans: &Plans, v: &Verified) -> AppResult<Vec<Claims>> {
    if plans.instance().is_some() {
        return Ok(vec![v.claims.clone()]);
    }
    let keys = sqlx::query_scalar!(
        "select key from plan_claims where subject = $1",
        v.claims.sub
    )
    .fetch_all(&mut *conn)
    .await?;
    let mut chain: Vec<Claims> = keys
        .iter()
        .filter_map(|k| plans.verify(k).ok())
        .map(|earlier| earlier.claims.clone())
        .filter(|c| c.nbf < v.claims.nbf)
        .collect();
    chain.push(v.claims.clone());
    Ok(unbroken(chain))
}

/// One customer's periods, the current one, and what was spent in each.
pub struct PlanAccount {
    pub slots: Vec<Slot>,
    pub k: usize,
    pub spends: Vec<Spend>,
}

/// `None` only when `now` is before the chain's first period, which a key in force never is.
pub async fn account(
    conn: &mut PgConnection,
    plans: &Plans,
    v: &Verified,
    now: OffsetDateTime,
) -> AppResult<Option<PlanAccount>> {
    let slots = allowance::timeline(&chain(&mut *conn, plans, v).await?);
    let Some(k) = allowance::slot_of(&slots, now) else {
        return Ok(None);
    };
    // EVERY action row that was not deleted counts, whatever its `outcome`: a timeout the
    // provider may have billed is an action spent, exactly as for the taste (#293).
    //
    // By `spender`, never by `user_id`: `user_id` is a foreign key that goes null when the account
    // is deleted, and grouping by it let the same Home key, redeemed by a fresh account after a
    // delete, open a second month's allowance and a second seat in one period (#349). `spender`
    // is the same uuid with no row behind it (migration 0015), so what was spent stays spent and
    // the seat stays held -- as it does for a member who was merely removed.
    //
    // Beside the ledger, the actions the twelve-month retention folded away (`ai::retention`):
    // the walk runs over every period of the chain, and a year-old period's spending still
    // decides which grants are left today. One statement, so a retention committing in between
    // is seen whole or not at all.
    let rows = sqlx::query!(
        r#"select spender, start as "start!", sum(actions)::bigint as "actions!"
             from (select spender, plan_period_start as start, count(*) as actions
                     from ai_usage
                    where plan_subject = $1 and id = action_id
                    group by spender, plan_period_start
                   union all
                   select spender, plan_period_start, actions
                     from ai_usage_plan_spent
                    where plan_subject = $1) spent
            group by spender, start"#,
        v.claims.sub
    )
    .fetch_all(&mut *conn)
    .await?;
    let spends = rows
        .into_iter()
        .filter_map(|r| {
            // A row attributed before this chain began belongs to a key the server does not know
            // (instance mode, after a replaced key) or to a series a lapse ended, and is not
            // charged to this one.
            let slot = allowance::slot_of(&slots, r.start)?;
            Some(Spend {
                spender: r.spender,
                slot: slot.min(k),
                window: r.start,
                actions: u64::try_from(r.actions).unwrap_or(0),
            })
        })
        .collect();
    Ok(Some(PlanAccount { slots, k, spends }))
}

/// A plan's AI for `user_id`'s bucket, as `GET /me/plan` shows it, and who holds a per-person seat
/// this period. `(None, [])` when the key sells no AI -- which is the one thing `ai: null` says.
///
/// A holder is a SPENDER, so the list can name an account that no longer exists: it held the seat
/// for the period it spent in and goes on holding it (#349). Nothing renders a holder's name --
/// `seats.used` is a number and `seat.held` is about the caller -- so a departed spender's seat
/// reads exactly like a removed member's, which is a seat held by nobody you can see.
pub async fn plan_ai(
    conn: &mut PgConnection,
    plans: &Plans,
    v: &Verified,
    user_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<(Option<PlanAiDto>, Vec<Uuid>)> {
    let Some(ai) = v.claims.ai else {
        return Ok((None, Vec::new()));
    };
    let Some(acct) = account(conn, plans, v, now).await? else {
        return Ok((None, Vec::new()));
    };
    let holders = allowance::seat_holders(&acct.slots, acct.k, &acct.spends, now);
    let slot = &acct.slots[acct.k];
    // An unbounded pool (Enterprise, pooled, `seats: 0`) has no number to count or show.
    let balance = period::grant(&v.claims)
        .and_then(|_| allowance::balance(&acct.slots, acct.k, &acct.spends, ai.pooled, user_id));
    Ok((
        Some(PlanAiDto {
            pooled: ai.pooled,
            per_seat: ai.per_seat,
            period: v.claims.period.into(),
            period_start: slot.start,
            period_end: slot.end,
            // Null in the last period of a term, yearly keys included -- there is no later grant
            // to name -- and null for an unbounded pool, where nothing is counted and so nothing
            // resets. A date here is what a client words as "No AI actions left until ...".
            resets_at: balance.and_then(|b| b.resets_at),
            granted: balance.map(|b| b.granted),
            rolled_over: balance.map(|b| b.rolled_over),
            remaining: balance.map(|b| b.remaining),
        }),
        holders,
    ))
}

/// The same, as the AI surfaces show it (`GET /me/ai`).
pub async fn allowance_view(
    conn: &mut PgConnection,
    plans: &Plans,
    v: &Verified,
    user_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<(Option<AllowanceDto>, Option<AiSeatDto>)> {
    let (ai, holders) = plan_ai(conn, plans, v, user_id, now).await?;
    let Some(ai) = ai else {
        return Ok((None, None));
    };
    let seat = (!ai.pooled && v.claims.seats > 0).then(|| AiSeatDto {
        held: holders.contains(&user_id),
        of: v.claims.seats,
        used: u64::try_from(holders.len()).unwrap_or(u64::MAX),
    });
    Ok((
        Some(AllowanceDto {
            remaining: ai.remaining,
            granted: ai.granted,
            rolled_over: ai.rolled_over,
            pooled: ai.pooled,
            period_start: ai.period_start,
            period_end: ai.period_end,
            resets_at: ai.resets_at,
        }),
        seat,
    ))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::plan::key::{Ai, Plan, Verifier, verify};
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

    fn jti(charge: &Charge) -> Option<&str> {
        match charge {
            Charge::Plan(v) => Some(v.claims.jti.as_str()),
            _ => None,
        }
    }

    /// Two people who each bought Home and share an inventory each spend their own; a Home
    /// holder in an inventory a Teams plan covers spends the pool like everyone else; and the
    /// actor's own covering plan is simply theirs.
    /// Mutation: always charge the covering plan (delete the per-person preference) -> B's charge
    /// names A's key.
    #[test]
    fn two_home_buyers_sharing_an_inventory_each_spend_their_own() {
        let s = TestSigner::new();
        let now = OffsetDateTime::now_utc();
        let (a, b) = (Uuid::now_v7(), Uuid::now_v7());
        let a_home = held(&s, a, Plan::Home, |c| c.exp += Duration::days(30));
        let b_home = held(&s, b, Plan::Home, |_| {});
        let both = [a_home.clone(), b_home.clone()];
        assert_eq!(
            jti(&choose(None, &both, a, now)),
            Some(a_home.verified.claims.jti.as_str())
        );
        assert_eq!(
            jti(&choose(None, &both, b, now)),
            Some(b_home.verified.claims.jti.as_str()),
            "A's Home covers the inventory, and B spends B's own"
        );
        let teams = held(&s, a, Plan::Teams, |_| {});
        let with_teams = [teams.clone(), b_home];
        assert_eq!(
            jti(&choose(None, &with_teams, b, now)),
            Some(teams.verified.claims.jti.as_str()),
            "a pooled plan covering pays for everyone"
        );
    }

    /// A lapse is `plan_expired`, never the taste; nothing at all is the taste.
    /// MUST-RUN mutation (run in Task 29 through its integration twin): `Cover::Expired { .. } =>
    /// Charge::Free` in `choose` -> the first assertion finds `Free`.
    #[test]
    fn a_lapse_is_expired_and_nothing_is_the_taste() {
        let s = TestSigner::new();
        let now = OffsetDateTime::now_utc();
        let a = Uuid::now_v7();
        let lapsed = held(&s, a, Plan::Teams, |c| {
            c.nbf -= Duration::days(800);
            c.exp = c.nbf + Duration::days(365);
        });
        assert!(matches!(
            choose(None, &[lapsed], a, now),
            Charge::Expired { .. }
        ));
        assert!(matches!(choose(None, &[], a, now), Charge::Free));
    }

    fn term(s: &TestSigner, plan: Plan, nbf: OffsetDateTime, months: i64) -> Claims {
        let mut c = s.claims(plan);
        c.nbf = nbf;
        c.exp = nbf + Duration::days(30 * months);
        c
    }

    /// **PR 2's first open edge, decided here.** The walk counts periods, not calendar months, so
    /// a chain with a hole in it would slide the periods before the hole into the window after it.
    /// A renewal that arrives while the old key is still in force (its grace included) continues
    /// the series and carries the rollover; a key that starts after the grace ran out begins a
    /// fresh one, because "a lapse falls back to Free" means the allowance is over.
    /// Mutation: `unbroken` returning its whole argument -> the lapsed chain keeps two keys.
    #[test]
    fn a_lapse_ends_the_rollover_and_a_renewal_carries_it() {
        let s = TestSigner::new();
        let now = OffsetDateTime::now_utc();
        let old = term(&s, Plan::Teams, now - Duration::days(400), 6);
        let renewal = term(&s, Plan::Teams, old.exp, 6);
        let chain = unbroken(vec![old.clone(), renewal.clone()]);
        assert_eq!(
            chain.len(),
            2,
            "a renewal at the old term's end continues it"
        );
        assert_eq!(chain[0].jti, old.jti);

        let after_a_lapse = term(&s, Plan::Teams, old.exp + Duration::days(90), 6);
        let chain = unbroken(vec![old.clone(), after_a_lapse.clone()]);
        assert_eq!(chain.len(), 1, "the customer lapsed: the allowance is over");
        assert_eq!(chain[0].jti, after_a_lapse.jti);

        let in_grace = term(&s, Plan::Teams, old.exp + Duration::days(13), 6);
        assert_eq!(
            unbroken(vec![old.clone(), in_grace]).len(),
            2,
            "an invoice paid inside the fortnight of grace never lapsed"
        );
    }

    /// **PR 2's second open edge, decided here.** `balance` takes one `pooled` flag for the whole
    /// chain, so a Teams pool of `seats x per_seat` rolling into a Home key would hand one person
    /// a pool-sized private bucket. A pooled grant and a per-person grant never roll into one
    /// another, in either direction; a renewal that only changes the pool's SIZE still does.
    /// MUST-RUN mutation: drop the `pooling(earlier) == pooling(later)` term from `continues` ->
    /// the downgrade keeps both keys and one person inherits eight seats' worth of actions.
    #[test]
    fn a_downgrade_does_not_roll_a_pool_into_one_persons_bucket() {
        let s = TestSigner::new();
        let now = OffsetDateTime::now_utc();
        let teams = term(&s, Plan::Teams, now - Duration::days(120), 6);
        let home = term(&s, Plan::Home, teams.exp - Duration::days(30), 6);
        assert_eq!(
            unbroken(vec![teams.clone(), home.clone()])
                .iter()
                .map(|c| c.jti.clone())
                .collect::<Vec<_>>(),
            vec![home.jti.clone()],
            "8 x 300 pooled is not 100 a person, whatever the dates say"
        );
        assert_eq!(
            unbroken(vec![home.clone(), term(&s, Plan::Teams, home.exp, 6)]).len(),
            1,
            "and an upgrade does not pour private buckets into a pool either"
        );
        let mut bigger = term(&s, Plan::Teams, teams.exp, 6);
        bigger.seats = 20;
        bigger.ai = Some(Ai {
            per_seat: 300,
            pooled: true,
            gateway: true,
        });
        assert_eq!(
            unbroken(vec![teams, bigger]).len(),
            2,
            "a bigger pool is the same pool: the customer paid for what is left in it"
        );
    }
}
