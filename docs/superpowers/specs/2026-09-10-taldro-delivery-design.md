# taldro delivery design

Date: 2026-09-10
Status: draft for review
Covers: repository, tooling, CI, releases, environments, deployment, local
development, app test automation

The app's own screens and behaviour are not in this document. They get their
own design once the API exists. This document fixes only the parts of the app
that the automation depends on.

## 1. Repository

`github.com/schaurian/taldro`, private, one repository for everything.

```
taldro/
  .github/
    workflows/          ci.yml build.yml release.yml renovate.yml
  .mise.toml            pinned toolchains and task runner
  lefthook.yml          git hooks
  renovate.json
  release-please-config.json
  .release-please-manifest.json
  compose.yml           local Postgres, optional API container
  compose.test.yml      Postgres + API for Schemathesis and app E2E against local
  .env.example
  CLAUDE.md
  README.md
  api/                  Rust crate, see the API design
  app/                  Kotlin Multiplatform
    gradle/libs.versions.toml
    shared/             commonMain, androidMain, later iosMain
    androidApp/
    e2e/                Maestro flows and the emulator runner script
  deploy/
    Dockerfile
    helm/taldro/        chart
  docs/
    superpowers/specs/  design documents
    superpowers/plans/  implementation plans
```

### Branch model

Trunk-based. `main` is protected: changes arrive by pull request, squash
merged, with the PR title as the commit message. Every merge to `main`
deploys to staging automatically. Releases are cut by release-please, and a
release deploys to prod.

There is no long-lived `staging` branch. schautrack needed one because a
merge to its `main` is itself the release; here release-please separates
"merged" from "released", so a second branch would only add ceremony.

### Versioning

One version for the whole repository. A release builds the API image, the
Helm chart and the APK with the same number. This is deliberately simpler
than per-component versions: the app and API are developed together and a
rebuild of an unchanged component costs nothing.

release-please runs on every push to `main`, keeps a release PR open with
the changelog assembled from conventional commit titles, and on merge creates
tag `vX.Y.Z` and a GitHub release. The first release is `0.1.0`.

Files bumped by release-please: `version.txt` and
`.release-please-manifest.json`, which the `simple` release type owns, plus
`deploy/helm/taldro/Chart.yaml`'s `version`, the single `extra-files` entry,
rewritten on the line carrying the `x-release-please-version` marker.
`api/Cargo.toml` stays at `0.0.0` because a bump would invalidate
`Cargo.lock` under `--locked`; the released version reaches the binary through
the `TALDRO_VERSION` build argument.

`appVersion` is not committed by release-please. Whichever pipeline packages
the chart passes `--app-version` with the exact tag of the image it just
pushed: `vX.Y.Z` on a release, `sha-<short sha>` on `main`. The committed
value is therefore a bare `X.Y.Z` placeholder (`0.0.0`) while every published
image tag is `v`-prefixed, so a `helm install` straight from a repository
checkout, without `--app-version` or an explicit `image.tag`, would reference
an image tag that does not exist.

PR titles are checked for the conventional commits format
(`feat:`, `fix:`, `chore:`, `docs:`, `refactor:`, `test:`, `ci:`, `build:`,
with optional scope like `feat(api):`). A failing check blocks merge.

### Pull request flow

1. Specs and plans land first, as their own PRs.
2. Each implementation plan section becomes one PR with a description that
   says what it does, how it was verified, and what is deliberately left out.
3. The author reviews and merges, or says "merge after green" once.

Branch protection on `main`: require a PR, require the `ci` checks, require
linear history, no force pushes.

## 2. Tooling

| Purpose | Tool | Runs where |
|---|---|---|
| Toolchain pinning | mise: rust, java 21, node LTS, helm, kubeconform, lefthook, cargo-nextest, cargo-deny, cargo-llvm-cov, sqlx-cli, maestro, uv, zizmor | developer machine and CI |
| Task runner | mise tasks (`mise run <task>`) | developer machine |
| Git hooks | lefthook | developer machine |
| Rust formatting, lints | rustfmt, clippy with `-D warnings` | hook and CI |
| Rust tests | cargo-nextest | CI and local |
| Rust coverage | cargo-llvm-cov, summary in the job log, no threshold; that summary is the gate, and the lcov artifact upload is best-effort (`continue-on-error: true`, `retention-days: 3`) because the account-wide artifact quota can be exhausted by other repositories and must not fail an otherwise green job | CI |
| Rust supply chain | cargo-deny: advisories, licenses, duplicate versions, sources | CI |
| SQL query cache | sqlx offline mode, `.sqlx/` committed, `cargo sqlx prepare --check` | hook and CI |
| OpenAPI document | `taldro openapi` freshness check against the committed `api/openapi.json`; `redocly lint` | CI |
| API fuzzing | Schemathesis against a running API from the OpenAPI document | CI |
| Kotlin formatting, lints | ktlint and detekt Gradle plugins | hook and CI |
| Kotlin client | openapi-generator-cli, `kotlin` generator, `library=multiplatform`, `serializationLibrary=kotlinx_serialization`; output committed under `app/shared/`; freshness check | hook and CI |
| App unit tests | Gradle `test` for `shared` and `androidApp` | CI |
| App end-to-end | Maestro on the Android emulator | developer machine only |
| Workflow audit | zizmor | CI |
| Chart lint | `helm lint`, `helm template` piped into kubeconform | CI |
| Dependency updates | Renovate, self-hosted run on the repository's own runner | scheduled |
| Container build | Docker buildx with cargo-chef, distroless runtime | CI |

### Hooks

- `pre-commit`: `cargo fmt --check` when `api/` changed; `ktlint` when
  `app/` changed. Must finish in seconds.
- `pre-push`: `cargo clippy`, `cargo sqlx prepare --check`, OpenAPI
  freshness, generated client freshness. May take a minute.

### Renovate

`config:recommended`, `helpers:pinGitHubActionDigests`, Docker digests
pinned, Postgres major updates disabled with the same reasoning as
schautrack, weekly schedule, no automerge. Runs from `renovate.yml` on the
taldro runner with a token scoped to this repository, the same way
rummiai-android does it.

## 3. CI

All jobs run on the self-hosted scale set `arc-runner-taldro`, described in
section 5. Nothing runs on GitHub-hosted runners.

### `ci.yml`, on pull request and on push to `main`

| Job | Steps |
|---|---|
| `pr-title` | Conventional commit title check (PR only) |
| `workflows` | zizmor over `.github/workflows` |
| `api` | fmt, clippy, cargo-deny, sqlx prepare check, OpenAPI freshness, redocly lint, nextest with a `postgres:18` service container, llvm-cov summary |
| `api-fuzz` | Build the API, start it with Postgres from `compose.test.yml`, bootstrap a user, run Schemathesis with that token against `/openapi.json` with all checks, fail on any 5xx or schema violation |
| `app` | ktlint, detekt, client freshness against `api/openapi.json`, unit tests, `assembleDebug`, upload the debug APK as an artifact |
| `chart` | helm lint, helm template with both environment value files, kubeconform |

Jobs use `concurrency` keyed on the PR so a new push cancels the previous
run. Caches: Swatinem rust-cache, gradle/actions setup-gradle, buildx cache
of type `gha`. The GitHub cache service is reachable from self-hosted
runners.

### `build.yml`, on push to `main`

Runs after `ci.yml` succeeds on that commit (`workflow_run`).

1. Build the API image with buildx and push
   `ghcr.io/schaurian/taldro-api:sha-<short sha>`.
2. Package the chart as version `0.0.0-main.<run number + 1000>` (offset after the 2026-11-22 repo migration) with `appVersion`
   `sha-<short sha>` and push it to `oci://ghcr.io/schaurian/charts` as
   `taldro-staging`.
3. Ask ArgoCD to refresh `taldro-staging` through its public API with a
   token for a dedicated `taldro-ci` account, best-effort. The runner
   namespace's egress policy blocks in-cluster addresses, so the call goes
   to `argocd.schauer.to`; if it fails, ArgoCD's own Helm poll picks the
   chart up within about three minutes.

### `release.yml`

- On push to `main`: run release-please, which creates or updates the
  release PR.
- On a published release (tag `vX.Y.Z`):
  1. Build and push `ghcr.io/schaurian/taldro-api:vX.Y.Z`. No `latest` tag.
  2. Package the chart as `X.Y.Z` with `appVersion` `vX.Y.Z` and push it to
     `oci://ghcr.io/schaurian/charts` as `taldro`.
  3. Build the signed release APK, name it `taldro-X.Y.Z.apk`, and attach
     it to the GitHub release.

Two separate chart names, `taldro-staging` and `taldro`, keep prerelease
versions out of the stable channel entirely, so ArgoCD's version constraints
stay simple.

### Secrets in GitHub

| Secret | Used by |
|---|---|
| `GITHUB_TOKEN` (built in) | pushing images and charts to ghcr, creating releases |
| `ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASS`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASS` | release APK signing |
| `RENOVATE_TOKEN` | Renovate |

The keystore is generated once, stored in Bitwarden (AI Access collection,
Lobster organisation) and in these secrets. Losing it means users must
uninstall and reinstall, so Bitwarden is the source of truth.

## 4. Local development

`compose.yml` provides `postgres:18` on port 5432 with a named volume, and an
`api` service built from `deploy/Dockerfile` behind the `full` profile for
those who want the API in a container too. The usual loop is Postgres in
compose and `cargo run` on the host.

`compose.test.yml` starts Postgres and the API with a throwaway database,
published on host port 8090 so it never collides with a locally running
`cargo run`, for Schemathesis and for running the app against a local API.
The Android emulator reaches it at `10.0.2.2:8090`.

`.env.example` documents `DATABASE_URL` and the `TALDRO_*` variables. A real
`.env` is gitignored.

mise tasks:

| Task | Does |
|---|---|
| `db` | `docker compose up -d postgres` |
| `api` | `cargo run -- serve` with `.env` |
| `api:test` | `cargo nextest run` |
| `api:lint` | fmt, clippy, deny, sqlx check |
| `api:openapi` | regenerate `api/openapi.json` |
| `api:fuzz` | compose.test up, Schemathesis, compose down |
| `app:client` | regenerate the Kotlin client from `api/openapi.json` |
| `app:build` | `assembleDebug` |
| `app:test` | unit tests |
| `app:e2e` | emulator, install, Maestro, see section 7 |
| `chart:lint` | helm lint and kubeconform |
| `check` | everything CI runs, except the emulator |

## 5. Runner

A new scale set in the k8s repository at
`clusters/main-ha/apps/arc-runner-taldro/application.yaml`, copied from the
Android one: `githubConfigUrl` pointing at the taldro repository, the shared
`arc-github-app` secret, `containerMode.type: dind`, `minRunners: 0`,
`maxRunners: 1`.

Resources are higher than the existing runners because Rust compilation and
Gradle both need memory: requests `cpu: 500m`, `memory: 3Gi`; limits
`cpu: "3"`, `memory: 4Gi`. The nodes have about 4 CPU and 7 GB allocatable
each, so one runner fits alongside the workloads. If a job is evicted for
memory, the fix is `CARGO_BUILD_JOBS=2` and Gradle's `-Xmx`, not a bigger
node.

The GitHub App behind `arc-github-app` must have the taldro repository in its
installation. That is a one-time action in GitHub's settings.

## 6. Environments

Two ArgoCD applications in the k8s repository, each installing the chart
from `oci://ghcr.io/schaurian/charts`.

| | staging | prod |
|---|---|---|
| Path | `clusters/main-ha/apps/taldro-staging/` | `clusters/main-ha/apps/taldro-prod/` |
| Namespace | `taldro-staging` | `taldro-prod` |
| Chart | `taldro-staging`, constraint `>=0.0.0-0` | `taldro`, constraint `>=0.1.0 <1.0.0` |
| Host | `staging.api.taldro.com` | `api.taldro.com` |
| Updates | every merge to `main` | every release |
| Postgres | `postgres:18`, Longhorn 5Gi | `postgres:18`, Longhorn 10Gi |
| Backups | k8up hourly pg_dump, keep 24 hourly, 7 daily, 4 weekly, 12 monthly | the same, matching schautrack-prod |
| Trash retention | 7 days | 30 days |
| Docs endpoint | on | on |

Both get: TLS from `letsencrypt-prod` via Traefik, a NetworkPolicy allowing
ingress from Traefik, the monitoring namespace and k8up backup jobs only,
egress to DNS and its own Postgres only, and the ghcr pull secret. Metrics
are scraped by the cluster's VictoriaMetrics through a `taldro` scrape job
in its static `scrape_configs` (nothing on main-ha consumes
ServiceMonitors); the chart still ships an optional ServiceMonitor, off by
default, for clusters that do.

DNS: the `taldro.com` zone is managed by the Hetzner DNS Terraform in the
k8s repository (`dns/main.tf`, `dns/records.tf`), created on 2026-09-10 with
A and AAAA records for `api`, `staging.api`, `ui` and `staging.ui`, all
pointing at the main-ha load balancer like `schautrack.com`. The two `ui`
names are reserved for a later web UI and have no Ingress yet. The registrar
must delegate the domain to `hydrogen.ns.hetzner.com`,
`oxygen.ns.hetzner.com` and `helium.ns.hetzner.de`.

### Helm chart

`deploy/helm/taldro/` with templates for: API Deployment, Service, Ingress,
ServiceAccount, ConfigMap for non-secret config, Postgres Deployment with
PVC and Service carrying the k8up `backupcommand` and `file-extension`
annotations, NetworkPolicy, ServiceMonitor. Values follow schautrack's
naming: `image.repository`, `image.tag` defaulting to `appVersion`,
`imagePullSecrets`, `existingSecret`, `config.*`, `ingress.*`,
`resources`, `postgresql.*`, `metrics.serviceMonitor.enabled`,
`networkPolicy.enabled`.

The API container runs as a non-root user, read-only root filesystem, no
capabilities, `RuntimeDefault` seccomp, the same as homebox. Probes:
liveness on `/healthz`, readiness on `/readyz` with `timeoutSeconds: 3`,
above the 2 s `/readyz` gives its own database check; the kubelet's default
of 1 s would fail a database the API still counts as ready.

Rollout strategy is `Recreate` for Postgres and `RollingUpdate` with one
replica for the API. Migrations run at API startup; the readiness probe holds
traffic until they finish.

### Secrets in the k8s repository

SOPS-encrypted under `clusters/main-ha/apps/secrets/`:

| Secret | Namespace | Keys |
|---|---|---|
| `taldro-staging`, `taldro-prod` | each env | `POSTGRES_PASSWORD`, `DATABASE_URL` (the user and database name come from chart values, so only these two are secret) |
| `ghcr-pull` | each env | `.dockerconfigjson` with a read:packages token |
| `taldro-charts` | `argocd` | Helm OCI repository credential for `ghcr.io/schaurian/charts`, same token |

The read:packages token already exists: it is the classic PAT inside
`cluster-secrets-ghcr-pull.yaml` in the k8s-home repository, used by
phenoform. It is a user-level token without expiry, so it covers every
package the account owns, including the taldro ones. It is copied from there
and re-encrypted into the main-ha secrets. It is also stored in Bitwarden.

A new environment's namespace must exist before the shared `secrets`
application can put anything in it: neither it nor `k8up-schedules` creates
namespaces, and an environment's own Application creates its own through
`CreateNamespace=true` only once it can resolve its chart. Pushing the
Application first and the secrets afterwards is the order that works; the
reverse strands the secrets. Even that order is not enough when the
Application cannot sync at all, which is what the production rollout on
2026-09-11 hit: `taldro-prod` had no chart to resolve until the first release
published `taldro`, both shared applications spent their five retries on
`namespaces "taldro-prod" not found`, and ArgoCD declines to retry the same
revision, so they stayed OutOfSync until a forced sync. Both namespaces are
therefore declared as plain manifests in the root app-of-apps
(`clusters/main-ha/apps/taldro-namespaces.yaml`), rendered in the same pass as
the child Applications, so the namespace is there whichever child syncs first.

### First deploy and seed account

After staging comes up the first time, the bootstrap registration creates
the seed owner. Its email, password and token go into Bitwarden and into the
developer's local `.env` for the E2E runner. Prod is bootstrapped by the
author's real account.

### Rollback

Pin `targetRevision` to the previous chart version in the ArgoCD application
and push. ArgoCD reverts the Deployment; the database is not rolled back,
which is why migrations must be additive.

## 7. App test automation

### What the app must provide

- **A scanner seam.** `interface TagScanner` exposing a flow of scanned tag
  ids, with an Android implementation over the NFC adapter, and
  `interface CodeScanner` over CameraX plus zxing (on the device) for QR. Both are the seam
  for iOS later.
- **Debug scan injection.** The debug build registers a broadcast receiver
  on action `com.taldro.app.debug.SCAN` with a string extra `tag`. Receiving
  it emits the tag through `TagScanner` exactly as a physical tap would.
  Release builds do not contain the receiver.
- **Debug configuration.** The debug build reads an optional `base_url`
  launch extra so the runner can point it at staging or a local API without
  typing. Debug builds use application id `com.taldro.app.debug` so they
  install alongside the release app.
- **Stable test ids.** Every interactive element has a `testTag` so Maestro
  selects by id, not by text.
- **Generated client.** `app/shared` uses the Kotlin client generated from
  `api/openapi.json`; hand-written DTOs are not allowed.

### Emulator

An AVD named `taldro-e2e` on the existing API 36 x86_64 system image,
started headless with `-no-window -no-audio -no-boot-anim -gpu
swiftshader_indirect -camera-back virtualscene`. KVM is available on the
developer machine.

QR scanning uses the emulator's virtual scene: the runner writes a QR PNG for
the tag under test and configures it as a poster in the scene, so the app's
real camera pipeline scans a real code. Which configuration mechanism the
current emulator honours is a verification item; the fallback is a
v4l2loopback device fed by ffmpeg with `-camera-back webcam0`.

NFC cannot be emulated. Every NFC-driven flow is exercised through the debug
injection broadcast. The physical read path stays untested until a phone is
available and is called out as such in every test report.

### Runner script

`app/e2e/run.sh`, invoked by `mise run app:e2e`, takes the API base URL and
a seed owner token from the environment:

1. Boot the emulator if it is not running; wait for `sys.boot_completed`.
2. Build and install the debug APK.
3. Through the API with the seed token: delete test inventories older than
   one day, create an inventory named `e2e-<run id>`, create an editor
   invite, register a throwaway user with it, keep that user's token.
4. Export base URL, invite code and credentials for Maestro; run
   `maestro test app/e2e/flows`.
5. Collect Maestro screenshots and the emulator logcat into `app/e2e/out/`.
6. Delete the throwaway user and the inventory, unless a flow failed, in
   which case they are left for inspection and reported.

Flows, one file each under `app/e2e/flows/`: login and register via invite,
create inventory, create item with properties, take a photo through the
camera, inject unknown tag and link it to a new item, inject known tag and
open the item, rapid-add into a box by repeated injection, scan a QR code
from the virtual scene, move item, trash and restore, logout.

### Where it runs

On the developer machine, before an app PR is merged, with the screenshots
attached to the PR description. Not in CI: the runner nodes have no KVM. If
that changes, the same script runs unchanged in a job.

### iOS

`app/iosApp/` holds a SwiftUI shell around one `ComposeUIViewController`, with
its Xcode project generated by XcodeGen from a committed `project.yml` --
`app/iosApp/build.sh` regenerates it before every build, so no `.pbxproj` is
committed and a developer's project cannot drift from CI's. The `iosMain`
actuals cover the Keychain, the Darwin HTTP engine, UIKit haptics, AVFoundation
and CoreNFC.

Type-checking iOS Kotlin does **not** need a Mac: Kotlin/Native ships
Linux-hosted platform libraries for the Apple targets, so
`:shared:compileKotlinIosArm64` is a gate in the `app` job on w0 like any other.
macOS is needed only to *link* a framework, to run `xcodebuild`, and to run a
simulator.

Those three things run on `w7`, the author's Mac, as a second self-hosted runner
(`docs/superpowers/plans/2026-09-16-ios/w7-setup.md`). The `ios` job in `ci.yml`
uses it for `:shared:iosSimulatorArm64Test` and for an unsigned simulator and
device build; nothing in that job signs anything, so it is green on a machine
with no certificate and no Apple account.

`ipa.yml` runs on tags only. It archives, exports with
`app/iosApp/ExportOptions.plist` and uploads to TestFlight with `xcrun altool`,
signing from a keychain it creates for the run and deletes afterwards so no
distribution certificate is left on the owner's machine. It needs seven repository
secrets, all from the paid Apple Developer Program account: `APPSTORE_ISSUER_ID`,
`APPSTORE_KEY_ID`, `APPSTORE_PRIVATE_KEY`, `IOS_TEAM_ID`, `IOS_CERT_P12_B64`,
`IOS_CERT_PASSWORD` and `IOS_PROFILE_B64`. Until they are set the job fails at once
on the missing secrets, as `apk.yml` did before the Android keystore existed.

The Maestro suite runs on a simulator through `app/e2e/run.sh --platform ios`,
minus the two camera flows: a simulator has no camera and no CoreNFC. **The NFC
and camera surfaces are therefore verified by hand on a real device before each
TestFlight build**, because no simulator can exercise either.

## 8. What the author provides

1. The taldro repository added to the ARC GitHub App installation, if the
   API route in the delivery plan cannot do it.
2. Delegation of `taldro.com` at the registrar to the Hetzner nameservers.

Changes to the k8s repository for taldro (runner, ArgoCD apps, secrets,
backups, DNS) may be pushed to its `main` without a separate approval, as
the author decided on 2026-09-10; each such change is committed locally
first, reviewed, validated with the repository's own checks, and only then
pushed, with the diff in the task report.

## 9. Verification items

Things this design assumes that must be confirmed during implementation,
each with its fallback:

| Assumption | Fallback if wrong |
|---|---|
| ArgoCD 3.3 resolves `>=0.0.0-0` to the newest prerelease in an OCI chart repository | **Resolved 2026-09-11: it does.** Staging followed the chart unattended from `0.0.0-main.2` to `0.0.0-main.7`, so the write-back fallback is not needed and its task is dropped. |
| A 3 CPU / 4Gi runner compiles the API and runs Gradle without eviction | `CARGO_BUILD_JOBS=2`, Gradle heap cap, then a dedicated bigger node |
| GitHub's cache service works from the dind runners | Persistent volume cache on the runner |
| The emulator's virtual scene accepts a custom poster image | v4l2loopback with ffmpeg |
| Schemathesis handles the bearer auth and the base64 image schema without custom hooks | A small hooks file that supplies valid images |

## 10. Decisions log

| Decision | Chosen | Rejected |
|---|---|---|
| Repository | Private monorepo | Separate repositories; public |
| Branching | Trunk-based, release-please | staging branch like schautrack |
| Versioning | One version for API, chart and app | Per-component versions |
| Chart hosting | OCI on ghcr, two chart names for channels | gh-pages index like schautrack (needs a public repo or a paid plan) |
| Image visibility | Private with pull secret | Public |
| Runners | Own ARC scale set, nothing GitHub-hosted | GitHub-hosted minutes |
| Hooks | lefthook | pre-commit framework |
| E2E | Maestro on the local emulator, NFC injected | Compose UI tests only; Firebase Test Lab |
| Screenshot tests | None | Roborazzi |
| Test environment | staging on main-ha | local compose only; single prod |
| Distribution | APK on GitHub releases | Play Store |
