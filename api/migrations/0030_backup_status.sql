-- Scheduled backups (2026-12-25, docs/superpowers/specs/2026-12-25-scheduled-backups.md): the one
-- row every pod reads to decide whether a backup is due, and the operator's status line reads to
-- say how the last one went. In the database rather than in a pod, so a restart neither runs an
-- extra backup nor postpones the next one, and any replica can answer the status.
--
-- Additive: a new table, which the previous release never reads.
create table backup_status (
  -- One row, always: `true` is the only key the check admits.
  id              boolean primary key default true check (id),
  -- Set by the claim that starts a run, finished or not. The schedule counts from here.
  last_attempt_at timestamptz,
  last_success_at timestamptz,
  -- Where the last successful run went, and how many inventories it held.
  last_dir        text,
  inventories     integer,
  -- The latest failure, kept until a run succeeds.
  last_error      text,
  last_error_at   timestamptz
);
insert into backup_status default values;
