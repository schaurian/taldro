# Task 1: Repository tooling, CI skeleton, runner

**Files:**
- Create: `.mise.toml`, `lefthook.yml`, `renovate.json`, `deny.toml`, `.editorconfig`, `CLAUDE.md`, `scripts/check-openapi-fresh.sh`, `scripts/migrate-local.sh`, `.github/workflows/ci.yml`, `.github/workflows/renovate.yml`
- Modify: `.gitignore`, `README.md`, `.env.example`
- Create: `k8s: clusters/main-ha/apps/arc-runner-taldro/application.yaml`; modify `k8s: clusters/main-ha/apps/kustomization.yaml` (committed locally, pushed by the controller after review)

**Interfaces:**
- Consumes: the API crate at `api/` (API Task 1 or later).
- Produces: runner label `arc-runner-taldro`; CI job names `pr-title`, `workflows`, `api`; `mise run check`; `scripts/check-openapi-fresh.sh` and `scripts/migrate-local.sh` used by hooks, later tasks and CI.

- [ ] **Step 1: Runner scale set in the k8s repository**

Create `k8s: clusters/main-ha/apps/arc-runner-taldro/application.yaml`, copied from `arc-runner-android/application.yaml` with these differences: `metadata.name: arc-runner-taldro`, `githubConfigUrl: "https://github.com/schaurian/taldro"`, `runnerScaleSetName: "arc-runner-taldro"`, requests `cpu: 500m`, `memory: 3Gi`, limits `cpu: "3"`, `memory: 4Gi`. Keep the same chart version, the `arc-github-app` secret, `containerMode.type: dind`, `minRunners: 0`, `maxRunners: 1`, the same runner image with digest, and the comment explaining the memory request. Add a comment above `resources`: Rust compilation and Gradle need the extra memory; if a job is evicted, set `CARGO_BUILD_JOBS=2` in the workflow before touching these numbers.

In `k8s: clusters/main-ha/apps/kustomization.yaml` add `- arc-runner-taldro/application.yaml` directly after `- arc-runner-android/application.yaml` (entries are files, not directories).

Validate from `~/Sync/code/k8s`: `scripts/ci/validate-manifests.sh`. Commit locally with `arc: add taldro runner scale set`. Do not push; the controller pushes after review. Show `git diff main~1` in the report.

The ARC GitHub App installation (`k8s-schauer-arc-runner`, installation 123157298) is configured for "All repositories" on the `schaurian` account, verified on 2026-09-10, so `taldro` is already covered and no installation change is needed. (The `PUT /user/installations/.../repositories/...` route is refused for gh's OAuth token anyway; if this ever needs changing, it is done at `https://github.com/settings/installations/123157298`.)

Verify after the controller has pushed and ArgoCD synced (read-only kubectl): `kubectl --context admin@k8s -n argocd get app arc-runner-taldro` is Synced/Healthy and `kubectl --context admin@k8s -n arc-runners get pods | grep taldro` shows a listener pod. Runner memory: after the first CI run, `kubectl --context admin@k8s -n arc-runners describe pod <runner pod>` (or `kubectl get events -n arc-runners`) shows no `OOMKilled`/eviction; write the observed peak from `kubectl top pod -n arc-runners --containers` into the report. This resolves spec verification item 2.

- [ ] **Step 2: mise, lefthook, editorconfig, gitignore, migrate helper**

Create `scripts/migrate-local.sh` and `chmod +x` it. `cargo sqlx prepare --check` compiles the query macros against the live database, so the schema must exist first:

```bash
#!/usr/bin/env bash
# Applies the API migrations to $DATABASE_URL (sqlx-cli), creating the database if missing.
set -euo pipefail
cd "$(dirname "$0")/../api"
: "${DATABASE_URL:?DATABASE_URL is not set}"
cargo sqlx database create
cargo sqlx migrate run
```

Create `.mise.toml`:

```toml
# Toolchains for everyone working on taldro. `mise install` once, then `mise run check`.
[tools]
rust = "1.94"
node = "22"
helm = "3"
kubeconform = "0.7"
lefthook = "1"
uv = "0.9"
actionlint = "1"
"cargo:cargo-nextest" = "0.9"
"cargo:cargo-deny" = "0.20"
"cargo:cargo-llvm-cov" = "0.9"
"cargo:sqlx-cli" = "0.8"
"pipx:zizmor" = "1"

[env]
_.file = ".env"

[tasks.db]
description = "Start Postgres for local development"
run = "docker compose up -d postgres"

[tasks."db:migrate"]
description = "Apply API migrations to DATABASE_URL"
run = "scripts/migrate-local.sh"

[tasks.api]
description = "Run the API against .env"
dir = "api"
run = "cargo run -- serve"

[tasks."api:test"]
dir = "api"
run = "cargo nextest run"

[tasks."api:lint"]
depends = ["db:migrate"]
dir = "api"
run = [
  "cargo fmt --check",
  "cargo clippy --all-targets -- -D warnings",
  "cargo deny --config ../deny.toml check",
  "cargo sqlx prepare --check",
]

[tasks."api:openapi"]
description = "Regenerate api/openapi.json"
dir = "api"
run = "cargo run -q -- openapi > openapi.json"

[tasks."api:openapi:check"]
run = ["scripts/check-openapi-fresh.sh", "test ! -f api/openapi.json || npx --yes @redocly/cli@2 lint api/openapi.json"]

[tasks."api:fuzz"]
description = "Schemathesis against a throwaway API from compose.test.yml"
run = "scripts/fuzz.sh"

[tasks."chart:lint"]
run = "scripts/chart-lint.sh"

[tasks."workflows:lint"]
run = ["actionlint", "zizmor --min-severity medium .github/workflows"]

[tasks.check]
description = "Everything CI runs, except the emulator"
depends = ["api:lint", "api:openapi:check", "api:test", "api:fuzz", "chart:lint", "workflows:lint"]
```

After `mise install` succeeds, pin exact versions with `mise use <tool>@<version mise resolved>` for every tool (`mise ls` shows them), so the file ends with exact versions like `rust = "1.94.0"`. `api:fuzz` and `chart:lint` point at scripts Tasks 2 and 3 create; until then `mise run check` fails on those two, which is expected and noted in the report.

Create `lefthook.yml`:

```yaml
# Fast checks on commit, slow ones on push. `lefthook install` once (mise provides lefthook).
pre-commit:
  parallel: true
  jobs:
    - name: rustfmt
      glob: "api/**/*.rs"
      run: cd api && cargo fmt --check

pre-push:
  jobs:
    - name: clippy
      glob: "api/**"
      run: cd api && cargo clippy --all-targets -- -D warnings
    - name: sqlx-offline
      glob: "api/**"
      run: scripts/migrate-local.sh && cd api && cargo sqlx prepare --check
    - name: openapi-fresh
      glob: "api/**"
      run: scripts/check-openapi-fresh.sh
```

Create `.editorconfig`:

```
root = true

[*]
charset = utf-8
end_of_line = lf
insert_final_newline = true
trim_trailing_whitespace = true
indent_style = space
indent_size = 2

[*.rs]
indent_size = 4

[Makefile]
indent_style = tab
```

Append to `.gitignore`:

```
# SDD workspaces
.superpowers/
# committed example for the end-to-end runner; the real file matches .env.* above
!.env.e2e.example
api/lcov.info
```

Change `TALDRO_BIND` in `.env.example` to `127.0.0.1:8090` with the comment `# 8080 is often taken locally; the container default stays 0.0.0.0:8080`.

Create `scripts/check-openapi-fresh.sh` and `chmod +x` it:

```bash
#!/usr/bin/env bash
# Fails when api/openapi.json differs from what the binary generates.
# Skips with a notice before the openapi subcommand exists (API Task 11).
set -euo pipefail
cd "$(dirname "$0")/../api"
if [ ! -f openapi.json ]; then
  echo "api/openapi.json does not exist yet; skipping freshness check"
  exit 0
fi
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
cargo run -q -- openapi > "$tmp"
if ! diff -u openapi.json "$tmp"; then
  echo "api/openapi.json is stale: run 'mise run api:openapi' and commit the result" >&2
  exit 1
fi
echo "api/openapi.json is fresh"
```

- [ ] **Step 3: cargo-deny and Renovate**

Create `deny.toml` at the repository root:

```toml
[graph]
targets = [{ triple = "x86_64-unknown-linux-gnu" }]

[advisories]
version = 2
ignore = []

[licenses]
version = 2
allow = [
  "MIT", "Apache-2.0", "Apache-2.0 WITH LLVM-exception", "BSD-2-Clause", "BSD-3-Clause",
  "ISC", "Zlib", "MPL-2.0", "CC0-1.0", "BSL-1.0", "Unicode-3.0", "Unicode-DFS-2016", "OpenSSL",
]
confidence-threshold = 0.8

[bans]
multiple-versions = "warn"
wildcards = "deny"

[sources]
unknown-registry = "deny"
unknown-git = "deny"
```

Run `cd api && cargo deny --config ../deny.toml check`. If a crate's license is missing from `allow`, add it only if it is a permissive OSI license; anything copyleft beyond MPL-2.0 is a finding to report, not to allow.

Create `renovate.json`:

```json
{
  "$schema": "https://docs.renovatebot.com/renovate-schema.json",
  "extends": ["config:recommended", "helpers:pinGitHubActionDigests"],
  "timezone": "Europe/Berlin",
  "schedule": ["before 8am on friday"],
  "labels": ["dependencies"],
  "prHourlyLimit": 0,
  "prConcurrentLimit": 0,
  "dependencyDashboard": true,
  "osvVulnerabilityAlerts": true,
  "docker": { "pinDigests": true },
  "packageRules": [
    {
      "description": "Block PostgreSQL majors: the data directory is not forward-compatible and there is no pg_upgrade path in these deployments",
      "matchDatasources": ["docker"],
      "matchPackageNames": ["postgres"],
      "matchUpdateTypes": ["major"],
      "enabled": false
    },
    {
      "description": "Group Rust minor and patch bumps into one PR",
      "matchManagers": ["cargo"],
      "matchUpdateTypes": ["minor", "patch"],
      "groupName": "rust crates"
    }
  ]
}
```

Create `.github/workflows/renovate.yml`. Resolve the digest of the newest `renovate/renovate:41.x` tag with `docker buildx imagetools inspect renovate/renovate:41 --format '{{json .Manifest.Digest}}'` and pin it:

```yaml
name: Renovate

on:
  schedule:
    - cron: "0 6 * * 5" # Fridays 06:00 UTC
  workflow_dispatch:

permissions: {}

concurrency:
  group: renovate
  cancel-in-progress: true

jobs:
  renovate:
    runs-on: arc-runner-taldro
    container:
      image: renovate/renovate:41@sha256:<digest> # 41.x
    steps:
      - name: Run Renovate
        env:
          RENOVATE_TOKEN: ${{ secrets.RENOVATE_TOKEN }}
          RENOVATE_REPOSITORIES: ${{ github.repository }}
          RENOVATE_PLATFORM: github
          LOG_LEVEL: info
        run: renovate
```

`RENOVATE_TOKEN`: `bw list items --search renovate`. If an item holds the token rummiai-android uses, `bw get password <id> | gh secret set RENOVATE_TOKEN --repo schaurian/taldro`. If nothing is found, report it as a user item: a fine-grained PAT with contents, pull requests, workflows and metadata on `taldro`, stored in Bitwarden and set as the secret.

- [ ] **Step 4: CI workflow**

Create `.github/workflows/ci.yml` (SHAs per the README table):

```yaml
name: CI

on:
  pull_request:
  push:
    branches: [main]

permissions:
  contents: read

concurrency:
  group: ci-${{ github.event.pull_request.number || github.ref }}
  cancel-in-progress: true

jobs:
  pr-title:
    if: github.event_name == 'pull_request'
    runs-on: arc-runner-taldro
    permissions:
      pull-requests: read
    steps:
      - uses: amannn/action-semantic-pull-request@<sha> # v6.x
        env:
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
        with:
          types: |
            feat
            fix
            perf
            refactor
            docs
            test
            build
            ci
            chore
          requireScope: false

  workflows:
    runs-on: arc-runner-taldro
    steps:
      - uses: actions/checkout@<sha> # v5.x
        with:
          persist-credentials: false
      - uses: jdx/mise-action@<sha> # v3.x
        with:
          install_args: actionlint pipx:zizmor
      - run: mise run workflows:lint

  api:
    runs-on: arc-runner-taldro
    services:
      postgres:
        image: postgres:18-alpine
        env:
          POSTGRES_USER: taldro
          POSTGRES_PASSWORD: taldro
          POSTGRES_DB: taldro
        ports:
          - 5432:5432
        options: >-
          --health-cmd "pg_isready -U taldro -d taldro"
          --health-interval 5s
          --health-timeout 5s
          --health-retries 20
    env:
      DATABASE_URL: postgres://taldro:taldro@localhost:5432/taldro
      SQLX_OFFLINE: "true"
      CARGO_TERM_COLOR: always
      # Uncomment if the runner is evicted for memory during builds (spec verification item 2).
      # CARGO_BUILD_JOBS: "2"
    defaults:
      run:
        working-directory: api
    steps:
      - uses: actions/checkout@<sha> # v5.x
        with:
          persist-credentials: false
      - uses: dtolnay/rust-toolchain@<sha> # master <date>
        with:
          toolchain: "1.94"
          components: rustfmt, clippy
      - uses: Swatinem/rust-cache@<sha> # v2.x
        with:
          workspaces: api
      - uses: taiki-e/install-action@<sha> # v2.x
        with:
          tool: cargo-nextest,cargo-deny,cargo-llvm-cov
      - name: Install sqlx-cli
        run: command -v cargo-sqlx >/dev/null || cargo install sqlx-cli --no-default-features --features postgres,rustls --locked
      - run: cargo fmt --check
      - run: cargo clippy --all-targets -- -D warnings
      - run: cargo deny --config ../deny.toml check
      - name: Apply migrations for the offline-data check
        run: ../scripts/migrate-local.sh
      - run: cargo sqlx prepare --check
      - name: OpenAPI document is fresh
        run: ../scripts/check-openapi-fresh.sh
      - uses: actions/setup-node@<sha> # v5.x
        with:
          node-version: "22"
      - name: OpenAPI document lints
        run: test ! -f openapi.json || npx --yes @redocly/cli@2 lint openapi.json
      - name: Tests with coverage
        run: cargo llvm-cov --no-report nextest
      - name: Coverage artifact and summary
        run: |
          cargo llvm-cov report --lcov --output-path lcov.info
          cargo llvm-cov report --summary-only
      - uses: actions/upload-artifact@<sha> # v5.x
        with:
          name: api-coverage
          path: api/lcov.info
          if-no-files-found: error
```

Add `actions/setup-node` v5 to the README's action table. If the `services:` block does not work on the dind runner (the job stays queued, or the health check never passes), delete the `services:` block and insert this as the first step after checkout, keeping `DATABASE_URL` unchanged:

```yaml
      - name: Start Postgres
        run: |
          docker run -d --name pg -p 5432:5432 \
            -e POSTGRES_USER=taldro -e POSTGRES_PASSWORD=taldro -e POSTGRES_DB=taldro \
            postgres:18-alpine
          for i in $(seq 1 60); do
            docker exec pg pg_isready -U taldro -d taldro && exit 0
            sleep 1
          done
          docker logs pg; exit 1
        working-directory: .
```

Record which variant is in use as the resolved verification item.

- [ ] **Step 5: CLAUDE.md and README**

Create `CLAUDE.md` at the repository root:

```markdown
# taldro

Home inventory with NFC and QR tags: a Rust API (`api/`), a Kotlin Multiplatform app (`app/`, later), one Helm chart (`deploy/helm/taldro`).

## Read first
- `docs/superpowers/specs/2026-09-10-taldro-api-design.md` is the API's source of truth.
- `docs/superpowers/specs/2026-09-10-taldro-delivery-design.md` covers repo, CI, releases, environments.

## Working here
- `mise install` once; `mise run check` runs what CI runs. `mise run db` starts Postgres; `cp .env.example .env`.
- Trunk-based. Every change is a PR against `main` with a conventional title (`feat(api): ...`); squash merge. release-please cuts releases from `main`.
- Never commit secrets. Local secrets live in `.env` / `.env.e2e` (gitignored); shared ones in Bitwarden and the k8s repo (SOPS).
- API: `cargo sqlx prepare` after changing any `sqlx::query!` (with migrations applied: `mise run db:migrate`) and commit `.sqlx/`. `mise run api:openapi` after changing any handler or DTO and commit `api/openapi.json`. CI fails on either being stale.
- Tests need `DATABASE_URL`; `#[sqlx::test]` creates a database per test.
- Local ports: run the API on `127.0.0.1:8090`; `compose.test.yml` publishes 8090 too. The container default is `0.0.0.0:8080`.

## Deploy
- Merge to `main` → `sha-*` image + `taldro-staging` chart → `staging.api.taldro.com` within a few minutes (ArgoCD polls the chart registry; the CI refresh call is best-effort).
- Merge the release-please PR → `vX.Y.Z` image + `taldro` chart → `api.taldro.com`.
- Cluster manifests live in `~/Sync/code/k8s/clusters/main-ha/apps/taldro-*`; change them there, never with kubectl.
- Rollback: set `spec.source.targetRevision` in that ArgoCD Application to the previous chart version and push; ArgoCD reverts the Deployment. The database is not rolled back, so migrations stay additive.
```

Add a short "Development" section to `README.md` pointing at `mise install`, `mise run check`, `.env.example`, and `CLAUDE.md`.

- [ ] **Step 6: Repository settings**

```bash
gh api -X PATCH repos/schaurian/taldro \
  -F allow_squash_merge=true -F allow_merge_commit=false -F allow_rebase_merge=false \
  -F delete_branch_on_merge=true -f squash_merge_commit_title=PR_TITLE -f squash_merge_commit_message=PR_BODY
gh api repos/schaurian/taldro --jq '{allow_squash_merge, allow_merge_commit, allow_rebase_merge, delete_branch_on_merge}'
```

Branch protection is Task 4, once the check names exist on `main`.

- [ ] **Step 7: Verify**

- `mise install && mise run api:lint && mise run api:openapi:check && mise run workflows:lint` pass locally (`chart:lint` and `api:fuzz` fail until Tasks 2 and 3; say so).
- `lefthook install`, then an empty commit shows the hook running.
- Push the branch and open the PR; the `pr-title`, `workflows` and `api` jobs run on `arc-runner-taldro` and pass. If the runner never picks the job up, the GitHub App installation is the blocker: report it, do not switch to GitHub-hosted runners.
- Cache (spec verification item 3): re-run the `api` job (`gh run rerun <id>`); the `Swatinem/rust-cache` step logs a cache hit on the second run. If it never hits, report it; the fallback is a persistent volume on the runner, which is a separate change to the scale set.

- [ ] **Step 8: Commit**

```bash
git add .mise.toml lefthook.yml renovate.json deny.toml .editorconfig CLAUDE.md README.md .env.example scripts/check-openapi-fresh.sh scripts/migrate-local.sh .github/workflows/ci.yml .github/workflows/renovate.yml .gitignore
git commit -m "ci: toolchain pins, hooks, Renovate, and the CI workflow on the taldro runner"
```
