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
  description in the issue until its spec is written.
- **Local files are scratch.** Nothing anyone else needs lives outside the repo, and nothing durable lives in `/tmp`.

## Working here
- `mise install` once; `mise run check` runs what CI runs. `mise run db` starts Postgres and Mailpit; `cp .env.example .env`.
- Trunk-based. Every change is a PR against `main` with a conventional title (`feat(api): ...`); squash merge. release-please cuts releases from `main`.
- There is no branch protection (private repo, free plan: the GitHub API answers 403 "Upgrade to GitHub Pro"):
  never push to `main`; every change goes through a PR whose checks must be green before `gh pr merge --squash`.
  Wait for them with `gh pr checks <url> --watch --fail-fast` — that command is the merge gate.
- Never commit secrets. Local secrets live in `.env` / `.env.e2e` (gitignored); shared ones in Bitwarden and the k8s repo (SOPS).
- API: `cargo sqlx prepare` after changing any `sqlx::query!` (with migrations applied: `mise run db:migrate`) and commit `.sqlx/`. `mise run api:openapi` after changing any handler or DTO and commit `api/openapi.json`. CI fails on either being stale.
- UI: `mise run ui` runs the `ui/server` container on `127.0.0.1:8091` against the API on 8090; `cd ui/web && npm run dev` serves the SPA on 5173 and proxies `/api` to 8091 — same origin and same cookie semantics as production. `mise run ui:client` after any `api/openapi.json` change and commit `ui/web/src/api/schema.d.ts`; CI **and** the image build fail on it being stale. The bearer lives only in the proxy's AEAD-sealed httpOnly cookie — never put a token, or any server state, into page storage. Authenticated images are plain `<img src={image.thumb_url}>`; `URL.createObjectURL` is banned by an ESLint rule and by the CSP.
- iOS builds, the simulator and the iOS e2e run need a Mac; every Kotlin gate including the two Apple compile tasks runs anywhere. `app/iosApp/build.sh --help`.
- Tests need `DATABASE_URL` and `MAILPIT_URL` / `MAILPIT_SMTP` (Mailpit's HTTP API and SMTP listener); `#[sqlx::test]` creates a database per test.
- lefthook's pre-push `sqlx-offline` job applies migrations, so `DATABASE_URL` must be exported in the shell you push from (lefthook does not read `.env`).
- Local ports: run the API on `127.0.0.1:8090`; `compose.test.yml` publishes 8090 too. The container default is `0.0.0.0:8080`.

## Deploy
- Merge to `main` → `sha-*` images (`taldro-api` **and** `taldro-ui`, same tag) + `taldro-staging` chart → `staging.api.taldro.com` and `staging.ui.taldro.com` within a few minutes (ArgoCD polls the chart registry; the CI refresh call is best-effort).
- Merge the release-please PR → `vX.Y.Z` images + `taldro` chart → `api.taldro.com` and `ui.taldro.com`. One chart `appVersion` names both images, so they always move together.
- `ui.enabled` defaults to `false` in `deploy/helm/taldro/values.yaml`; each environment's ArgoCD values turn it on. `scripts/chart-lint.sh` diffs the `ui.enabled=false` render against a committed golden, proving the chart is still byte-identical to the API-only one whenever the flag is off.
- Cluster manifests live in `~/Sync/code/k8s/clusters/main-ha/apps/taldro-*`; change them there, never with kubectl.
- Both environments run their PostgreSQL as a CloudNativePG `Cluster` owned by the k8s repo
  (`clusters/main-ha/apps/taldro-{staging,prod}/postgresql-cluster.yaml`). The chart sets
  `postgresql.enabled: false` there and reads `DATABASE_URL` from the `uri` key of the Secret CNPG
  generates, `taldro-<env>-postgresql-app`. `postgresql.enabled: true` and
  `externalDatabase.secretName` together fail the render on purpose. The bundled Postgres stays for
  compose and local installs and is covered by `deploy/helm/goldens/bundled.yaml`.
- Rollback: set `spec.source.targetRevision` in that ArgoCD Application to the previous chart version and push; ArgoCD reverts the Deployment. The database is not rolled back, so migrations stay additive.
