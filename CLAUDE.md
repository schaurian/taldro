# taldro

Home inventory with NFC and QR tags: a Rust API (`api/`), a web UI (`ui/` — a React SPA in `ui/web` served by a Rust static-server-plus-API-proxy in `ui/server`), a Kotlin Multiplatform app (`app/`, Android and iOS off one Compose Multiplatform UI), one Helm chart (`deploy/helm/taldro`) shipping the API and UI as two workloads.

## Read first
- `docs/superpowers/specs/2026-09-10-taldro-api-design.md` is the API's source of truth.
- `docs/superpowers/specs/2026-09-12-taldro-web-design.md` is the web UI's; `api/openapi.json` is the contract between them.
- `docs/superpowers/specs/2026-09-10-taldro-delivery-design.md` covers repo, CI, releases, environments.

## Where things are written down
- **Documents in the repo are the source of truth.** Strategy in `docs/strategy/`, designs in
  `docs/superpowers/specs/`, implementation plans in `docs/superpowers/plans/`. A plan is committed before the lane
  that builds it starts, so a reboot, a new session or a second machine cannot lose it. A decision changes the
  document, through a PR.
- **GitHub issues are the index, not the content.** One issue per roadmap item (label `roadmap`): what it is in a
  line or two, its status, links to its spec, plan and PRs. Open or closed is the status. Decisions are not recorded
  in comments; a comment links the PR that changed the document. An item that has no document yet keeps its
  description in the issue until its spec is written. A scheduled job that files its own issue labels it
  `nightly` (the iOS build, the mutants survivors) and closes it itself when the run goes green.
- **Local files are scratch.** Nothing anyone else needs lives outside the repo, and nothing durable lives in `/tmp`.

## How lanes work
- **Contract first.** The first PR of any API change is the contract: the DTOs and the routes (handlers may answer
  `501`), the regenerated `api/openapi.json`, both generated clients and the web schema. Client lanes start from that
  PR, in parallel with the implementation, against fakes.
- **Mutations.** Every rule still ships with a test that fails when the rule is removed, and the plan still names the
  mutation. Per PR a lane RUNS the ones the plan marks must-run — at most about five, the rules whose failure would
  cost money, data, privacy or a security boundary — plus any it doubts, batched into one script and one build-host
  call: apply, run the named test, record red or green, revert, next. The rest are listed in the PR as "not run". The
  nightly `cargo-mutants` job (`.github/workflows/mutants-nightly.yml`) covers the Rust API and the nightly Stryker
  job (`.github/workflows/stryker-nightly.yml`) the web; the app has no such net yet, so its must-run lists err on
  the generous side.
- **The emulator.** Per PR only the flows the change can affect, once, at the end of the PR's work — never per task.
  The full Android suite runs nightly on the build host against main and files an issue when it fails, and once
  before every release.
- **Plans are written by a planner into the repo**, through a docs PR that the planner opens and merges itself once
  its three quick checks are green; nobody copies a plan out of a transcript.
- **Formatting.** `w0-fmt <git-ref> <path>… | git apply` formats on the build host and hands the diff back; nothing
  heavy and no formatter runs on the workstation.
- **A database per build-host run.** Each `w0-build` slot has its own Postgres, `taldro-postgres-slot<N>` on
  `127.0.0.1:544<N>` (the shared `taldro-postgres` image, CI's settings, data on tmpfs). A run empties it, exports
  `DATABASE_URL` to a fresh `taldro` database with the ref's migrations applied, and empties it again at the end,
  even on failure or Ctrl-C; `$W0_BUILD_PG` names the container.
  sqlx names a `#[sqlx::test]` database after the test path alone, so two lanes on one server dropped each other's
  databases mid-test (#396) whatever master database they chose. Do not `createdb` on `taldro-postgres`: a command
  that still does, or exports `DATABASE_URL` at `localhost:5432`, is redirected to the run's own server, and a
  `DATABASE_URL` line in the worktree's `.env` is commented out because mise lets it override the export.
  `W0_BUILD_SHARED_PG=1` opts out. `MAILPIT_URL` / `MAILPIT_SMTP` are set to the shared `taldro-mailpit`.
- **The Mac job (iOS).** It runs nightly and on any PR that changes `app/iosApp/`, `app/shared/`, the app's Gradle
  build or `.github/workflows/ios.yml` (`ios_area` in ci.yml's `changes` job); the two Apple compile tasks in
  the `app` job still type-check iosMain on every app change.

## Working here
- `mise install` once; `mise run check` runs what CI runs. `mise run db` starts Postgres and Mailpit; `cp .env.example .env`.
- Trunk-based. Every change is a PR against `main` with a conventional title (`feat(api): ...`); squash merge. release-please cuts releases from `main`.
- There is no branch protection (private repo, free plan: the GitHub API answers 403 "Upgrade to GitHub Pro"):
  never push to `main`; every change goes through a PR whose checks must be green before `gh pr merge --squash`.
  Wait for them with `gh pr checks <url> --watch --fail-fast` — that command is the merge gate.
- Never commit secrets. Local secrets live in `.env` / `.env.e2e` (gitignored); shared ones in Bitwarden and the k8s repo (SOPS).
- API: `cargo sqlx prepare` after changing any `sqlx::query!` (with migrations applied: `mise run db:migrate`) and commit `.sqlx/`. `mise run api:openapi` after changing any handler or DTO and commit `api/openapi.json`. CI fails on either being stale.
- The API's schema needs **pgvector** from migration `0007` on: compose, `compose.test.yml` and CI run
  `pgvector/pgvector:pg18-trixie` pinned by digest, and both clusters get the extension from a CNPG
  `Database` resource in the k8s repo. `TALDRO_EMBEDDINGS=off` switches off computing and using vectors,
  not the column that holds them, so a Postgres without the extension fails `0007` at boot.
- UI: `mise run ui` runs the `ui/server` container on `127.0.0.1:8091` against the API on 8090; `cd ui/web && npm run dev` serves the SPA on 5173 and proxies `/api` to 8091 — same origin and same cookie semantics as production. `mise run ui:client` after any `api/openapi.json` change and commit `ui/web/src/api/schema.d.ts`; CI **and** the image build fail on it being stale. The bearer lives only in the proxy's AEAD-sealed httpOnly cookie — never put a token, or any server state, into page storage. Authenticated images are plain `<img src={image.thumb_url}>`; `URL.createObjectURL` is banned by an ESLint rule and by the CSP.
- iOS builds, the simulator and the iOS e2e run need a Mac; every Kotlin gate including the two Apple compile tasks runs anywhere. `app/iosApp/build.sh --help`. The Mac job is not on the PR path — see "How lanes work".
- Tests need `DATABASE_URL` and `MAILPIT_URL` / `MAILPIT_SMTP` (Mailpit's HTTP API and SMTP listener); `#[sqlx::test]` creates a database per test.
- lefthook's pre-push `sqlx-offline` job applies migrations, so `DATABASE_URL` must be exported in the shell you push from (lefthook does not read `.env`).
- Local ports: run the API on `127.0.0.1:8090`; `compose.test.yml` publishes 8090 too. The container default is `0.0.0.0:8080`.

## Deploy
- Merge to `main` → `sha-*` images (`taldro-api` **and** `taldro-ui`, same tag) + `taldro-staging` chart → `staging.api.taldro.com` and `staging.taldro.com` within a few minutes (ArgoCD polls the chart registry; the CI refresh call is best-effort).
- Merge the release-please PR → `vX.Y.Z` images + `taldro` chart → `api.taldro.com` and `production.taldro.com`. One chart `appVersion` names both images, so they always move together.
- `ui.enabled` defaults to `false` in `deploy/helm/taldro/values.yaml`; each environment's ArgoCD values turn it on. `scripts/chart-lint.sh` diffs the `ui.enabled=false` render against a committed golden, proving the chart is still byte-identical to the API-only one whenever the flag is off.
- Cluster manifests live in `~/Sync/code/k8s/clusters/main-ha/apps/taldro-*`; change them there, never with kubectl.
- Both environments run their PostgreSQL as a CloudNativePG `Cluster` owned by the k8s repo
  (`clusters/main-ha/apps/taldro-{staging,prod}/postgresql-cluster.yaml`). The chart sets
  `postgresql.enabled: false` there and reads `DATABASE_URL` from the `uri` key of the Secret CNPG
  generates, `taldro-<env>-postgresql-app`. `postgresql.enabled: true` and
  `externalDatabase.secretName` together fail the render on purpose. The bundled Postgres stays for
  compose and local installs and is covered by `deploy/helm/goldens/bundled.yaml`.
- Rollback: set `spec.source.targetRevision` in that ArgoCD Application to the previous chart version and push; ArgoCD reverts the Deployment. The database is not rolled back, so migrations stay additive.
  Additive also means the previous release's binary can still read and write during the rolling deploy: no new
  `NOT NULL` or `CHECK` that its inserts cannot satisfy — fill a new column with a default or a trigger instead.
