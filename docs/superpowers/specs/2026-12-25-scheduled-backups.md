# Scheduled backups (self-hosted)

Owner, 2026-12-25: "Do it improve it with a bunch of subagents." / "Do some research aswell".

## Why

The most common reasons people give for abandoning a home-inventory app are losing their data and
the vendor or project going away. Self-hosters want the reassurance "this can't die on you": a copy
of everything, in an open format, on a disk they choose, without remembering to make it. taldro
already has the format (the per-inventory export archive, `taldro-export` version 2) and the way
back (import). What is missing is that nobody has to press the button.

## What

**B1. A server-side scheduled job**, off unless the operator sets `TALDRO_BACKUP_DIR`.

| Variable | Default | Meaning |
|---|---|---|
| `TALDRO_BACKUP_DIR` | unset = off | A writable directory, normally a mounted volume. |
| `TALDRO_BACKUP_INTERVAL` | `24h` | `parse_duration` units (`s m h d`); at least `1m`. |
| `TALDRO_BACKUP_KEEP` | `7` | Complete backups kept; at least 1. |

Each run writes, for every inventory on the server, the same archive `GET /inventories/{inv}/export`
streams (it reuses `inventories::export::archive::write`, which reads the document in one snapshot
transaction), as owner would see it: receipts included, `exported_by` = `taldro backup`. Plus a
`manifest.json` (`format: "taldro-backup"`, `version: 1`, start and finish time, server version,
per inventory its id, name, file and size, and `skipped`: the inventories it could not back up,
each with its error). Directories are created `0700`, files `0600`: the archives hold receipts.

**B2. Layout and atomicity.** A run writes into `<dir>/.partial-<stamp>/` and renames it to
`<dir>/taldro-backup-<stamp>/` (`<stamp>` = UTC `YYYYMMDDTHHMMSSZ`, sortable) only when every
archive and the manifest are written and synced. A half-written run is never a backup: it is
never counted by rotation, a run that fails deletes its own at once (a full disk is not left
fuller), and the next run deletes any other — a plain file of that name too.

**B2a. One bad inventory.** An inventory whose archive fails for a reason of its own (a database
error) is skipped: its half-written file is deleted, it is listed under `skipped`, and the run
writes the rest. Such a run is renamed into place but is not a success: it records an error
naming the skipped inventories, and nothing is rotated, so the older runs that hold that
inventory stay. A destination error (a file-system error with no database error under it: a full
or read-only disk) fails the whole run.

**B2b. Disk space.** Before a run starts, the backup disk must have room for another run the size
of the newest complete one plus 256 MiB (`MIN_BACKUP_FREE_BYTES`); otherwise the run is refused
and recorded as a failure. The compose default volume shares its disk with the database.

**B3. Rotation.** After a *successful* run, every `taldro-backup-*` directory but the newest
`KEEP` is deleted. A failing run deletes nothing, so a broken disk or database never eats the last
good copies.

**B4. Schedule across restarts and replicas.** The state lives in one row, `backup_status`. Every
pod ticks once a minute (or once per interval, if shorter) and a run goes ahead only when

1. it takes the Postgres session advisory lock `taldro.backup` (`pg_try_advisory_lock`) on a
   connection detached from the pool — closing that connection releases it, whatever happened; and
2. one `update backup_status set last_attempt_at = now() where last_attempt_at is null or
   last_attempt_at <= now() - interval` returns a row.

So a restart neither runs an extra backup nor postpones the next one, two replicas never run at
once, and a run longer than the interval is not overlapped. A fresh instance backs up at boot.

**B5. Not an export.** The job takes no export slot and spends no member's export cooldown
(`export_cooldowns` is keyed on a member; the job is not one).

**B6. Visibility.** Success clears `last_error`; failure records it (truncated to 500 characters)
with `last_error_at`, logs it, and counts `taldro_backup_failures_total`.
`GET /api/v1/server/backup` answers the operator — the instance's oldest account, which is the
one the first-account rule let in — with `interval_seconds`, `keep`,
`last_attempt_at`, `last_success_at`, `last_error`, `last_error_at`, `inventories`, and a
`state`: `off`, `pending` (on, no run finished yet, and the last attempt within 2 × interval),
`ok`, `stale` (last success — or, with none yet, last attempt — older than 2 × interval) or
`failing` (the latest finished run failed or skipped an inventory). Everyone else gets `403`. The
state is computed on the server so the clients do not each re-derive it. `last_error` as served
names the backup directory `TALDRO_BACKUP_DIR` and replaces any other absolute path with `<path>`;
the database row and the log keep the paths. Each run is its own task: a panic in one is recorded
as a failure and the loop goes on.

**B7. Web.** On the account page the operator sees one line, "Last backup: <relative time>",
in warning style when the state is `stale` or `failing` (with the error), muted when `pending`.
When the state is `off` there is no card at all, so an instance without scheduled backups keeps
the account page it had. Nobody but the operator sees anything.

## Restore

A backup archive is an export archive: restore it with **Import** (web or app), which posts its
`inventory.json` and uploads the photographs after it. The DB-level alternative stays documented:
`pg_dump` / `pg_restore` of the whole database.

## Deploy

- `selfhost/compose.yml`: on by default, keeping 3 runs (the binary's default is 7), a named
  `backups` volume at `/var/lib/taldro/backups`
  (the image creates that directory owned by `nonroot`, so the volume inherits a writable owner).
  `.env.example` documents the three variables and a bind mount onto another disk.
- Helm: `backup.enabled` (default `false`), `backup.interval`, `backup.keep`, and a PVC
  (`backup.persistence.*`) or an existing claim. Prod and staging values are not changed: prod has
  the hourly `pg_dump` from ops. With more than one replica the claim must be `ReadWriteMany`.
  Without `ReadWriteMany` in `backup.persistence.accessModes` the Deployment uses the `Recreate`
  strategy: a surge pod on another node could never mount a `ReadWriteOnce` claim.

## Not now

S3-compatible targets. No small, well-maintained crate makes this cheap (the AWS SDK and
`object_store` each add a large dependency tree for one `PUT`); pointing `TALDRO_BACKUP_DIR` at an
rclone mount or a synced folder gives the same result today. Revisit if asked for.

## Tests (must-run mutations marked M)

- A run writes one archive per inventory plus the manifest, and the archive imports back
  (round trip). M: skip an inventory.
- Rotation keeps exactly `KEEP`. M: keep `KEEP + 1`.
- A failing run deletes nothing and records its error; the status says `failing`. M: rotate on
  failure.
- The lock: a second runner while the lock is held does not run; a run inside the interval does
  not run. M: drop the due condition.
- Status is the operator's only. M (privacy): drop the operator check.
- State rules: `stale` past 2 × interval. M: 1 × interval.
- Web: the line renders in warning style for `stale`/`failing`, and not at all on `403`.
