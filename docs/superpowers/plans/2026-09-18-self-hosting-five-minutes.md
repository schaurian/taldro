# taldro — Self-hosting in five minutes — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A stranger with Docker and no prior knowledge gets a working taldro — API, web UI and Postgres — from ONE compose file and one `.env`; registers the first account in the browser without an invite code; points the Android app at the same server and taps a tag. Five minutes, measured against pulled images. Everything that needs TLS is said out loud rather than discovered: the recommended path is a Caddy profile with automatic certificates for a real hostname, and the honest LAN-only path is written down with exactly what works on plain `http` and what does not.

**Architecture:** One new directory, `selfhost/`, owns the user-facing stack and nothing else: `compose.yml` (the API, the web UI and Postgres, plus a `tls` profile for Caddy and an `ai` profile for Ollama), `.env.example` (every setting, the two secrets deliberately empty), `setup.sh` (writes `.env` once, generating both secrets locally), `Caddyfile`, `smoke.sh` (the promise, as a script) and `compose.ci.yml` (a buildx-cache overlay, the same seven-line shape `compose.ci.yml` already has for `compose.test.yml`). The developer stack — `compose.yml`, `compose.test.yml`, `.env.example` at the repository root — is **not touched by any task of this plan**. Two things the stack needs do not exist yet and are built first: each container is distroless, with no shell and no `curl`, so neither can have a compose healthcheck until the binaries can probe themselves — `taldro healthcheck` and `taldro-ui healthcheck` are Tasks 1 and 2, and they are what makes `docker compose up -d --wait` the single command the README tells people to run. The compose file's own correctness is held by two Rust tests that need no Docker (`api/tests/selfhost_config.rs`, `ui/server/tests/selfhost_config.rs`): they read `selfhost/compose.yml`, build the environment compose would hand each container when `.env` carries nothing but the two secrets, and feed it to the real `Config::from_lookup` of each crate. A new CI job, `selfhost`, brings the stack up on the self-hosted runner under its own project name and its own ports and drives `smoke.sh` end to end. The Helm side gains one example values file, one golden and one small chart change (the development Secret learns to carry `TALDRO_UI_COOKIE_KEY`, which today only an `existingSecret` can supply — so `ui.enabled: true` outside the owner's cluster is a `CreateContainerConfigError`), all of it gated on `ui.enabled` so the three committed goldens stay byte-identical. The Android app gains the one product change the goal genuinely needs: a self-hosted server on a home network is reached over plain `http`, which the release APK forbids outright today, so the platform's blanket refusal is replaced by the app's own per-server rule — plain `http` to a private address after an explicit confirmation, plain `http` to a public host never.

**Tech Stack:** Docker Compose v2 (`name:`, `profiles:`, `healthcheck:`, `depends_on.condition`, `${VAR:-default}` and `${VAR:?message}` interpolation), `postgres:18-alpine` pinned by digest, `caddy:2-alpine` and `ollama/ollama` pinned by digest resolved during implementation. Rust 1.94 edition 2024 for both binaries: clap 4 (subcommands), reqwest 0.12 (API probe), hyper 1 + hyper-util 0.1 (UI probe), wiremock 0.6 in `ui/server` dev-dependencies, axum 0.8 in `api` tests — **no new dependency in either crate**. Bash for `setup.sh` and `smoke.sh` (`set -euo pipefail`, an `EXIT`/`INT`/`TERM` trap doing `docker compose down -v`, a 90×1 s readiness poll — the shape `scripts/fuzz.sh` already uses), `curl` and `python3` for the JSON the smoke script reads. Helm 3 + kubeconform for the chart. Kotlin 2 / Compose Multiplatform and `kotlin.test` for the app; the gate is `mise run app:check`.

**Spec:** There is no spec document for this work. `gh issue view 184` is the requirement, over `docs/strategy/2026-09-17-plan.md` (*Sequence* step 2 and *The bar*, point 5: "It runs on the owner's own hardware if they want, exports everything, never locks anyone out") and `docs/strategy/2026-09-18-pricing-and-licence.md` ("**A Free self-hosted home needs no key at all.** No hurdle on the free path", and the generic-model path for a self-hoster's own hardware). The contract for every `TALDRO_*` name and default is `api/src/config.rs` and `ui/server/src/config.rs` **on `main`** — where this plan and those files disagree, the files win and the difference is recorded in *Decided questions*.

---

## Coordinator rulings

1. **The self-hosting lane builds PRs 1, 2 and 3 only** — Tasks 1–10. **PR 4 (Tasks 11–12, the Android
   changes) belongs to the Android client lane**, which is rewriting `SignInViewModel` — including the
   `registerBlocked` rule of *Decided question 5* — while this plan is being executed. Tasks 11–12 are handed
   to that lane afterwards. Because the phone path therefore lands later than the compose file, every
   sentence Tasks 9 and 10 write about reaching a self-hosted server from the phone over plain `http` on a LAN
   is marked **"from app version 0.12"** rather than "now", so nothing published by PRs 1–3 is untrue on the
   day it merges.
2. **The Android cleartext change is approved exactly as *Decided question 16* designs it**: `https` always;
   plain `http` only to loopback, the private ranges and the local-name suffixes, and only after one explicit
   confirmation that says in words that anyone on that network can read the password; everything else refused
   whatever the person confirms. Recorded here so the Android lane finds the ruling with the plan.
3. **The session cookie is not weakened for LAN use** (*Decided question 12* stands). Nothing removes the
   `__Host-` prefix, `Secure` or `SameSite=Strict`. The documentation says plainly what works in a browser
   over plain `http` — `http://localhost:<port>` on the Docker host and nothing else — and why.
4. **Nothing in this lane makes the repository, a package or an image public.** The one-variable switch
   between locally built and published images stays as *Global Constraints* and *Decided question 3* have it.

---

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **Nothing in this plan makes the repository or the images public.** The GHCR packages `ghcr.io/schaurian/taldro-api`, `ghcr.io/schaurian/taldro-ui` and the charts under `oci://ghcr.io/schaurian/charts` are private today and stay private. Everything here works **now** by building the images from a checkout (`docker compose build`), and switches to the published images by changing one variable, `TALDRO_IMAGE_TAG`, from `local` to a release tag. No task adds a `visibility` setting, a public pull instruction, or a link that assumes an anonymous pull works.
- **The developer stack is untouched.** No task of this plan edits `compose.yml`, `compose.test.yml`, `compose.ci.yml` or `.env.example` at the repository root, or `scripts/fuzz.sh`. `selfhost/` is a separate directory with a separate compose project name.
- **Another lane is editing `.github/workflows/ci.yml` and `deploy/helm/taldro/` in parallel** (the fake AI provider and `config.ai`). Every commit of this plan that touches either path runs `git pull --rebase origin main` **immediately before staging**, and every edit to those two files is one contiguous block appended at the end of the structure it joins — a new `jobs:` entry after the last job, a new values block after the last block — never an interleaved edit.
- **Nothing heavy runs on the workstation.** Every `cargo`, `npm`, `gradle`, `helm` and `docker` gate runs on the build host: push the ref first, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`, and read the `EXIT=` line. Never pipe a gate into `tail` or `head` — a pipe exits 0 even when the build died. Formatting is `w0-fmt <ref> <path>… | git apply`. Only `git`, `gh` and editors run locally.
- **Stage by explicit path.** Never `git add -A`, never `git add .`, never `git commit -a`. Every commit below names its paths. Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only the paths that PR's tasks name; anything else means the branch picked something up and the merge stops.
- **Every rule ships with a test that fails when the rule is removed.** Each task names the mutation and the assertion text it must break. Per PR the lane RUNS the mutations marked **MUST-RUN** — five across this plan — batched into one script and one `w0-build` call: apply, run the named test, record red or green, revert, next. Every other mutation is listed in the PR body as "not run".
- **The emulator runs once per PR**, at the end of the PR's work, for the flows that PR can affect — never per task. Only PR 4 has an emulator run; PRs 1, 2 and 3 have none.
- **Secrets never have a value in a committed file.** `POSTGRES_PASSWORD` and `TALDRO_UI_COOKIE_KEY` appear in `selfhost/.env.example` with an empty value and in `selfhost/compose.yml` only as `${NAME:?…}`. `setup.sh` generates both on the user's own machine. No task writes a key, a password or an example of either into any file under `selfhost/`, `docs/` or `README.md`.
- **A committed image reference is pinned.** Every `image:` in `selfhost/compose.yml` carries a `@sha256:` digest, except the two taldro images, whose tag is `${TALDRO_IMAGE_TAG}`. No `:latest`, ever. No `bitnami/*` image, ever.
- **The five minutes is measured against pulled images.** Building the two Rust images from source takes roughly fifteen minutes on a laptop and the README says so in the step that does it. No task claims five minutes for the build path.
- **PRs against `main`, conventional titles, squash merge.** `gh pr checks <url> --watch --fail-fast` runs in the FOREGROUND and is the merge gate (CLAUDE.md). Never push to `main`. Four PRs, each leaving `main` green.
- **No new dependency.** No task adds a crate to `api/Cargo.toml` or `ui/server/Cargo.toml`, a package to `ui/web/package.json`, or a library to the app's version catalogue.

---

## Decided questions

Decided here, not asked. The coordinator overrules by writing under *Coordinator rulings*.

1. **`selfhost/` is its own directory, with its own compose project name (`name: taldro`).** The developer `compose.yml` keeps the directory-derived project name and its 5432/1025/8025/8095 ports. A self-hoster never reads the developer file, and `docker compose down -v` in one project can never reach the other.
2. **Two published ports, `8080` for the web UI and `8081` for the API**, as `${TALDRO_UI_PORT:-8080}` and `${TALDRO_API_PORT:-8081}`. Neither collides with anything this repository runs (1025, 5432, 8025, 8035, 8090, 8091, 8095). Postgres and Ollama publish **nothing**. Two ports rather than one because the apps speak to the API directly with a bearer token, while the browser speaks to the proxy, which seals that bearer into a cookie and refuses any request whose `Origin` is not its own — the app sends no `Origin` at all, so it cannot go through the proxy without weakening the CSRF layer, which this plan does not do.
3. **One variable switches local builds to published images: `TALDRO_IMAGE_TAG`.** `local` is what `docker compose build` tags, and compose builds automatically when the image is absent. A release tag plus `docker compose pull` uses the published image and never builds. The README says which is which and that the images are private today.
4. **Registration defaults to `invite`.** The API always admits the very first account of an empty instance in both modes (`api/src/auth/handlers.rs:126-176`), so the first person needs no code and everybody after them does. The chart already defaults the same way.
5. **The Android Register button blocks that first account today and is fixed in Task 11.** `SignInState.registerBlocked` (`app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt:63`) is `capability.inviteRequired && inviteCode.isBlank()`, and `SignInScreen.kt:291` disables the button on it — so on a fresh invite-only server the one account the API would accept cannot be submitted from the phone. The web has no such block (`ui/web/src/auth/RegisterPage.tsx:146-149`: `required` is an ARIA mark only, the form is `noValidate`). Android follows web.
6. **Mail is off unless `TALDRO_SMTP_HOST` is set**, which is the API's own rule. With mail off, accounts are verified on creation and there is no password reset — the README says that in the step that configures mail, before anyone relies on it.
7. **A `taldro set-password` CLI is NOT in this plan.** It is the honest repair for "mail is off and I forgot my password", it is about twenty lines, and it is a privileged command that can take over any account — it deserves its own review and its own PR. The executor files a follow-up issue in Task 12 rather than smuggling it in here.
8. **AI is off unless a provider is set**, which is the API's own rule (`TALDRO_AI_PROVIDER` absent or empty ⇒ `Ok(None)`). The optional `ai` profile runs Ollama beside the API with `TALDRO_AI_PROVIDER=openai-compatible`, `TALDRO_AI_ENDPOINT=http://ollama:11434/v1/chat/completions` and a `TALDRO_AI_MODEL` the user pulls. `TALDRO_AI_GENERIC` is left unset: for `openai-compatible` it already defaults to `true`, which is what the apps label "generic model" and what the strategy document promises a self-hoster.
9. **Not every variable tolerates an empty string.** `TALDRO_AI_ACCESS`, `TALDRO_REGISTRATION`, `TALDRO_LOG_FORMAT`, `TALDRO_SMTP_TLS`, `TALDRO_SMTP_PORT`, `TALDRO_UI_LOG_FORMAT`, `TALDRO_UI_COOKIE_TTL_DAYS` and `TALDRO_UI_MAX_BODY_BYTES` are parsed or matched exhaustively and an empty value is a **startup failure**, while `TALDRO_SMTP_HOST`, `TALDRO_SMTP_FROM`, `TALDRO_SMTP_USER`, `TALDRO_SMTP_PASSWORD`, `TALDRO_PUBLIC_UI_URL`, `TALDRO_AI_PROVIDER`, `TALDRO_AI_ENDPOINT`, `TALDRO_AI_MODEL`, `TALDRO_AI_API_KEY` and `TALDRO_UI_APPLE_APP_ID` treat empty as absent. Every variable of the first group carries a `${VAR:-default}` in the compose file, and Task 3's test proves it by calling the real config parser.
10. **`TALDRO_PUBLIC_URL` is one variable with two readers**: the API's `TALDRO_PUBLIC_UI_URL` (the base of mail links and of a printed label's QR) and the proxy's `TALDRO_UI_PUBLIC_ORIGIN` (the origin the CSRF layer compares against). They can never disagree, because there is only one place to set them.
11. **TLS: one recommended path and one honest LAN-only path.** Recommended is `--profile tls`: Caddy in front, two hostnames (`TALDRO_UI_HOST`, `TALDRO_API_HOST`), certificates fetched automatically, both taldro ports bound to `127.0.0.1` only. LAN-only is plain `http`: the browser works at `http://localhost:<port>` **on the machine running Docker**, and does not work from another machine at an `http://<ip>:<port>` address, because the session cookie is `__Host-`-prefixed and `Secure` (`ui/server/src/session.rs:23-50`) and browsers store such a cookie only over `https` or on a loopback origin. The phone does work on the LAN, because the app carries a bearer token and no cookie — after Task 11.
12. **The session cookie is not weakened.** No task removes `Secure`, the `__Host-` prefix or `SameSite=Strict`, and no task puts a token into page storage. The LAN-only limitation is documented, not engineered around.
13. **Helm: a new example, a new golden, and one gated chart change.** `deploy/helm/examples/selfhost.yaml` and `deploy/helm/goldens/selfhost.yaml` are new files; `scripts/chart-lint.sh` gains one block at the end. The chart change — rendering `TALDRO_UI_COOKIE_KEY` into the development Secret — is inside `{{- if .Values.ui.enabled }}`, and all three existing goldens render with `ui.enabled: false`, so `bundled.yaml`, `staging-no-ui.yaml` and `prod-no-ui.yaml` stay byte-identical and are not regenerated by any task here.
14. **The CI smoke job is path-filtered.** A new `selfhost` output on the `changes` job, on for `selfhost/`, `deploy/Dockerfile*`, `README.md` and `docs/self-hosting.md`, and included in `everything()`. `^selfhost/` also joins the `api` and `ui` filter lines, so the two config tests run when the compose file changes.
15. **The smoke job's ports are 8092 (UI) and 8093 (API), project name `taldro-smoke`.** Free of `api` (5432/1025/8025), `api-fuzz` (8090/8035), `mutants-nightly` (5432/1025/8025) and the developer stack. Two CI jobs from different PRs can share the host, so the project name is distinct and `down -v` can never reach another stack.
16. **The Android cleartext opt-in is the one product behaviour change this goal needs.** `app/androidApp/src/main/res/xml/network_security_config.xml` currently forbids cleartext outright, so a release APK cannot reach a home server at all. The manifest is opened and the policy moves into the app, where it can name the host it refuses and be tested: `https` always; `http` to loopback, `10/8`, `172.16/12`, `192.168/16`, `169.254/16` or a `.local` / `.lan` / `.home.arpa` / `.internal` name only after the person confirms an explicit warning; `http` to anything else refused, whatever they confirm. iOS is untouched — its ATS default blocks plain `http` and there is no iOS release to reach a home server with yet.
17. **`GET /api/v1/server` gains nothing.** Telling a client "this instance is empty" would be an API contract change with a regenerated document and three clients, to save one sentence of copy that already exists in both clients (`INVITE_REQUIRED` / `AuthCopy.INVITE_REQUIRED_NOTE`). The 403 answers instead.
18. **No video is added.** The issue asks for a 20-second clip of tap-scan-photo-name in the README. None exists, and a placeholder link or a clip shot badly to fill a slot is worse than the sentence it would replace; the launch clip belongs to Sequence step 4. The README keeps a one-line description where it will go and Task 12 files the follow-up.
19. **`selfhost/.env` is gitignored** (Task 4, step 5). `setup.sh` writes real secrets into it on every machine that runs the quickstart, including the owner's, and the root `.gitignore` already holds the other environment files.

---

## File structure

Every path is relative to the repository root. The number is the task that creates or changes it.

```
selfhost/
  compose.yml                       3 (services, profiles 5)
  .env.example                      3
  setup.sh                          4
  Caddyfile                         5
  smoke.sh                          6
  compose.ci.yml                    7
.gitignore                          4  (one line: selfhost/.env)
api/
  src/health_probe.rs               1  NEW
  src/lib.rs                        1  (one `pub mod` line)
  src/main.rs                       1  (one subcommand)
  tests/healthcheck.rs              1  NEW
  tests/selfhost_config.rs          3  NEW
ui/server/
  src/health_probe.rs               2  NEW
  src/lib.rs                        2  (one `pub mod` line)
  src/main.rs                       2  (one subcommand)
  tests/healthcheck.rs              2  NEW
  tests/selfhost_config.rs          3  NEW
deploy/helm/
  taldro/templates/secret.yaml      8  (one gated block)
  taldro/values.yaml                8  (one gated key)
  examples/selfhost.yaml            8  NEW
  goldens/selfhost.yaml             8  NEW
scripts/chart-lint.sh               8  (one block at the end)
.github/workflows/ci.yml            7  (one output, one filter line, one job)
.mise.toml                          7  (one task)
docs/self-hosting.md                9  NEW
README.md                          10
app/
  shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt            11
  shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt          11
  shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt     11
  shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt 11
  shared/src/commonTest/kotlin/com/taldro/app/net/BaseUrlKindTest.kt    11 NEW
  shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt 11
  androidApp/src/main/res/xml/network_security_config.xml               11
  androidApp/src/debug/res/xml/network_security_config.xml              11 DELETED
```

**PRs.** PR 1 = Tasks 1-2 (`feat(api): a healthcheck subcommand for both containers`). PR 2 = Tasks 3-7 (`feat(selfhost): one compose file, one env file, one command`). PR 3 = Tasks 8-10 (`docs(selfhost): the quickstart, TLS, backups, upgrades and a Helm values file`). PR 4 = Tasks 11-12 (`feat(app): reach a self-hosted server on your own network`).

---

## Task 1: `taldro healthcheck` — the API container probes itself

**Files:**
- Create: `api/src/health_probe.rs`, `api/tests/healthcheck.rs`
- Modify: `api/src/lib.rs` (one `pub mod` line), `api/src/main.rs` (one subcommand and one function)
- Branch: `feat/container-healthchecks` (start it here: `git switch main && git pull && git switch -c feat/container-healthchecks`)

**Interfaces:**
- Produces in `api/src/health_probe.rs`:
  ```rust
  pub fn probe_url(bind: std::net::SocketAddr) -> String;
  pub async fn probe(url: &str, timeout: std::time::Duration) -> anyhow::Result<()>;
  ```
- Produces in `api/src/main.rs`: `Command::Healthcheck`, dispatched to `async fn healthcheck() -> anyhow::Result<()>`.
- Consumes: `taldro::config::Config::from_env` (for `bind`), `reqwest` (already a dependency).

- [ ] **Step 1: The failing test**

Create `api/tests/healthcheck.rs`:

```rust
//! The healthcheck the container's own `HEALTHCHECK` runs. Both images are distroless: no shell,
//! no curl, nothing to probe with — so the binary probes itself, and these tests are the only
//! place that behaviour is pinned. A healthcheck that answered "healthy" for a server that is not
//! is worse than none: `docker compose up -d --wait` would return on a dead stack, and the
//! README's five minutes would end at a blank page.

use std::net::SocketAddr;
use std::time::Duration;

use axum::Router;
use axum::http::StatusCode;
use axum::routing::get;
use taldro::health_probe::{probe, probe_url};

/// Serves `answer` at `/readyz` on an ephemeral port and returns its base URL.
async fn server(answer: StatusCode) -> String {
    let app = Router::new().route("/readyz", get(move || async move { answer }));
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.expect("bind");
    let addr = listener.local_addr().expect("addr");
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    format!("http://{addr}/readyz")
}

/// `TALDRO_BIND` is `0.0.0.0:8080` by default, and `0.0.0.0` is an address to LISTEN on. On Linux
/// a connect to it happens to reach loopback; `[::]` does not, and neither is a promise. The
/// unspecified address is replaced here rather than relied on.
///
/// Mutation: return `format!("http://{bind}/readyz")` unchanged -> the first assertion reads
/// `http://0.0.0.0:8080/readyz` and fails.
#[test]
fn the_probe_url_dials_loopback_when_the_server_listens_on_everything() {
    let v4: SocketAddr = "0.0.0.0:8080".parse().expect("valid");
    assert_eq!(probe_url(v4), "http://127.0.0.1:8080/readyz");
    let v6: SocketAddr = "[::]:8080".parse().expect("valid");
    assert_eq!(probe_url(v6), "http://[::1]:8080/readyz");
    // A concrete address is dialled as configured: an operator who bound one interface meant it.
    let one: SocketAddr = "127.0.0.1:9999".parse().expect("valid");
    assert_eq!(probe_url(one), "http://127.0.0.1:9999/readyz");
}

/// MUST-RUN mutation: `if status.is_success()` -> `if true` (or drop the check entirely) -> the
/// `is_err()` assertion below fails with "a 503 is not healthy".
#[tokio::test]
async fn only_a_success_is_healthy() {
    let ok = server(StatusCode::OK).await;
    assert!(probe(&ok, Duration::from_secs(3)).await.is_ok(), "a 200 is healthy");

    let unavailable = server(StatusCode::SERVICE_UNAVAILABLE).await;
    let err = probe(&unavailable, Duration::from_secs(3)).await.unwrap_err();
    assert!(
        format!("{err}").contains("503"),
        "a 503 is not healthy, and the message says what answered: {err}"
    );
}

/// Nothing listening at all — the first seconds of every `docker compose up`, and every second
/// after a crash. A probe that hung there would let the container sit `starting` until the
/// retries ran out instead of failing fast.
#[tokio::test]
async fn a_closed_port_is_not_healthy() {
    // Bind and drop: the port was ours a moment ago, so nothing else is on it.
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.expect("bind");
    let addr = listener.local_addr().expect("addr");
    drop(listener);
    let err = probe(&format!("http://{addr}/readyz"), Duration::from_secs(3))
        .await
        .unwrap_err();
    assert!(!format!("{err}").is_empty());
}
```

- [ ] **Step 2: Watch it fail**

```sh
git add api/tests/healthcheck.rs && git commit -m "test(api): the container healthcheck, before it exists" && git push -u origin feat/container-healthchecks
w0-build feat/container-healthchecks 'cd api && cargo test --test healthcheck; echo "EXIT=$?"'
```

Expected: `EXIT=101` is not reached — the build fails first with `error[E0432]: unresolved import taldro::health_probe`.

- [ ] **Step 3: The implementation**

Create `api/src/health_probe.rs`:

```rust
//! The `healthcheck` subcommand's two pieces, separated from the command so both can be tested.
//!
//! The runtime image is `gcr.io/distroless/cc-debian12`: no shell, no curl, no wget. A compose
//! `healthcheck:` there can only run the one binary in the image, so the binary grew a way to ask
//! its own listener whether it is ready. Nothing else uses this; the cluster uses the HTTP probes
//! in the chart, which reach the same route from outside.

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::time::Duration;

/// The URL a probe inside this container dials, derived from the same `TALDRO_BIND` the server
/// listened on — one value, so the two can never disagree about the port.
///
/// `0.0.0.0` and `[::]` are addresses to LISTEN on. Connecting to `0.0.0.0` reaches loopback on
/// Linux by accident of the stack, and connecting to `[::]` does not, so an unspecified address
/// becomes the loopback of its own family here.
pub fn probe_url(bind: SocketAddr) -> String {
    let addr = if bind.ip().is_unspecified() {
        match bind {
            SocketAddr::V4(_) => SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), bind.port()),
            SocketAddr::V6(_) => SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), bind.port()),
        }
    } else {
        bind
    };
    format!("http://{addr}/readyz")
}

/// `Ok` exactly when the URL answers 2xx inside `timeout`. Every other answer, and every transport
/// failure, is an error whose message names what happened: it is printed by the command, and
/// `docker inspect` keeps the last few outputs of a failing healthcheck.
pub async fn probe(url: &str, timeout: Duration) -> anyhow::Result<()> {
    let response = reqwest::Client::builder()
        .timeout(timeout)
        .build()?
        .get(url)
        .send()
        .await?;
    let status = response.status();
    if status.is_success() {
        Ok(())
    } else {
        anyhow::bail!("{url} answered {status}")
    }
}
```

Add to `api/src/lib.rs`, in the alphabetical run of `pub mod` declarations, between the modules that bracket it:

```rust
pub mod health_probe;
```

Add to `api/src/main.rs`, as the last variant of `enum Command`:

```rust
    /// Exit 0 when this container's own listener answers `/readyz`, non-zero otherwise.
    /// The image is distroless — no shell, no curl — so the binary is its own healthcheck.
    Healthcheck,
```

and to the `match` in `main`, as the last arm:

```rust
        Command::Healthcheck => healthcheck().await,
```

and as a new function beside `migrate()`:

```rust
/// `GET /readyz` against this container's own listener. The bind address comes from the same
/// `Config::from_env` the server used, so a deployment that moved the port moves this too.
///
/// Three seconds: `/readyz` gives its database check two (API spec section 7), and a probe that
/// waited longer than the compose `timeout` would be killed mid-request and report nothing useful.
async fn healthcheck() -> anyhow::Result<()> {
    let config = taldro::config::Config::from_env()?;
    taldro::health_probe::probe(
        &taldro::health_probe::probe_url(config.bind),
        std::time::Duration::from_secs(3),
    )
    .await
}
```

- [ ] **Step 4: Watch it pass**

```sh
git add api/src/health_probe.rs api/src/lib.rs api/src/main.rs && git commit -m "feat(api): a healthcheck subcommand for the distroless container" && git push
w0-build feat/container-healthchecks 'cd api && cargo test --test healthcheck; echo "EXIT=$?"'
```

Expected: `test result: ok. 3 passed; 0 failed` then `EXIT=0`.

- [ ] **Step 5: The mutation** — **MUST-RUN**

In `api/src/health_probe.rs`, replace `if status.is_success() {` with `if true {`. Run `w0-build <ref> 'cd api && cargo test --test healthcheck only_a_success_is_healthy; echo "EXIT=$?"'`. Expected: red, on `called Result::unwrap_err() on an Ok value` in `only_a_success_is_healthy`. Revert.

- [ ] **Step 6: Commit**

```sh
git add api/src/health_probe.rs api/src/lib.rs api/src/main.rs api/tests/healthcheck.rs
git commit -m "feat(api): a healthcheck subcommand for the distroless container"
git push
```

---

## Task 2: `taldro-ui healthcheck`, and PR 1

**Files:**
- Create: `ui/server/src/health_probe.rs`, `ui/server/tests/healthcheck.rs`
- Modify: `ui/server/src/lib.rs` (one `pub mod` line), `ui/server/src/main.rs` (one subcommand and one function)
- Branch: `feat/container-healthchecks` (continues)

**Interfaces:**
- Produces in `ui/server/src/health_probe.rs`:
  ```rust
  pub fn probe_url(bind: std::net::SocketAddr) -> String;
  pub async fn probe(url: &str, timeout: std::time::Duration) -> Result<(), String>;
  ```
  `Result<_, String>` rather than `anyhow`: `ui/server` has no `anyhow` and this plan adds no dependency.
- Produces in `ui/server/src/main.rs`: `Command::Healthcheck`, dispatched to `async fn healthcheck() -> ExitCode`.
- Consumes: `taldro_ui::config::Config::from_env` (for `bind`), `hyper` + `hyper-util` (already dependencies, already the proxy's client), `wiremock` (already a dev-dependency).

- [ ] **Step 1: The failing test**

Create `ui/server/tests/healthcheck.rs`:

```rust
//! The UI container's own healthcheck. `/healthz` here is static — the proxy holds no state and
//! talks to no database — so "healthy" means "this process is serving", which is exactly what
//! `depends_on: condition: service_healthy` needs to mean for the browser to find a page.

use std::net::SocketAddr;
use std::time::Duration;

use taldro_ui::health_probe::{probe, probe_url};
use wiremock::matchers::{method, path};
use wiremock::{Mock, MockServer, ResponseTemplate};

/// Mutation: return `format!("http://{bind}/healthz")` unchanged -> the first assertion reads
/// `http://0.0.0.0:8080/healthz` and fails.
#[test]
fn the_probe_url_dials_loopback_when_the_server_listens_on_everything() {
    let v4: SocketAddr = "0.0.0.0:8080".parse().expect("valid");
    assert_eq!(probe_url(v4), "http://127.0.0.1:8080/healthz");
    let v6: SocketAddr = "[::]:8080".parse().expect("valid");
    assert_eq!(probe_url(v6), "http://[::1]:8080/healthz");
    let one: SocketAddr = "127.0.0.1:9999".parse().expect("valid");
    assert_eq!(probe_url(one), "http://127.0.0.1:9999/healthz");
}

#[tokio::test]
async fn only_a_success_is_healthy() {
    let ok = MockServer::start().await;
    Mock::given(method("GET"))
        .and(path("/healthz"))
        .respond_with(ResponseTemplate::new(200))
        .mount(&ok)
        .await;
    assert!(
        probe(&format!("{}/healthz", ok.uri()), Duration::from_secs(3)).await.is_ok(),
        "a 200 is healthy"
    );

    let broken = MockServer::start().await;
    Mock::given(method("GET"))
        .and(path("/healthz"))
        .respond_with(ResponseTemplate::new(500))
        .mount(&broken)
        .await;
    let err = probe(&format!("{}/healthz", broken.uri()), Duration::from_secs(3))
        .await
        .unwrap_err();
    assert!(err.contains("500"), "a 500 is not healthy, and the message says so: {err}");
}

/// The first seconds of every `docker compose up`, and every second after a crash.
#[tokio::test]
async fn a_closed_port_is_not_healthy() {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.expect("bind");
    let addr = listener.local_addr().expect("addr");
    drop(listener);
    assert!(probe(&format!("http://{addr}/healthz"), Duration::from_secs(3)).await.is_err());
}
```

- [ ] **Step 2: Watch it fail**

```sh
git add ui/server/tests/healthcheck.rs && git commit -m "test(ui): the container healthcheck, before it exists" && git push
w0-build feat/container-healthchecks 'cd ui/server && cargo test --test healthcheck; echo "EXIT=$?"'
```

Expected: the build fails with `error[E0432]: unresolved import taldro_ui::health_probe`.

- [ ] **Step 3: The implementation**

Create `ui/server/src/health_probe.rs`:

```rust
//! The `healthcheck` subcommand's two pieces. Same reason as the API's: the runtime image is
//! distroless, with no shell and no curl, so the binary asks its own listener.
//!
//! The client is the same `hyper-util` legacy client the proxy is built on, not a new dependency:
//! one HTTP/1 connection, one request, no pool that outlives the process.

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::time::Duration;

use http_body_util::BodyExt as _;
use hyper_util::client::legacy::Client;
use hyper_util::rt::TokioExecutor;

/// `0.0.0.0` and `[::]` are addresses to LISTEN on, not to connect to; an unspecified address
/// becomes the loopback of its own family. `/healthz` and not `/readyz`: this process has no
/// database and no upstream it owns, so serving is the whole of being ready.
pub fn probe_url(bind: SocketAddr) -> String {
    let addr = if bind.ip().is_unspecified() {
        match bind {
            SocketAddr::V4(_) => SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), bind.port()),
            SocketAddr::V6(_) => SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), bind.port()),
        }
    } else {
        bind
    };
    format!("http://{addr}/healthz")
}

/// `Ok` exactly when the URL answers 2xx inside `timeout`. The error is a sentence, because the
/// only reader is a human running `docker inspect` on a container stuck in `unhealthy`.
pub async fn probe(url: &str, timeout: Duration) -> Result<(), String> {
    let uri: hyper::Uri = url.parse().map_err(|e| format!("{url} is not a URI: {e}"))?;
    let client: Client<_, axum::body::Body> =
        Client::builder(TokioExecutor::new()).build_http();
    let response = tokio::time::timeout(timeout, client.get(uri))
        .await
        .map_err(|_| format!("{url} did not answer within {timeout:?}"))?
        .map_err(|e| format!("{url} could not be reached: {e}"))?;
    let status = response.status();
    // The body is drained rather than dropped: dropping a partially read response resets the
    // connection, and a reset in a healthcheck shows up in the server's logs as a client error
    // every few seconds for the life of the container.
    let _ = response.into_body().collect().await;
    if status.is_success() {
        Ok(())
    } else {
        Err(format!("{url} answered {status}"))
    }
}
```

Add to `ui/server/src/lib.rs`, beside the other `pub mod` declarations:

```rust
pub mod health_probe;
```

In `ui/server/src/main.rs`, add as the last variant of `enum Command`:

```rust
    /// Exit 0 when this container's own listener answers `/healthz`, non-zero otherwise.
    /// The image is distroless — no shell, no curl — so the binary is its own healthcheck.
    Healthcheck,
```

add the arm to the dispatch `match`:

```rust
        Command::Healthcheck => healthcheck().await,
```

and the function:

```rust
/// `GET /healthz` against this container's own listener, with the bind address read from the same
/// `Config::from_env` the server used.
async fn healthcheck() -> ExitCode {
    let cfg = match Config::from_env() {
        Ok(cfg) => cfg,
        Err(e) => {
            eprintln!("healthcheck: {e}");
            return ExitCode::FAILURE;
        }
    };
    match taldro_ui::health_probe::probe(
        &taldro_ui::health_probe::probe_url(cfg.bind),
        std::time::Duration::from_secs(3),
    )
    .await
    {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("healthcheck: {e}");
            ExitCode::FAILURE
        }
    }
}
```

- [ ] **Step 4: Watch it pass**

```sh
git add ui/server/src/health_probe.rs ui/server/src/lib.rs ui/server/src/main.rs && git commit -m "feat(ui): a healthcheck subcommand for the distroless container" && git push
w0-build feat/container-healthchecks 'cd ui/server && cargo test --test healthcheck; echo "EXIT=$?"'
```

Expected: `test result: ok. 3 passed; 0 failed` then `EXIT=0`.

- [ ] **Step 5: The mutation**

In `ui/server/src/health_probe.rs`, replace `if status.is_success() {` with `if true {`. Run `w0-build <ref> 'cd ui/server && cargo test --test healthcheck only_a_success_is_healthy; echo "EXIT=$?"'`. Expected: red, on `called Result::unwrap_err() on an Ok value`. Revert. (Not marked must-run: the API's identical rule in Task 1 is, and one run covers the pattern. List this one in the PR body as "not run".)

- [ ] **Step 6: The gate, formatting and the PR**

```sh
w0-fmt feat/container-healthchecks api/src/health_probe.rs api/src/main.rs api/src/lib.rs ui/server/src/health_probe.rs ui/server/src/main.rs ui/server/src/lib.rs api/tests/healthcheck.rs ui/server/tests/healthcheck.rs | git apply
git add api/src ui/server/src api/tests/healthcheck.rs ui/server/tests/healthcheck.rs
git commit -m "feat(ui): a healthcheck subcommand for the distroless container"
git push
w0-build feat/container-healthchecks 'cd api && cargo clippy --all-targets -- -D warnings && cargo fmt --check; echo "EXIT=$?"'
w0-build feat/container-healthchecks 'cd ui/server && cargo clippy --all-targets -- -D warnings && cargo fmt --check && cargo test; echo "EXIT=$?"'
```

Both must print `EXIT=0`. Neither binary's OpenAPI document changes (a subcommand is not a route), so `api/openapi.json` is untouched and `mise run api:openapi:check` stays green — confirm by running it: `w0-build <ref> 'mise run --skip-tools api:openapi:check; echo "EXIT=$?"'`.

Then:

```sh
gh pr create --title "feat(api): a healthcheck subcommand for both containers" --body "<body>"
gh pr diff <n> --name-only    # must list only api/src, api/tests, ui/server/src, ui/server/tests
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The PR body says: what the subcommands are for (a distroless image cannot be probed from outside a compose file), that the must-run mutation `is_success -> true` was applied and went red on `only_a_success_is_healthy`, and that the UI's identical mutation was not run.

---

## Task 3: `selfhost/compose.yml`, `selfhost/.env.example`, and the two tests that hold them

**Files:**
- Create: `selfhost/compose.yml`, `selfhost/.env.example`, `api/tests/selfhost_config.rs`, `ui/server/tests/selfhost_config.rs`
- Branch: `feat/selfhost-compose` (start it here: `git switch main && git pull && git switch -c feat/selfhost-compose`)

**Interfaces:**
- Produces `selfhost/compose.yml`: compose project `taldro`, services `postgres`, `api`, `ui`; host ports `${TALDRO_UI_PORT:-8080}` and `${TALDRO_API_PORT:-8081}`; volume `pgdata`. Profiles are added in Task 5, not here.
- Produces `selfhost/.env.example`: every variable the file interpolates, with `POSTGRES_PASSWORD=` and `TALDRO_UI_COOKIE_KEY=` empty.
- Produces in both test files: `fn environment_of(service: &str) -> BTreeMap<String, String>` and `fn substitute(raw: &str, env: &BTreeMap<String, String>) -> Result<String, String>`, duplicated on purpose — the two crates share no code and must not start to.

- [ ] **Step 1: The failing test (the API half)**

Create `api/tests/selfhost_config.rs`:

```rust
//! `selfhost/compose.yml`, read by the parser that will actually read it.
//!
//! The file is what a stranger runs; the only way it can fail is at startup, in a container with
//! no shell, behind a `docker compose up` that says `dependency failed to start`. Two of these
//! tests exist so that never happens: one proves the two secrets have no committed value, and one
//! builds the exact environment compose would hand the API container when `.env` carries nothing
//! but those two secrets, and boots `Config::from_lookup` on it.
//!
//! The second is not theatre. Ten of the variables this file sets are parsed or matched
//! exhaustively and an EMPTY value is a startup failure, not a default: `TALDRO_AI_ACCESS`,
//! `TALDRO_REGISTRATION`, `TALDRO_LOG_FORMAT`, `TALDRO_SMTP_TLS` and `TALDRO_SMTP_PORT` among
//! them. Writing `${TALDRO_AI_ACCESS:-}` instead of `${TALDRO_AI_ACCESS:-all}` is a one-character
//! mistake that no YAML linter sees and that stops every fresh install dead.
//!
//! Neither test needs a database, Docker or a network — they read two files and call one function.

use std::collections::BTreeMap;
use std::path::PathBuf;

use taldro::config::{Config, Registration};

fn repo_file(relative: &str) -> String {
    let path: PathBuf = [env!("CARGO_MANIFEST_DIR"), "..", relative].iter().collect();
    std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("reading {}: {e}", path.display()))
}

/// The `environment:` mapping of one service, with compose's interpolation left intact.
///
/// A hand-written reader rather than a YAML crate: the api crate has no YAML dependency, this
/// plan adds none, and the shape being read is two-space indentation in a file this repository
/// writes. `api/tests/ci_database.rs` reads `.github/workflows/ci.yml` the same way and for the
/// same reason.
fn environment_of(service: &str) -> BTreeMap<String, String> {
    let yaml = repo_file("selfhost/compose.yml");
    let mut out = BTreeMap::new();
    let (mut in_service, mut in_env) = (false, false);
    for line in yaml.lines() {
        // Indent 2, ending in a colon: a service name.
        if line.starts_with("  ") && !line.starts_with("   ") && line.trim_end().ends_with(':') {
            in_service = line.trim().trim_end_matches(':') == service;
            in_env = false;
            continue;
        }
        if !in_service {
            continue;
        }
        // Indent 4: one of the service's own keys.
        if line.starts_with("    ") && !line.starts_with("     ") {
            in_env = line.trim() == "environment:";
            continue;
        }
        // Indent 6 under `environment:`: one variable.
        if in_env && line.starts_with("      ") && !line.starts_with("       ") {
            if let Some((key, value)) = line.trim().split_once(':') {
                out.insert(key.trim().to_owned(), value.trim().trim_matches('"').to_owned());
            }
        }
    }
    assert!(
        !out.is_empty(),
        "selfhost/compose.yml has no environment block for the `{service}` service"
    );
    out
}

/// Whether one service declares a key at all, at indent 4 — used to prove the database publishes
/// no `ports:`.
fn service_has_key(service: &str, key: &str) -> bool {
    let yaml = repo_file("selfhost/compose.yml");
    let mut in_service = false;
    for line in yaml.lines() {
        if line.starts_with("  ") && !line.starts_with("   ") && line.trim_end().ends_with(':') {
            in_service = line.trim().trim_end_matches(':') == service;
            continue;
        }
        if in_service && line.starts_with("    ") && !line.starts_with("     ") && line.trim() == key
        {
            return true;
        }
    }
    false
}

/// What compose substitutes into one value. The three forms this file uses: `${VAR}` (empty when
/// unset), `${VAR:-default}` (the default when unset OR empty) and `${VAR:?message}` (compose
/// refuses to start when unset or empty, so this is an `Err`).
fn substitute(raw: &str, env: &BTreeMap<String, String>) -> Result<String, String> {
    let mut out = String::new();
    let mut rest = raw;
    while let Some(start) = rest.find("${") {
        out.push_str(&rest[..start]);
        let close = rest[start..]
            .find('}')
            .ok_or_else(|| format!("unterminated interpolation in {raw:?}"))?;
        let inner = &rest[start + 2..start + close];
        rest = &rest[start + close + 1..];
        let set = |name: &str| env.get(name).filter(|v| !v.is_empty()).cloned();
        if let Some((name, default)) = inner.split_once(":-") {
            out.push_str(&set(name).unwrap_or_else(|| default.to_owned()));
        } else if let Some((name, message)) = inner.split_once(":?") {
            match set(name) {
                Some(v) => out.push_str(&v),
                None => return Err(format!("{name} is required: {message}")),
            }
        } else {
            out.push_str(&set(inner).unwrap_or_default());
        }
    }
    out.push_str(rest);
    Ok(out)
}

/// An `.env` with the two secrets and nothing else — what `./setup.sh` writes and what most
/// people will run forever.
fn minimal_env() -> BTreeMap<String, String> {
    BTreeMap::from([
        ("POSTGRES_PASSWORD".to_owned(), "not-a-real-password".to_owned()),
        // 86 base64 characters plus `==` decode to exactly 64 bytes, which is what the proxy
        // requires. Not a key: every character is the same.
        ("TALDRO_UI_COOKIE_KEY".to_owned(), format!("{}==", "A".repeat(86))),
        ("TALDRO_IMAGE_TAG".to_owned(), "local".to_owned()),
    ])
}

/// MUST-RUN mutation: give `POSTGRES_PASSWORD` a value in `selfhost/.env.example` (say
/// `POSTGRES_PASSWORD=taldro`) -> the first assertion fails with "selfhost/.env.example gives
/// POSTGRES_PASSWORD a value".
///
/// A shipped default for either of these is not a convenience, it is a key every installation in
/// the world shares: the AEAD cookie key unseals any session on any instance that kept it, and the
/// database password opens the database. Both are generated per install by `./setup.sh`, and this
/// test is what stops one being pasted back in "so the example works out of the box".
#[test]
fn neither_secret_has_a_value_in_a_committed_file() {
    let example = repo_file("selfhost/.env.example");
    for secret in ["POSTGRES_PASSWORD", "TALDRO_UI_COOKIE_KEY"] {
        let assignment = format!("{secret}=");
        let lines: Vec<&str> = example
            .lines()
            .map(str::trim)
            .filter(|l| l.starts_with(&assignment))
            .collect();
        assert_eq!(
            lines.len(),
            1,
            "selfhost/.env.example must assign {secret} exactly once, found {lines:?}"
        );
        assert_eq!(
            lines[0], assignment,
            "selfhost/.env.example gives {secret} a value; it must be empty and generated by ./setup.sh"
        );
    }

    // In the compose file each is reachable only through `${NAME:?…}`: a `:-` default there would
    // be the same shipped secret by another route, and a bare `${NAME}` would start the stack with
    // an empty password rather than refusing.
    let compose = repo_file("selfhost/compose.yml");
    for secret in ["POSTGRES_PASSWORD", "TALDRO_UI_COOKIE_KEY"] {
        for (n, line) in compose.lines().enumerate() {
            let Some(at) = line.find(&format!("${{{secret}")) else {
                continue;
            };
            assert!(
                line[at..].starts_with(&format!("${{{secret}:?")),
                "selfhost/compose.yml line {} reads {secret} without `:?`: {line}",
                n + 1
            );
        }
    }
}

/// MUST-RUN mutation: in `selfhost/compose.yml`, change `TALDRO_AI_ACCESS: ${TALDRO_AI_ACCESS:-all}`
/// to `TALDRO_AI_ACCESS: ${TALDRO_AI_ACCESS:-}` -> this test fails with
/// "the API refuses the environment selfhost/compose.yml would give it: TALDRO_AI_ACCESS is
/// invalid: expected all or taste, got ".
///
/// This is the whole promise, as a unit test: the file a stranger copies must boot with nothing in
/// `.env` but the two generated secrets.
#[test]
fn an_env_file_with_only_the_two_secrets_still_starts_the_api() {
    let env = minimal_env();
    let mut container = BTreeMap::new();
    for (key, raw) in environment_of("api") {
        let value = substitute(&raw, &env)
            .unwrap_or_else(|e| panic!("selfhost/compose.yml cannot set {key}: {e}"));
        container.insert(key, value);
    }
    let config = Config::from_lookup(|k| container.get(k).cloned()).unwrap_or_else(|e| {
        panic!("the API refuses the environment selfhost/compose.yml would give it: {e}")
    });

    // The defaults a self-hosted instance ships with, asserted rather than assumed.
    assert_eq!(
        config.registration,
        Registration::Invite,
        "after the first account, nobody registers without a code"
    );
    assert!(config.mail.is_none(), "mail is off until TALDRO_SMTP_HOST is set");
    assert!(config.ai.is_none(), "AI is off until TALDRO_AI_PROVIDER is set");
    assert!(
        config.database_url.contains("not-a-real-password"),
        "the API dials the database with the generated password, not a literal one"
    );
    assert_eq!(config.bind.port(), 8080, "the container always listens on 8080 inside itself");
}

/// The same environment with every optional variable explicitly set, which is what an `.env`
/// edited by hand looks like. Mail on requires a public URL, and the compose file must carry one
/// to that container or the API refuses to start with `TALDRO_PUBLIC_UI_URL is required`.
#[test]
fn turning_mail_on_needs_nothing_the_compose_file_does_not_already_pass() {
    let mut env = minimal_env();
    env.insert("TALDRO_SMTP_HOST".to_owned(), "smtp.example.net".to_owned());
    env.insert("TALDRO_SMTP_FROM".to_owned(), "taldro <taldro@example.net>".to_owned());
    let mut container = BTreeMap::new();
    for (key, raw) in environment_of("api") {
        container.insert(key.clone(), substitute(&raw, &env).unwrap_or_else(|e| panic!("{key}: {e}")));
    }
    let config = Config::from_lookup(|k| container.get(k).cloned())
        .expect("mail on, with only the host and the sender set in .env");
    let mail = config.mail.expect("TALDRO_SMTP_HOST is set, so mail is on");
    assert_eq!(mail.smtp_port, 587, "the default port reaches the container as a number, not as \"\"");
    assert!(
        mail.public_ui_url.starts_with("http"),
        "every link in every mail has a base, and it is the one the browser uses: {}",
        mail.public_ui_url
    );
}

/// One variable, two readers. The single most common way a self-hosted install fails is an origin
/// that does not match the address bar: every mutating request then answers 403 "request origin
/// not allowed" and the sign-in page simply refuses. There is one place to set it, so the API's
/// mail links and the proxy's CSRF check cannot drift apart.
///
/// Mutation: set `TALDRO_UI_PUBLIC_ORIGIN` from its own variable -> the second assertion fails.
#[test]
fn the_api_and_the_proxy_read_one_public_url() {
    let api = environment_of("api");
    let ui = environment_of("ui");
    assert!(
        api["TALDRO_PUBLIC_UI_URL"].contains("${TALDRO_PUBLIC_URL"),
        "the API's link base is TALDRO_PUBLIC_URL, got {}",
        api["TALDRO_PUBLIC_UI_URL"]
    );
    assert!(
        ui["TALDRO_UI_PUBLIC_ORIGIN"].contains("${TALDRO_PUBLIC_URL"),
        "the proxy's Origin check is TALDRO_PUBLIC_URL, got {}",
        ui["TALDRO_UI_PUBLIC_ORIGIN"]
    );
    assert_eq!(
        api["TALDRO_PUBLIC_UI_URL"], ui["TALDRO_UI_PUBLIC_ORIGIN"],
        "the two must interpolate identically, defaults included"
    );
}

/// Mutation: drop the `@sha256:` from the Postgres image -> the first assertion fails.
#[test]
fn every_image_is_pinned_and_none_is_latest_or_bitnami() {
    let compose = repo_file("selfhost/compose.yml");
    let images: Vec<&str> = compose
        .lines()
        .filter_map(|l| l.trim().strip_prefix("image: "))
        .collect();
    assert!(images.len() >= 3, "expected at least postgres, api and ui, got {images:?}");
    for image in images {
        if image.starts_with("ghcr.io/schaurian/taldro-") {
            assert!(
                image.contains("${TALDRO_IMAGE_TAG"),
                "the taldro images carry the one tag variable, got {image}"
            );
            continue;
        }
        assert!(image.contains("@sha256:"), "{image} is not pinned to a digest");
        assert!(!image.contains(":latest"), "{image} floats on :latest");
        assert!(!image.contains("bitnami"), "{image} is a bitnami image");
    }
}

/// A database on a published port is how a self-hosted anything is found and emptied. Nothing
/// outside this file talks to it.
///
/// Mutation: add a `ports:` block to the postgres service -> this fails.
#[test]
fn the_database_publishes_no_port() {
    assert!(
        !service_has_key("postgres", "ports:"),
        "selfhost/compose.yml publishes the database; it must stay on the compose network"
    );
    assert!(service_has_key("api", "ports:"), "the app reaches the API directly, so it is published");
    assert!(service_has_key("ui", "ports:"), "the browser reaches the proxy, so it is published");
}
```

- [ ] **Step 2: Watch it fail**

```sh
git add api/tests/selfhost_config.rs && git commit -m "test(api): selfhost/compose.yml, before it exists" && git push -u origin feat/selfhost-compose
w0-build feat/selfhost-compose 'cd api && cargo test --test selfhost_config; echo "EXIT=$?"'
```

Expected: every test panics on `reading …/selfhost/compose.yml: No such file or directory`, and `EXIT=101`.

- [ ] **Step 3: The implementation — the compose file**

Create `selfhost/compose.yml`:

```yaml
# taldro, self-hosted: the API, the web UI and their database, from one file.
#
# Start here: the "Run taldro yourself" section of ../README.md. Everything this file needs is in
# the `.env` beside it, which `./setup.sh` writes once with two secrets generated on your machine.
#
#   docker compose up -d --wait      start it, and wait until every container reports healthy
#   docker compose ps                what is running, and whether it is healthy
#   docker compose logs -f api       why it is not
#   docker compose down              stop it, keeping the data
#   docker compose down -v           stop it and DELETE the database volume
#
# Two optional profiles, neither on by default:
#   --profile tls   Caddy in front, fetching certificates for TALDRO_UI_HOST and TALDRO_API_HOST.
#                   The supported way to reach this from a phone that is not on your network.
#   --profile ai    Ollama beside the API, so photo drafts run on your own hardware and no image
#                   leaves your machine.
#
# Its own project name. Without it the project is the directory name, `selfhost`, and a second
# checkout would silently share this one's containers and volume.
name: taldro

services:
  postgres:
    image: postgres:18-alpine@sha256:d3e1620b530c944afa6e887d22eb899824da68e19c52024bf98f5220c88a65b2
    restart: unless-stopped
    environment:
      POSTGRES_USER: taldro
      POSTGRES_DB: taldro
      # `${VAR:?message}` is how a secret can be absent from a committed file and still impossible
      # to forget: compose refuses to start and prints the message.
      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD:?run ./setup.sh first - it writes .env with a generated password}
    # No `ports:`, deliberately. Nothing outside this file talks to the database, and a Postgres
    # reachable from the network is how a self-hosted anything is found and emptied.
    volumes:
      - pgdata:/var/lib/postgresql
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U taldro -d taldro"]
      interval: 5s
      timeout: 5s
      retries: 30

  api:
    image: ghcr.io/schaurian/taldro-api:${TALDRO_IMAGE_TAG:?set TALDRO_IMAGE_TAG in .env - `local` builds from this checkout}
    # Present so `local` works: compose builds an image it cannot find, and `docker compose pull`
    # on a release tag fetches it instead and never reaches this.
    build:
      context: ..
      dockerfile: deploy/Dockerfile
    restart: unless-stopped
    environment:
      DATABASE_URL: postgres://taldro:${POSTGRES_PASSWORD:?run ./setup.sh first}@postgres:5432/taldro
      TALDRO_BIND: 0.0.0.0:8080
      TALDRO_LOG_FORMAT: ${TALDRO_LOG_FORMAT:-json}
      RUST_LOG: ${RUST_LOG:-info}
      # The first account on an empty instance is always allowed, in both modes; everybody after
      # it needs a code. See ../docs/self-hosting.md, "Who may make an account".
      TALDRO_REGISTRATION: ${TALDRO_REGISTRATION:-invite}
      # One variable, two readers: the base of every link in a mail and of every printed label's
      # QR here, and the proxy's Origin check below. They cannot drift apart.
      TALDRO_PUBLIC_UI_URL: ${TALDRO_PUBLIC_URL:-http://localhost:8080}
      # Mail is off until a host is set, which is the API's own rule. Empty reaches the API as
      # "absent" for all five of these.
      TALDRO_SMTP_HOST: ${TALDRO_SMTP_HOST:-}
      TALDRO_SMTP_FROM: ${TALDRO_SMTP_FROM:-}
      TALDRO_SMTP_USER: ${TALDRO_SMTP_USER:-}
      TALDRO_SMTP_PASSWORD: ${TALDRO_SMTP_PASSWORD:-}
      # These two are NOT in that group: both are parsed, and an empty value is a startup failure
      # rather than a default. api/tests/selfhost_config.rs is what keeps the defaults here.
      TALDRO_SMTP_PORT: ${TALDRO_SMTP_PORT:-587}
      TALDRO_SMTP_TLS: ${TALDRO_SMTP_TLS:-starttls}
      # AI is off until a provider is set. With `--profile ai` these come from .env and point at
      # the Ollama beside this container.
      TALDRO_AI_PROVIDER: ${TALDRO_AI_PROVIDER:-}
      TALDRO_AI_ENDPOINT: ${TALDRO_AI_ENDPOINT:-}
      TALDRO_AI_MODEL: ${TALDRO_AI_MODEL:-}
      TALDRO_AI_API_KEY: ${TALDRO_AI_API_KEY:-}
      # Matched exhaustively: an empty value is refused at startup, so it carries a default.
      TALDRO_AI_ACCESS: ${TALDRO_AI_ACCESS:-all}
    ports:
      # The apps talk to this port. The browser does not - it talks to the UI below, which is the
      # only thing that holds a session.
      - "${TALDRO_BIND_ADDR:-0.0.0.0}:${TALDRO_API_PORT:-8081}:8080"
    depends_on:
      postgres:
        condition: service_healthy
    healthcheck:
      # The image is distroless: no shell, no curl. The binary probes its own listener.
      test: ["CMD", "/usr/local/bin/taldro", "healthcheck"]
      interval: 5s
      timeout: 5s
      retries: 30
      # Migrations run before the listener opens, on a database that may be empty.
      start_period: 30s

  ui:
    image: ghcr.io/schaurian/taldro-ui:${TALDRO_IMAGE_TAG:?set TALDRO_IMAGE_TAG in .env - `local` builds from this checkout}
    build:
      context: ..
      dockerfile: deploy/Dockerfile.ui
    restart: unless-stopped
    environment:
      TALDRO_UI_BIND: 0.0.0.0:8080
      TALDRO_UI_API_URL: http://api:8080
      # The exact origin your browser shows, scheme, host and port. Every mutating request whose
      # Origin is not this string is answered 403 - which is what a mistake here looks like.
      TALDRO_UI_PUBLIC_ORIGIN: ${TALDRO_PUBLIC_URL:-http://localhost:8080}
      TALDRO_UI_COOKIE_KEY: ${TALDRO_UI_COOKIE_KEY:?run ./setup.sh first - it writes .env with a generated key}
      TALDRO_UI_COOKIE_TTL_DAYS: ${TALDRO_UI_COOKIE_TTL_DAYS:-30}
      TALDRO_UI_LOG_FORMAT: ${TALDRO_LOG_FORMAT:-json}
      RUST_LOG: ${RUST_LOG:-info}
    ports:
      - "${TALDRO_BIND_ADDR:-0.0.0.0}:${TALDRO_UI_PORT:-8080}:8080"
    depends_on:
      api:
        condition: service_healthy
    healthcheck:
      test: ["CMD", "/usr/local/bin/taldro-ui", "healthcheck"]
      interval: 5s
      timeout: 5s
      retries: 30
      start_period: 5s

volumes:
  pgdata:
```

- [ ] **Step 4: The implementation — the settings file**

Create `selfhost/.env.example`:

```sh
# taldro, self-hosted. Copy this to `.env` and fill the two secrets in, or run `./setup.sh`, which
# writes `.env` for you with both generated on this machine. Nothing here is sent anywhere.

# ---------------------------------------------------------------- the two secrets
# No values here, on purpose: a committed default is a key every installation shares.
#   POSTGRES_PASSWORD     openssl rand -hex 24
#   TALDRO_UI_COOKIE_KEY  openssl rand -base64 64 | tr -d '\n'     (exactly 64 bytes, base64)
# Changing the cookie key signs every browser out; changing the database password after the first
# start also needs the password changed inside Postgres, so choose them once.
POSTGRES_PASSWORD=
TALDRO_UI_COOKIE_KEY=

# ---------------------------------------------------------------- which images
# `local` is what `docker compose build` tags, and what you want while the published images are
# private. A release, e.g. v0.9.0, uses the published image and `docker compose pull` fetches it.
TALDRO_IMAGE_TAG=local

# ---------------------------------------------------------------- where people reach it
# The EXACT address your browser shows: scheme, host and port, no trailing slash. The web UI
# compares it against every request and answers 403 if it does not match, and it is the base of
# the links in every mail and of every printed label's QR code.
TALDRO_PUBLIC_URL=http://localhost:8080
# The ports on this machine. The browser uses the first; the phone app uses the second.
TALDRO_UI_PORT=8080
TALDRO_API_PORT=8081
# Which address the two ports are published on. Leave it at 0.0.0.0 for a server on your network;
# with `--profile tls` set it to 127.0.0.1, so only Caddy is reachable from outside.
TALDRO_BIND_ADDR=0.0.0.0

# ---------------------------------------------------------------- who may make an account
# `invite`: everybody after the first person needs a code, which you make under Members. `open`:
# anyone who can reach this server can make an account and their own inventory.
TALDRO_REGISTRATION=invite

# ---------------------------------------------------------------- email (off by default)
# Until TALDRO_SMTP_HOST is set, taldro sends nothing: new accounts are confirmed on creation and
# THERE IS NO PASSWORD RESET. Set this up before you rely on the instance.
#TALDRO_SMTP_HOST=smtp.example.net
#TALDRO_SMTP_PORT=587
#TALDRO_SMTP_TLS=starttls
#TALDRO_SMTP_FROM=taldro <taldro@example.net>
#TALDRO_SMTP_USER=
#TALDRO_SMTP_PASSWORD=

# ---------------------------------------------------------------- AI (off by default)
# Your own model, with `docker compose --profile ai up -d --wait`. See ../docs/self-hosting.md.
#TALDRO_AI_PROVIDER=openai-compatible
#TALDRO_AI_ENDPOINT=http://ollama:11434/v1/chat/completions
#TALDRO_AI_MODEL=
# A hosted provider instead: TALDRO_AI_PROVIDER=anthropic and TALDRO_AI_API_KEY=<your key>.
#TALDRO_AI_API_KEY=

# ---------------------------------------------------------------- TLS (--profile tls)
# Two names pointing at this machine, and an address for the certificate authority to warn.
#TALDRO_UI_HOST=taldro.example.com
#TALDRO_API_HOST=api.taldro.example.com
#TALDRO_ACME_EMAIL=you@example.com

# ---------------------------------------------------------------- noise
TALDRO_LOG_FORMAT=json
RUST_LOG=info
```

- [ ] **Step 5: Watch it pass**

```sh
git add selfhost/compose.yml selfhost/.env.example && git commit -m "feat(selfhost): one compose file and one settings file" && git push
w0-build feat/selfhost-compose 'cd api && cargo test --test selfhost_config; echo "EXIT=$?"'
```

Expected: `test result: ok. 6 passed; 0 failed` then `EXIT=0`.

- [ ] **Step 6: The UI half**

Create `ui/server/tests/selfhost_config.rs` — the same two helpers (copied, not shared: the two crates have no common dependency and must not gain one), reading the same file, feeding `taldro_ui::config::Config::from_source`:

```rust
//! The `ui` service of `selfhost/compose.yml`, read by the parser that will actually read it.
//! The API's half lives in `api/tests/selfhost_config.rs`; the two crates share no code, so the
//! twenty lines of reader below are duplicated rather than extracted into a third crate.

use std::collections::BTreeMap;
use std::path::PathBuf;

use taldro_ui::config::Config;

fn repo_file(relative: &str) -> String {
    let path: PathBuf = [env!("CARGO_MANIFEST_DIR"), "..", "..", relative].iter().collect();
    std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("reading {}: {e}", path.display()))
}

fn environment_of(service: &str) -> BTreeMap<String, String> {
    let yaml = repo_file("selfhost/compose.yml");
    let mut out = BTreeMap::new();
    let (mut in_service, mut in_env) = (false, false);
    for line in yaml.lines() {
        if line.starts_with("  ") && !line.starts_with("   ") && line.trim_end().ends_with(':') {
            in_service = line.trim().trim_end_matches(':') == service;
            in_env = false;
            continue;
        }
        if !in_service {
            continue;
        }
        if line.starts_with("    ") && !line.starts_with("     ") {
            in_env = line.trim() == "environment:";
            continue;
        }
        if in_env && line.starts_with("      ") && !line.starts_with("       ") {
            if let Some((key, value)) = line.trim().split_once(':') {
                out.insert(key.trim().to_owned(), value.trim().trim_matches('"').to_owned());
            }
        }
    }
    assert!(!out.is_empty(), "selfhost/compose.yml has no environment block for `{service}`");
    out
}

fn substitute(raw: &str, env: &BTreeMap<String, String>) -> Result<String, String> {
    let mut out = String::new();
    let mut rest = raw;
    while let Some(start) = rest.find("${") {
        out.push_str(&rest[..start]);
        let close = rest[start..]
            .find('}')
            .ok_or_else(|| format!("unterminated interpolation in {raw:?}"))?;
        let inner = &rest[start + 2..start + close];
        rest = &rest[start + close + 1..];
        let set = |name: &str| env.get(name).filter(|v| !v.is_empty()).cloned();
        if let Some((name, default)) = inner.split_once(":-") {
            out.push_str(&set(name).unwrap_or_else(|| default.to_owned()));
        } else if let Some((name, message)) = inner.split_once(":?") {
            match set(name) {
                Some(v) => out.push_str(&v),
                None => return Err(format!("{name} is required: {message}")),
            }
        } else {
            out.push_str(&set(inner).unwrap_or_default());
        }
    }
    out.push_str(rest);
    Ok(out)
}

/// The proxy's half of the promise: the file a stranger copies must boot this container with
/// nothing in `.env` but the two generated secrets.
///
/// Mutation: change `TALDRO_UI_COOKIE_TTL_DAYS: ${TALDRO_UI_COOKIE_TTL_DAYS:-30}` to
/// `${TALDRO_UI_COOKIE_TTL_DAYS:-}` -> this fails with "the proxy refuses the environment
/// selfhost/compose.yml would give it: TALDRO_UI_COOKIE_TTL_DAYS is invalid".
#[test]
fn an_env_file_with_only_the_two_secrets_still_starts_the_proxy() {
    let env = BTreeMap::from([
        ("POSTGRES_PASSWORD".to_owned(), "not-a-real-password".to_owned()),
        ("TALDRO_UI_COOKIE_KEY".to_owned(), format!("{}==", "A".repeat(86))),
        ("TALDRO_IMAGE_TAG".to_owned(), "local".to_owned()),
    ]);
    let mut container = BTreeMap::new();
    for (key, raw) in environment_of("ui") {
        let value = substitute(&raw, &env)
            .unwrap_or_else(|e| panic!("selfhost/compose.yml cannot set {key}: {e}"));
        container.insert(key, value);
    }
    let config = Config::from_source(|k| container.get(k).cloned()).unwrap_or_else(|e| {
        panic!("the proxy refuses the environment selfhost/compose.yml would give it: {e}")
    });

    assert_eq!(
        config.api_url, "http://api:8080",
        "the proxy reaches the API over the compose network, never over a published port"
    );
    assert_eq!(
        config.public_origin, "http://localhost:8080",
        "the default install is reached at http://localhost:8080 and nowhere else"
    );
    assert_eq!(config.cookie_key.len(), 64, "the AEAD key is exactly 64 bytes");
    assert_eq!(config.cookie_ttl_days, 30);
    assert!(
        config.apple_app_id.is_none(),
        "a self-hosted instance serves no apple-app-site-association: no iPhone should be taught \
         that a domain with no app has one"
    );
}

/// The proxy refuses a public origin that carries a path, and a self-hoster who types one would
/// otherwise get a container that will not start with no clue why. The compose file passes
/// TALDRO_PUBLIC_URL through verbatim, so the refusal has to be the one the README describes.
#[test]
fn a_public_url_with_a_path_is_refused_by_name() {
    let env = BTreeMap::from([
        ("TALDRO_UI_COOKIE_KEY".to_owned(), format!("{}==", "A".repeat(86))),
        ("TALDRO_PUBLIC_URL".to_owned(), "https://example.com/taldro".to_owned()),
    ]);
    let mut container = BTreeMap::new();
    for (key, raw) in environment_of("ui") {
        container.insert(key.clone(), substitute(&raw, &env).unwrap_or_else(|e| panic!("{key}: {e}")));
    }
    let err = Config::from_source(|k| container.get(k).cloned())
        .expect_err("an origin with a path is not an origin");
    assert!(
        format!("{err}").contains("TALDRO_UI_PUBLIC_ORIGIN"),
        "the refusal names the variable a reader can fix: {err}"
    );
}
```

Run it:

```sh
git add ui/server/tests/selfhost_config.rs && git commit -m "test(ui): the proxy's half of selfhost/compose.yml" && git push
w0-build feat/selfhost-compose 'cd ui/server && cargo test --test selfhost_config; echo "EXIT=$?"'
```

Expected: `test result: ok. 2 passed; 0 failed` then `EXIT=0`.

- [ ] **Step 7: The mutations** — two of them, both **MUST-RUN**

Batch both into one build-host call:

```sh
w0-build feat/selfhost-compose '
  set -x
  sed -i "s|^POSTGRES_PASSWORD=$|POSTGRES_PASSWORD=taldro|" selfhost/.env.example
  (cd api && cargo test --test selfhost_config neither_secret_has_a_value); echo "M1_EXIT=$?"
  git checkout selfhost/.env.example
  sed -i "s|TALDRO_AI_ACCESS:-all|TALDRO_AI_ACCESS:-|" selfhost/compose.yml
  (cd api && cargo test --test selfhost_config an_env_file_with_only); echo "M2_EXIT=$?"
  git checkout selfhost/compose.yml
'
```

Expected: `M1_EXIT=101` with `selfhost/.env.example gives POSTGRES_PASSWORD a value`, and `M2_EXIT=101` with `the API refuses the environment selfhost/compose.yml would give it: TALDRO_AI_ACCESS is invalid: expected all or taste, got `.

- [ ] **Step 8: Commit**

```sh
w0-fmt feat/selfhost-compose api/tests/selfhost_config.rs ui/server/tests/selfhost_config.rs | git apply
git add selfhost/compose.yml selfhost/.env.example api/tests/selfhost_config.rs ui/server/tests/selfhost_config.rs
git commit -m "feat(selfhost): one compose file and one settings file"
git push
```

---

## Task 4: `selfhost/setup.sh` — the one command that makes the secrets

**Files:**
- Create: `selfhost/setup.sh` (mode 755), `selfhost/tests.sh` (mode 755)
- Branch: `feat/selfhost-compose` (continues)

**Interfaces:**
- `selfhost/setup.sh` takes no arguments, writes `./.env` beside itself, and refuses if one exists.
- `selfhost/tests.sh` takes no arguments, needs no Docker, and exits non-zero on the first failure.

- [ ] **Step 1: The failing test**

Create `selfhost/tests.sh`:

```bash
#!/usr/bin/env bash
# What ./setup.sh has to be true about. No Docker, no network: it copies the script and the example
# into a scratch directory and runs it there, so a failure here is about the script and nothing else.
set -euo pipefail
cd "$(dirname "$0")"

scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
cp setup.sh .env.example "$scratch/"

fail() { echo "selfhost/tests.sh: $1" >&2; exit 1; }

# 1. A first run writes a usable .env.
(cd "$scratch" && ./setup.sh > setup.out)
[ -f "$scratch/.env" ] || fail "setup.sh did not write .env"

password=$(grep '^POSTGRES_PASSWORD=' "$scratch/.env" | cut -d= -f2-)
[ "${#password}" -ge 24 ] || fail "the generated database password is ${#password} characters"

key=$(grep '^TALDRO_UI_COOKIE_KEY=' "$scratch/.env" | cut -d= -f2-)
# 64 bytes, standard base64: 88 characters, and the proxy refuses anything else at startup.
[ "${#key}" -eq 88 ] || fail "the generated cookie key is ${#key} characters, not 88"
printf '%s' "$key" | base64 -d 2>/dev/null | wc -c | grep -qx '64' \
  || fail "the generated cookie key does not decode to 64 bytes"

# 2. Two runs never produce the same secrets. A script that seeded from the clock, the hostname or
#    the PID would pass everything above and give every installation in the world the same key.
mkdir -p "$scratch/second"
cp setup.sh .env.example "$scratch/second/"
(cd "$scratch/second" && ./setup.sh > /dev/null)
second_key=$(grep '^TALDRO_UI_COOKIE_KEY=' "$scratch/second/.env" | cut -d= -f2-)
[ "$key" != "$second_key" ] || fail "two runs of setup.sh produced the same cookie key"

# 3. A second run over an existing .env refuses and changes nothing. Rewriting it would change the
#    database password of a database that already has the old one, and sign every browser out.
before=$(cat "$scratch/.env")
if (cd "$scratch" && ./setup.sh > /dev/null 2>&1); then
  fail "setup.sh overwrote an existing .env"
fi
[ "$before" = "$(cat "$scratch/.env")" ] || fail "the refused run still modified .env"

# 4. Every other setting survives the copy: .env is .env.example with two values filled in, so a
#    variable added to the example is never silently dropped from a fresh install.
for var in TALDRO_IMAGE_TAG TALDRO_PUBLIC_URL TALDRO_UI_PORT TALDRO_API_PORT TALDRO_REGISTRATION; do
  grep -q "^$var=" "$scratch/.env" || fail ".env has no $var"
done

# 5. It tells the reader what to do next, naming the command and the address.
grep -q 'docker compose' "$scratch/setup.out" || fail "setup.sh does not say what to run next"

echo "selfhost/tests.sh: ok"
```

- [ ] **Step 2: Watch it fail**

```sh
chmod +x selfhost/tests.sh
git add selfhost/tests.sh && git commit -m "test(selfhost): what setup.sh has to be true about" && git push
w0-build feat/selfhost-compose 'selfhost/tests.sh; echo "EXIT=$?"'
```

Expected: `cp: cannot stat 'setup.sh': No such file or directory`, `EXIT=1`.

- [ ] **Step 3: The implementation**

Create `selfhost/setup.sh`:

```bash
#!/usr/bin/env bash
# Writes the `.env` beside this script: `.env.example` with the two secrets generated here, on this
# machine, from the system's own random source. Nothing is sent anywhere and nothing is fetched.
#
# Run it once. See ../README.md, "Run taldro yourself".
set -euo pipefail
cd "$(dirname "$0")"

command -v openssl >/dev/null || {
  echo "openssl is required but not on PATH." >&2
  echo "Either install it, or copy .env.example to .env and fill the two secrets in by hand -" >&2
  echo "the comments there say exactly what each one has to be." >&2
  exit 1
}

if [ -e .env ]; then
  cat >&2 <<'EOT'
There is already a .env here, and this script will not touch it.

Rewriting it would generate a new database password for a database that still has the old one, and
a new cookie key, which signs every browser out. If you really are starting over:

    docker compose down -v      # stops taldro and DELETES its data
    rm .env && ./setup.sh
EOT
  exit 1
fi

# 24 bytes as hex: no quoting worries in a URL, a YAML file or a shell.
password=$(openssl rand -hex 24)
# Exactly 64 bytes, standard base64 - what the web UI's AEAD key has to be, checked at startup.
cookie_key=$(openssl rand -base64 64 | tr -d '\n')

# The file holds two secrets; nobody but its owner needs to read it.
umask 077
sed \
  -e "s|^POSTGRES_PASSWORD=$|POSTGRES_PASSWORD=$password|" \
  -e "s|^TALDRO_UI_COOKIE_KEY=$|TALDRO_UI_COOKIE_KEY=$cookie_key|" \
  .env.example > .env

# Prove what was written rather than trusting the sed: an .env whose cookie key is empty produces a
# container that will not start, and the message it prints is not this one.
grep -q "^POSTGRES_PASSWORD=$password$" .env || { echo "writing .env failed" >&2; rm -f .env; exit 1; }
grep -q "^TALDRO_UI_COOKIE_KEY=$cookie_key$" .env || { echo "writing .env failed" >&2; rm -f .env; exit 1; }

cat <<'EOT'
Wrote .env, with a database password and a cookie key generated on this machine. Keep it: the
database cannot be opened without the first, and every signed-in browser is signed out by changing
the second. It is ignored by git.

Next, from this directory:

    docker compose build             # the first time only - about fifteen minutes
    docker compose up -d --wait      # start, and wait until everything reports healthy

Then open http://localhost:8080 and choose Register. Yours is the first account on this server, so
it needs no invite code.

Reaching it from a phone, or from another machine, needs a few more words: see the "Run taldro
yourself" section of ../README.md before you try.
EOT
```

- [ ] **Step 4: Watch it pass**

```sh
chmod +x selfhost/setup.sh
git add selfhost/setup.sh && git commit -m "feat(selfhost): setup.sh writes .env with both secrets generated locally" && git push
w0-build feat/selfhost-compose 'selfhost/tests.sh; echo "EXIT=$?"'
```

Expected: `selfhost/tests.sh: ok` then `EXIT=0`.

- [ ] **Step 5: `.env` is never committed**

Append to `.gitignore` (the repository root file), as its own line in the existing block of ignored environment files:

```gitignore
selfhost/.env
```

Confirm: `git check-ignore -v selfhost/.env` must name that line. Then, with a `.env` present locally, `git status --porcelain selfhost/` must print nothing.

- [ ] **Step 6: The mutation**

In `selfhost/setup.sh`, replace `openssl rand -base64 64 | tr -d '\n'` with `openssl rand -base64 48 | tr -d '\n'`. Run `w0-build <ref> 'selfhost/tests.sh; echo "EXIT=$?"'`. Expected: red, `the generated cookie key is 64 characters, not 88`. Revert. (Not marked must-run: the secret that must never be shipped is covered by Task 3's must-run; this one guards a length the proxy also checks at startup. Listed in the PR as "not run".)

- [ ] **Step 7: Commit**

```sh
git add selfhost/setup.sh selfhost/tests.sh .gitignore
git commit -m "feat(selfhost): setup.sh writes .env with both secrets generated locally"
git push
```

---

## Task 5: the two optional profiles — TLS with Caddy, and a local model with Ollama

**Files:**
- Create: `selfhost/Caddyfile`
- Modify: `selfhost/compose.yml` (two services and two volumes appended), `selfhost/.env.example` (already carries the commented variables from Task 3 — no change), `api/tests/selfhost_config.rs` (one new test)
- Branch: `feat/selfhost-compose` (continues)

**Interfaces:**
- `docker compose --profile tls up -d --wait` adds `caddy`, terminating TLS for `TALDRO_UI_HOST` and `TALDRO_API_HOST`.
- `docker compose --profile ai up -d --wait` adds `ollama` on the compose network, published nowhere.

**The rule that shapes both:** compose interpolates the **whole file**, including services whose profile is off. A `${TALDRO_UI_HOST:?…}` on the Caddy service would therefore abort a plain `docker compose up` for everyone who never wants TLS. Profile-only variables are written as a bare `${VAR}` — empty when unset — and the service that needs one fails loudly when its profile is actually on. Step 1 pins that rule.

- [ ] **Step 1: The failing test**

Append to `api/tests/selfhost_config.rs`:

```rust
/// Compose substitutes every variable in the file before it looks at profiles, so a `${VAR:?…}`
/// on a service nobody enabled stops `docker compose up` for everybody. Exactly three variables
/// may be required, and all three are needed by a service that is always on.
///
/// Mutation: write `${TALDRO_UI_HOST:?set a hostname}` on the Caddy service -> this fails with
/// "selfhost/compose.yml requires TALDRO_UI_HOST, which only the tls profile needs".
#[test]
fn only_the_three_always_needed_variables_are_required() {
    let compose = repo_file("selfhost/compose.yml");
    let allowed = ["POSTGRES_PASSWORD", "TALDRO_UI_COOKIE_KEY", "TALDRO_IMAGE_TAG"];
    for line in compose.lines() {
        let mut rest = line;
        while let Some(start) = rest.find("${") {
            let after = &rest[start + 2..];
            let end = after.find('}').unwrap_or(after.len());
            let inner = &after[..end];
            if let Some((name, _)) = inner.split_once(":?") {
                assert!(
                    allowed.contains(&name),
                    "selfhost/compose.yml requires {name}, which only a profile needs; use a bare \
                     ${{{name}}} so `docker compose up` still works without that profile"
                );
            }
            rest = &after[end.min(after.len())..];
        }
    }
}

/// Both profiles exist, are spelled as this plan and the README spell them, and neither is on by
/// default. A profile named `TLS` or `AI` would make every instruction in the README wrong.
#[test]
fn the_two_optional_profiles_are_named_tls_and_ai() {
    let compose = repo_file("selfhost/compose.yml");
    let profiles: Vec<&str> = compose
        .lines()
        .filter_map(|l| l.trim().strip_prefix("profiles: "))
        .collect();
    assert_eq!(profiles, vec!["[tls]", "[ai]"], "got {profiles:?}");
    for always_on in ["postgres", "api", "ui"] {
        assert!(
            !service_has_key(always_on, "profiles:"),
            "the {always_on} service is behind a profile; the three that make taldro work are not"
        );
    }
}

/// Ollama holds a model of several gigabytes. Without a named volume every `docker compose down`
/// throws it away and the next start downloads it again.
#[test]
fn the_model_and_the_certificates_survive_a_restart() {
    let compose = repo_file("selfhost/compose.yml");
    for volume in ["pgdata:", "ollama:", "caddy_data:"] {
        assert!(
            compose.lines().any(|l| l.trim() == volume),
            "selfhost/compose.yml declares no {volume} volume"
        );
    }
}
```

- [ ] **Step 2: Watch it fail**

```sh
git add api/tests/selfhost_config.rs && git commit -m "test(selfhost): the two profiles, before they exist" && git push
w0-build feat/selfhost-compose 'cd api && cargo test --test selfhost_config; echo "EXIT=$?"'
```

Expected: `the_two_optional_profiles_are_named_tls_and_ai` fails with `assertion failed: left == right, left: [], right: ["[tls]", "[ai]"]`, and `the_model_and_the_certificates_survive_a_restart` fails on `declares no ollama: volume`. `EXIT=101`.

- [ ] **Step 3: Resolve the two digests**

The digests are read here, on the build host, and pasted into the file — never copied out of this plan, which cannot verify one:

```sh
w0-build feat/selfhost-compose '
  docker buildx imagetools inspect caddy:2.10-alpine  --format "{{.Manifest.Digest}}"
  docker buildx imagetools inspect ollama/ollama:0.12 --format "{{.Manifest.Digest}}"
  echo "EXIT=$?"'
```

If either tag no longer exists, pick the newest tag of the same minor line and record which in the commit message. Caddy is pinned to a minor tag plus its digest, the same shape `postgres:18-alpine@sha256:…` already uses in this repository.

- [ ] **Step 4: The implementation — the Caddyfile**

Create `selfhost/Caddyfile`:

```caddyfile
# Two names, two certificates, fetched and renewed automatically. This is the only supported way to
# reach a self-hosted taldro from a phone that is not on your own network.
#
# Both names must already point at this machine, and ports 80 and 443 must reach it from the
# internet - that is how the certificate authority proves you own them. Caddy fails loudly and says
# which of the two it could not get a certificate for.
#
# Why two names and not one: the browser talks to the web UI, which holds the session and refuses
# anything whose Origin is not its own; the phone app talks to the API directly with a token of its
# own. They are two different servers and they need two different names.
{
	email {$TALDRO_ACME_EMAIL}
}

{$TALDRO_UI_HOST} {
	reverse_proxy ui:8080
}

{$TALDRO_API_HOST} {
	reverse_proxy api:8080
}
```

- [ ] **Step 5: The implementation — the two services**

Append to `selfhost/compose.yml`, after the `ui` service and before the `volumes:` block:

```yaml
  # --profile tls. Certificates for TALDRO_UI_HOST and TALDRO_API_HOST, fetched and renewed with no
  # work from you. Set TALDRO_BIND_ADDR=127.0.0.1 in .env when you use this, so the two plain-HTTP
  # ports above are reachable from this machine only and everything else comes through here.
  #
  # The three variables below are deliberately NOT `${VAR:?…}`: compose substitutes the whole file
  # before it looks at profiles, so a required variable here would stop `docker compose up` for
  # everyone who does not want TLS. Left empty, Caddy refuses to start with "empty site address",
  # which only happens when this profile is actually on.
  caddy:
    profiles: [tls]
    image: caddy:2.10-alpine@sha256:PASTE_THE_DIGEST_FROM_STEP_3
    restart: unless-stopped
    environment:
      TALDRO_UI_HOST: ${TALDRO_UI_HOST}
      TALDRO_API_HOST: ${TALDRO_API_HOST}
      TALDRO_ACME_EMAIL: ${TALDRO_ACME_EMAIL}
    ports:
      - "80:80"
      - "443:443"
      - "443:443/udp"
    volumes:
      - ./Caddyfile:/etc/caddy/Caddyfile:ro
      # The certificates and the account key. Losing this volume means asking the certificate
      # authority for everything again, which is rate-limited.
      - caddy_data:/data
      - caddy_config:/config
    depends_on:
      ui:
        condition: service_healthy
    healthcheck:
      test: ["CMD", "caddy", "version"]
      interval: 10s
      timeout: 5s
      retries: 10

  # --profile ai. Your own model, on your own hardware: no key, no bill, and no photograph leaves
  # this machine. Start it, pull a vision model once, then uncomment the four TALDRO_AI_* lines in
  # .env and restart the API:
  #
  #   docker compose --profile ai up -d --wait
  #   docker compose exec ollama ollama pull <a vision model>
  #   docker compose up -d api
  #
  # CPU only as written, which is slow but works everywhere. For an NVIDIA card add:
  #   deploy: {resources: {reservations: {devices: [{capabilities: [gpu]}]}}}
  # For an AMD card use the `-rocm` image tag and add:
  #   devices: ["/dev/kfd", "/dev/dri"]
  # Published nowhere: only the API talks to it, over the compose network.
  ollama:
    profiles: [ai]
    image: ollama/ollama:0.12@sha256:PASTE_THE_DIGEST_FROM_STEP_3
    restart: unless-stopped
    volumes:
      - ollama:/root/.ollama
    healthcheck:
      test: ["CMD-SHELL", "ollama list > /dev/null"]
      interval: 10s
      timeout: 10s
      retries: 30
      start_period: 20s
```

and replace the `volumes:` block at the end of the file with:

```yaml
volumes:
  pgdata:
  # Only created when the profile that uses it runs; declaring them costs nothing otherwise.
  caddy_data:
  caddy_config:
  ollama:
```

There is deliberately **no** `depends_on` from `api` to `ollama`: a `depends_on` naming a service in a disabled profile is an error, and the API is happy to start with a provider that is not there yet — the draft route answers, and says so, rather than the container refusing to boot.

- [ ] **Step 6: Watch it pass**

```sh
git add selfhost/compose.yml selfhost/Caddyfile && git commit -m "feat(selfhost): optional TLS and a local model, as two profiles" && git push
w0-build feat/selfhost-compose 'cd api && cargo test --test selfhost_config; echo "EXIT=$?"'
w0-build feat/selfhost-compose 'cd selfhost && docker compose config --quiet && docker compose --profile tls --profile ai config --quiet; echo "EXIT=$?"'
```

Both must print `EXIT=0`. The second is the proof that the file parses and interpolates with **no `.env` at all present** for the profile variables — it will need `POSTGRES_PASSWORD`, `TALDRO_UI_COOKIE_KEY` and `TALDRO_IMAGE_TAG` in the environment, so prefix it with `POSTGRES_PASSWORD=x TALDRO_UI_COOKIE_KEY=y TALDRO_IMAGE_TAG=local`.

- [ ] **Step 7: The mutation**

In `selfhost/compose.yml`, change `TALDRO_UI_HOST: ${TALDRO_UI_HOST}` to `TALDRO_UI_HOST: ${TALDRO_UI_HOST:?set a hostname}`. Run `w0-build <ref> 'cd api && cargo test --test selfhost_config only_the_three_always_needed; echo "EXIT=$?"'`. Expected: red, `selfhost/compose.yml requires TALDRO_UI_HOST, which only a profile needs`. Revert. (Not run in the batch; listed in the PR.)

- [ ] **Step 8: Commit**

```sh
w0-fmt feat/selfhost-compose api/tests/selfhost_config.rs | git apply
git add selfhost/compose.yml selfhost/Caddyfile api/tests/selfhost_config.rs
git commit -m "feat(selfhost): optional TLS and a local model, as two profiles"
git push
```

---

## Task 6: `selfhost/smoke.sh` — the README's promise, as a script

**Files:**
- Create: `selfhost/smoke.sh` (mode 755)
- Branch: `feat/selfhost-compose` (continues)

**Interfaces:**
- `selfhost/smoke.sh` takes no arguments. It reads `TALDRO_SMOKE_UI` (default `http://localhost:8080`) and `TALDRO_SMOKE_API` (default `http://localhost:8081`), brings the stack up, proves the quickstart, and tears the project down in an `EXIT`/`INT`/`TERM` trap — the shape `scripts/fuzz.sh` already uses, for the reasons its own comments give.
- Requires `docker`, `curl`, `python3`, `openssl`.

**What it proves, in order.** Each of these is a sentence the README makes, and nothing else in this repository would notice it becoming false:

1. `docker compose up -d --wait` returns only when every container reports **healthy** — the whole point of Tasks 1 and 2.
2. The very first account registers **through the web proxy**, with an `Origin` header and **no invite code**, and gets 201.
3. The proxy lifts the bearer out of that response: the body carries **no** `token`, and the `Set-Cookie` is `__Host-`-prefixed, `Secure`, `HttpOnly`, `SameSite=Strict`, `Path=/` and carries **no** `Domain`. This is the fact the README's TLS paragraph is written from.
4. A register with a **foreign `Origin`** is 403 — the failure a wrong `TALDRO_PUBLIC_URL` produces, proven to be the failure it produces.
5. With that cookie: an inventory, an item, and a generated tag whose `url` starts with `TALDRO_PUBLIC_URL` — the printed label's QR is wired to the address people actually use.
6. The phone's path: a bearer from `POST /auth/login` **straight at the API port**, and `GET /api/v1/lookup/<tag>` with it finds the item. The app never goes through the proxy, so this is the only step that covers it.
7. A **second** account with no code is 403 `registration_closed` — the `invite` default actually protects the instance.

- [ ] **Step 1: The script**

Create `selfhost/smoke.sh`:

```bash
#!/usr/bin/env bash
# The "Run taldro yourself" section of ../README.md, executed. Every step below is a sentence that
# section makes; if one of them stops being true, this goes red before anybody reads it and finds out.
#
# Destructive: it runs `docker compose down -v` on this project when it finishes, which DELETES the
# database volume. Run it against a throwaway .env, never beside an instance you use. CI gives it
# its own project name and its own ports.
set -euo pipefail
cd "$(dirname "$0")"

for cmd in docker curl python3 openssl; do
  command -v "$cmd" >/dev/null || { echo "$cmd is required but not on PATH" >&2; exit 1; }
done

UI=${TALDRO_SMOKE_UI:-http://localhost:8080}
API=${TALDRO_SMOKE_API:-http://localhost:8081}

# Armed before the stack starts: `up` brings postgres up first, so a failure creating the api
# container must still tear the project down, and `set -e` would exit past a trap installed later.
cleanup() {
  trap - EXIT INT TERM
  docker compose down -v || true
  rm -f "$HEADERS" "$BODY"
}
HEADERS=$(mktemp); BODY=$(mktemp)
trap cleanup EXIT
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

say() { printf '\n=== %s\n' "$1"; }
fail() { echo "smoke: $1" >&2; docker compose ps -a; docker compose logs --no-color --timestamps; exit 1; }
# One JSON field, by dotted path, or empty.
field() { python3 -c 'import json,sys;d=json.load(sys.stdin)
for k in sys.argv[1].split("."): d=d[k] if isinstance(d,dict) else d[int(k)]
print(d)' "$1" < "$BODY"; }

# `.env` if the caller made one; otherwise a throwaway, so the script is runnable from a clean
# checkout. Its secrets die with the container.
if [ ! -f .env ]; then
  say "no .env here: writing a throwaway one"
  ./setup.sh > /dev/null
  trap 'cleanup; rm -f .env' EXIT
fi

say "build"
# Once, with a retry: an image build on a loaded host fails on I/O rather than on the code, and the
# second attempt costs minutes while a false red costs a person an afternoon (scripts/fuzz.sh).
build_status=0
docker compose build || build_status=$?
if [ "$build_status" -ne 0 ]; then
  echo "image build failed with $build_status; retrying once in ${TALDRO_BUILD_RETRY_DELAY:-20}s" >&2
  sleep "${TALDRO_BUILD_RETRY_DELAY:-20}"
  docker compose build
fi

say "up, and healthy"
# `--wait` is meaningful only because both images can probe themselves; without the healthcheck
# subcommands it would return the moment the containers were merely running.
docker compose up -d --wait || fail "the stack did not become healthy"
docker compose ps

say "the first account, through the web proxy, with no invite code"
EMAIL="first-$(openssl rand -hex 6)@example.test"
PASSWORD="$(openssl rand -hex 16)"
code=$(curl -sS -o "$BODY" -D "$HEADERS" -w '%{http_code}' \
  -X POST "$UI/api/v1/auth/register" \
  -H "Origin: $UI" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\",\"display_name\":\"First\"}")
[ "$code" = 201 ] || fail "register answered $code, not 201: $(cat "$BODY")"

# The proxy lifts the bearer out of the body and seals it into the cookie. A body that still
# carried it would put a non-expiring token into every browser's memory.
python3 -c 'import json,sys; sys.exit(0 if "token" not in json.load(sys.stdin) else 1)' < "$BODY" \
  || fail "the register response still carries the token; the proxy did not lift it"

SET_COOKIE=$(grep -i '^set-cookie:' "$HEADERS" | head -1)
for attribute in '__Host-taldro_session=' 'Secure' 'HttpOnly' 'SameSite=Strict' 'Path=/'; do
  grep -qF "$attribute" <<<"$SET_COOKIE" || fail "the session cookie has no $attribute: $SET_COOKIE"
done
# A Domain would let any host under the registrable domain set this name, and the __Host- prefix
# would make every browser drop the cookie silently (ui/server/src/session.rs).
grep -qiF 'Domain=' <<<"$SET_COOKIE" && fail "the session cookie carries a Domain: $SET_COOKIE"
# Replayed as a header rather than through a cookie jar: curl honours the Secure attribute and
# would refuse to send it back over plain http, which a browser on localhost does not.
COOKIE=$(sed -E 's/^[Ss]et-[Cc]ookie: *([^;]*).*/\1/' <<<"$SET_COOKIE" | tr -d '\r')
HOME_INV=$(field inventory.id)
[ -n "$HOME_INV" ] || fail "register returned no inventory"

say "a request from somewhere else is refused"
code=$(curl -sS -o "$BODY" -w '%{http_code}' \
  -X POST "$UI/api/v1/auth/register" \
  -H 'Origin: http://not-this-taldro.example' -H 'Content-Type: application/json' \
  -d "{\"email\":\"elsewhere-$(openssl rand -hex 4)@example.test\",\"password\":\"$PASSWORD\",\"display_name\":\"No\"}")
[ "$code" = 403 ] || fail "a foreign Origin answered $code, not 403 - the CSRF layer is not in the path"

say "an inventory, an item and a tag"
api() { # method path [body]
  local method=$1 path=$2 body=${3:-}
  local args=(-sS -o "$BODY" -w '%{http_code}' -X "$method" "$UI$path"
              -H "Origin: $UI" -H "Cookie: $COOKIE")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' -d "$body")
  curl "${args[@]}"
}
code=$(api POST /api/v1/inventories '{"name":"Garage"}')
[ "$code" = 201 ] || fail "create inventory answered $code: $(cat "$BODY")"
INV=$(field id)

code=$(api POST "/api/v1/inventories/$INV/items" '{"name":"Cordless drill"}')
[ "$code" = 201 ] || fail "create item answered $code: $(cat "$BODY")"
ITEM=$(field id)

code=$(api POST "/api/v1/inventories/$INV/items/$ITEM/tags/generate")
[ "$code" = 201 ] || fail "generate tag answered $code: $(cat "$BODY")"
TAG=$(field tag)
TAG_URL=$(field url)
# The QR on a printed label carries this. If TALDRO_PUBLIC_UI_URL were unset it would be absent,
# and every label printed by this instance would scan to nothing in a phone's camera.
PUBLIC=${TALDRO_PUBLIC_URL:-$UI}
case "$TAG_URL" in
  "$PUBLIC"/t/*) ;;
  *) fail "the tag's link is $TAG_URL, not under $PUBLIC - a printed label would scan to nothing" ;;
esac

say "the phone's path: a bearer, straight at the API port"
# The apps never go through the proxy: they carry their own token and send no Origin, which the
# proxy's CSRF layer refuses by design. This is the only step that covers the port the app uses.
code=$(curl -sS -o "$BODY" -w '%{http_code}' -X POST "$API/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}")
[ "$code" = 200 ] || fail "login on the API port answered $code: $(cat "$BODY")"
TOKEN=$(field token)

code=$(curl -sS -o "$BODY" -w '%{http_code}' -H "Authorization: Bearer $TOKEN" \
  "$API/api/v1/lookup/$TAG")
[ "$code" = 200 ] || fail "tag lookup answered $code: $(cat "$BODY")"
grep -qF 'Cordless drill' "$BODY" || fail "tapping the tag did not find the item: $(cat "$BODY")"

say "the second account needs a code"
code=$(curl -sS -o "$BODY" -w '%{http_code}' \
  -X POST "$UI/api/v1/auth/register" \
  -H "Origin: $UI" -H 'Content-Type: application/json' \
  -d "{\"email\":\"second-$(openssl rand -hex 6)@example.test\",\"password\":\"$PASSWORD\",\"display_name\":\"Second\"}")
[ "$code" = 403 ] || fail "a second account with no invite code answered $code, not 403 - this instance is open to the world"

say "what the server tells a client about itself"
curl -sSf -o "$BODY" "$API/api/v1/server"
[ "$(field registration)" = invite ] || fail "GET /server does not report invite-only"
[ "$(field email)" = False ] || fail "GET /server reports mail on, and nothing configured one"

printf '\nsmoke: ok - registered, catalogued, tagged, looked the tag up, and closed the door behind it\n'
```

- [ ] **Step 2: Run it**

```sh
chmod +x selfhost/smoke.sh
git add selfhost/smoke.sh && git commit -m "feat(selfhost): a smoke script that runs the quickstart end to end" && git push
w0-build feat/selfhost-compose 'cd selfhost && COMPOSE_PROJECT_NAME=taldro-smoke-local TALDRO_UI_PORT=8092 TALDRO_API_PORT=8093 TALDRO_PUBLIC_URL=http://localhost:8092 TALDRO_SMOKE_UI=http://localhost:8092 TALDRO_SMOKE_API=http://localhost:8093 ./smoke.sh; echo "EXIT=$?"'
```

Expected: the seven `===` banners, then `smoke: ok …` and `EXIT=0`. The first run builds two Rust images and takes roughly fifteen minutes.

- [ ] **Step 3: The mutation** — **MUST-RUN**

The smoke job's whole job is going red when the compose file is broken. Prove it on the failure a real reader hits — an origin that does not match the address bar:

```sh
w0-build feat/selfhost-compose '
  sed -i "s|TALDRO_PUBLIC_URL:-http://localhost:8080|TALDRO_PUBLIC_URL:-http://wrong.example|" selfhost/compose.yml
  (cd selfhost && COMPOSE_PROJECT_NAME=taldro-smoke-mut TALDRO_UI_PORT=8092 TALDRO_API_PORT=8093 TALDRO_SMOKE_UI=http://localhost:8092 TALDRO_SMOKE_API=http://localhost:8093 ./smoke.sh)
  echo "M3_EXIT=$?"
  git checkout selfhost/compose.yml
'
```

Expected: `M3_EXIT=1`, with `smoke: register answered 403, not 201` — the proxy refusing an `Origin` that is not the one it was told to expect, which is exactly the symptom the README's first troubleshooting entry describes. Revert.

- [ ] **Step 4: Commit**

```sh
git add selfhost/smoke.sh
git commit -m "feat(selfhost): a smoke script that runs the quickstart end to end"
git push
```

---

## Task 7: the CI job, the buildx overlay, the mise tasks — and PR 2

**Files:**
- Create: `selfhost/compose.ci.yml`
- Modify: `.github/workflows/ci.yml` (three separate edits, all inside the `changes` job or appended after the last job), `.mise.toml` (two tasks appended)
- Branch: `feat/selfhost-compose` (continues)

**Before any edit in this task:** `git pull --rebase origin main`. Another lane is editing `.github/workflows/ci.yml`; every edit below is an append or a single-line insert, never a rewrite of a surrounding block.

- [ ] **Step 1: The buildx overlay**

Create `selfhost/compose.ci.yml` — the same seven-line shape `compose.ci.yml` already has for the developer stack, with a scope per image:

```yaml
# Build cache for the self-hosting smoke job, and nothing else. Kept out of selfhost/compose.yml
# because `type=gha` means nothing outside GitHub Actions and would confuse a reader of the file
# people are meant to copy.
services:
  api:
    build:
      cache_from:
        - type=gha,scope=taldro-api
      cache_to:
        - type=gha,scope=taldro-api,mode=max
  ui:
    build:
      cache_from:
        - type=gha,scope=taldro-ui
      cache_to:
        - type=gha,scope=taldro-ui,mode=max
```

`scope=taldro-api` is the same scope `compose.ci.yml` uses, deliberately: both build `deploy/Dockerfile` from the same context, so they share a cache rather than each warming their own.

- [ ] **Step 2: `.github/workflows/ci.yml`, edit 1 of 3 — the new output**

In the `changes` job's `outputs:` map, append one line after `ios:`:

```yaml
      selfhost: ${{ steps.filter.outputs.selfhost }}
```

- [ ] **Step 3: `.github/workflows/ci.yml`, edit 2 of 3 — the filter**

In the `everything()` function, add `on selfhost;` before `off ios;`:

```bash
          everything() { on api; on app; on chart; on ui; on selfhost; off ios; }
```

Append one filter line after the `ios:` line at the end of the script, and widen the `api` and `ui` lines so the two config tests run when the compose file changes:

```bash
          # api: the crate, its offline query cache, the fuzz driver and the compose files it uses.
          # `^selfhost/` is here for api/tests/selfhost_config.rs, which reads selfhost/compose.yml
          # and boots Config::from_lookup on what compose would hand the container.
          if echo "$files" | grep -Eq '^(api/|scripts/|compose|selfhost/)'; then on api; else off api; fi
```

```bash
          if echo "$files" | grep -Eq '^(ui/|api/openapi\.json$|scripts/ui-client\.sh$|deploy/Dockerfile\.ui$|selfhost/)'; then on ui; else off ui; fi
```

```bash
          # selfhost: the stack a stranger runs, the two Dockerfiles the images come out of, and
          # the two documents that tell them what to type. A broken quickstart is invisible to
          # every other job in this file.
          if echo "$files" | grep -Eq '^(selfhost/|deploy/Dockerfile|README\.md$|docs/self-hosting\.md$)'; then on selfhost; else off selfhost; fi
```

- [ ] **Step 4: `.github/workflows/ci.yml`, edit 3 of 3 — the job**

Append after the last job in the file (the `ios` job), as one contiguous block:

```yaml
  # The five-minute promise of README.md, on every change that could break it. Nothing else in this
  # file runs `selfhost/compose.yml`: the api job builds no image, api-fuzz builds a different
  # stack, and a compose file that no longer starts is invisible to all of them.
  #
  # Its own project name and its own ports, because two CI jobs share this host: `api` and
  # `mutants-nightly` own 5432/1025/8025, `api-fuzz` owns 8090/8035, and a developer's stack owns
  # 8090/8091/8095. `docker compose down -v` inside a shared project would delete somebody else's
  # database, which is why COMPOSE_PROJECT_NAME is set rather than left to the file's `name:`.
  selfhost:
    needs: changes
    if: needs.changes.outputs.selfhost == 'true'
    runs-on: [self-hosted, w0] # every taldro job runs on the w0 runners; the k8s-infra pool is not used (owner, 2026-09-14)
    timeout-minutes: 45
    permissions:
      contents: read
    env:
      COMPOSE_FILE: compose.yml:compose.ci.yml
      COMPOSE_PROJECT_NAME: taldro-smoke
      COMPOSE_DOCKER_CLI_BUILD: "1"
      DOCKER_BUILDKIT: "1"
      TALDRO_UI_PORT: "8092"
      TALDRO_API_PORT: "8093"
      TALDRO_PUBLIC_URL: http://localhost:8092
      TALDRO_SMOKE_UI: http://localhost:8092
      TALDRO_SMOKE_API: http://localhost:8093
    steps:
      - uses: actions/checkout@fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09 # v5.1.0
        with:
          persist-credentials: false
      - uses: docker/setup-buildx-action@8d2750c68a42422c14e847fe6c8ac0403b4cbd6f # v3.12.0
      # The ARC runner image ships the docker CLI and buildx but no compose plugin; api-fuzz needs
      # this action for the same reason and its comment has the detail.
      - uses: docker/setup-compose-action@4eb059ff7f16592f9c84d5ca339c53cb7c5064e2 # v2.3.0
      # Re-exports ACTIONS_* so buildx's `gha` cache backend is actually used rather than silently
      # dropped.
      - uses: crazy-max/ghaction-github-runtime@3cb05d89e1f492524af3d41a1c98c83bc3025124 # v3.1.0
      - name: setup.sh writes a usable .env
        run: selfhost/tests.sh
      - name: The quickstart, end to end
        working-directory: selfhost
        run: ./smoke.sh
```

`COMPOSE_FILE` is relative to the `working-directory` of the step that uses it, which is why the two entries carry no `selfhost/` prefix and `smoke.sh` is run from inside the directory.

- [ ] **Step 5: `.mise.toml`**

Append after `[tasks."workflows:lint"]` and before `[tasks.check]`:

```toml
[tasks."selfhost:test"]
description = "What setup.sh has to be true about (no Docker)"
run = "selfhost/tests.sh"

[tasks."selfhost:smoke"]
description = "Bring the self-hosted stack up and run the quickstart end to end (Docker, ~15 min)"
run = "selfhost/smoke.sh"
```

`selfhost:smoke` is deliberately **not** added to `[tasks.check].depends`: it builds two images and tears a database down, and `mise run check` is what a person runs before pushing. `selfhost:test` is not added either — CI runs it inside the `selfhost` job, where the rest of the evidence is.

- [ ] **Step 6: The gates**

```sh
git add selfhost/compose.ci.yml .github/workflows/ci.yml .mise.toml
git commit -m "ci: prove the self-hosting quickstart on every change that can break it"
git push
w0-build feat/selfhost-compose 'mise run --skip-tools workflows:lint; echo "EXIT=$?"'
w0-build feat/selfhost-compose 'cd api && cargo test --test selfhost_config && cargo test --test ci_database; echo "EXIT=$?"'
w0-build feat/selfhost-compose 'cd ui/server && cargo test --test selfhost_config; echo "EXIT=$?"'
```

All three must print `EXIT=0`. `ci_database` is run because it reads `.github/workflows/ci.yml` and would notice a malformed edit.

- [ ] **Step 7: The must-run batch for PR 2**

Three mutations, one call:

```sh
w0-build feat/selfhost-compose '
  sed -i "s|^POSTGRES_PASSWORD=$|POSTGRES_PASSWORD=taldro|" selfhost/.env.example
  (cd api && cargo test --test selfhost_config neither_secret_has_a_value); echo "M1_EXIT=$?"
  git checkout selfhost/.env.example
  sed -i "s|TALDRO_AI_ACCESS:-all|TALDRO_AI_ACCESS:-|" selfhost/compose.yml
  (cd api && cargo test --test selfhost_config an_env_file_with_only); echo "M2_EXIT=$?"
  git checkout selfhost/compose.yml
  sed -i "s|TALDRO_PUBLIC_URL:-http://localhost:8080|TALDRO_PUBLIC_URL:-http://wrong.example|" selfhost/compose.yml
  (cd selfhost && COMPOSE_PROJECT_NAME=taldro-smoke-mut TALDRO_UI_PORT=8092 TALDRO_API_PORT=8093 TALDRO_SMOKE_UI=http://localhost:8092 TALDRO_SMOKE_API=http://localhost:8093 ./smoke.sh)
  echo "M3_EXIT=$?"
  git checkout selfhost/compose.yml
'
```

Expected: `M1_EXIT=101`, `M2_EXIT=101`, `M3_EXIT=1`. Each line is quoted in the PR body with the assertion it broke.

- [ ] **Step 8: The PR**

```sh
gh pr create --title "feat(selfhost): one compose file, one env file, one command" --body "<body>"
gh pr diff <n> --name-only
# must list exactly: .github/workflows/ci.yml .gitignore .mise.toml api/tests/selfhost_config.rs
#                    selfhost/.env.example selfhost/Caddyfile selfhost/compose.ci.yml
#                    selfhost/compose.yml selfhost/setup.sh selfhost/smoke.sh selfhost/tests.sh
#                    ui/server/tests/selfhost_config.rs
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body says: what `selfhost/` is and that the developer stack is untouched; that the images are private and `TALDRO_IMAGE_TAG=local` builds them; the three must-run mutations with the assertion each broke; the two mutations not run (the setup.sh key length, the profile-only `:?`); and that `selfhost/.env` is gitignored.

---

## Task 8: Helm — a values file a self-hoster can use, and the key the chart forgot

**Files:**
- Create: `deploy/helm/examples/selfhost.yaml`, `deploy/helm/goldens/selfhost.yaml`
- Modify: `deploy/helm/taldro/templates/secret.yaml` (one gated block), `deploy/helm/taldro/values.yaml` (one key), `scripts/chart-lint.sh` (one block, appended before the final `echo`)
- Branch: `feat/selfhost-helm` (start it here: `git switch main && git pull && git switch -c feat/selfhost-helm`)

**Before any edit in this task:** `git pull --rebase origin main`. Another lane is adding `config.ai` to this chart; every edit below is an append or an insert of one key, never a rewrite.

**The gap this closes.** `deploy/helm/taldro/templates/ui-deployment.yaml:76-80` reads `TALDRO_UI_COOKIE_KEY` from `taldro.secretName`, and `templates/secret.yaml` — the Secret the chart renders when `existingSecret` is empty — carries only `POSTGRES_PASSWORD` and `DATABASE_URL`. So `ui.enabled: true` anywhere but the owner's cluster, which supplies its own SOPS Secret, gives a pod in `CreateContainerConfigError` and no message naming the key. That is the whole self-hosted Helm story failing on its first `helm install`.

**Why the goldens survive.** All three committed goldens render with `ui.enabled: false` (`bundled.yaml` by the chart's own default, `staging-no-ui.yaml` and `prod-no-ui.yaml` by `--set ui.enabled=false`). Every line this task adds to a template is inside `{{- if .Values.ui.enabled }}`, and the one new values key defaults to `""`, which no template reads unless that flag is on. No task here regenerates `bundled.yaml`, `staging-no-ui.yaml` or `prod-no-ui.yaml`; if `scripts/chart-lint.sh` says one of them moved, the change is wrong and is reverted rather than regenerated.

**Interfaces:**
- New values key: `ui.config.cookieKey` (string, default `""`).
- New example: `deploy/helm/examples/selfhost.yaml` — bundled Postgres, UI on, two Ingress hosts, both secrets left empty.
- New golden: `deploy/helm/goldens/selfhost.yaml`, the render of that example with both secrets supplied by `--set`.

- [ ] **Step 1: The failing test**

Append to `scripts/chart-lint.sh`, immediately before the final `echo "chart ok …"` line:

```bash
# ---- the self-hosting mode: the bundled database and the web UI, together, which no environment
# renders and which is therefore the one mode with no other cover. deploy/helm/examples/selfhost.yaml
# is what docs/self-hosting.md tells a reader to copy, so it is rendered here and diffed against its
# own golden, exactly as the bundled mode is.
#
# Both secrets are supplied on the command line rather than in the example file: a committed values
# file must never carry a password or an AEAD key, and this is the same shape the development
# render above uses for postgresql.auth.password.
selfhost() {
  helm template taldro "$CHART" -f deploy/helm/examples/selfhost.yaml --namespace taldro \
    --set postgresql.auth.password=devpw --set ui.config.cookieKey=devkey "$@"
}
selfhost > "$tmp/selfhost.yaml"
kubeconform -strict -summary -kubernetes-version "$KUBE_VERSION" \
  -schema-location default -schema-location "$CRDS" "$tmp/selfhost.yaml"
for t in deployment ui-deployment secret ingress ui-ingress postgresql-deployment; do
  selfhost --show-only "templates/$t.yaml" > "$tmp/selfhost.$t.yaml"
done
# The key the chart used to forget. Without it the UI pod sits in CreateContainerConfigError and
# nothing in the render says why.
grep -qE '^  TALDRO_UI_COOKIE_KEY: "devkey"$' "$tmp/selfhost.secret.yaml" \
  || { echo "chart-lint: the self-hosted Secret does not carry TALDRO_UI_COOKIE_KEY" >&2; exit 1; }
block=$(grep -E -A4 '^ {12}- name: TALDRO_UI_COOKIE_KEY$' "$tmp/selfhost.ui-deployment.yaml") || true
grep -qE '^ {18}name: taldro$' <<<"$block" && grep -qE '^ {18}key: TALDRO_UI_COOKIE_KEY$' <<<"$block" \
  || { echo "chart-lint: the self-hosted UI Deployment does not read the key from the chart's own Secret" >&2; exit 1; }
# The bundled database is on in this mode, and the API reads its URL from the same Secret.
grep -qE '^  name: taldro-postgresql$' "$tmp/selfhost.postgresql-deployment.yaml" \
  || { echo "chart-lint: the self-hosted render has no bundled Postgres" >&2; exit 1; }
# Two Ingress hosts, one per workload: ingress.yaml hardcodes the API as every backend, so a self
# hoster who added the UI host to that list would route the browser at the API and see JSON.
grep -qE '^ {16}name: taldro$' "$tmp/selfhost.ingress.yaml" \
  || { echo "chart-lint: the self-hosted API Ingress does not point at the API Service" >&2; exit 1; }
grep -qE '^ {16}name: taldro-ui$' "$tmp/selfhost.ui-ingress.yaml" \
  || { echo "chart-lint: the self-hosted UI Ingress does not point at the UI Service" >&2; exit 1; }

# `ui.enabled` with no key anywhere must be refused at render time, by name. The alternative is a
# Deployment that applies cleanly and a pod that never starts.
if err=$(helm template taldro "$CHART" -f deploy/helm/examples/selfhost.yaml \
  --set postgresql.auth.password=devpw 2>&1); then
  echo "chart-lint: ui.enabled with no cookie key must fail the render" >&2
  exit 1
fi
grep -q 'ui.config.cookieKey is required' <<<"$err" \
  || { echo "chart-lint: the missing cookie key failed for the wrong reason: $err" >&2; exit 1; }

# Regenerate deliberately, never to make this pass:
#   helm template taldro deploy/helm/taldro -f deploy/helm/examples/selfhost.yaml --namespace taldro \
#     --set postgresql.auth.password=devpw --set ui.config.cookieKey=devkey \
#     | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' > deploy/helm/goldens/selfhost.yaml
without_chart_name < "$tmp/selfhost.yaml" > "$tmp/selfhost.stripped.yaml"
diff deploy/helm/goldens/selfhost.yaml "$tmp/selfhost.stripped.yaml" \
  || { echo "chart-lint: the self-hosted render is no longer the committed golden" >&2; exit 1; }
```

- [ ] **Step 2: Watch it fail**

```sh
git add scripts/chart-lint.sh && git commit -m "test(chart): the self-hosted render, before it exists" && git push -u origin feat/selfhost-helm
w0-build feat/selfhost-helm 'mise run --skip-tools chart:lint; echo "EXIT=$?"'
```

Expected: `Error: open deploy/helm/examples/selfhost.yaml: no such file or directory`, `EXIT=1`.

- [ ] **Step 3: The chart change**

In `deploy/helm/taldro/values.yaml`, inside the `ui.config` block, insert after `cookieTtlDays: 30`:

```yaml
    # The AEAD key for the session cookie: 64 random bytes, base64. Generate one with
    #   openssl rand -base64 64 | tr -d "\n"
    # Empty and required only when ui.enabled is true and existingSecret is empty, which is the
    # development and self-hosted path; the cluster environments carry the same key under the same
    # name in their SOPS Secret and never set this. Rotating it signs every browser out and revokes
    # nothing - see the comment on TALDRO_UI_COOKIE_KEY in templates/ui-deployment.yaml.
    cookieKey: ""
```

In `deploy/helm/taldro/templates/secret.yaml`, append inside the existing `{{- if not .Values.existingSecret }}` block, after the `DATABASE_URL:` line and before the closing `{{- end }}`:

```yaml
  {{- /* The web UI's AEAD key. Gated on ui.enabled, so this renders nothing in the three
  committed goldens -- all of which render with the UI off -- and the chart stays byte-identical
  to the API-only one whenever the flag is down. Without this the ui-deployment's secretKeyRef
  names a key nobody creates, and the pod sits in CreateContainerConfigError saying only
  "couldn't find key TALDRO_UI_COOKIE_KEY". */}}
  {{- if .Values.ui.enabled }}
  TALDRO_UI_COOKIE_KEY: {{ required "ui.config.cookieKey is required when ui.enabled is true and existingSecret is empty: 64 random bytes, base64 encoded" .Values.ui.config.cookieKey | quote }}
  {{- end }}
```

- [ ] **Step 4: The example**

Create `deploy/helm/examples/selfhost.yaml`:

```yaml
# taldro on your own Kubernetes: the chart's bundled PostgreSQL, the web UI, and one Ingress per
# workload. Copy this, change the four marked lines, and install:
#
#   helm install taldro oci://ghcr.io/schaurian/charts/taldro --version <x.y.z> \
#     -f selfhost.yaml \
#     --set postgresql.auth.password="$(openssl rand -hex 24)" \
#     --set ui.config.cookieKey="$(openssl rand -base64 64 | tr -d '\n')"
#
# The two secrets are passed on the command line and are deliberately NOT in this file: a values
# file lands in git, in a backup and in `helm get values`. For anything you keep, put them in a
# Secret of your own and set `existingSecret` to its name, with the keys POSTGRES_PASSWORD,
# DATABASE_URL and TALDRO_UI_COOKIE_KEY.
#
# The images are private today, so a pull needs a secret (`imagePullSecrets`) until they are not.
# docs/self-hosting.md says what to do in the meantime.

# CHANGE ME: a released tag, e.g. v0.9.0. It names both images and both must exist.
image:
  tag: ""

postgresql:
  enabled: true
  persistence:
    # A household's photographs live in this volume with everything else. 5Gi is the chart's
    # default and is small for a catalogued garage.
    size: 20Gi

config:
  # After the first account, everybody needs a code. `open` lets anyone who can reach the server
  # make an account and an inventory of their own.
  registration: invite
  # CHANGE ME when you set smtp.host below: the base of every link in every mail, and of every
  # printed label's QR code. Exactly the address the browser shows.
  publicUiUrl: ""
  smtp:
    # Empty means taldro sends no mail at all: accounts are confirmed on creation and there is no
    # password reset. Set this up before you rely on the instance.
    host: ""
    # With a relay that takes credentials, put them in your existingSecret under the keys
    # `smtp-user` and `smtp-password`. Without one, set auth: false.
    auth: false

ingress:
  enabled: true
  # CHANGE ME: whatever your cluster runs.
  className: nginx
  hosts:
    # CHANGE ME. This is the name the PHONE APP is pointed at.
    - host: api.taldro.example.com
      paths:
        - path: /
          pathType: Prefix
  tls:
    - secretName: taldro-api-tls
      hosts:
        - api.taldro.example.com

ui:
  enabled: true
  config:
    # CHANGE ME. This is the name the BROWSER uses, and the web UI refuses every request whose
    # Origin is not exactly this string.
    publicOrigin: https://taldro.example.com
    # Left empty on purpose: pass it with --set, or carry it in your existingSecret.
    cookieKey: ""
  ingress:
    enabled: true
    className: nginx
    hosts:
      - host: taldro.example.com
        paths:
          - path: /
            pathType: Prefix
    tls:
      - secretName: taldro-ui-tls
        hosts:
          - taldro.example.com

networkPolicy:
  # The chart's policies are written for a cluster with a CNI that enforces them and with the
  # ingress controller in the `traefik` namespace. On a cluster where either is untrue they would
  # deny traffic that should flow, so this mode leaves them off and lets your cluster's own rules
  # apply. Turn it on and set ingressNamespace once you know which namespace yours is in.
  enabled: false
```

- [ ] **Step 5: Generate the golden and watch it pass**

```sh
w0-build feat/selfhost-helm '
  helm template taldro deploy/helm/taldro -f deploy/helm/examples/selfhost.yaml --namespace taldro \
    --set postgresql.auth.password=devpw --set ui.config.cookieKey=devkey \
    | grep -vE "^# Source: |^ *(helm\.sh/chart|checksum/config):" > /tmp/selfhost.golden
  wc -l /tmp/selfhost.golden; echo "EXIT=$?"'
```

Copy that file to `deploy/helm/goldens/selfhost.yaml` — the executor generates it on the build host and writes it locally with the same command run through `w0-build … | tee`, never by hand. Then:

```sh
git add deploy/helm/taldro/values.yaml deploy/helm/taldro/templates/secret.yaml deploy/helm/examples/selfhost.yaml deploy/helm/goldens/selfhost.yaml scripts/chart-lint.sh
git commit -m "feat(chart): a self-hosted values file, and the UI cookie key the chart forgot"
git push
w0-build feat/selfhost-helm 'mise run --skip-tools chart:lint; echo "EXIT=$?"'
```

Expected: `chart ok (staging and prod assertions pass; …)` and `EXIT=0`. **If any of `bundled.yaml`, `staging-no-ui.yaml` or `prod-no-ui.yaml` differs, stop**: the change reached a render it must not, and the fix is to narrow the gate, never to regenerate the golden.

- [ ] **Step 6: The mutation**

Remove the `{{- if .Values.ui.enabled }}` / `{{- end }}` around the new `TALDRO_UI_COOKIE_KEY` line in `secret.yaml` — the plausible "simplify it" edit. Run `w0-build <ref> 'mise run --skip-tools chart:lint; echo "EXIT=$?"'`. Expected: red, on `Error: … ui.config.cookieKey is required …` from the very first `helm lint`, and — if a key were supplied — on `chart-lint: the bundled render is no longer the committed golden`. Revert. (Listed in the PR as run, because it is the rule that protects the unattended prod upgrade; it is **not** one of the five must-run, which are spent on money, data and security boundaries.)

- [ ] **Step 7: Commit**

```sh
git add deploy/helm scripts/chart-lint.sh
git commit -m "feat(chart): a self-hosted values file, and the UI cookie key the chart forgot"
git push
```

---

## Task 9: `docs/self-hosting.md` — TLS, the phone, backups, upgrades, Helm

**Files:**
- Create: `docs/self-hosting.md`
- Branch: `feat/selfhost-helm` (continues)

**Interfaces:** none. This is the document the README's quickstart links to for everything longer than a step.

**The rule for this task:** every sentence is either something a task of this plan tested, or something a file in this repository says. Where a claim rests on browser behaviour rather than on taldro's own code, it names the taldro fact underneath it (the cookie is `__Host-`-prefixed and `Secure`, which Task 6's smoke asserts) and states the browser rule as a browser rule. Nothing here promises the images can be pulled.

- [ ] **Step 1: Write it**

Create `docs/self-hosting.md`:

````markdown
# Running taldro yourself

The five-minute version is in [README.md](../README.md), under *Run taldro yourself*. This is
everything that did not fit in five steps: reaching it from a phone, what needs TLS and what does
not, your own model, backups, upgrades, and the Helm chart.

taldro self-hosted is the same code that runs the hosted service. There is no key, no licence check
and no crippled free path: a household running it at home gets every feature the code has, and if
you plug in your own model you get the AI features too.

## The two addresses

A taldro install answers on two ports, and they are not interchangeable.

| | What it is | Who talks to it | Default |
|---|---|---|---|
| **web UI** | the pages, plus a proxy that holds your session | your browser | `8080` |
| **API** | the JSON API | the Android and iOS apps, and scripts | `8081` |

The browser never talks to the API port. It talks to the web UI, which keeps your token in a
sealed, `HttpOnly` cookie the page itself cannot read, and refuses any request that did not come
from its own address. The apps never talk to the web UI: they carry a token of their own and send
no `Origin` header, which that refusal would reject.

This is why `TALDRO_PUBLIC_URL` in `.env` must be **exactly** what your browser shows — scheme,
host and port, no trailing slash. Get it wrong and every button answers *403, request origin not
allowed*, including the one that signs you in.

## Who may make an account

`TALDRO_REGISTRATION=invite` is the default, and it means: **the first account on an empty instance
is always allowed, and it is the only one that is.** Everybody after you needs a code, which you
make from *Members → Invite*. Nothing needs to be flipped after you register — the rule is "is this
instance empty", not a setting you have to remember to change.

`TALDRO_REGISTRATION=open` lets anyone who can reach the server make an account and an inventory of
their own. That is the right setting for a server on a network only you can reach, and the wrong
one for a server on the internet.

## Email

Until `TALDRO_SMTP_HOST` is set, taldro sends nothing at all. That is a supported way to run it, and
it has one consequence worth knowing **before** you need it:

> With email off there is no password reset. New accounts are confirmed on creation, "Forgot
> password?" is not offered, and an account whose password is lost cannot be recovered from inside
> taldro.

If more than one person will use the instance, or if you would mind losing access to it, set the
`TALDRO_SMTP_*` block in `.env` and restart. Any relay will do — your provider's, a free
transactional account, or a box of your own — as long as it will accept mail from the address in
`TALDRO_SMTP_FROM`.

## Reaching it from a phone

The apps talk to the API port directly. Whether that works over your network, and whether it should,
is the one part of self-hosting that genuinely needs a decision.

### The recommended path: a real name and a real certificate

Two DNS names pointing at the machine, ports 80 and 443 reachable from the internet, and Caddy in
front. Certificates are fetched and renewed with no further work.

```sh
# in .env
TALDRO_UI_HOST=taldro.example.com
TALDRO_API_HOST=api.taldro.example.com
TALDRO_ACME_EMAIL=you@example.com
TALDRO_PUBLIC_URL=https://taldro.example.com
# only Caddy should be reachable from outside
TALDRO_BIND_ADDR=127.0.0.1
```

```sh
docker compose --profile tls up -d --wait
```

Then the browser goes to `https://taldro.example.com` and the app's **Server** field is
`https://api.taldro.example.com`. Everything works from anywhere, nothing is in the clear, and the
app raises no warning. Two names rather than one because they are two different servers; a single
name cannot serve both without the browser and the app fighting over the same path.

### The honest path: your own network, no certificate

No domain, no open ports: taldro on a machine at home, reached over plain `http`.

**The browser.** It works at `http://localhost:8080` **on the machine running Docker** and nowhere
else. From another computer, at `http://192.168.1.50:8080`, you will sign in, be sent back to the
sign-in page, and get no error at all. The reason is not taldro being clever: the session cookie is
`Secure` and carries the `__Host-` prefix, and browsers store such a cookie only over `https` or on
a loopback address. On an `http://` LAN address the browser accepts the response, drops the cookie,
and the next request arrives signed out. taldro will not weaken that cookie — it is what stops a
page script, or a neighbouring host, taking your session — so the browser on another machine needs
TLS, and there is no way around it.

**The phone.** This works. Point the app's **Server** field at
`http://192.168.1.50:8081` — the API port, not the web UI's. The app carries a token rather than a
cookie, so none of the above applies to it. It will ask you to confirm once that you mean to connect
without encryption, and it will refuse a plain `http://` address that is not on a private network,
because a password sent in the clear across the internet is not a trade-off anyone should be offered.

Everything on that network can read what passes between the phone and the server: your password when
you sign in, and every photograph after that. On a home network that is your own it is a reasonable
trade; on a café's it is not.

## Your own model

The AI features — a draft from a photograph, and asking taldro where something is — run in the API
against whatever endpoint you point it at. A model on your own hardware costs nothing and sends
nothing anywhere.

```sh
docker compose --profile ai up -d --wait
docker compose exec ollama ollama pull <a vision model>
```

then, in `.env`:

```sh
TALDRO_AI_PROVIDER=openai-compatible
TALDRO_AI_ENDPOINT=http://ollama:11434/v1/chat/completions
TALDRO_AI_MODEL=<the model you pulled>
```

and `docker compose up -d api`. The apps label this a *generic model*, which is what it is. Ollama
runs on the processor as configured — slow but working on any machine; the comments beside the
`ollama` service in `selfhost/compose.yml` say what to add for an NVIDIA or an AMD card.

A hosted provider instead: `TALDRO_AI_PROVIDER=anthropic` and `TALDRO_AI_API_KEY=<your key>`. Only
the photograph and the question travel; the inventory stays on your server.

## Backups

The whole of taldro is in the database — items, inventories, members, tags and the photographs
themselves. There is no image directory to forget.

```sh
# a backup, on the machine running taldro
docker compose exec -T postgres pg_dump -U taldro -Fc taldro > taldro-$(date +%F).dump
```

Keep `selfhost/.env` with it: the dump is useless without the database password, and every signed-in
browser is signed out if the cookie key is lost. Restore into an empty instance:

```sh
docker compose up -d postgres --wait
docker compose exec -T postgres pg_restore -U taldro -d taldro --clean --if-exists < taldro-2026-09-18.dump
docker compose up -d --wait
```

Test a restore once, into a throwaway copy, before you need one. A backup nobody has restored is a
file, not a backup.

## Upgrades

```sh
git pull                              # or: edit TALDRO_IMAGE_TAG in .env to the new release
docker compose build                  # or: docker compose pull
docker compose up -d --wait
```

The API applies its own migrations at startup, before it opens the listener, so there is no separate
step and no window where a new binary reads an old schema. Migrations are additive by rule — a
column is added, never dropped in the release that stops using it — which is what makes the next
section possible. Take a backup first anyway; it costs seconds.

## Rolling back

Put the previous `TALDRO_IMAGE_TAG` back and `docker compose up -d --wait`. The old binary runs
against the newer schema, which is why migrations stay additive. **The database is not rolled back**:
anything written by the newer version stays written, and a restore from a dump is the only way to
undo data. Roll the code back first, then decide about the data.

## On Kubernetes

The chart ships both workloads and its own PostgreSQL:

```sh
helm install taldro oci://ghcr.io/schaurian/charts/taldro --version <x.y.z> \
  -f deploy/helm/examples/selfhost.yaml \
  --set postgresql.auth.password="$(openssl rand -hex 24)" \
  --set ui.config.cookieKey="$(openssl rand -base64 64 | tr -d '\n')"
```

`deploy/helm/examples/selfhost.yaml` is a working values file with four lines marked *CHANGE ME*:
the release tag, the two Ingress hostnames and `ui.config.publicOrigin`, which must equal the UI's
hostname exactly for the same reason `TALDRO_PUBLIC_URL` must in compose. The render is covered by a
committed golden (`deploy/helm/goldens/selfhost.yaml`), so this mode cannot quietly rot.

For anything you keep, put the secrets in a Secret of your own and set `existingSecret` to its name,
with the keys `POSTGRES_PASSWORD`, `DATABASE_URL`, `TALDRO_UI_COOKIE_KEY` and — if your relay needs
them — `smtp-user` and `smtp-password`. A values file with a password in it lands in git, in a
backup and in `helm get values`.

`postgresql.enabled: false` together with `externalDatabase.secretName` points the API at a database
you already run; the chart refuses to render both at once rather than leaving you with two.

## The images are private for now

`ghcr.io/schaurian/taldro-api` and `ghcr.io/schaurian/taldro-ui` are not public yet, so a plain
`docker pull` will not find them. `TALDRO_IMAGE_TAG=local` — the default in `.env.example` — builds
both from this checkout instead, which is why the quickstart clones the repository. Once the images
are published, set `TALDRO_IMAGE_TAG` to a release, run `docker compose pull`, and nothing else
changes.

## When it does not work

Three failures account for nearly all of them; the README has the short version.

**Everything answers 403, including sign-in.** `TALDRO_PUBLIC_URL` is not what the browser shows.
Compare the two character by character — `http` against `https`, a port that is there against one
that is not, a trailing slash. Fix `.env`, then `docker compose up -d ui`.

**Sign-in seems to work and lands you back on sign-in.** You are on plain `http` at something other
than `localhost`. See *The honest path* above: the cookie is being dropped by the browser, not by
taldro. Use the machine itself, or set up TLS.

**The phone cannot reach the server.** Check, in order: the **Server** field is the API port
(`8081`), not the web UI's; the phone is on the same network; and the address is `http://` with a
private address or `https://` with a name. `curl http://<address>:8081/api/v1/server` from another
machine on that network answers a small JSON document when the server is reachable, and hangs or
refuses when it is not.

**Anything else:** `docker compose ps` says which container is not healthy and
`docker compose logs api` says why. A container that will not start almost always prints one line
naming the setting it refused.
````

- [ ] **Step 2: Check every claim against the repository**

Run each of these and confirm the document says what the code says. This is the gate for a prose file:

```sh
w0-build feat/selfhost-helm '
  grep -n "set_secure(true)\|__Host-" ui/server/src/session.rs
  grep -n "existing > 0\|RegistrationClosed" api/src/auth/handlers.rs
  grep -n "email_disabled\|verified_now" api/src/auth/handlers.rs
  grep -n "db::migrate" api/src/main.rs
  grep -n "ollama\|v1/chat/completions" api/src/config.rs
  echo "EXIT=$?"'
```

Each claim in the document that the list above covers must be traceable to a line the command
printed. Anything that is not either gets a citation or comes out of the document.

- [ ] **Step 3: Commit**

```sh
git add docs/self-hosting.md
git commit -m "docs: running taldro yourself - TLS, the phone, backups, upgrades and Helm"
git push
```

---

## Task 10: the README, and PR 3

**Files:**
- Modify: `README.md`
- Branch: `feat/selfhost-helm` (continues)

**Decided here:** the issue asks for "a 20-second clip of tap–scan–photo–name" in the README. **No
video is added by this plan.** None exists, recording one needs a printed label, a phone and a lit
room, and the launch clip is Sequence step 4 of the strategy — a placeholder link, or a clip shot
badly to fill a slot, is worse than the sentence it would replace. The README keeps a one-line
description where the clip will go, and the executor files a follow-up issue in Task 12.

**The rule for this task:** the text below is the README, word for word. No task improvises copy.
Where the text names a port, a command or a behaviour, Tasks 3-9 already proved it.

- [ ] **Step 1: Write it**

Replace the whole of `README.md` with:

````markdown
# taldro

Home inventory for people with things in boxes. Stick a tag on the box, tap it with your phone, and
the phone shows you what is inside. Photograph a thing to catalogue it; search for it in plain
words later. Run it on your own machine, or don't.

- **Tags are addresses.** NFC stickers and printed QR labels, one per box or per thing.
- **The phone is the scanner.** Tap, scan, photograph, name. Android now; iOS is coming.
- **Yours to run.** One compose file, one database, no key and no account required.

## Run taldro yourself

You need Docker with the compose plugin, and five minutes. The container images are not published
yet, so step 3 builds them from this checkout — that one takes about fifteen minutes, and only ever
happens once.

1. **Get it.**

   ```sh
   git clone https://github.com/schaurian/taldro.git
   cd taldro/selfhost
   ```

2. **Make your settings file.** This generates a database password and a session key on your own
   machine and writes them into `.env`. Nothing is sent anywhere.

   ```sh
   ./setup.sh
   ```

3. **Build the images.** Once, and it is slow.

   ```sh
   docker compose build
   ```

4. **Start it**, and wait until every container reports healthy.

   ```sh
   docker compose up -d --wait
   ```

5. **Make your account.** Open <http://localhost:8080>, choose **Register**, and fill it in. Yours
   is the first account on this server, so it needs no invite code — and it is the only one that
   does not. Everybody after you needs a code you make under **Members → Invite**.

That is a working taldro: make an inventory, make a box, put things in it, print labels.
`docker compose down` stops it and keeps everything; `docker compose down -v` deletes the data.

### Point the app at it

The app talks to the **API** port, `8081` — not the one the browser uses.

- On the same network, over plain `http`: install the Android app, and on the sign-in screen set
  **Server** to `http://<the machine's address>:8081`, for example `http://192.168.1.50:8081`. The
  app asks you to confirm once that you mean to connect without encryption, because on that network
  everything between the phone and the server is readable — your password included. It refuses a
  plain `http://` address that is not on a private network.
- From anywhere, properly: give the machine two DNS names and turn on the TLS profile, which fetches
  certificates for both by itself. Then **Server** is `https://api.taldro.example.com` and nothing
  is in the clear. [docs/self-hosting.md](docs/self-hosting.md#reaching-it-from-a-phone) has the six
  lines of configuration.

Then tap a tag with the phone and the box opens.

### When it does not work

**Every button answers 403, including sign-in.** `TALDRO_PUBLIC_URL` in `.env` is not exactly what
your browser's address bar shows. It must match on scheme, host and port, with no trailing slash —
`http://localhost:8080`, not `http://127.0.0.1:8080` and not `https://…`. Fix it, then
`docker compose up -d ui`.

**You sign in, and land back on the sign-in page, with no error.** You are reaching it over plain
`http` at something other than `localhost`. The session cookie is `Secure`, and browsers refuse to
store such a cookie on a plain-`http` address that is not loopback, so the browser throws it away
and the next request arrives signed out. Use the machine running Docker, or set up TLS — taldro will
not weaken that cookie.

**The phone says it cannot reach the server.** In order: the **Server** field must be the API port
(`8081`), not `8080`; the phone must be on the same network as the machine; and the address must be
`http://` with a private address, or `https://` with a name. From another machine on that network,
`curl http://<address>:8081/api/v1/server` answers a short JSON document when the server is
reachable.

Anything else: `docker compose ps` says which container is unhealthy, and `docker compose logs api`
says why. A container that refuses to start prints one line naming the setting it refused.

### More

[docs/self-hosting.md](docs/self-hosting.md) covers TLS and the phone in full, email (and what it
means that there is no password reset without it), running your own model so the AI features cost
nothing and send nothing, backups, upgrades, rolling back, and the Helm chart.

## What is in here

- `api/` — Rust (axum, sqlx, Postgres) JSON API with an OpenAPI document
- `ui/` — the web UI: a React SPA in `ui/web`, served by a Rust static server and API proxy in `ui/server`
- `app/` — Kotlin Multiplatform + Compose Multiplatform app (Android and iOS, one UI)
- `app/iosApp/` — the SwiftUI shell around one `ComposeUIViewController`; `app/iosApp/build.sh` builds it (macOS only)
- `deploy/` — the two Dockerfiles and the Helm chart
- `selfhost/` — the compose file, settings and scripts the quickstart above uses
- `docs/` — design specs, implementation plans and the strategy

## Development

```sh
mise install          # toolchains, pinned in .mise.toml
lefthook install      # rustfmt on commit, clippy and freshness checks on push
cp .env.example .env  # local settings; the API listens on 127.0.0.1:8090
mise run db           # Postgres, Mailpit and the fake AI provider, in Docker
mise run check        # everything CI runs
```

The development stack in `compose.yml` and the self-hosting stack in `selfhost/compose.yml` are
separate projects on separate ports, so both can run at once.

`CLAUDE.md` has the working agreements: what to regenerate after which change, how a change reaches
staging and prod, and where secrets live. See `docs/superpowers/specs/` for the design.

## Licence

The code is open source under the [GNU AGPL-3.0](LICENSE): run it, change it, host it yourself; if you offer it
as a service, publish your changes. Any AI models taldro trains are not part of this repository and are
proprietary — *code open, models proprietary*. The name "taldro", the logo and the official builds belong to the
project owner. See [CONTRIBUTING.md](CONTRIBUTING.md) and the plan in `docs/strategy/`.
````

- [ ] **Step 2: Check the numbers against the files**

Every port, path and command in the README above must match what Task 3 and Task 9 committed:

```sh
w0-build feat/selfhost-helm '
  grep -n "TALDRO_UI_PORT\|TALDRO_API_PORT\|TALDRO_PUBLIC_URL" selfhost/.env.example
  grep -n "docker compose" README.md
  test -f docs/self-hosting.md && echo "the link target exists"
  echo "EXIT=$?"'
```

`8080`, `8081` and `http://localhost:8080` must appear in both files with the same values, and both
links out of the README must resolve.

- [ ] **Step 3: The gates and PR 3**

```sh
git add README.md
git commit -m "docs: a quickstart that gets a stranger to a working taldro"
git push
w0-build feat/selfhost-helm 'mise run --skip-tools chart:lint; echo "EXIT=$?"'
```

`EXIT=0`, and the three pre-existing goldens must be untouched: `git diff --stat origin/main -- deploy/helm/goldens/` must list `selfhost.yaml` and nothing else.

```sh
gh pr create --title "docs(selfhost): the quickstart, TLS, backups, upgrades and a Helm values file" --body "<body>"
gh pr diff <n> --name-only
# must list exactly: README.md deploy/helm/examples/selfhost.yaml deploy/helm/goldens/selfhost.yaml
#                    deploy/helm/taldro/templates/secret.yaml deploy/helm/taldro/values.yaml
#                    docs/self-hosting.md scripts/chart-lint.sh
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body says: the chart gap that is closed and why the three goldens did not move; that the mutation
removing the `ui.enabled` gate was run and went red; that no video was added and why; and that the
README's TLS paragraph rests on the `Set-Cookie` attributes the `selfhost` smoke job asserts.

Note that this PR changes `README.md`, which turns the `selfhost` CI job on — so the smoke runs on
this PR too, with no compose change in it. That is deliberate: the README is what the job exists to
protect.

---

## Task 11: the app reaches a server on your own network

**Files:**
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/net/BaseUrlKindTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt`, `app/androidApp/src/main/res/xml/network_security_config.xml`
- Delete: `app/androidApp/src/debug/res/xml/network_security_config.xml`
- Branch: `feat/app-selfhosted-server` (start it here: `git switch main && git pull && git switch -c feat/app-selfhosted-server`)

**The one product behaviour change in this plan, said plainly.** The release APK's network security
config is `<base-config cleartextTrafficPermitted="false" />`, so the platform refuses every plain
`http` connection before the app sees it; only the **debug** variant exempts `10.0.2.2` and
`localhost`. A self-hosted taldro on a home network has no certificate and no public name, so as
shipped today the app cannot reach one at all — the phone half of this whole issue is impossible.
The platform's blanket refusal is replaced by the app's own rule, which can name the host it refuses
and be tested: `https` always; plain `http` to a private address after one explicit confirmation;
plain `http` to anything else never, whatever the person confirms. iOS is untouched — it has no
release to reach a home server with, and its ATS default already refuses.

**And the first account.** `SignInState.registerBlocked` disables **Register** whenever the server
said `invite` and the code field is empty — which is exactly the state of a brand-new self-hosted
instance, whose first account the API would accept. The comment beside the button already says "that
one still gets through — it is the 403 that answers, not this button", and the button contradicts it.
The web has no such block. Android follows web.

**Interfaces:**
- Produces in `BaseUrl.kt`:
  ```kotlin
  sealed interface OriginKind {
      data object Encrypted : OriginKind
      data object PlainOnAPrivateNetwork : OriginKind
      data object PlainOnThePublicInternet : OriginKind
  }
  // in BaseUrl.Companion:
  fun kindOf(origin: String): OriginKind
  ```
  `kindOf` takes an origin that `normalize` has already accepted.
- Produces in `SignInUiState`: `val plainHttpAccepted: Boolean = false` and
  `val originKind: OriginKind? get()`. Removes `val registerBlocked: Boolean`.
- Produces in `SignInViewModel`: `fun setPlainHttpAccepted(value: Boolean)`.
- Produces in `AuthCopy`: `PLAIN_HTTP_WARNING`, `PLAIN_HTTP_CONFIRM`, `PLAIN_HTTP_NOT_CONFIRMED`, `PLAIN_HTTP_REFUSED`.

- [ ] **Step 1: The failing test**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/net/BaseUrlKindTest.kt`:

```kotlin
package com.taldro.app.net

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Which addresses may be reached without encryption. Until this existed the Android platform
 * decided, and its answer was "none" — so a self-hosted taldro on a home network could not be
 * reached at all. The manifest now permits cleartext and this is the rule instead, which means
 * these assertions, and not a line of XML, are what stands between a password and the internet.
 */
class BaseUrlKindTest {
    private fun kind(origin: String) = BaseUrl.kindOf(BaseUrl.normalize(origin).getOrThrow())

    @Test
    fun anEncryptedAddressNeedsNoJudgement() {
        assertEquals(OriginKind.Encrypted, kind("https://api.taldro.com"))
        assertEquals(OriginKind.Encrypted, kind("https://192.168.1.50:8081"))
        assertEquals(OriginKind.Encrypted, kind("https://taldro.local"))
    }

    /**
     * Every range a home, an office or an emulator actually uses, plus the four name suffixes a
     * local network is given. These are offered, with a warning; they are not silently allowed.
     */
    @Test
    fun aPlainAddressOnYourOwnNetworkIsOffered() {
        for (origin in listOf(
            "http://localhost:8081",
            "http://127.0.0.1:8081",
            "http://10.0.2.2:8090",
            "http://10.4.5.6",
            "http://192.168.1.50:8081",
            "http://172.16.0.1",
            "http://172.31.255.254",
            "http://169.254.7.7",
            "http://taldro.local:8081",
            "http://nas.lan",
            "http://taldro.home.arpa",
            "http://taldro.internal",
        )) {
            assertEquals(OriginKind.PlainOnAPrivateNetwork, kind(origin), origin)
        }
    }

    /**
     * MUST-RUN mutation: make the fallback `OriginKind.PlainOnAPrivateNetwork` (or drop the octet
     * bounds so `172.32.0.1` matches `172.16/12`) -> this fails on the first address with
     * "expected PlainOnThePublicInternet but was PlainOnAPrivateNetwork".
     *
     * A password and every photograph after it, in the clear, across the internet. There is no
     * confirmation that makes this reasonable, so there is none to give: it is refused outright.
     * The near-misses are here because an off-by-one in the private ranges is what a careless
     * rewrite produces, and it produces exactly this failure.
     */
    @Test
    fun aPlainAddressOnTheInternetIsRefused() {
        for (origin in listOf(
            "http://taldro.example.com",
            "http://api.taldro.com",
            "http://203.0.113.10",
            // Just outside 172.16/12 on either side.
            "http://172.15.0.1",
            "http://172.32.0.1",
            // Not 192.168/16.
            "http://192.169.1.1",
            // A name that merely ends in something that looks local.
            "http://notreally.localdomain",
            "http://evil.com.local.example",
        )) {
            assertEquals(OriginKind.PlainOnThePublicInternet, kind(origin), origin)
        }
    }
}
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt`:

```kotlin
    /**
     * The first account on a fresh self-hosted server. `GET /server` says `invite`, the person has
     * no code, and the API accepts them anyway because the instance is empty. Until this test the
     * Register button was disabled in exactly that state, so the one account the server would take
     * could not be asked for from the phone.
     *
     * Mutation: restore `enabled = !state.busy && state.registerBlocked.not()` with
     * `registerBlocked = capability.inviteRequired && inviteCode.isBlank()` -> `registerBlocked`
     * no longer exists and the module does not compile; the behavioural guard is this request
     * being made at all.
     */
    @Test
    fun registerOnAFreshInviteOnlyServerWithNoCodeStillAsksTheApi() = runTest {
        // <built exactly like the existing `aSuccessfulRegisterSelectsTheResponsesInventoryWithoutAFetch`
        //  (SignInViewModelTest.kt:398), with the server document reporting registration = invite and
        //  the invite code left empty>
        // 1. a capability of registration=invite
        // 2. toggleRegister(), fill email/password/displayName, leave inviteCode empty
        // 3. register()
        // 4. assert the recorded request body has no `invite_code` key at all
        // 5. assert the 201 response's inventory is selected, exactly as the existing test does
    }

    /**
     * An address on the open internet with no encryption never reaches the network, whatever the
     * switch says. The refusal happens in the view model, before any credential is put on a wire.
     */
    @Test
    fun aPlainHttpServerOnTheInternetIsNeverDialled() = runTest {
        // <same harness; set baseUrl to "http://taldro.example.com", setPlainHttpAccepted(true),
        //  call signIn(), then assert: no request was recorded, and state.errorMessage is
        //  AuthCopy.PLAIN_HTTP_REFUSED>
    }

    /**
     * A private address is offered rather than assumed: without the confirmation nothing is sent.
     */
    @Test
    fun aPlainHttpServerOnYourOwnNetworkWaitsForTheConfirmation() = runTest {
        // <same harness; baseUrl "http://192.168.1.50:8081", plainHttpAccepted left false,
        //  signIn(): no request recorded, errorMessage is AuthCopy.PLAIN_HTTP_NOT_CONFIRMED.
        //  Then setPlainHttpAccepted(true), signIn(): the request IS recorded.>
    }
```

The three bodies are written against the harness already in that file — the executor reads
`SignInViewModelTest.kt` and mirrors its existing `runTest` setup, its fake client and its request
recorder rather than inventing a second one. No new test utility is added.

- [ ] **Step 2: Watch it fail**

```sh
git add app/shared/src/commonTest && git commit -m "test(app): which servers may be reached without encryption" && git push -u origin feat/app-selfhosted-server
w0-build feat/app-selfhosted-server 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest; echo "EXIT=$?"'
```

Expected: the build fails with `Unresolved reference: OriginKind` and `Unresolved reference: kindOf`.

- [ ] **Step 3: The implementation — the rule**

Append to `app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt`, above the `BaseUrl` class:

```kotlin
/**
 * What a typed Server address is, once it parses. The Android manifest permits cleartext so that a
 * self-hosted taldro on a home network can be reached at all, which moves the decision here — where
 * it can name the host it refuses, explain itself, and be tested. iOS keeps the platform's own
 * refusal (ATS), because there is no iOS release pointing at a home server yet.
 */
sealed interface OriginKind {
    /** `https://…`. Nothing to say. */
    data object Encrypted : OriginKind

    /** `http://` to loopback, a private range or a local-network name: offered, with a warning. */
    data object PlainOnAPrivateNetwork : OriginKind

    /** `http://` to anything else: refused, and no confirmation changes that. */
    data object PlainOnThePublicInternet : OriginKind
}
```

and inside `BaseUrl.Companion`, after `normalize`:

```kotlin
        /** The four suffixes a network gives its own names. `.localhost` is in `isPrivate` below. */
        private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal")

        /**
         * Which of the three [OriginKind]s an origin is. Takes an origin [normalize] has accepted,
         * so the scheme is `http` or `https` and the authority is `host[:port]` and nothing else.
         */
        fun kindOf(origin: String): OriginKind {
            if (origin.startsWith("https://")) return OriginKind.Encrypted
            val host = origin.removePrefix("http://").substringBefore(':')
            return if (isPrivate(host)) {
                OriginKind.PlainOnAPrivateNetwork
            } else {
                OriginKind.PlainOnThePublicInternet
            }
        }

        /**
         * Loopback, the three RFC 1918 ranges, link-local, and the names a local network hands out.
         * Anything this cannot prove is private is treated as public, which is the safe direction:
         * the cost of being wrong here is a password crossing the internet in the clear.
         */
        private fun isPrivate(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".localhost")) return true
            if (LOCAL_SUFFIXES.any { host.endsWith(it) }) return true
            val octets = host.split('.')
            if (octets.size != 4) return false
            val n = octets.map { it.toIntOrNull() ?: return false }
            if (n.any { it !in 0..255 }) return false
            return n[0] == 127 ||
                n[0] == 10 ||
                (n[0] == 192 && n[1] == 168) ||
                (n[0] == 172 && n[1] in 16..31) ||
                (n[0] == 169 && n[1] == 254)
        }
```

- [ ] **Step 4: The implementation — the words**

Append to `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt`, in the block that
holds the other sign-in strings:

```kotlin
    /** Under the Server field, whenever the address is plain http on a private network. */
    const val PLAIN_HTTP_WARNING =
        "This address is not encrypted. Your password and your photos cross this network in the " +
            "clear, where anything on it can read them. Only do this on a network you trust."

    /** The switch beside that warning. */
    const val PLAIN_HTTP_CONFIRM = "Connect without encryption"

    /** Sign in or register attempted on such an address with the switch off. */
    const val PLAIN_HTTP_NOT_CONFIRMED =
        "This server is not encrypted. Turn on \"Connect without encryption\" if you mean to."

    /** Plain http to a host that is not on a private network. There is no switch for this one. */
    const val PLAIN_HTTP_REFUSED =
        "That server is on the internet and is not encrypted, so taldro will not send your " +
            "password to it. Use an https:// address."
```

- [ ] **Step 5: The implementation — the view model**

In `SignInUiState`, add the field after `forgotSent` and add the derived property beside
`registering`, and **delete** `registerBlocked`:

```kotlin
    /** The person has said they mean to use a server on their own network without encryption. */
    val plainHttpAccepted: Boolean = false,
) {
    /** Kept as a derived value so every existing reader of the old boolean is unchanged. */
    val registering: Boolean get() = mode == SignInMode.Register

    /** What the typed Server address is, or null while it does not parse at all. */
    val originKind: OriginKind?
        get() = BaseUrl.normalize(baseUrl).getOrNull()?.let { BaseUrl.kindOf(it) }
}
```

Add the setter beside `setBaseUrl`:

```kotlin
    fun setPlainHttpAccepted(value: Boolean) {
        _state.update { it.copy(plainHttpAccepted = value, error = null, errorMessage = null) }
    }
```

and replace `applyBaseUrl` with:

```kotlin
    /**
     * Writes the origin into [BaseUrl] before any call; an unusable origin renders as `bad_request`
     * (6.7), and an unencrypted one is judged here rather than by the platform (see [OriginKind]).
     *
     * Every credentialed call goes through this. The anonymous `GET /server` probe in [askServer]
     * deliberately does not: it carries nothing worth protecting, and a Server field that said
     * nothing about the server until you agreed to something would be a worse screen.
     */
    private fun applyBaseUrl(): Boolean {
        val origin = _state.value.baseUrl.trim()
        val normalized = BaseUrl.normalize(origin).getOrElse { return refuseBaseUrl("That server address isn't valid") }
        when (BaseUrl.kindOf(normalized)) {
            OriginKind.Encrypted -> Unit
            OriginKind.PlainOnThePublicInternet -> return refuseBaseUrl(AuthCopy.PLAIN_HTTP_REFUSED)
            OriginKind.PlainOnAPrivateNetwork ->
                if (!_state.value.plainHttpAccepted) return refuseBaseUrl(AuthCopy.PLAIN_HTTP_NOT_CONFIRMED)
        }
        if (baseUrl.set(origin).isSuccess) return true
        return refuseBaseUrl("That server address isn't valid")
    }

    private fun refuseBaseUrl(message: String): Boolean {
        val error = TaldroError.BadRequest(status = null, message = "invalid base url", requestId = null)
        _state.update { it.copy(busy = false, error = error, errorMessage = message) }
        return false
    }
```

- [ ] **Step 6: The implementation — the screen**

In `SignInScreen.kt`, immediately after the Server `OutlinedTextField` (currently lines 156-163), add:

```kotlin
    when (state.originKind) {
        OriginKind.PlainOnAPrivateNetwork -> {
            Text(text = AuthCopy.PLAIN_HTTP_WARNING, style = MaterialTheme.typography.labelSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = state.plainHttpAccepted,
                    onCheckedChange = actions.setPlainHttpAccepted,
                    modifier = Modifier.testTag(Tags.SIGNIN_PLAIN_HTTP),
                )
                Text(text = AuthCopy.PLAIN_HTTP_CONFIRM)
            }
        }
        OriginKind.PlainOnThePublicInternet ->
            Text(text = AuthCopy.PLAIN_HTTP_REFUSED, style = MaterialTheme.typography.labelSmall)
        else -> Unit
    }
```

Add `SIGNIN_PLAIN_HTTP` to the `Tags` object beside `SIGNIN_BASE_URL`, and `setPlainHttpAccepted`
to the actions holder the screen already takes. Then, at the Register button (line 286-295), delete
the `registerBlocked` term and rewrite the comment:

```kotlin
    Button(
        onClick = actions.register,
        // Never off for a missing code. An `invite` server refuses one with 403 for every account
        // but the very first on an empty instance -- and that first one is exactly the account a
        // freshly self-hosted server exists to take, so the button that would have blocked it is
        // gone and the 403 answers, as the copy under the code field already says it does.
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER),
    ) {
        Text(AuthCopy.REGISTER_SUBMIT)
    }
```

- [ ] **Step 7: The implementation — the manifest**

Replace `app/androidApp/src/main/res/xml/network_security_config.xml` with:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!--
  Cleartext is permitted here, and refused in the app instead.

  taldro is self-hostable, and a self-hosted server on a home network has no certificate and no
  public name: it is reached at http://192.168.x.y:8081 or not at all. A static policy cannot
  express "a private address, yes; the internet, never" - <domain-config> takes names and literals,
  not ranges - so the choice was between forbidding every home server and moving the rule into
  code. It is in code: com.taldro.app.net.BaseUrl.kindOf, with the assertions that hold it in
  app/shared/src/commonTest/kotlin/com/taldro/app/net/BaseUrlKindTest.kt.

  What that rule does: https always; plain http to loopback, 10/8, 172.16/12, 192.168/16, 169.254/16
  or a .local / .lan / .home.arpa / .internal name only after the person turns on a switch that says
  what they are agreeing to; plain http to anything else refused outright, switch or no switch.

  Do not narrow this file back to `false` without deleting that rule, and do not widen the rule
  without changing the test above.
-->
<network-security-config>
    <base-config cleartextTrafficPermitted="true" />
</network-security-config>
```

Delete `app/androidApp/src/debug/res/xml/network_security_config.xml` — it existed only to exempt
`10.0.2.2` and `localhost` from a refusal that no longer happens, and a debug build that was
stricter than the release one would be a confusing way to find that out.

- [ ] **Step 8: Watch it pass**

```sh
git add app/shared/src app/androidApp/src && git rm app/androidApp/src/debug/res/xml/network_security_config.xml
git commit -m "feat(app): reach a self-hosted server on your own network"
git push
w0-build feat/app-selfhosted-server 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest; echo "EXIT=$?"'
```

Expected: `BUILD SUCCESSFUL`, `EXIT=0`, with `BaseUrlKindTest` reporting 3 passing tests.

- [ ] **Step 9: The mutation** — **MUST-RUN**

```sh
w0-build feat/app-selfhosted-server '
  sed -i "s|OriginKind.PlainOnThePublicInternet$|OriginKind.PlainOnAPrivateNetwork|" \
    app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt
  (cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "*BaseUrlKindTest*")
  echo "M4_EXIT=$?"
  git checkout app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt
'
```

Expected: `M4_EXIT=1`, with
`aPlainAddressOnTheInternetIsRefused … expected:<PlainOnThePublicInternet> but was:<PlainOnAPrivateNetwork>. http://taldro.example.com`. Revert. If the `sed` does not match the
implementation as written, the executor applies the same mutation by hand — the point is that
`kindOf`'s fallback becomes permissive.

- [ ] **Step 10: The gate**

```sh
w0-fmt feat/app-selfhosted-server app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt app/shared/src/commonTest/kotlin/com/taldro/app/net/BaseUrlKindTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt | git apply
git add app/shared/src app/androidApp/src
git commit -m "feat(app): reach a self-hosted server on your own network"
git push
w0-build feat/app-selfhosted-server 'mise run --skip-tools app:check; echo "EXIT=$?"'
```

`EXIT=0`. `:androidApp:verifyReleaseManifest` is part of that gate and is what proves the release
manifest still carries no debug scan receiver after a resource file was deleted from the debug set.

---

## Task 12: the whole gate, the emulator run, and PR 4

**Files:** none. This task changes nothing; it is the evidence that the plan's promise holds.

- [ ] **Step 1: The emulator, once, at the end**

Bring the self-hosted stack up on the build host, on the build host's own LAN address, and drive the
emulator against it — the only proof that a phone reaches a self-hosted server over plain `http`,
and the only proof of the Register-button change:

```sh
w0-build feat/app-selfhosted-server '
  LAN=$(ip route get 1.1.1.1 | awk "{print \$7; exit}")
  echo "LAN=$LAN"
  cd selfhost && ./setup.sh >/dev/null 2>&1 || true
  sed -i "s|^TALDRO_PUBLIC_URL=.*|TALDRO_PUBLIC_URL=http://$LAN:8092|;s|^TALDRO_UI_PORT=.*|TALDRO_UI_PORT=8092|;s|^TALDRO_API_PORT=.*|TALDRO_API_PORT=8093|" .env
  COMPOSE_PROJECT_NAME=taldro-manual docker compose up -d --wait
  echo "EXIT=$?"'
```

Then, inside the emulator lock (w5 and w0 both have an `emulator-5554`; install inside the lock
before driving it), install the debug APK, and by hand:

1. Sign-in screen → **Server** = `http://<LAN>:8093`. The warning and the switch appear.
2. Leave the switch off, press **Sign in** → "This server is not encrypted. Turn on …".
3. Turn the switch on. The capability line shows the server answered, and says invite-only.
4. **Register**, with the invite code left empty. The button is **enabled**; the account is created
   and lands in a Home inventory. *(This is the step the old `registerBlocked` made impossible.)*
5. Create a box, generate a tag for it, and tap the written tag: the box opens.
6. Set **Server** to `http://taldro.example.com` → the refusal sentence appears and no request is made.

Capture screenshots of steps 1, 2, 4 and 6 and attach them to the PR. Tear the stack down:
`COMPOSE_PROJECT_NAME=taldro-manual docker compose down -v`.

- [ ] **Step 2: The full gate, on the build host**

```sh
w0-build feat/app-selfhosted-server 'mise run check; echo "EXIT=$?"'
```

`EXIT=0`. This runs `api:lint`, `api:openapi:check`, `api:test`, `api:fuzz`, `chart:lint`,
`workflows:lint`, `app:client:check`, `app:check` and `ui:check` — everything CI runs except the
emulator, which Step 1 covered, and `selfhost:smoke`, which the CI job runs.

- [ ] **Step 3: PR 4**

```sh
gh pr create --title "feat(app): reach a self-hosted server on your own network" --body "<body>"
gh pr diff <n> --name-only     # must list only paths under app/
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body leads with the behaviour change in one paragraph — the manifest now permits cleartext and
the app refuses instead, with the exact rule and where it is tested — then the Register-button fix,
then the must-run mutation and its failure text, then the six emulator screenshots.

- [ ] **Step 4: The PR checklist, for all four**

Before each merge, in order:

- [ ] `gh pr diff <n> --name-only` lists only the paths that PR's tasks name, and nothing from
      another lane.
- [ ] `gh pr checks <url> --watch --fail-fast` ran in the FOREGROUND and printed `EXIT=0`.
- [ ] The PR body names every must-run mutation applied in it, with the assertion text it broke, and
      lists every other mutation as "not run".
- [ ] No file under `deploy/helm/goldens/` other than `selfhost.yaml` differs from `main`.
- [ ] `git diff origin/main --stat -- compose.yml compose.test.yml compose.ci.yml .env.example scripts/fuzz.sh`
      is empty: the developer stack was not touched.
- [ ] `git grep -nE '(POSTGRES_PASSWORD|TALDRO_UI_COOKIE_KEY)=.+' -- selfhost docs README.md` prints
      nothing: no secret has a value in a committed file.
- [ ] Nothing in the PR makes the repository, an image or a chart public.

- [ ] **Step 5: The five must-run mutations, collected**

Every one of these was applied, seen red, and reverted, in the PR named:

| # | PR | Mutation | The assertion it breaks |
|---|---|---|---|
| 1 | 1 | `api/src/health_probe.rs`: `if status.is_success()` → `if true` | `only_a_success_is_healthy`: `called Result::unwrap_err() on an Ok value` |
| 2 | 2 | `selfhost/.env.example`: `POSTGRES_PASSWORD=taldro` | `neither_secret_has_a_value_in_a_committed_file`: "gives POSTGRES_PASSWORD a value" |
| 3 | 2 | `selfhost/compose.yml`: `${TALDRO_AI_ACCESS:-all}` → `${TALDRO_AI_ACCESS:-}` | `an_env_file_with_only_the_two_secrets_still_starts_the_api`: "TALDRO_AI_ACCESS is invalid" |
| 4 | 2 | `selfhost/compose.yml`: the public URL default → `http://wrong.example` | `smoke.sh`: "register answered 403, not 201" |
| 5 | 4 | `BaseUrl.kindOf`: the public fallback → `PlainOnAPrivateNetwork` | `aPlainAddressOnTheInternetIsRefused`: `expected:<PlainOnThePublicInternet>` |

- [ ] **Step 6: The follow-ups**

File two issues, labelled `roadmap` where they belong to one, each one line with a link to this plan:

1. **`taldro set-password <email>`** — with mail off there is no password reset, so a self-hoster who
   forgets theirs is locked out of their own inventory. A privileged CLI subcommand, about twenty
   lines, that must delete the account's other tokens the way `POST /me/password` does. Deliberately
   out of this plan (*Decided questions* 7).
2. **A clip for the README** — twenty seconds of tap–scan–photo–name, where the README's description
   is now. No placeholder was added (*Task 10*). Belongs with Sequence step 4, the launch.

- [ ] **Step 7: Close the issue**

Comment on issue #184 with the four PR links and the one line this plan is judged by — a stranger
with Docker, five numbered steps, an account with no invite code, and the phone finding the tag —
then close it.
