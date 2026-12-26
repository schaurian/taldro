//! The reminder run (spec, "The run"): find what is due per user, claim the day, send the digest.

use std::collections::HashSet;

use time::{Date, OffsetDateTime};
use uuid::Uuid;

use crate::AppState;
use crate::error::AppResult;
use crate::reminders::deliver::{self, Message};
use crate::reminders::digest::{Digest, MaintenanceLine, WarrantyLine};
use crate::reminders::due::{maintenance_due, warranty_due};
use crate::reminders::settings::{self, ReminderChannel, WARRANTY_DAYS_MAX};

/// `pg_try_advisory_xact_lock(REMINDER_LOCK_CLASS, REMINDER_LOCK_KEY)`: one replica runs. A class of
/// its own, beside 1 (registration), 2 (AI ledger and embeddings) and the demo's.
pub const REMINDER_LOCK_CLASS: i32 = 0x7e3d;
pub const REMINDER_LOCK_KEY: i32 = 1;

/// What one run did.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct Report {
    /// False when the run did nothing: before the send hour, reminders off, or another replica
    /// holds the lock.
    pub ran: bool,
    /// Users a digest went out to (at least one channel took it).
    pub sent: u64,
    /// Users whose every channel failed; their claim was released for the next run.
    pub failed: u64,
}

struct Recipient {
    user_id: Uuid,
    warranty: bool,
    warranty_days: i32,
    maintenance: bool,
    email: Option<String>,
    ntfy: Option<(String, String)>,
    webhook_url: Option<String>,
}

/// One run at `now`. The loop calls it with the clock; the tests with the day they need.
pub async fn run_once(state: &AppState, now: OffsetDateTime) -> AppResult<Report> {
    let Some(cfg) = state.config.reminders.clone() else {
        return Ok(Report::default());
    };
    if now.hour() < cfg.hour {
        return Ok(Report::default());
    }
    let today = now.date();
    // Transaction-scoped, so it ends with the transaction whatever happens to this task: a
    // session lock left on a pooled connection by an early return would stop every other replica
    // for as long as that connection lives.
    let mut lock = state.pool.begin().await?;
    let locked = sqlx::query_scalar!(
        r#"select pg_try_advisory_xact_lock($1, $2) as "locked!""#,
        REMINDER_LOCK_CLASS,
        REMINDER_LOCK_KEY
    )
    .fetch_one(&mut *lock)
    .await?;
    if !locked {
        return Ok(Report::default());
    }
    let offered = settings::available(state);
    let mut report = Report {
        ran: true,
        ..Report::default()
    };
    let recipients = recipients(state, today, &offered).await?;
    let client = deliver::client(cfg.allow_private);
    for r in recipients {
        // One account's failure (a database error on its digest, its claim or its release) is
        // logged and counted, and the run goes on to the next: aborting here would leave every
        // later account unreminded for as long as the first one keeps failing.
        match remind(state, &client, &r, today).await {
            Ok(None) => {}
            Ok(Some(true)) => {
                report.sent += 1;
                metrics::counter!("taldro_reminder_digests_total").increment(1);
            }
            Ok(Some(false)) => {
                report.failed += 1;
                metrics::counter!("taldro_reminder_failures_total").increment(1);
            }
            Err(e) => {
                report.failed += 1;
                metrics::counter!("taldro_reminder_failures_total").increment(1);
                tracing::error!(user = %r.user_id, error = %e, "a reminder digest failed");
            }
        }
    }
    // Housekeeping of the claims themselves: a day's digest row matters only on that day, and a
    // warranty reminder only until the warranty is over.
    sqlx::query!(
        "delete from reminder_digests where day < $1::date - 7",
        today
    )
    .execute(&state.pool)
    .await?;
    sqlx::query!(
        "delete from reminder_sent where kind = 'warranty' and due_on < $1",
        today
    )
    .execute(&state.pool)
    .await?;
    lock.rollback().await?;
    Ok(report)
}

/// One account's digest: `None` when nothing is due or another run took the day, otherwise
/// whether at least one channel took it (when none did, the claim is released for the next run).
async fn remind(
    state: &AppState,
    client: &deliver::Outbound,
    r: &Recipient,
    today: Date,
) -> AppResult<Option<bool>> {
    let digest = digest_for(&state.pool, r, today).await?;
    if digest.is_empty() || !claim(&state.pool, r.user_id, today, &digest).await? {
        return Ok(None);
    }
    let msg = Message {
        title: digest.title(),
        text: digest.text(state.config.public_ui_url.as_deref()),
        payload: digest.payload(today, false),
        click: state.config.public_ui_url.clone(),
    };
    let mut delivered = false;
    if let Some(to) = &r.email {
        delivered |= deliver::email(state, to, &msg).await;
    }
    if let Some((server, topic)) = &r.ntfy {
        delivered |= deliver::ntfy(client, server, topic, &msg).await;
    }
    if let Some(url) = &r.webhook_url {
        delivered |= deliver::webhook(client, url, &msg).await;
    }
    if !delivered {
        release(&state.pool, r.user_id, today).await?;
    }
    Ok(Some(delivered))
}

/// Every user with a reminder on, a channel this server still offers, and no digest yet today.
async fn recipients(
    state: &AppState,
    today: Date,
    offered: &[ReminderChannel],
) -> AppResult<Vec<Recipient>> {
    let rows = sqlx::query!(
        r#"select s.user_id, s.warranty, s.warranty_days, s.maintenance, s.email,
                  s.ntfy_server, s.ntfy_topic, s.webhook_url,
                  case when u.email_verified_at is not null then u.email end as "address?"
           from reminder_settings s join users u on u.id = s.user_id
           where (s.warranty or s.maintenance)
             and not exists (select 1 from reminder_digests d where d.user_id = s.user_id and d.day = $1)
           order by s.user_id"#,
        today
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(rows
        .into_iter()
        .map(|r| Recipient {
            user_id: r.user_id,
            warranty: r.warranty,
            warranty_days: r.warranty_days.into(),
            maintenance: r.maintenance,
            email: r
                .address
                .filter(|_| r.email && offered.contains(&ReminderChannel::Email)),
            ntfy: r
                .ntfy_server
                .zip(r.ntfy_topic)
                .filter(|_| offered.contains(&ReminderChannel::Ntfy)),
            webhook_url: r
                .webhook_url
                .filter(|_| offered.contains(&ReminderChannel::Webhook)),
        })
        .filter(|r| r.email.is_some() || r.ntfy.is_some() || r.webhook_url.is_some())
        .collect())
}

/// What is due for `r` on `today`, from the inventories `r` is a member of now and nothing else,
/// minus what `r` was already sent.
async fn digest_for(pool: &sqlx::PgPool, r: &Recipient, today: Date) -> AppResult<Digest> {
    let mut digest = Digest::default();
    if r.warranty {
        // The SQL window is the widest any setting allows; `warranty_due` is the rule.
        let horizon = today
            .checked_add(time::Duration::days(WARRANTY_DAYS_MAX.into()))
            .unwrap_or(Date::MAX);
        let rows = sqlx::query!(
            r#"select p.inventory_id, inv.name as inventory, i.id as item_id, i.name as item,
                      p.warranty_until as "warranty_until!"
               from item_purchases p
               join items i on i.id = p.item_id and i.inventory_id = p.inventory_id
               join inventories inv on inv.id = p.inventory_id
               join memberships m on m.inventory_id = p.inventory_id and m.user_id = $1
               where i.deleted_at is null
                 and p.warranty_until between $2 and $3
                 and not exists (select 1 from reminder_sent s where s.user_id = $1
                   and s.kind = 'warranty' and s.subject_id = i.id and s.due_on = p.warranty_until)"#,
            r.user_id,
            today,
            horizon
        )
        .fetch_all(pool)
        .await?;
        digest.warranty = rows
            .into_iter()
            .filter(|w| warranty_due(w.warranty_until, today, r.warranty_days))
            .map(|w| WarrantyLine {
                inventory_id: w.inventory_id,
                inventory: w.inventory,
                item_id: w.item_id,
                item: w.item,
                warranty_until: w.warranty_until,
            })
            .collect();
    }
    if r.maintenance {
        let rows = sqlx::query!(
            r#"select t.inventory_id, inv.name as inventory, i.id as item_id, i.name as item,
                      t.id as task_id, t.title, t.next_due
               from maintenance_tasks t
               join items i on i.id = t.item_id and i.inventory_id = t.inventory_id
               join inventories inv on inv.id = t.inventory_id
               join memberships m on m.inventory_id = t.inventory_id and m.user_id = $1
               where i.deleted_at is null
                 and t.next_due <= $2
                 and not exists (select 1 from reminder_sent s where s.user_id = $1
                   and s.kind = 'maintenance' and s.subject_id = t.id and s.due_on = t.next_due)"#,
            r.user_id,
            today
        )
        .fetch_all(pool)
        .await?;
        digest.maintenance = rows
            .into_iter()
            .filter(|t| maintenance_due(t.next_due, today))
            .map(|t| MaintenanceLine {
                inventory_id: t.inventory_id,
                inventory: t.inventory,
                item_id: t.item_id,
                item: t.item,
                task_id: t.task_id,
                title: t.title,
                next_due: t.next_due,
            })
            .collect();
    }
    Ok(digest)
}

/// Takes today's digest for `user` and records every line in it as sent, in one transaction.
/// False when another run already took the day: that run sends, this one does not.
async fn claim(pool: &sqlx::PgPool, user: Uuid, today: Date, digest: &Digest) -> AppResult<bool> {
    let mut tx = pool.begin().await?;
    let took = sqlx::query!(
        "insert into reminder_digests (user_id, day) values ($1, $2) on conflict do nothing",
        user,
        today
    )
    .execute(&mut *tx)
    .await?
    .rows_affected()
        == 1;
    if !took {
        tx.rollback().await?;
        return Ok(false);
    }
    let mut seen = HashSet::new();
    let (mut kinds, mut subjects, mut dues) = (Vec::new(), Vec::new(), Vec::new());
    for w in &digest.warranty {
        if seen.insert(("warranty", w.item_id, w.warranty_until)) {
            kinds.push("warranty".to_owned());
            subjects.push(w.item_id);
            dues.push(w.warranty_until);
        }
    }
    for m in &digest.maintenance {
        if seen.insert(("maintenance", m.task_id, m.next_due)) {
            kinds.push("maintenance".to_owned());
            subjects.push(m.task_id);
            dues.push(m.next_due);
        }
    }
    sqlx::query!(
        "insert into reminder_sent (user_id, kind, subject_id, due_on, day)
         select $1, k, s, d, $2 from unnest($3::text[], $4::uuid[], $5::date[]) as t(k, s, d)
         on conflict do nothing",
        user,
        today,
        &kinds,
        &subjects,
        &dues
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(true)
}

/// Undoes [`claim`] when nothing was delivered, so the next run tries again.
async fn release(pool: &sqlx::PgPool, user: Uuid, today: Date) -> AppResult<()> {
    let mut tx = pool.begin().await?;
    sqlx::query!(
        "delete from reminder_sent where user_id = $1 and day = $2",
        user,
        today
    )
    .execute(&mut *tx)
    .await?;
    sqlx::query!(
        "delete from reminder_digests where user_id = $1 and day = $2",
        user,
        today
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(())
}
