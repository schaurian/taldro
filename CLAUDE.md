# taldro

Home inventory with NFC and QR tags: a Rust API (`api/`), a Kotlin Multiplatform app (`app/`, later), one Helm chart (`deploy/helm/taldro`).

## Read first
- `docs/superpowers/specs/2026-09-10-taldro-api-design.md` is the API's source of truth.
- `docs/superpowers/specs/2026-09-10-taldro-delivery-design.md` covers repo, CI, releases, environments.

## Working here
- `mise install` once; `mise run check` runs what CI runs. `mise run db` starts Postgres; `cp .env.example .env`.
- Trunk-based. Every change is a PR against `main` with a conventional title (`feat(api): ...`); squash merge. release-please cuts releases from `main`.
- There is no branch protection (private repo, free plan: the GitHub API answers 403 "Upgrade to GitHub Pro"):
  never push to `main`; every change goes through a PR whose checks must be green before `gh pr merge --squash`.
  Wait for them with `gh pr checks <url> --watch --fail-fast` — that command is the merge gate.
- Never commit secrets. Local secrets live in `.env` / `.env.e2e` (gitignored); shared ones in Bitwarden and the k8s repo (SOPS).
- API: `cargo sqlx prepare` after changing any `sqlx::query!` (with migrations applied: `mise run db:migrate`) and commit `.sqlx/`. `mise run api:openapi` after changing any handler or DTO and commit `api/openapi.json`. CI fails on either being stale.
- Tests need `DATABASE_URL`; `#[sqlx::test]` creates a database per test.
- lefthook's pre-push `sqlx-offline` job applies migrations, so `DATABASE_URL` must be exported in the shell you push from (lefthook does not read `.env`).
- Local ports: run the API on `127.0.0.1:8090`; `compose.test.yml` publishes 8090 too. The container default is `0.0.0.0:8080`.

## Deploy
- Merge to `main` → `sha-*` image + `taldro-staging` chart → `staging.api.taldro.com` within a few minutes (ArgoCD polls the chart registry; the CI refresh call is best-effort).
- Merge the release-please PR → `vX.Y.Z` image + `taldro` chart → `api.taldro.com`.
- Cluster manifests live in `~/Sync/code/k8s/clusters/main-ha/apps/taldro-*`; change them there, never with kubectl.
- Rollback: set `spec.source.targetRevision` in that ArgoCD Application to the previous chart version and push; ArgoCD reverts the Deployment. The database is not rolled back, so migrations stay additive.
