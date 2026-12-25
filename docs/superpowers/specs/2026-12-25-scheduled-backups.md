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
and per inventory its id, name, file and size).

**B2. Layout and atomicity.** A run writes into `<dir>/.partial-<stamp>/` and renames it to
`<dir>/taldro-backup-<stamp>/` (`<stamp>` = UTC `YYYYMMDDTHHMMSSZ`, sortable) only when every
archive and the manifest are written and synced. A half-written run is never a backup: it is
never counted by rotation and the next run deletes it.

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
one the first-account rule let in — with `enabled`, `interval_seconds`, `keep`,
`last_attempt_at`, `last_success_at`, `last_error`, `last_error_at`, `inventories`, and a
`state`: `off`, `pending` (on, no run finished yet), `ok`, `stale` (last success older than
2 × interval) or `failing` (the latest finished run failed). Everyone else gets `403`. The
state is computed on the server so the clients do not each re-derive it.

**B7. Web.** On the account page the operator sees one line, "Last backup: <relative time>",
in warning style when the state is `stale` or `failing` (with the error), muted when `off` or
`pending`. Nobody else sees anything.

## Restore

A backup archive is an export archive: restore it with **Import** (web or app), which posts its
`inventory.json` and uploads the photographs after it. The DB-level alternative stays documented:
`pg_dump` / `pg_restore` of the whole database.

## Deploy

- `selfhost/compose.yml`: on by default, a named `backups` volume at `/var/lib/taldro/backups`
  (the image creates that directory owned by `nonroot`, so the volume inherits a writable owner).
  `.env.example` documents the three variables and a bind mount onto another disk.
- Helm: `backup.enabled` (default `false`), `backup.interval`, `backup.keep`, and a PVC
  (`backup.persistence.*`) or an existing claim. Prod and staging values are not changed: prod has
  the hourly `pg_dump` from ops. With more than one replica the claim must be `ReadWriteMany`.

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
