# Move the database to CloudNativePG

Design, 2026-09-16. Roadmap issue #146. Bounded infrastructure change; the owner accepts data loss during the
move ("no important data yet"), so no elaborate cutover.

## Goal
taldro's PostgreSQL runs like schautrack's: a CNPG `Cluster` per environment, operator-managed, with the same
backup pattern, instead of the chart's single Postgres pod.

## Design
**Clusters** (k8s repo, `clusters/main-ha/apps/taldro-{staging,prod}/`):
- `taldro-staging-postgresql`: 1 instance; `taldro-prod-postgresql`: 2 instances.
- `imageName: ghcr.io/cloudnative-pg/postgresql:18.6-system-trixie` (pinned exactly as schautrack's).
- Longhorn storage, 10 Gi; `bootstrap.initdb` database `taldro`, owner `taldro`; CNPG generates the app secret
  `taldro-<env>-postgresql-app` (keys `username`, `password`, `uri`, …).
- Backups exactly like `schautrack-prod`: k8up `Schedule` with `k8up.io/backupcommand: pg_dump -U postgres -d taldro`
  and `k8up.io/file-extension: .sql` inherited onto the pods, `k8up.io/backup: "false"` on the data volume so restic
  never walks a live `/pgdata`; the existing taldro restic repositories and schedules (hourly backup, weekly prune and
  check) are kept, pointed at the new pods.
- Network policies copied from `schautrack-networkpolicies` with the `cnpg.io/cluster` label selectors.

**Chart** (`deploy/helm/taldro`): new `externalDatabase.secretName` and `externalDatabase.secretKey` (default
`uri`); when set, the API's `DATABASE_URL` comes from that secret key and `postgresql.enabled` must be `false`
(a template assertion fails the render otherwise). Compose and the bundled mode stay for local use.

**API**: nothing. sqlx reads `DATABASE_URL`; CNPG's `uri` (`postgresql://taldro:…@taldro-prod-postgresql-rw:5432/taldro`)
works with the default TLS preference against CNPG's self-signed certificate.

## Cutover
Per environment, staging first, prod the same day:
1. MR: add the `Cluster`, network policies and backup annotations; wait for `readyInstances` = instances.
2. Optional copy: `pg_dump` from the old pod → `psql` into the new `-rw` service (10 MB). Owner allows starting empty.
3. MR: chart values `externalDatabase.secretName: taldro-<env>-postgresql-app`, `postgresql.enabled: false`;
   ArgoCD rolls the API; run the Android e2e flows against staging.
4. Failover test on staging: `kubectl cnpg promote` (read-only observation of the app reconnecting; the promote is
   the one manual cluster operation, done by the owner or with explicit go).
5. After a week: MR removing the old `Deployment`/PVC (the chart already stopped rendering them) and the old k8up
   pre-backup pod hooks.

## Done when
Both environments run on CNPG; e2e flows pass against staging; a backup exists in restic for the new pods and a
restore was tried once on staging into a scratch database; prod survived a promote without app errors.
