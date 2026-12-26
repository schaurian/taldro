//! Scheduled backups (docs/superpowers/specs/2026-12-25-scheduled-backups.md).
//!
//! Every inventory's export archive, written to a directory the operator mounted, on a schedule,
//! with the newest `keep` runs kept. The archive is the one `GET /inventories/{inv}/export`
//! streams, written by the same code, so a backup restores the way any export does: with Import.

use std::path::{Path, PathBuf};

use anyhow::Context;
use std::time::Duration;

use axum::Json;
use axum::extract::State;
use serde::Serialize;
use sqlx::{Connection, PgConnection, PgPool};
use time::OffsetDateTime;
use time::format_description::FormatItem;
use time::macros::format_description;
use tokio::io::AsyncWriteExt;
use tokio::task::JoinHandle;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::config::BackupConfig;
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::export::{archive, model};

/// The session advisory lock a run holds. Any fixed number nothing else in this database takes;
/// these are the ASCII bytes of `taldrobk`.
pub const LOCK_KEY: i64 = 0x7461_6c64_726f_626b;
/// What a backup archive's `exported_by` says, where an export names the member who asked.
pub const EXPORTED_BY: &str = "taldro backup";
/// A complete run's directory: `taldro-backup-<stamp>`. Rotation looks at nothing else.
pub const PREFIX: &str = "taldro-backup-";
/// A run being written. Renamed to [`PREFIX`] when complete; anything left is deleted next run.
pub const PARTIAL: &str = ".partial-";
/// The manifest's name inside a run's directory.
pub const MANIFEST: &str = "manifest.json";
/// The longest error the status keeps. An error that long is a chain, and its head says enough.
pub const ERROR_CHARS: usize = 500;

/// UTC, sortable as text, and valid in a file name on every platform.
const STAMP: &[FormatItem<'static>] =
    format_description!("[year][month][day]T[hour][minute][second]Z");

/// `manifest.json`: what a run holds, so a restore knows which file is which inventory without
/// opening every archive.
#[derive(Debug, Serialize, serde::Deserialize)]
pub struct Manifest {
    pub format: String,
    pub version: u32,
    pub server_version: String,
    #[serde(with = "time::serde::rfc3339")]
    pub started_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub finished_at: OffsetDateTime,
    pub inventories: Vec<ManifestEntry>,
}

#[derive(Debug, Serialize, serde::Deserialize)]
pub struct ManifestEntry {
    pub id: Uuid,
    pub name: String,
    /// The archive's file name, beside the manifest.
    pub file: String,
    pub bytes: u64,
}

/// One complete run.
#[derive(Debug)]
pub struct Written {
    pub dir: PathBuf,
    pub manifest: Manifest,
}

/// What one tick did.
#[derive(Debug)]
pub enum Outcome {
    /// A backup was written, to this directory.
    Ran(PathBuf),
    /// Another runner holds the lock: another replica is backing up right now.
    Locked,
    /// The last run started less than an interval ago, here or on another replica.
    NotDue,
}

/// Writes every inventory's archive and the manifest into `<dir>/<PREFIX><stamp>/`, through a
/// partial directory renamed only once everything in it is written and synced. `now` names the
/// run; the scheduler passes the clock, a test a time of its choosing.
pub async fn write(pool: &PgPool, dir: &Path, now: OffsetDateTime) -> anyhow::Result<Written> {
    // The path in every error the operator reads: "Permission denied" alone names no directory.
    let at = || format!("in {}", dir.display());
    tokio::fs::create_dir_all(dir).await.with_context(at)?;
    // A run that died half way, on this pod or another: never a backup, so it goes. Safe because
    // the caller holds the lock, so no other run is writing one right now.
    let mut entries = tokio::fs::read_dir(dir).await.with_context(at)?;
    while let Some(entry) = entries.next_entry().await? {
        if entry.file_name().to_string_lossy().starts_with(PARTIAL) {
            tokio::fs::remove_dir_all(entry.path())
                .await
                .with_context(at)?;
        }
    }
    let stamp = now.to_offset(time::UtcOffset::UTC).format(STAMP)?;
    let partial = dir.join(format!("{PARTIAL}{stamp}"));
    let done = dir.join(format!("{PREFIX}{stamp}"));
    anyhow::ensure!(
        !tokio::fs::try_exists(&done).await?,
        "{} already exists",
        done.display()
    );
    tokio::fs::create_dir(&partial).await.with_context(at)?;

    let rows: Vec<(Uuid, String)> =
        sqlx::query_as("select id, name from inventories order by created_at, id")
            .fetch_all(pool)
            .await?;
    let mut inventories = Vec::with_capacity(rows.len());
    for (id, name) in rows {
        // Receipts included: a backup is the owners' copy.
        let head = match model::head_as(pool, id, EXPORTED_BY.to_owned(), true).await {
            Ok(head) => head,
            // Deleted since the list was read: nothing left to back up.
            Err(AppError::NotFound(_)) => continue,
            Err(e) => return Err(e.into()),
        };
        // The id keeps two inventories with one name apart.
        let file = format!("{}-{id}.zip", model::slug(&name));
        let mut out = tokio::fs::File::create(partial.join(&file)).await?;
        // By reference, so the file is still ours to flush and sync once the zip is closed.
        archive::write(&mut out, pool.clone(), id, head).await?;
        out.flush().await?;
        out.sync_all().await?;
        let bytes = out.metadata().await?.len();
        inventories.push(ManifestEntry {
            id,
            name,
            file,
            bytes,
        });
    }
    let manifest = Manifest {
        format: "taldro-backup".to_owned(),
        version: 1,
        server_version: crate::version().to_owned(),
        started_at: now,
        finished_at: OffsetDateTime::now_utc(),
        inventories,
    };
    let mut out = tokio::fs::File::create(partial.join(MANIFEST)).await?;
    out.write_all(&serde_json::to_vec_pretty(&manifest)?)
        .await?;
    out.flush().await?;
    out.sync_all().await?;
    drop(out);
    tokio::fs::rename(&partial, &done).await?;
    Ok(Written {
        dir: done,
        manifest,
    })
}

/// Deletes every complete run but the newest `keep`. Called only after a run succeeded, so a
/// failing job never eats the last good copies. Returns what it deleted.
pub async fn rotate(dir: &Path, keep: u32) -> std::io::Result<Vec<PathBuf>> {
    let mut runs = Vec::new();
    let mut entries = tokio::fs::read_dir(dir).await?;
    while let Some(entry) = entries.next_entry().await? {
        let name = entry.file_name().to_string_lossy().into_owned();
        if name.starts_with(PREFIX) && entry.file_type().await?.is_dir() {
            runs.push(name);
        }
    }
    // Newest first: the stamp sorts as text.
    runs.sort_unstable_by(|a, b| b.cmp(a));
    let mut removed = Vec::new();
    for name in runs.into_iter().skip(keep as usize) {
        let path = dir.join(name);
        tokio::fs::remove_dir_all(&path).await?;
        removed.push(path);
    }
    Ok(removed)
}

/// Starts the run's clock if a run is due: one statement, so of two runners asking at once only
/// one gets the row back.
async fn claim(conn: &mut PgConnection, interval: Duration) -> sqlx::Result<bool> {
    let due: Option<bool> = sqlx::query_scalar(
        "update backup_status set last_attempt_at = now()
         where last_attempt_at is null
            or last_attempt_at <= now() - make_interval(secs => $1::double precision)
         returning true",
    )
    .bind(interval.as_secs_f64())
    .fetch_optional(&mut *conn)
    .await?;
    Ok(due.is_some())
}

async fn record_success(conn: &mut PgConnection, written: &Written) -> sqlx::Result<()> {
    sqlx::query(
        "update backup_status set last_success_at = now(), last_dir = $1, inventories = $2,
                last_error = null, last_error_at = null",
    )
    .bind(written.dir.to_string_lossy().into_owned())
    .bind(i32::try_from(written.manifest.inventories.len()).unwrap_or(i32::MAX))
    .execute(&mut *conn)
    .await?;
    Ok(())
}

async fn record_failure(conn: &mut PgConnection, error: &anyhow::Error) -> sqlx::Result<()> {
    let text: String = format!("{error:#}").chars().take(ERROR_CHARS).collect();
    sqlx::query("update backup_status set last_error = $1, last_error_at = now()")
        .bind(text)
        .execute(&mut *conn)
        .await?;
    Ok(())
}

/// One tick: take the lock, claim the run, write, rotate, record. A failure is recorded in
/// `backup_status` and returned.
///
/// The lock is a SESSION lock on a connection taken out of the pool and closed at the end, so
/// whatever happens -- an error, a panic, the pod killed -- the lock goes with the connection and
/// never stays behind on a pooled one a request would inherit.
pub async fn run_if_due(pool: &PgPool, config: &BackupConfig) -> anyhow::Result<Outcome> {
    let mut conn = pool.acquire().await?.detach();
    let locked: bool = sqlx::query_scalar("select pg_try_advisory_lock($1)")
        .bind(LOCK_KEY)
        .fetch_one(&mut conn)
        .await?;
    if !locked {
        let _ = conn.close().await;
        return Ok(Outcome::Locked);
    }
    let outcome = locked_run(pool, &mut conn, config).await;
    let _ = conn.close().await;
    outcome
}

async fn locked_run(
    pool: &PgPool,
    conn: &mut PgConnection,
    config: &BackupConfig,
) -> anyhow::Result<Outcome> {
    if !claim(conn, config.interval).await? {
        return Ok(Outcome::NotDue);
    }
    let written = match write(pool, &config.dir, OffsetDateTime::now_utc()).await {
        Ok(written) => written,
        Err(e) => {
            record_failure(conn, &e).await?;
            return Err(e);
        }
    };
    record_success(conn, &written).await?;
    // After the success is recorded: the backup exists whether or not the old ones could go, and
    // a rotation that fails is still a failure the operator has to see -- it fills the disk.
    if let Err(e) = rotate(&config.dir, config.keep).await {
        let e = anyhow::Error::new(e).context("deleting old backups failed");
        record_failure(conn, &e).await?;
        return Err(e);
    }
    Ok(Outcome::Ran(written.dir))
}

/// How often a pod looks: once a minute, or once per interval if that is shorter (it is not: the
/// configuration refuses less than a minute). The schedule itself is `backup_status`'s.
pub fn tick(config: &BackupConfig) -> Duration {
    config.interval.min(Duration::from_secs(60))
}

/// The backup loop, on every pod; the lock and the claim pick the one that runs.
pub fn spawn(pool: PgPool, config: BackupConfig) -> JoinHandle<()> {
    tracing::info!(
        dir = %config.dir.display(),
        interval_seconds = config.interval.as_secs(),
        keep = config.keep,
        "scheduled backups on"
    );
    tokio::spawn(async move {
        let mut interval = tokio::time::interval(tick(&config));
        interval.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
        loop {
            interval.tick().await;
            match run_if_due(&pool, &config).await {
                Ok(Outcome::Ran(dir)) => {
                    metrics::counter!("taldro_backup_runs_total").increment(1);
                    tracing::info!(dir = %dir.display(), "backup written");
                }
                Ok(Outcome::Locked | Outcome::NotDue) => {}
                Err(e) => {
                    metrics::counter!("taldro_backup_failures_total").increment(1);
                    tracing::error!(error = format!("{e:#}"), "the scheduled backup failed");
                }
            }
        }
    })
}

/// How the backups stand, in one word the clients style by.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum BackupState {
    /// `TALDRO_BACKUP_DIR` is not set on this server.
    Off,
    /// On, and no run has finished yet.
    Pending,
    /// The last run succeeded, within twice the interval.
    Ok,
    /// The last success is older than twice the interval: the job is not running.
    Stale,
    /// The latest run failed; `last_error` says how.
    Failing,
}

/// The state rule: a recorded error wins (it is cleared by the next success), then the age of
/// the last success against twice the interval -- one missed run is a slow disk, two are a job
/// that stopped.
pub fn state(
    config: Option<&BackupConfig>,
    last_success_at: Option<OffsetDateTime>,
    has_error: bool,
    now: OffsetDateTime,
) -> BackupState {
    let Some(config) = config else {
        return BackupState::Off;
    };
    if has_error {
        return BackupState::Failing;
    }
    match last_success_at {
        None => BackupState::Pending,
        Some(at) if now - at > config.interval * 2 => BackupState::Stale,
        Some(_) => BackupState::Ok,
    }
}

/// `GET /server/backup`.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct BackupStatus {
    pub state: BackupState,
    /// `TALDRO_BACKUP_INTERVAL` in seconds; null when backups are off.
    #[schema(required = true)]
    pub interval_seconds: Option<u64>,
    /// `TALDRO_BACKUP_KEEP`; null when backups are off.
    #[schema(required = true)]
    pub keep: Option<u32>,
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = true)]
    pub last_attempt_at: Option<OffsetDateTime>,
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = true)]
    pub last_success_at: Option<OffsetDateTime>,
    /// How many inventories the last successful run held.
    #[schema(required = true)]
    pub inventories: Option<i32>,
    /// The latest failure, until a run succeeds.
    #[schema(required = true)]
    pub last_error: Option<String>,
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = true)]
    pub last_error_at: Option<OffsetDateTime>,
}

#[derive(sqlx::FromRow)]
struct StatusRow {
    last_attempt_at: Option<OffsetDateTime>,
    last_success_at: Option<OffsetDateTime>,
    inventories: Option<i32>,
    last_error: Option<String>,
    last_error_at: Option<OffsetDateTime>,
}

/// Whether this account is the instance's operator: its oldest account, the one the
/// first-account rule let in without an invite.
pub async fn is_operator(pool: &PgPool, user_id: Uuid) -> sqlx::Result<bool> {
    let first: Option<Uuid> =
        sqlx::query_scalar("select id from users order by created_at, id limit 1")
            .fetch_optional(pool)
            .await?;
    Ok(first == Some(user_id))
}

/// The scheduled backups' state, for the instance's operator (its oldest account) only.
#[utoipa::path(get, path = "/server/backup", tag = "server", security(("bearer" = [])),
    responses((status = 200, description = "How the scheduled backups stand", body = BackupStatus),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: only the instance's operator, its oldest account, sees this", body = ErrorBody)))]
pub async fn backup_status(
    State(state): State<AppState>,
    user: CurrentUser,
) -> AppResult<Json<BackupStatus>> {
    if !is_operator(&state.pool, user.id).await? {
        return Err(AppError::Forbidden);
    }
    let row: StatusRow = sqlx::query_as(
        "select last_attempt_at, last_success_at, inventories, last_error, last_error_at
         from backup_status",
    )
    .fetch_one(&state.pool)
    .await?;
    let config = state.config.backup.as_ref();
    Ok(Json(BackupStatus {
        state: self::state(
            config,
            row.last_success_at,
            row.last_error.is_some(),
            OffsetDateTime::now_utc(),
        ),
        interval_seconds: config.map(|c| c.interval.as_secs()),
        keep: config.map(|c| c.keep),
        last_attempt_at: row.last_attempt_at,
        last_success_at: row.last_success_at,
        inventories: row.inventories,
        last_error: row.last_error,
        last_error_at: row.last_error_at,
    }))
}

pub fn routes() -> utoipa_axum::router::OpenApiRouter<AppState> {
    utoipa_axum::router::OpenApiRouter::new().routes(utoipa_axum::routes!(backup_status))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn config(interval_secs: u64) -> BackupConfig {
        BackupConfig {
            dir: "/b".into(),
            interval: Duration::from_secs(interval_secs),
            keep: 7,
        }
    }

    #[test]
    fn the_state_is_off_without_configuration_whatever_the_row_says() {
        let now = OffsetDateTime::now_utc();
        assert_eq!(state(None, Some(now), true, now), BackupState::Off);
    }

    #[test]
    fn a_recorded_error_is_failing_even_beside_a_fresh_success() {
        let now = OffsetDateTime::now_utc();
        assert_eq!(
            state(Some(&config(3600)), Some(now), true, now),
            BackupState::Failing
        );
    }

    #[test]
    fn a_success_is_ok_up_to_twice_the_interval_and_stale_after() {
        let now = OffsetDateTime::now_utc();
        let c = config(3600);
        let ago = |s: i64| Some(now - time::Duration::seconds(s));
        assert_eq!(state(Some(&c), None, false, now), BackupState::Pending);
        assert_eq!(state(Some(&c), ago(3601), false, now), BackupState::Ok);
        assert_eq!(state(Some(&c), ago(7200), false, now), BackupState::Ok);
        assert_eq!(state(Some(&c), ago(7201), false, now), BackupState::Stale);
    }

    #[test]
    fn the_stamp_sorts_by_time_as_text() {
        let a = time::macros::datetime!(2026-12-25 09:05:01 UTC)
            .format(STAMP)
            .unwrap();
        let b = time::macros::datetime!(2026-12-25 10:00:00 UTC)
            .format(STAMP)
            .unwrap();
        assert_eq!(a, "20261225T090501Z");
        assert!(a < b);
    }
}
