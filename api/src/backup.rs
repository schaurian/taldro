//! Scheduled backups (docs/superpowers/specs/2026-12-25-scheduled-backups.md).
//!
//! Every inventory's export archive, written to a directory the operator mounted, on a schedule,
//! with the newest `keep` runs kept. The archive is the one `GET /inventories/{inv}/export`
//! streams, written by the same code, so a backup restores the way any export does: with Import.

use std::future::Future;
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
/// A run's directory: the owner only. The archives hold every member's receipts.
pub const DIR_MODE: u32 = 0o700;
/// Every file a run writes.
pub const FILE_MODE: u32 = 0o600;
/// What the status shows in place of the backup directory: the variable that names it.
pub const DIR_PLACEHOLDER: &str = "TALDRO_BACKUP_DIR";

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
    /// The inventories this run could not back up, and why. Empty in a complete run.
    #[serde(default)]
    pub skipped: Vec<SkippedEntry>,
}

#[derive(Debug, Serialize, serde::Deserialize)]
pub struct ManifestEntry {
    pub id: Uuid,
    pub name: String,
    /// The archive's file name, beside the manifest.
    pub file: String,
    pub bytes: u64,
}

#[derive(Debug, Serialize, serde::Deserialize)]
pub struct SkippedEntry {
    pub id: Uuid,
    pub name: String,
    pub error: String,
}

/// One run, renamed into place. Complete unless `manifest.skipped` names an inventory.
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

/// A file only the server's own user reads.
async fn create_private(path: &Path) -> std::io::Result<tokio::fs::File> {
    tokio::fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(FILE_MODE)
        .open(path)
        .await
}

/// Writes one inventory's archive to `path`; `Ok(false)` when the inventory is gone. What
/// [`write`] uses for each inventory; [`write_with`] takes another, so a test can fail one.
pub async fn archive_one(pool: PgPool, id: Uuid, path: PathBuf) -> anyhow::Result<bool> {
    // Receipts included: a backup is the owners' copy.
    let head = match model::head_as(&pool, id, EXPORTED_BY.to_owned(), true).await {
        Ok(head) => head,
        // Deleted since the list was read: nothing left to back up.
        Err(AppError::NotFound(_)) => return Ok(false),
        Err(e) => return Err(e.into()),
    };
    let mut out = create_private(&path).await?;
    // By reference, so the file is still ours to flush and sync once the zip is closed.
    archive::write(&mut out, pool, id, head).await?;
    out.flush().await?;
    out.sync_all().await?;
    Ok(true)
}

/// Whether an inventory's failure is the destination's -- a full or read-only disk -- which no
/// other inventory would get past either, rather than that one inventory's. A file-system error
/// with no database error under it is the destination's.
fn is_destination_error(e: &anyhow::Error) -> bool {
    let io = e
        .chain()
        .any(|c| c.downcast_ref::<std::io::Error>().is_some());
    let db = e.chain().any(|c| c.downcast_ref::<sqlx::Error>().is_some());
    io && !db
}

/// Writes every inventory's archive and the manifest into `<dir>/<PREFIX><stamp>/`, through a
/// partial directory renamed only once everything in it is written and synced. `now` names the
/// run; the scheduler passes the clock, a test a time of its choosing.
pub async fn write(pool: &PgPool, dir: &Path, now: OffsetDateTime) -> anyhow::Result<Written> {
    write_with(pool, dir, now, archive_one).await
}

/// [`write`], with `one` writing each inventory's archive.
///
/// An inventory `one` fails on is skipped -- its half-written file deleted, its error in the
/// manifest's `skipped` -- and the run goes on with the rest, unless the failure is the
/// destination's: then the run fails. A run that fails deletes its partial directory at once, so
/// a full disk is not left fuller.
pub async fn write_with<F, Fut>(
    pool: &PgPool,
    dir: &Path,
    now: OffsetDateTime,
    one: F,
) -> anyhow::Result<Written>
where
    F: Fn(PgPool, Uuid, PathBuf) -> Fut,
    Fut: Future<Output = anyhow::Result<bool>>,
{
    // The path in every error the log reads: "Permission denied" alone names no directory. The
    // status the operator's card shows has it replaced (`redact`).
    let at = || format!("in {}", dir.display());
    tokio::fs::DirBuilder::new()
        .recursive(true)
        .mode(DIR_MODE)
        .create(dir)
        .await
        .with_context(at)?;
    // A run that died half way, on this pod or another: never a backup, so it goes. Safe because
    // the caller holds the lock, so no other run is writing one right now. A plain file of that
    // name is not ours either way, and must not stop every run from now on.
    let mut entries = tokio::fs::read_dir(dir).await.with_context(at)?;
    while let Some(entry) = entries.next_entry().await.with_context(at)? {
        if entry.file_name().to_string_lossy().starts_with(PARTIAL) {
            if entry.file_type().await.with_context(at)?.is_dir() {
                tokio::fs::remove_dir_all(entry.path())
                    .await
                    .with_context(at)?;
            } else {
                tokio::fs::remove_file(entry.path())
                    .await
                    .with_context(at)?;
            }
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
    tokio::fs::DirBuilder::new()
        .mode(DIR_MODE)
        .create(&partial)
        .await
        .with_context(at)?;
    match fill(pool, &partial, &done, now, one).await {
        Ok(written) => Ok(written),
        Err(e) => {
            let _ = tokio::fs::remove_dir_all(&partial).await;
            Err(e)
        }
    }
}

async fn fill<F, Fut>(
    pool: &PgPool,
    partial: &Path,
    done: &Path,
    now: OffsetDateTime,
    one: F,
) -> anyhow::Result<Written>
where
    F: Fn(PgPool, Uuid, PathBuf) -> Fut,
    Fut: Future<Output = anyhow::Result<bool>>,
{
    let rows: Vec<(Uuid, String)> =
        sqlx::query_as("select id, name from inventories order by created_at, id")
            .fetch_all(pool)
            .await?;
    let mut inventories = Vec::with_capacity(rows.len());
    let mut skipped = Vec::new();
    for (id, name) in rows {
        // The id keeps two inventories with one name apart.
        let file = format!("{}-{id}.zip", model::slug(&name));
        let path = partial.join(&file);
        match one(pool.clone(), id, path.clone()).await {
            Ok(true) => {}
            Ok(false) => continue,
            Err(e) if is_destination_error(&e) => return Err(e),
            Err(e) => {
                let _ = tokio::fs::remove_file(&path).await;
                skipped.push(SkippedEntry {
                    id,
                    name,
                    error: format!("{e:#}"),
                });
                continue;
            }
        }
        let bytes = tokio::fs::metadata(&path).await?.len();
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
        skipped,
    };
    let mut out = create_private(&partial.join(MANIFEST)).await?;
    out.write_all(&serde_json::to_vec_pretty(&manifest)?)
        .await?;
    out.flush().await?;
    out.sync_all().await?;
    drop(out);
    tokio::fs::rename(partial, done).await?;
    Ok(Written {
        dir: done.to_owned(),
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

/// Whether a run may start: what is free must hold another run the size of the last one and
/// still leave `floor` for the database that shares the disk.
pub fn enough_space(free: u64, estimate: u64, floor: u64) -> bool {
    free >= estimate.saturating_add(floor)
}

/// Free bytes on the file system `dir` is on, for an unprivileged writer.
// The two fields are u64 on Linux, which makes `from` a no-op there; not on every target.
#[allow(clippy::useless_conversion)]
fn free_bytes(dir: &Path) -> std::io::Result<u64> {
    use std::os::unix::ffi::OsStrExt;
    let path = std::ffi::CString::new(dir.as_os_str().as_bytes())
        .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidInput, e))?;
    // SAFETY: `path` is a NUL-terminated string that outlives the call, and `stat` is a plain
    // struct statvfs fills in; it is read only when the call says it succeeded.
    let mut stat: libc::statvfs = unsafe { std::mem::zeroed() };
    // SAFETY: as above.
    if unsafe { libc::statvfs(path.as_ptr(), &mut stat) } != 0 {
        return Err(std::io::Error::last_os_error());
    }
    Ok(u64::from(stat.f_bavail).saturating_mul(u64::from(stat.f_frsize)))
}

/// The size of the newest complete run in `dir`: what the next one will need, about. 0 when
/// there is none yet.
async fn last_run_bytes(dir: &Path) -> std::io::Result<u64> {
    let mut newest: Option<String> = None;
    let mut entries = tokio::fs::read_dir(dir).await?;
    while let Some(entry) = entries.next_entry().await? {
        let name = entry.file_name().to_string_lossy().into_owned();
        if name.starts_with(PREFIX)
            && entry.file_type().await?.is_dir()
            && newest.as_ref().is_none_or(|n| name > *n)
        {
            newest = Some(name);
        }
    }
    let Some(newest) = newest else { return Ok(0) };
    let mut total = 0u64;
    let mut files = tokio::fs::read_dir(dir.join(newest)).await?;
    while let Some(file) = files.next_entry().await? {
        total = total.saturating_add(file.metadata().await?.len());
    }
    Ok(total)
}

/// Refuses a run the disk cannot hold, before a byte of it is written.
async fn ensure_space(dir: &Path, floor: u64) -> anyhow::Result<()> {
    let at = || format!("in {}", dir.display());
    tokio::fs::DirBuilder::new()
        .recursive(true)
        .mode(DIR_MODE)
        .create(dir)
        .await
        .with_context(at)?;
    let estimate = last_run_bytes(dir).await.with_context(at)?;
    let free = free_bytes(dir).with_context(at)?;
    const MIB: u64 = 1024 * 1024;
    anyhow::ensure!(
        enough_space(free, estimate, floor),
        "not enough free space for a backup in {}: {} MiB free, the last run took {} MiB and \
         {} MiB must stay free",
        dir.display(),
        free / MIB,
        estimate / MIB,
        floor / MIB
    );
    Ok(())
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
    run_if_due_with(pool, config, archive_one).await
}

/// [`run_if_due`], with `one` writing each inventory's archive (see [`write_with`]).
pub async fn run_if_due_with<F, Fut>(
    pool: &PgPool,
    config: &BackupConfig,
    one: F,
) -> anyhow::Result<Outcome>
where
    F: Fn(PgPool, Uuid, PathBuf) -> Fut,
    Fut: Future<Output = anyhow::Result<bool>>,
{
    let mut conn = pool.acquire().await?.detach();
    let locked: bool = sqlx::query_scalar("select pg_try_advisory_lock($1)")
        .bind(LOCK_KEY)
        .fetch_one(&mut conn)
        .await?;
    if !locked {
        let _ = conn.close().await;
        return Ok(Outcome::Locked);
    }
    let outcome = locked_run(pool, &mut conn, config, one).await;
    let _ = conn.close().await;
    outcome
}

async fn locked_run<F, Fut>(
    pool: &PgPool,
    conn: &mut PgConnection,
    config: &BackupConfig,
    one: F,
) -> anyhow::Result<Outcome>
where
    F: Fn(PgPool, Uuid, PathBuf) -> Fut,
    Fut: Future<Output = anyhow::Result<bool>>,
{
    if !claim(conn, config.interval).await? {
        return Ok(Outcome::NotDue);
    }
    let run = async {
        ensure_space(&config.dir, config.min_free_bytes).await?;
        write_with(pool, &config.dir, OffsetDateTime::now_utc(), one).await
    };
    let written = match run.await {
        Ok(written) => written,
        Err(e) => {
            record_failure(conn, &e).await?;
            return Err(e);
        }
    };
    // A run that skipped an inventory is kept but is no success: the status says which and why,
    // and nothing is rotated, so the older runs -- the only copies of that inventory -- stay.
    if !written.manifest.skipped.is_empty() {
        let list: Vec<String> = written
            .manifest
            .skipped
            .iter()
            .map(|s| format!("{}: {}", s.name, s.error))
            .collect();
        let e = anyhow::anyhow!(
            "{} of {} inventories were not backed up ({}); older backups are kept",
            written.manifest.skipped.len(),
            written.manifest.skipped.len() + written.manifest.inventories.len(),
            list.join("; ")
        );
        record_failure(conn, &e).await?;
        return Err(e);
    }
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

/// One run in a task of its own, so a panic in it is a failure like any other -- recorded, and
/// the loop goes on -- rather than the end of backups until the pod restarts.
pub async fn supervised<Fut>(pool: &PgPool, run: Fut) -> anyhow::Result<Outcome>
where
    Fut: Future<Output = anyhow::Result<Outcome>> + Send + 'static,
{
    match tokio::spawn(run).await {
        Ok(outcome) => outcome,
        Err(join) => {
            let e = anyhow::anyhow!("the backup run stopped: {join}");
            if let Ok(mut conn) = pool.acquire().await {
                let _ = record_failure(&mut conn, &e).await;
            }
            Err(e)
        }
    }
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
            let run = {
                let (pool, config) = (pool.clone(), config.clone());
                async move { run_if_due(&pool, &config).await }
            };
            match supervised(&pool, run).await {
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
    /// The last success -- or, with none yet, the last attempt -- is older than twice the
    /// interval: the job is not running.
    Stale,
    /// The latest run failed; `last_error` says how.
    Failing,
}

/// The state rule: a recorded error wins (it is cleared by the next success), then the age of
/// the last success against twice the interval -- one missed run is a slow disk, two are a job
/// that stopped. With no success yet, the last attempt's age decides between `pending` and
/// `stale`: a first run that never finished is not "pending" for ever.
pub fn state(
    config: Option<&BackupConfig>,
    last_attempt_at: Option<OffsetDateTime>,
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
    let too_old = |at: OffsetDateTime| now - at > config.interval * 2;
    match (last_success_at, last_attempt_at) {
        (Some(at), _) if too_old(at) => BackupState::Stale,
        (Some(_), _) => BackupState::Ok,
        (None, Some(at)) if too_old(at) => BackupState::Stale,
        (None, _) => BackupState::Pending,
    }
}

/// `error` as the operator's card shows it: the backup directory named by its variable, and any
/// other absolute path left out. The log keeps the paths.
pub fn redact(error: &str, dir: Option<&Path>) -> String {
    let dir = dir.map(|d| d.to_string_lossy().trim_end_matches('/').to_owned());
    let mut out = String::with_capacity(error.len());
    for (i, word) in error.split(' ').enumerate() {
        if i > 0 {
            out.push(' ');
        }
        if !word.starts_with('/') {
            out.push_str(word);
            continue;
        }
        // Keep what follows the path: "in /x/y:" reads "in <path>:".
        let path = word.trim_end_matches([':', ',', ';', ')', '.']);
        let tail = &word[path.len()..];
        match dir.as_deref() {
            Some(dir)
                if !dir.is_empty()
                    && path
                        .strip_prefix(dir)
                        .is_some_and(|r| r.is_empty() || r.starts_with('/')) =>
            {
                out.push_str(DIR_PLACEHOLDER);
                out.push_str(&path[dir.len()..]);
            }
            _ => out.push_str("<path>"),
        }
        out.push_str(tail);
    }
    out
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
            row.last_attempt_at,
            row.last_success_at,
            row.last_error.is_some(),
            OffsetDateTime::now_utc(),
        ),
        interval_seconds: config.map(|c| c.interval.as_secs()),
        keep: config.map(|c| c.keep),
        last_attempt_at: row.last_attempt_at,
        last_success_at: row.last_success_at,
        inventories: row.inventories,
        last_error: row
            .last_error
            .map(|e| redact(&e, config.map(|c| c.dir.as_path()))),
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
            min_free_bytes: 0,
        }
    }

    #[test]
    fn the_state_is_off_without_configuration_whatever_the_row_says() {
        let now = OffsetDateTime::now_utc();
        assert_eq!(
            state(None, Some(now), Some(now), true, now),
            BackupState::Off
        );
    }

    #[test]
    fn a_recorded_error_is_failing_even_beside_a_fresh_success() {
        let now = OffsetDateTime::now_utc();
        assert_eq!(
            state(Some(&config(3600)), Some(now), Some(now), true, now),
            BackupState::Failing
        );
    }

    #[test]
    fn a_success_is_ok_up_to_twice_the_interval_and_stale_after() {
        let now = OffsetDateTime::now_utc();
        let c = config(3600);
        let ago = |s: i64| Some(now - time::Duration::seconds(s));
        assert_eq!(
            state(Some(&c), None, None, false, now),
            BackupState::Pending
        );
        assert_eq!(
            state(Some(&c), ago(1), ago(3601), false, now),
            BackupState::Ok
        );
        assert_eq!(
            state(Some(&c), ago(1), ago(7200), false, now),
            BackupState::Ok
        );
        assert_eq!(
            state(Some(&c), ago(1), ago(7201), false, now),
            BackupState::Stale
        );
    }

    /// Mutation: drop the `(None, Some(at)) if too_old(at)` arm -> a first run that never
    /// finished reads `pending` for ever and the second assertion fails.
    #[test]
    fn with_no_success_yet_an_attempt_older_than_twice_the_interval_is_stale() {
        let now = OffsetDateTime::now_utc();
        let c = config(3600);
        let ago = |s: i64| Some(now - time::Duration::seconds(s));
        assert_eq!(
            state(Some(&c), ago(7200), None, false, now),
            BackupState::Pending
        );
        assert_eq!(
            state(Some(&c), ago(7201), None, false, now),
            BackupState::Stale
        );
    }

    /// Mutation: `free >= estimate` (no floor) -> the second assertion fails.
    #[test]
    fn a_run_needs_room_for_the_last_runs_size_and_the_floor() {
        assert!(enough_space(300, 100, 200));
        assert!(!enough_space(299, 100, 200));
        assert!(!enough_space(u64::MAX - 1, 1, u64::MAX));
    }

    /// Mutation: skip the replacement of other absolute paths -> `/etc/x` shows.
    #[test]
    fn the_status_names_the_variable_and_no_path() {
        let dir = Path::new("/srv/backups/taldro");
        assert_eq!(
            redact(
                "Permission denied (os error 13) in /srv/backups/taldro",
                Some(dir)
            ),
            "Permission denied (os error 13) in TALDRO_BACKUP_DIR"
        );
        assert_eq!(
            redact(
                "/srv/backups/taldro/taldro-backup-20261225T090000Z already exists",
                Some(dir)
            ),
            "TALDRO_BACKUP_DIR/taldro-backup-20261225T090000Z already exists"
        );
        assert_eq!(
            redact("cannot open /etc/x: denied", Some(dir)),
            "cannot open <path>: denied"
        );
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
