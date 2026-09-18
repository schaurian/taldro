# Auth: email verification, password reset, API tokens — API Implementation Plan

> **Status 2026-09-18:** tasks 1 to 9 and 12 are merged (#160, #204). Tasks 10, 11, 13, 14 and 15 are in
> progress. Where this plan and the code on main disagree, the code wins.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the taldro API a registration mode, email verification, a mail-based password reset, an email-change flow and named API tokens (kind, expiry, read-only), all configured by environment, with Mailpit as the SMTP sink in compose and CI, a regenerated OpenAPI document, chart values for the new settings, and a test for every rule the design states.

**Architecture:** One new module `api/src/mail/` owns everything about outgoing mail: a `Mailer` trait, the lettre SMTP transport, an in-memory sink for tests, three `text/plain` templates, link-token generation and consumption, the per-address cooldown query and the per-IP limiter. The auth module grows one file per surface (`server_info`, `verify`, `reset`, `email_change`, `tokens`); handlers stay thin (extractor → SQL in a transaction → DTO) as the crate already does. `AppState` carries an optional mailer — `None` is the "email disabled" mode — and the hourly housekeeping task in `tasks.rs` learns to purge expired tokens whether or not trash retention is on. Enforcement that must never be forgotten lives in extractors: read-only tokens are refused by method in `CurrentUser`, the client IP is an extractor, and every error reason rides in `details` through the existing `AppError` → `error_finalizer` path.

**Tech Stack:** Rust 2024 (toolchain 1.94, `rust-version = "1.88"`), axum 0.8, sqlx 0.8 (Postgres, offline query data in `api/.sqlx/`), utoipa 5 + utoipa-axum 0.2, argon2, sha2, rand, base64, time, tokio, metrics 0.24; new: lettre 0.11 (SMTP over tokio + rustls/ring, no pool), hyper-util 0.1 as a dev-dependency (its legacy HTTP client, to read mails out of Mailpit); Mailpit `axllent/mailpit:v1.31.1` in compose and CI; Helm 3, kubeconform; Schemathesis 4.26.1 via `scripts/fuzz.sh`.

**Spec:** docs/superpowers/specs/2026-09-16-auth-email-tokens-design.md

## Global Constraints

- Configuration is environment only; absent means disabled or default; a malformed value makes the API refuse to start. `TALDRO_REGISTRATION` = `open` | `invite`, default `open`. `TALDRO_SMTP_HOST` unset disables every mail feature. `TALDRO_SMTP_PORT` 1–65535, default `587`. `TALDRO_SMTP_TLS` = `starttls` | `tls` | `none`, default `starttls`. `TALDRO_SMTP_USER` and `TALDRO_SMTP_PASSWORD`: both or neither. `TALDRO_SMTP_FROM` (`Name <addr>`) and `TALDRO_PUBLIC_UI_URL` are required when the host is set. `TALDRO_MAIL_VERIFY_TTL` default `24h`, `TALDRO_MAIL_RESET_TTL` default `1h`, `TALDRO_MAIL_RESEND_COOLDOWN` default `60s`, `TALDRO_MAIL_IP_LIMIT` = `n/duration`, default `10/1h`.
- Email disabled (`TALDRO_SMTP_HOST` unset): registration sends nothing and accounts count as verified; forgot, resend and email change answer `503 unavailable` with `details.reason = "email_disabled"`.
- `GET /api/v1/server` is anonymous and answers exactly `{ "version", "registration", "email" }`, nothing more.
- Registration: `open` — a registration without a code creates the account with its own `Home` inventory, with a code it joins as today; `invite` — a code is required: missing → `403 forbidden` with `details.reason = "registration_closed"`, unknown → `404 not_found`, expired or exhausted → `410 invite_expired` as today. The first user of an empty instance bootstraps in both modes, as today. Registration still answers `409 email_taken` (accepted by the spec). With mail on, a verification mail is sent after the account is created; the response is unchanged (`201`, account and first token); login is allowed while unverified; `email_verified_at` is `null` until the link is used.
- Mail: lettre, SMTP, async, `text/plain` only, subject prefixed `[taldro]`, one link per mail, TTL stated in the text; templates in `api/src/mail/templates/` with `{{link}}`, `{{ttl}}`, `{{display_name}}`; no HTML. Sending happens on the request path with a 10 s timeout; a failed send is logged with the request id and counted in `taldro_mail_failures_total`, and the endpoint answers as if sent; the link token is stored only if the send succeeded.
- Link tokens: 32 random bytes, base64url in the link, SHA-256 in the database, single use; using one invalidates every other open token of the same kind for that user. Links: `verify` and `email_change` → `{ui}/verify?token=…` (TTL `TALDRO_MAIL_VERIFY_TTL`), `reset` → `{ui}/reset?token=…` (TTL `TALDRO_MAIL_RESET_TTL`).
- `POST /auth/forgot { email }`: anonymous, always `202` with an empty body; a mail is sent only if the account exists **and** is verified. `POST /auth/reset { token, new_password }`: anonymous, `204`; `410 gone` with `details.reason = "token_expired"` or `"token_used"`; `404 not_found` for an unknown token; `422 validation_failed` for a weak password (same rules as register); success deletes **every** token of the user, sessions and API tokens.
- `POST /auth/verify { token }`: anonymous, `204`, sets `email_verified_at`; for an `email_change` token it also replaces `email` (`409 email_taken` if taken meanwhile); same `404`/`410` as reset. `POST /me/verification/resend`: authenticated, `202`, cooldown → `429 rate_limited` with `details.retry_after_seconds`. `POST /me/email { new_email, current_password }`: authenticated, `202`, `409 email_taken`, requires the current password.
- API tokens: `api_tokens` gains `kind` (`session` | `api`), `expires_at` (nullable), `read_only`; login keeps creating `session` tokens exactly as today. `POST /me/tokens { name, expires_in_days?, read_only? }` needs a **session** token and answers `201 { token, id, name, kind, created_at, expires_at, read_only }`; `token` appears in this response only. `GET /me/tokens` lists both kinds with `kind`, `expires_at`, `read_only`, `last_used_at`, `current`. `DELETE /me/tokens/{id}` as today, for both kinds. Names: 1–64 chars, unique per user (`409` with `details.reason = "token_name_taken"`).
- The auth extractor rejects an expired token with `401 unauthorized`, `details.reason = "token_expired"`, and deletes it; expired tokens are also purged hourly. **Read-only = GET/HEAD only, enforced in the extractor**, before any handler runs: every other method answers `403 forbidden` with `details.reason = "token_read_only"`.
- Rate limits: per address — the cooldown between two mails, all kinds combined, DB-backed via the newest `mail_tokens` row; per IP — `TALDRO_MAIL_IP_LIMIT` on register, forgot, resend and email change, in memory (per replica is acceptable), `429 rate_limited` with `details.retry_after_seconds`; the client IP comes from the forwarded header the ingress / UI server set. Login brute force is out of scope.
- **No account enumeration**: forgot, resend and register-in-invite-mode answer identically for existing and unknown addresses; an unverified address never receives a reset link.
- Migration `0003_auth_email_tokens.sql` as in the spec: `users.email_verified_at` (existing rows set to `now()`), table `mail_tokens`, the three `api_tokens` columns. Migrations are additive only; production's database is never rolled back.
- Testing: Mailpit (`axllent/mailpit`, pinned by digest) in compose and CI, the API pointed at it with `TALDRO_SMTP_TLS=none`, tests read mails through Mailpit's HTTP API; every new rule has a test that fails when the rule is removed (each task names the mutation). Fuzz: `scripts/schemathesis.toml` learns the new routes; `forgot` and `resend` (and email change) are held out of the stateful phase.
- Repo rules (CLAUDE.md): `cargo sqlx prepare` after changing any `sqlx::query!` (migrations applied: `mise run db:migrate`) and commit `api/.sqlx/`; `mise run api:openapi` after changing any handler or DTO and commit `api/openapi.json`, then `mise run ui:client` and `mise run app:client` and commit the generated clients (CI's `ui` and `app` jobs fail on either being stale); `cargo fmt` and `cargo clippy --all-targets -- -D warnings` clean; every change is a PR against `main` with a conventional title, checks green (`gh pr checks <url> --watch --fail-fast`) before `gh pr merge --squash`; never push to `main`; never commit secrets (`.env` is gitignored; shared secrets live in Bitwarden and the k8s repo's SOPS files).

---

## File structure

Every path is relative to the repository root. "Owns" is the file's single responsibility.

**Created**

- `api/migrations/0003_auth_email_tokens.sql` — the schema of the design, plus the partial unique index the token-name rule needs (Task 2).
- `api/src/mail/mod.rs` — the `Mailer` trait, `Mail`, `MailError`, `SEND_TIMEOUT`, `Outgoing`, `send_link` (send, then store the token), `cooldown_remaining`.
- `api/src/mail/smtp.rs` — `SmtpMailer`: the lettre transport built from `MailConfig`.
- `api/src/mail/sink.rs` — `MailSink`: the test-time mailer that keeps what it was asked to send and can be told to fail.
- `api/src/mail/link.rs` — link tokens: `Kind`, `generate`, `hash_of`, `url`, `consume` (single use + invalidation of the same kind).
- `api/src/mail/template.rs` — the three templates via `include_str!`, `render`, `subject`, `format_ttl`.
- `api/src/mail/templates/verify.txt`, `reset.txt`, `email_change.txt` — the mail texts.
- `api/src/mail/limit.rs` — `IpLimiter` (sliding window, in memory) and the `ClientIp` extractor.
- `api/src/auth/server_info.rs` — `GET /server`.
- `api/src/auth/verify.rs` — `POST /auth/verify`, `POST /me/verification/resend`.
- `api/src/auth/reset.rs` — `POST /auth/forgot`, `POST /auth/reset`.
- `api/src/auth/email_change.rs` — `POST /me/email`.
- `api/src/auth/tokens.rs` — `TokenKind`, `POST /me/tokens`, `purge_expired`.
- `api/tests/common/mailpit.rs` — reads mails back out of Mailpit's HTTP API.
- `api/tests/mailpit.rs`, `api/tests/registration_mode.rs`, `api/tests/mail.rs`, `api/tests/verify.rs`, `api/tests/reset.rs`, `api/tests/email_change.rs`, `api/tests/rate_limits.rs`, `api/tests/api_tokens.rs` — one integration test file per surface.

**Modified**

- `api/Cargo.toml` — `lettre` dependency; `hyper-util` dev-dependency.
- `api/src/lib.rs` — `AppState` gains `mailer` and `ip_limiter`; `AppState::new` becomes fallible; `pub mod mail`.
- `api/src/main.rs` — connect info on the listener; the housekeeping task; `AppState::new(...)?`.
- `api/src/config.rs` — `Registration`, `MailConfig`, `SmtpTls`, `IpLimit`, `parse_duration`, `parse_ip_limit`, the new `Config` fields, `for_tests_with_mail`.
- `api/src/error.rs` — the new `AppError` variants, their reasons in `details`, `Retry-After` on 429.
- `api/src/tasks.rs` — one hourly loop: trash (when retention > 0) and expired tokens (always).
- `api/src/auth/mod.rs` — routes for every new handler.
- `api/src/auth/dto.rs` — `UserDto.email_verified_at`; `TokenDto.kind/expires_at/read_only`.
- `api/src/auth/handlers.rs` — registration mode, the verification mail after commit, `email_verified_at` on insert, `list_tokens` fields, `check_password` made `pub(crate)`.
- `api/src/auth/extract.rs` — `CurrentUser.kind/read_only`; expiry → 401 + delete; read-only → 403 by method.
- `api/src/openapi.rs` — the two "possible on every authenticated operation" answers, stated once.
- `api/tests/common/mod.rs` — `App.mail`, `with_mail`, `with_mail_config`, `with_mail_no_cooldown`, `req_with_headers`, `post_anon_from`, `post_from`, `link_token`, `bootstrap_verified`; `direct_member` marks its user verified.
- `api/tests/auth.rs` — the second-registration test follows `open` mode; a verified-at-registration test.
- `api/tests/openapi.rs` — paths, public operations, `ERROR_CODES`, `RETURNS`, the budgeted list.
- `api/tests/body_shape.rs` — the new object bodies in its route list.
- `api/tests/health.rs` — `AppState::new(...)` is fallible now.
- `compose.yml`, `compose.test.yml`, `.github/workflows/ci.yml` — Mailpit; the fuzz API pointed at it.
- `.env.example`, `.mise.toml` (`db` task), `CLAUDE.md` — Mailpit locally.
- `scripts/schemathesis.toml`, `scripts/fuzz.sh` — stateful holdouts and their guard.
- `deploy/helm/taldro/values.yaml`, `templates/configmap.yaml`, `templates/deployment.yaml`, `templates/networkpolicy.yaml`, `deploy/helm/examples/{staging,prod}.yaml`, `deploy/helm/goldens/{staging,prod}-no-ui.yaml`, `scripts/chart-lint.sh` — the new settings, the SOPS keys, SMTP egress, the assertions.
- `api/.sqlx/*`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` — regenerated artefacts.

## Conventions for every task

- **One task = one pull request** against `main`, titled like its commit. Start each task with `git switch main && git pull && git switch -c <branch named in the task>`; end with `gh pr create --fill`, `gh pr checks <url> --watch --fail-fast`, `gh pr merge --squash`. Tasks are sequential; each assumes the previous one is merged.
- **TDD** exactly as written: the failing test first, run it and see it fail for the stated reason, implement, run again, then the gate steps. Test code here is complete; adjust only what does not compile.
- **Commands run from `api/`** unless a path says otherwise. Tests: `cargo nextest run --test <file> <name-substring>`; the whole suite: `cargo nextest run`. Postgres and Mailpit: `mise run db` from the repository root; `DATABASE_URL` and `MAILPIT_URL` come from `.env` (`cp .env.example .env`).
- **Gate steps** at the end of a task, in this order and only the ones the task needs: `cargo fmt`, `cargo clippy --all-targets -- -D warnings`, `cargo sqlx prepare` (if any `sqlx::query!` changed; commit `.sqlx/`), `mise run api:openapi && mise run ui:client && mise run app:client` (if any handler or DTO changed; commit `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`), then the tests.
- **Mutation lines**: each rule's test names the change that must make it fail. Run the mutation once, see red, revert. That is the check that the test tests the rule.
- Doc comments in this crate explain *why*; keep that voice.

---

## Task 1: Mailpit in compose, CI and the local environment

**Files:**
- Modify: `compose.yml` (after the `postgres` service, lines 2–16), `compose.test.yml` (services, lines 68–82), `.github/workflows/ci.yml` (the `api` job's `services:` lines 184–197 and `env:` lines 198–211), `.env.example`, `.mise.toml` (`[tasks.db]`, lines 27–29), `CLAUDE.md` (lines 11 and 19), `api/Cargo.toml` (`[dev-dependencies]`, lines 62–69), `api/tests/common/mod.rs` (line 1 area: `pub mod mailpit;`)
- Create: `api/tests/common/mailpit.rs`, `api/tests/mailpit.rs`
- Branch: `ci/mailpit-sink`

**Interfaces:**
- Consumes: Mailpit's HTTP API — `GET /api/v1/messages?limit=1` → `{ "total": n, "messages": [...] }`; `GET /api/v1/search?query=to:%22<addr>%22` → `{ "messages": [{ "ID": "...", "Subject": "...", "To": [{ "Name", "Address" }] }] }`; `GET /api/v1/message/{ID}` → `{ "Subject", "From": { "Name", "Address" }, "To": [...], "Text", "HTML" }`.
- Produces: env `MAILPIT_URL` (HTTP API base) and `MAILPIT_SMTP` (`host:port` of the SMTP listener) read by tests; in `api/tests/common/mailpit.rs`:
  ```rust
  pub fn url() -> String
  pub fn smtp() -> (String, u16)
  pub async fn get_json(path_and_query: &str) -> serde_json::Value
  pub async fn wait_for_mail_to(to: &str) -> serde_json::Value   // the full message
  ```
- Image pin, the same way the repository pins Postgres (tag + digest, tag repeated in a comment where the file allows one): `axllent/mailpit:v1.31.1@sha256:98b916bd3c8d61f7633a52d3ea2f58d00620cb01ca57ab59edde68c347a95365`. Renovate's `docker.pinDigests` keeps it current.

- [ ] **Step 1: The failing test**

Create `api/tests/common/mailpit.rs`:

```rust
//! Reads mails back out of Mailpit, the SMTP sink `compose.yml` and `ci.yml` run beside Postgres.
//!
//! `MAILPIT_URL` is read through dotenvy so `.env` serves it the way it serves `DATABASE_URL`, and
//! a missing value is a panic, not a skip: a mail test that quietly passed without a sink would be
//! the required check that cannot go red.

use bytes::Bytes;
use http_body_util::{BodyExt, Empty};
use hyper_util::client::legacy::Client;
use hyper_util::client::legacy::connect::HttpConnector;
use hyper_util::rt::TokioExecutor;
use serde_json::Value;
use std::time::{Duration, Instant};

/// `MAILPIT_URL`, e.g. `http://127.0.0.1:8025`, without a trailing slash.
pub fn url() -> String {
    dotenvy::var("MAILPIT_URL")
        .expect("MAILPIT_URL must point at Mailpit's HTTP API (see .env.example)")
        .trim_end_matches('/')
        .to_owned()
}

/// `MAILPIT_SMTP` as `(host, port)`, e.g. `127.0.0.1:1025`.
pub fn smtp() -> (String, u16) {
    let raw = dotenvy::var("MAILPIT_SMTP")
        .expect("MAILPIT_SMTP must be host:port of Mailpit's SMTP listener (see .env.example)");
    let (host, port) = raw.rsplit_once(':').expect("MAILPIT_SMTP is host:port");
    (host.to_owned(), port.parse().expect("MAILPIT_SMTP port"))
}

pub async fn get_json(path_and_query: &str) -> Value {
    let client: Client<HttpConnector, Empty<Bytes>> =
        Client::builder(TokioExecutor::new()).build_http();
    let uri: http::Uri = format!("{}{path_and_query}", url()).parse().expect("uri");
    let res = client.get(uri).await.expect("mailpit answered");
    assert!(res.status().is_success(), "mailpit answered {}", res.status());
    let body = res.into_body().collect().await.expect("body").to_bytes();
    serde_json::from_slice(&body).unwrap_or_else(|e| panic!("mailpit sent no json ({e})"))
}

/// The newest message addressed to `to`, waiting up to ten seconds for it to arrive.
///
/// The search is by the whole address, so every test that reads a mail addresses it to an address
/// of its own (a UUID local part does it); Mailpit is shared by every test in the run.
pub async fn wait_for_mail_to(to: &str) -> Value {
    let deadline = Instant::now() + Duration::from_secs(10);
    loop {
        let found = get_json(&format!("/api/v1/search?query=to:%22{to}%22")).await;
        if let Some(first) = found["messages"].as_array().and_then(|m| m.first()) {
            let id = first["ID"].as_str().expect("a message ID");
            return get_json(&format!("/api/v1/message/{id}")).await;
        }
        assert!(
            Instant::now() < deadline,
            "no mail to {to} reached Mailpit within 10 s"
        );
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
}
```

Add `pub mod mailpit;` as the first line after `#![allow(dead_code)]` in `api/tests/common/mod.rs`.

Create `api/tests/mailpit.rs`:

```rust
//! The SMTP sink the mail tests read from. No database: this is the precondition of every test
//! that reads a mail back, checked on its own so a missing sink fails here with its own name.

mod common;

#[tokio::test]
async fn mailpit_answers_its_http_api() {
    let listing = common::mailpit::get_json("/api/v1/messages?limit=1").await;
    assert!(
        listing["total"].is_number(),
        "not Mailpit's message listing: {listing}"
    );
}
```

- [ ] **Step 2: Run it, see it fail**

Run: `cargo nextest run --test mailpit`
Expected: a compile error — `hyper_util` is not a dependency. After Step 3's Cargo change and without Step 3's compose change: a panic `MAILPIT_URL must point at Mailpit's HTTP API`.

- [ ] **Step 3: Mailpit everywhere the API's tests run**

`api/Cargo.toml`, under `[dev-dependencies]`:

```toml
# Only to read mails back out of Mailpit in `tests/mailpit.rs` and `tests/common/mailpit.rs`.
# axum already depends on hyper-util, and these three features add no package: `client-legacy`
# wants socket2, libc, futures-channel, futures-util, tower-service and tracing, every one of
# which is in the lock file already. `git diff --stat Cargo.lock` after adding this must show only
# the hyper-util entry's own dependency list growing.
hyper-util = { version = "0.1", features = ["client-legacy", "http1", "tokio"] }
```

`compose.yml`, a service after `postgres`:

```yaml
  mailpit:
    image: axllent/mailpit:v1.31.1@sha256:98b916bd3c8d61f7633a52d3ea2f58d00620cb01ca57ab59edde68c347a95365
    ports:
      - "1025:1025"
      - "8025:8025"
    healthcheck:
      test: ["CMD", "/mailpit", "readyz"]
      interval: 2s
      timeout: 2s
      retries: 30
```

`compose.test.yml`, a service after `postgres` and the API pointed at it (the values are read from Task 3 on; until then they are ignored, and having them here from the start keeps this file the one place the fuzz stack is described):

```yaml
  # The SMTP sink. The fuzz job never reads it; the host port is for the Android e2e harness, which
  # fetches the reset link from here (design, "Testing"), and 8035 rather than 8025 so this stack
  # and compose.yml's Mailpit can run side by side.
  mailpit:
    image: axllent/mailpit:v1.31.1@sha256:98b916bd3c8d61f7633a52d3ea2f58d00620cb01ca57ab59edde68c347a95365
    ports:
      - "8035:8025"
    healthcheck:
      test: ["CMD", "/mailpit", "readyz"]
      interval: 2s
      timeout: 2s
      retries: 30
```

and in the `api` service:

```yaml
    environment:
      DATABASE_URL: postgres://taldro:taldro@postgres:5432/taldro
      TALDRO_LOG_FORMAT: text
      TALDRO_DOCS: "true"
      TALDRO_TRASH_RETENTION_DAYS: "0"
      TALDRO_REGISTRATION: open
      TALDRO_SMTP_HOST: mailpit
      TALDRO_SMTP_PORT: "1025"
      TALDRO_SMTP_TLS: none
      TALDRO_SMTP_FROM: "taldro <noreply@taldro.test>"
      TALDRO_PUBLIC_UI_URL: http://localhost:8091
      # The seeder registers 32 members and Schemathesis fires hundreds of mail-triggering
      # requests, all from one address. The default 10/1h would turn the eleventh into a 429 that
      # the seeder rightly treats as a failure; the limiter's own behaviour is covered by
      # api/tests/rate_limits.rs, not by this stack.
      TALDRO_MAIL_IP_LIMIT: "100000/1h"
      RUST_LOG: info
    ports:
      - "8090:8080"
    depends_on:
      postgres:
        condition: service_healthy
      mailpit:
        condition: service_healthy
```

`.github/workflows/ci.yml`, in the `api` job's `services:` after `postgres`:

```yaml
      mailpit:
        image: axllent/mailpit:v1.31.1@sha256:98b916bd3c8d61f7633a52d3ea2f58d00620cb01ca57ab59edde68c347a95365 # v1.31.1
        ports:
          - 1025:1025
          - 8025:8025
        options: >-
          --health-cmd "/mailpit readyz"
          --health-interval 5s
          --health-timeout 5s
          --health-retries 20
```

and in the job's `env:` after `DATABASE_URL`:

```yaml
      MAILPIT_URL: http://localhost:8025
      MAILPIT_SMTP: localhost:1025
```

`.env.example`, after the `RUST_LOG` line:

```
# --- Mailpit, the local SMTP sink (`mise run db` starts it beside Postgres). The tests read
# these; the API itself sends nothing unless the TALDRO_SMTP_* block below is uncommented.
MAILPIT_URL=http://127.0.0.1:8025
MAILPIT_SMTP=127.0.0.1:1025
#TALDRO_REGISTRATION=open
#TALDRO_SMTP_HOST=127.0.0.1
#TALDRO_SMTP_PORT=1025
#TALDRO_SMTP_TLS=none
#TALDRO_SMTP_FROM=taldro <noreply@taldro.test>
#TALDRO_PUBLIC_UI_URL=http://localhost:5173
```

`.mise.toml`, the `db` task:

```toml
[tasks.db]
description = "Start Postgres and Mailpit for local development"
run = "docker compose up -d postgres mailpit"
```

`CLAUDE.md` line 11: `mise run db` starts Postgres **and Mailpit**; line 19: "Tests need `DATABASE_URL` **and `MAILPIT_URL` / `MAILPIT_SMTP` (Mailpit's HTTP API and SMTP listener)**; `#[sqlx::test]` creates a database per test."

- [ ] **Step 4: Run it, see it pass**

Run: `cd .. && mise run db && cd api && cargo nextest run --test mailpit`
Expected: `1 passed`. Also `git diff --stat Cargo.lock` shows only the `hyper-util` entry changed.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo deny --config ../deny.toml check && cd .. && mise run workflows:lint`

```bash
git add compose.yml compose.test.yml .github/workflows/ci.yml .env.example .mise.toml CLAUDE.md api/Cargo.toml api/Cargo.lock api/tests/common/mod.rs api/tests/common/mailpit.rs api/tests/mailpit.rs
git commit -m "ci: run Mailpit as the SMTP sink beside Postgres, locally and in CI"
```

---

## Task 2: Migration `0003_auth_email_tokens.sql` and the verified-at field

**Files:**
- Create: `api/migrations/0003_auth_email_tokens.sql`, `api/src/auth/tokens.rs` (only `TokenKind` for now)
- Modify: `api/src/auth/mod.rs` (line 5: `pub mod tokens;`), `api/src/auth/dto.rs` (`UserDto`, lines 44–51), `api/src/auth/handlers.rs` (`fetch_user` lines 30–39, `register` insert lines 122–129, `update_me` query lines 228–237), `api/tests/common/mod.rs` (`direct_member`, lines 277–286), `api/tests/auth.rs` (append)
- Branch: `feat/auth-migration-0003`

**Interfaces:**
- Produces the schema below; `UserDto.email_verified_at: Option<OffsetDateTime>` (RFC 3339 or `null`); `TokenKind { Session, Api }` as a `text` column type.

- [ ] **Step 1: The failing test**

Append to `api/tests/auth.rs`:

```rust
/// With no mail configured an account counts as verified from the moment it exists (design,
/// "Email disabled"), and `GET /me` says so. Until mail arrives in Task 5 this is every account.
#[sqlx::test]
async fn without_mail_an_account_is_verified_at_registration(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(
        me["email_verified_at"]
            .as_str()
            .is_some_and(|t| t.ends_with('Z')),
        "email_verified_at has to be an RFC 3339 instant: {me}"
    );
}
```

- [ ] **Step 2: Run it, see it fail**

Run: `cargo nextest run --test auth without_mail_an_account_is_verified_at_registration`
Expected: fails on the assertion — `email_verified_at` is not in the body (`null`).

- [ ] **Step 3: The migration, exactly the design's text plus one index**

Create `api/migrations/0003_auth_email_tokens.sql`:

```sql
-- Email verification, password reset, email change and API tokens
-- (docs/superpowers/specs/2026-09-16-auth-email-tokens-design.md, "Data model").
--
-- Additive only, like 0002: production's database is never rolled back.

alter table users add column email_verified_at timestamptz;
update users set email_verified_at = now();            -- existing accounts are trusted

create table mail_tokens (
  id            uuid primary key,
  user_id       uuid not null references users(id) on delete cascade,
  kind          text not null check (kind in ('verify','reset','email_change')),
  token_hash    bytea not null unique,
  new_email     text,                                   -- email_change only
  created_at    timestamptz not null default now(),
  expires_at    timestamptz not null,
  used_at       timestamptz
);
create index on mail_tokens (user_id, kind, created_at desc);

alter table api_tokens
  add column kind text not null default 'session' check (kind in ('session','api')),
  add column expires_at timestamptz,
  add column read_only boolean not null default false;

-- Beyond the design's text, and needed by its rule that API token names are unique per user: an
-- insert with `on conflict do nothing` against this index is the one way two concurrent creates
-- of the same name cannot both succeed. Session tokens are outside it on purpose -- a phone that
-- logs in twice names both sessions "phone", and always has.
create unique index api_tokens_api_name_idx on api_tokens (user_id, name) where kind = 'api';
```

Create `api/src/auth/tokens.rs`:

```rust
//! API tokens: the kind of a bearer, and (from Task 10 on) their expiry sweep and creation.

use serde::{Deserialize, Serialize};

/// What a row of `api_tokens` is: a login session, or a named token a person created to act as
/// themselves from a script. Stored as text with a check constraint, the same way `Role` is.
#[derive(
    Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, sqlx::Type, utoipa::ToSchema,
)]
#[serde(rename_all = "lowercase")]
#[sqlx(type_name = "text", rename_all = "lowercase")]
pub enum TokenKind {
    Session,
    Api,
}

impl TokenKind {
    pub fn as_str(self) -> &'static str {
        match self {
            TokenKind::Session => "session",
            TokenKind::Api => "api",
        }
    }
}
```

Add `pub mod tokens;` to `api/src/auth/mod.rs`.

`api/src/auth/dto.rs`, `UserDto`:

```rust
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct UserDto {
    pub id: Uuid,
    pub email: String,
    pub display_name: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    /// When the address was confirmed; `null` until the verification link is used. Always set
    /// on a server without mail, where every account counts as verified.
    // On every response, and still declared optional in the document for the reason the
    // numbering fields on `InventorySummary` are: the committed app and web clients build
    // `UserDto` values in their tests, and a required field would stop those compiling until
    // the web and Android plans rewrite them. Then `required = false` can go.
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = false)]
    pub email_verified_at: Option<OffsetDateTime>,
}
```

`api/src/auth/handlers.rs`: `fetch_user` selects `id, email, display_name, created_at, email_verified_at`; `update_me`'s `returning` lists the same five columns; the `register` insert becomes

```rust
    let inserted = sqlx::query!(
        "insert into users (id, email, password_hash, display_name, email_verified_at)
         values ($1, $2, $3, $4, now()) on conflict (email) do nothing",
        user_id,
        email,
        password_hash,
        display_name
    )
```

(`now()` unconditionally for now; Task 5 makes it `null` when a verification mail goes out.)

`api/tests/common/mod.rs`, `direct_member`: the users insert becomes

```rust
    sqlx::query(
        "insert into users (id, email, password_hash, display_name, email_verified_at)
         values ($1, $2, $3, $4, now())",
    )
```

with a comment: `// A fixture user is an existing account, and existing accounts are trusted (migration 0003).`

- [ ] **Step 4: Run it, see it pass**

Run: `cd .. && mise run db:migrate && cd api && cargo sqlx prepare && cargo nextest run --test auth`
Expected: every auth test passes, the new one included. Mutation: write `null` instead of `now()` in the register insert → `without_mail_an_account_is_verified_at_registration` fails.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add migrations/0003_auth_email_tokens.sql src/auth/tokens.rs src/auth/mod.rs src/auth/dto.rs src/auth/handlers.rs tests/common/mod.rs tests/auth.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): migration 0003 — email_verified_at, mail_tokens, token kind, expiry and read_only"
```

---

## Task 3: Configuration and the new error answers

**Files:**
- Modify: `api/Cargo.toml` (`[dependencies]`), `api/src/config.rs` (struct lines 10–37, `from_lookup` lines 75–146, `for_tests` lines 161–198, tests), `api/src/error.rs` (enum lines 21–69, `ErrorDetail` docs lines 82–99, `status` 110–132, `code` 134–157, `details` 159–169, `error_finalizer` 310–318, unit test 467–552)
- Branch: `feat/auth-config-and-errors`

**Interfaces:**
- Produces in `config.rs`:
  ```rust
  pub enum Registration { Open, Invite }                 // Serialize (lowercase), ToSchema
  pub enum SmtpTls { StartTls, Tls, None }
  pub struct IpLimit { pub count: u32, pub window: Duration }
  impl IpLimit { pub const UNLIMITED: IpLimit; }
  pub struct MailConfig { pub smtp_host: String, pub smtp_port: u16, pub smtp_tls: SmtpTls,
      pub smtp_credentials: Option<(String, String)>, pub from: String, pub public_ui_url: String,
      pub verify_ttl: Duration, pub reset_ttl: Duration, pub resend_cooldown: Duration, pub ip_limit: IpLimit }
  impl MailConfig { pub fn for_tests() -> MailConfig }
  pub struct Config { /* existing */ pub registration: Registration, pub mail: Option<MailConfig> }
  impl Config { pub fn for_tests_with_mail() -> Config }
  pub fn parse_duration(raw: &str) -> Result<Duration, String>
  pub fn parse_ip_limit(raw: &str) -> Result<IpLimit, String>
  ```
- Produces in `error.rs`: `AppError::{RegistrationClosed, TokenExpired, TokenReadOnly, SessionRequired, LinkGone(&'static str), RateLimited { retry_after_seconds: u64 }, EmailDisabled, TokenNameTaken}` with the statuses, codes and `details` of the constraints; `Retry-After` on every 429.

- [ ] **Step 1: The failing tests**

Append to the `tests` module of `api/src/config.rs`:

```rust
    #[test]
    fn registration_defaults_to_open_and_takes_only_the_two_modes() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(c.registration, Registration::Open);
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_REGISTRATION", " invite "),
        ]))
        .unwrap();
        assert_eq!(c.registration, Registration::Invite);
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_REGISTRATION", "closed"),
        ]))
        .unwrap_err();
        assert!(matches!(err, ConfigError::Invalid("TALDRO_REGISTRATION", _)));
    }

    /// No host, no mail -- and the other mail values still have to parse, because a malformed one
    /// is a mistake whether or not it is in use today.
    #[test]
    fn mail_is_off_without_a_host_and_its_values_are_still_checked() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(c.mail.is_none());
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAIL_VERIFY_TTL", "soon"),
        ]))
        .unwrap_err();
        assert!(matches!(err, ConfigError::Invalid("TALDRO_MAIL_VERIFY_TTL", _)));
    }

    #[test]
    fn a_host_needs_a_sender_and_a_public_ui_url_and_takes_the_defaults_for_the_rest() {
        let base = [
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_HOST", "smtp.example.com"),
        ];
        let err = Config::from_lookup(lookup(&base)).unwrap_err();
        assert!(matches!(err, ConfigError::Missing("TALDRO_SMTP_FROM")), "{err}");
        let mut with_from = base.to_vec();
        with_from.push(("TALDRO_SMTP_FROM", "taldro <noreply@example.com>"));
        let err = Config::from_lookup(lookup(&with_from)).unwrap_err();
        assert!(matches!(err, ConfigError::Missing("TALDRO_PUBLIC_UI_URL")), "{err}");
        let mut full = with_from.clone();
        full.push(("TALDRO_PUBLIC_UI_URL", "https://ui.example.com/"));
        let mail = Config::from_lookup(lookup(&full)).unwrap().mail.unwrap();
        assert_eq!(mail.smtp_host, "smtp.example.com");
        assert_eq!(mail.smtp_port, 587);
        assert_eq!(mail.smtp_tls, SmtpTls::StartTls);
        assert!(mail.smtp_credentials.is_none());
        assert_eq!(mail.from, "taldro <noreply@example.com>");
        assert_eq!(mail.public_ui_url, "https://ui.example.com", "the trailing slash is dropped");
        assert_eq!(mail.verify_ttl, Duration::from_secs(24 * 3600));
        assert_eq!(mail.reset_ttl, Duration::from_secs(3600));
        assert_eq!(mail.resend_cooldown, Duration::from_secs(60));
        assert_eq!(mail.ip_limit, IpLimit { count: 10, window: Duration::from_secs(3600) });
    }

    #[test]
    fn smtp_credentials_come_in_pairs() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_USER", "u"),
        ]))
        .unwrap_err();
        assert!(matches!(err, ConfigError::Invalid("TALDRO_SMTP_USER", _)), "{err}");
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_HOST", "smtp.example.com"),
            ("TALDRO_SMTP_FROM", "noreply@example.com"),
            ("TALDRO_PUBLIC_UI_URL", "https://ui.example.com"),
            ("TALDRO_SMTP_USER", "u"),
            ("TALDRO_SMTP_PASSWORD", "p"),
            ("TALDRO_SMTP_TLS", "tls"),
            ("TALDRO_SMTP_PORT", "465"),
        ]))
        .unwrap();
        let mail = c.mail.unwrap();
        assert_eq!(mail.smtp_credentials, Some(("u".to_owned(), "p".to_owned())));
        assert_eq!(mail.smtp_tls, SmtpTls::Tls);
        assert_eq!(mail.smtp_port, 465);
    }

    #[test]
    fn malformed_mail_values_are_named() {
        for (key, value) in [
            ("TALDRO_SMTP_PORT", "0"),
            ("TALDRO_SMTP_PORT", "70000"),
            ("TALDRO_SMTP_TLS", "ssl"),
            ("TALDRO_SMTP_FROM", "not an address"),
            ("TALDRO_PUBLIC_UI_URL", "ui.example.com"),
            ("TALDRO_MAIL_RESET_TTL", "0s"),
            ("TALDRO_MAIL_IP_LIMIT", "10"),
            ("TALDRO_MAIL_IP_LIMIT", "0/1h"),
        ] {
            let err = Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_SMTP_HOST", "smtp.example.com"),
                ("TALDRO_SMTP_FROM", "noreply@example.com"),
                ("TALDRO_PUBLIC_UI_URL", "https://ui.example.com"),
                (key, value),
            ]))
            .unwrap_err();
            assert!(
                matches!(&err, ConfigError::Invalid(k, _) if *k == key),
                "{key}={value}: {err}"
            );
        }
    }

    #[test]
    fn durations_and_ip_limits_parse_their_units() {
        assert_eq!(parse_duration("45s"), Ok(Duration::from_secs(45)));
        assert_eq!(parse_duration("15m"), Ok(Duration::from_secs(900)));
        assert_eq!(parse_duration(" 24h "), Ok(Duration::from_secs(86_400)));
        assert_eq!(parse_duration("7d"), Ok(Duration::from_secs(604_800)));
        for bad in ["", "h", "1x", "1.5h", "-1h", "1 h", "99999999999999999999h"] {
            assert!(parse_duration(bad).is_err(), "{bad:?} parsed");
        }
        assert_eq!(
            parse_ip_limit("10/1h"),
            Ok(IpLimit { count: 10, window: Duration::from_secs(3600) })
        );
        for bad in ["10", "0/1h", "10/0s", "ten/1h", "/1h"] {
            assert!(parse_ip_limit(bad).is_err(), "{bad:?} parsed");
        }
    }

    #[test]
    fn the_test_configurations_differ_only_in_mail() {
        assert!(Config::for_tests().mail.is_none());
        assert_eq!(Config::for_tests().registration, Registration::Open);
        let with = Config::for_tests_with_mail();
        let mail = with.mail.as_ref().expect("mail on");
        assert_eq!(mail.public_ui_url, "https://ui.test");
        assert_eq!(mail.resend_cooldown, Duration::from_secs(60));
        assert_eq!(with.request_timeout, Config::for_tests().request_timeout);
    }
```

In `api/src/error.rs`, extend `statuses_and_codes_follow_the_spec`'s `cases` with:

```rust
            (
                AppError::RegistrationClosed,
                StatusCode::FORBIDDEN,
                "forbidden",
            ),
            (
                AppError::TokenExpired,
                StatusCode::UNAUTHORIZED,
                "unauthorized",
            ),
            (AppError::TokenReadOnly, StatusCode::FORBIDDEN, "forbidden"),
            (AppError::SessionRequired, StatusCode::FORBIDDEN, "forbidden"),
            (AppError::LinkGone("token_used"), StatusCode::GONE, "gone"),
            (
                AppError::RateLimited {
                    retry_after_seconds: 7,
                },
                StatusCode::TOO_MANY_REQUESTS,
                "rate_limited",
            ),
            (
                AppError::EmailDisabled,
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
            ),
            (
                AppError::TokenNameTaken,
                StatusCode::CONFLICT,
                "token_name_taken",
            ),
```

and add a test:

```rust
    /// The reason is what tells `token_read_only` apart from a role that is too low, or
    /// `email_disabled` from a database at capacity: a client branches on it, so each one is pinned.
    #[test]
    fn reasons_and_retry_hints_ride_in_details() {
        let reason = |e: AppError| e.details()["reason"].as_str().map(str::to_owned);
        assert_eq!(reason(AppError::RegistrationClosed).as_deref(), Some("registration_closed"));
        assert_eq!(reason(AppError::TokenExpired).as_deref(), Some("token_expired"));
        assert_eq!(reason(AppError::TokenReadOnly).as_deref(), Some("token_read_only"));
        assert_eq!(reason(AppError::SessionRequired).as_deref(), Some("session_required"));
        assert_eq!(reason(AppError::LinkGone("token_expired")).as_deref(), Some("token_expired"));
        assert_eq!(reason(AppError::LinkGone("token_used")).as_deref(), Some("token_used"));
        assert_eq!(reason(AppError::EmailDisabled).as_deref(), Some("email_disabled"));
        assert_eq!(reason(AppError::TokenNameTaken).as_deref(), Some("token_name_taken"));
        assert_eq!(
            AppError::RateLimited { retry_after_seconds: 42 }.details(),
            json!({ "retry_after_seconds": 42 })
        );
        assert_eq!(reason(AppError::Forbidden), None, "a plain 403 carries no reason");
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `cargo test --lib config:: && cargo test --lib error::`
Expected: compile errors — `Registration`, `SmtpTls`, `IpLimit`, `parse_duration`, the new variants do not exist.

- [ ] **Step 3: Configuration**

`api/Cargo.toml`, `[dependencies]` (alphabetical, after `kamadak-exif`):

```toml
# SMTP for the auth mails, async on tokio, TLS through the rustls stack sqlx already pulls in:
# `ring` is the crypto provider in the lock file and `webpki-roots` the root store, so neither is
# new. No `pool`: a home inventory sends a handful of mails a day, and a pooled connection to a
# provider that drops idle sessions is a first send that fails. New in the lock file with it (list
# what `git diff Cargo.lock` shows when adding it): tokio-rustls, async-trait, fastrand,
# quoted_printable, email-encoding.
lettre = { version = "0.11", default-features = false, features = ["smtp-transport", "builder", "tokio1", "tokio1-rustls", "ring", "webpki-roots"] }
```

`api/src/config.rs` — types, after `LogFormat`:

```rust
/// Who may create an account: anyone (`open`), or only a person holding an invite code (`invite`).
/// Serialised because `GET /server` reports it.
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum Registration {
    Open,
    Invite,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SmtpTls {
    /// Plain connection upgraded with STARTTLS, and refused if the server cannot. Port 587.
    StartTls,
    /// TLS from the first byte. Port 465.
    Tls,
    /// No TLS at all: for the local sink and nothing else.
    None,
}

/// `n` mail-triggering requests per client address per `window`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct IpLimit {
    pub count: u32,
    pub window: Duration,
}

impl IpLimit {
    /// What the limiter is built with when mail is off: it is never consulted then, and a limiter
    /// that admits everything is the honest value for "not in use".
    pub const UNLIMITED: IpLimit = IpLimit {
        count: u32::MAX,
        window: Duration::from_secs(1),
    };
}

/// Everything about outgoing mail. Present exactly when `TALDRO_SMTP_HOST` is set.
#[derive(Clone, Debug)]
pub struct MailConfig {
    pub smtp_host: String,
    pub smtp_port: u16,
    pub smtp_tls: SmtpTls,
    /// User and password, both or neither.
    pub smtp_credentials: Option<(String, String)>,
    /// `Name <addr>`; validated as one at startup.
    pub from: String,
    /// The base of every link in a mail, without a trailing slash.
    pub public_ui_url: String,
    pub verify_ttl: Duration,
    pub reset_ttl: Duration,
    pub resend_cooldown: Duration,
    pub ip_limit: IpLimit,
}

impl MailConfig {
    /// Mail as the tests run it. The host is one nothing dials: every test that uses this hands
    /// the state a `MailSink` (`App::with_mail`), and the one test that speaks SMTP builds its own
    /// transport from `MAILPIT_SMTP`.
    pub fn for_tests() -> MailConfig {
        MailConfig {
            smtp_host: "mailpit.invalid".to_owned(),
            smtp_port: 1025,
            smtp_tls: SmtpTls::None,
            smtp_credentials: None,
            from: "taldro <noreply@taldro.test>".to_owned(),
            public_ui_url: "https://ui.test".to_owned(),
            verify_ttl: Duration::from_secs(24 * 3600),
            reset_ttl: Duration::from_secs(3600),
            resend_cooldown: Duration::from_secs(60),
            ip_limit: IpLimit {
                count: 10,
                window: Duration::from_secs(3600),
            },
        }
    }
}

/// `<integer><unit>`: `45s`, `15m`, `24h`, `7d`. Whole numbers, one unit, nothing else.
pub fn parse_duration(raw: &str) -> Result<Duration, String> {
    let raw = raw.trim();
    let split = raw
        .find(|c: char| !c.is_ascii_digit())
        .ok_or_else(|| format!("expected a number with a unit (s, m, h, d), got {raw:?}"))?;
    let (digits, unit) = raw.split_at(split);
    let n: u64 = digits
        .parse()
        .map_err(|_| format!("expected a number before the unit, got {raw:?}"))?;
    let per_unit = match unit {
        "s" => 1,
        "m" => 60,
        "h" => 3600,
        "d" => 86_400,
        other => return Err(format!("unknown unit {other:?}; use s, m, h or d")),
    };
    n.checked_mul(per_unit)
        .map(Duration::from_secs)
        .ok_or_else(|| format!("{raw:?} is too long to represent"))
}

/// `n/duration`: `10/1h`. Both halves have to be at least one.
pub fn parse_ip_limit(raw: &str) -> Result<IpLimit, String> {
    let (count, window) = raw
        .trim()
        .split_once('/')
        .ok_or_else(|| format!("expected n/duration such as 10/1h, got {raw:?}"))?;
    let count: u32 = count
        .trim()
        .parse()
        .map_err(|_| format!("expected a count before the slash, got {raw:?}"))?;
    if count == 0 {
        return Err("the count must be at least 1".to_owned());
    }
    let window = parse_duration(window)?;
    if window.is_zero() {
        return Err("the window must be longer than zero".to_owned());
    }
    Ok(IpLimit { count, window })
}
```

`Config` gains, after `test_routes`:

```rust
    pub registration: Registration,
    /// `None` when `TALDRO_SMTP_HOST` is unset: every mail feature is off.
    pub mail: Option<MailConfig>,
```

Hoist the inner `fn parse<T>` of `from_lookup` to a private module-level `fn parse<T>(get: &impl Fn(&str) -> Option<String>, key: &'static str, default: T) -> Result<T, ConfigError>` (same body), then add to `from_lookup` before `Ok(Config { ... })`:

```rust
        let registration = match get("TALDRO_REGISTRATION").as_deref().map(str::trim) {
            None | Some("open") => Registration::Open,
            Some("invite") => Registration::Invite,
            Some(other) => {
                return Err(ConfigError::Invalid(
                    "TALDRO_REGISTRATION",
                    format!("expected open or invite, got {other}"),
                ));
            }
        };
        let mail = mail_config(&get)?;
```

with `registration, mail,` in the struct literal, and the function:

```rust
/// The `TALDRO_SMTP_*` and `TALDRO_MAIL_*` block. Every value is parsed whether or not the host is
/// set -- the design says the API refuses to start on a malformed value, and a value nobody reads
/// today is read the day the host is set -- but the two that have no default are only required
/// once there is a host to send through.
fn mail_config(get: &impl Fn(&str) -> Option<String>) -> Result<Option<MailConfig>, ConfigError> {
    fn duration(
        get: &impl Fn(&str) -> Option<String>,
        key: &'static str,
        default: &str,
        min_one_second: bool,
    ) -> Result<Duration, ConfigError> {
        let raw = get(key).unwrap_or_else(|| default.to_owned());
        let d = parse_duration(&raw).map_err(|e| ConfigError::Invalid(key, e))?;
        if min_one_second && d.is_zero() {
            return Err(ConfigError::Invalid(key, "must be at least 1s".to_owned()));
        }
        Ok(d)
    }
    let non_empty = |key: &str| get(key).map(|v| v.trim().to_owned()).filter(|v| !v.is_empty());

    let smtp_port: u16 = parse(get, "TALDRO_SMTP_PORT", 587)?;
    if smtp_port == 0 {
        return Err(ConfigError::Invalid("TALDRO_SMTP_PORT", "must be 1 to 65535".to_owned()));
    }
    let smtp_tls = match get("TALDRO_SMTP_TLS").as_deref().map(str::trim) {
        None | Some("starttls") => SmtpTls::StartTls,
        Some("tls") => SmtpTls::Tls,
        Some("none") => SmtpTls::None,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_SMTP_TLS",
                format!("expected starttls, tls or none, got {other}"),
            ));
        }
    };
    let smtp_credentials = match (non_empty("TALDRO_SMTP_USER"), non_empty("TALDRO_SMTP_PASSWORD")) {
        (Some(user), Some(password)) => Some((user, password)),
        (None, None) => None,
        _ => {
            return Err(ConfigError::Invalid(
                "TALDRO_SMTP_USER",
                "TALDRO_SMTP_USER and TALDRO_SMTP_PASSWORD must be set together".to_owned(),
            ));
        }
    };
    let verify_ttl = duration(get, "TALDRO_MAIL_VERIFY_TTL", "24h", true)?;
    let reset_ttl = duration(get, "TALDRO_MAIL_RESET_TTL", "1h", true)?;
    let resend_cooldown = duration(get, "TALDRO_MAIL_RESEND_COOLDOWN", "60s", false)?;
    let ip_limit = match get("TALDRO_MAIL_IP_LIMIT") {
        None => IpLimit {
            count: 10,
            window: Duration::from_secs(3600),
        },
        Some(raw) => parse_ip_limit(&raw).map_err(|e| ConfigError::Invalid("TALDRO_MAIL_IP_LIMIT", e))?,
    };
    // Parsed on the way in, whether or not a host makes it matter: `lettre` is what will read it.
    if let Some(from) = non_empty("TALDRO_SMTP_FROM") {
        from.parse::<lettre::message::Mailbox>().map_err(|e| {
            ConfigError::Invalid("TALDRO_SMTP_FROM", format!("expected `Name <addr>`: {e}"))
        })?;
    }
    if let Some(url) = non_empty("TALDRO_PUBLIC_UI_URL")
        && !(url.starts_with("http://") || url.starts_with("https://"))
    {
        return Err(ConfigError::Invalid(
            "TALDRO_PUBLIC_UI_URL",
            "must start with http:// or https://".to_owned(),
        ));
    }

    let Some(smtp_host) = non_empty("TALDRO_SMTP_HOST") else {
        return Ok(None);
    };
    let from = non_empty("TALDRO_SMTP_FROM").ok_or(ConfigError::Missing("TALDRO_SMTP_FROM"))?;
    let public_ui_url = non_empty("TALDRO_PUBLIC_UI_URL")
        .map(|u| u.trim_end_matches('/').to_owned())
        .ok_or(ConfigError::Missing("TALDRO_PUBLIC_UI_URL"))?;
    Ok(Some(MailConfig {
        smtp_host,
        smtp_port,
        smtp_tls,
        smtp_credentials,
        from,
        public_ui_url,
        verify_ttl,
        reset_ttl,
        resend_cooldown,
        ip_limit,
    }))
}
```

`for_tests()` gets `registration: Registration::Open, mail: None,`, and after it:

```rust
    /// `for_tests` with mail on. See `MailConfig::for_tests` for what "on" means here.
    pub fn for_tests_with_mail() -> Config {
        Config {
            mail: Some(MailConfig::for_tests()),
            ..Config::for_tests()
        }
    }
```

Extend `defaults_apply_when_only_database_url_is_set` with `assert_eq!(c.registration, Registration::Open); assert!(c.mail.is_none());`.

- [ ] **Step 4: Errors**

`api/src/error.rs`, variants after `InviteExpired`:

```rust
    /// `TALDRO_REGISTRATION=invite`, a non-empty instance, and no invite code.
    #[error("registration on this server needs an invite code")]
    RegistrationClosed,
    /// A bearer past its `expires_at`. The extractor deletes it on the way out.
    #[error("the token has expired")]
    TokenExpired,
    /// A read-only bearer on anything but GET or HEAD.
    #[error("a read-only token may only read")]
    TokenReadOnly,
    /// An API token asked to mint tokens; only a login session may.
    #[error("only a session may create tokens")]
    SessionRequired,
    /// A link that is past its expiry or was already used; the string is the reason,
    /// `token_expired` or `token_used`.
    #[error("the link is no longer valid")]
    LinkGone(&'static str),
    #[error("too many requests; try again in {retry_after_seconds} seconds")]
    RateLimited { retry_after_seconds: u64 },
    /// `TALDRO_SMTP_HOST` is unset, so nothing that sends a mail can be done here.
    #[error("email is not configured on this server")]
    EmailDisabled,
    #[error("the account already has an API token with this name")]
    TokenNameTaken,
```

`status()`: `Forbidden | RegistrationClosed | TokenReadOnly | SessionRequired => FORBIDDEN`; `Unauthorized | InvalidCredentials | TokenExpired => UNAUTHORIZED`; `LinkGone(_) => GONE`; `RateLimited { .. } => TOO_MANY_REQUESTS`; `Unavailable | EmailDisabled => SERVICE_UNAVAILABLE`; `TokenNameTaken` joins the `CONFLICT` arm.

`code()`: `Forbidden | RegistrationClosed | TokenReadOnly | SessionRequired => "forbidden"`; `Unauthorized | TokenExpired => "unauthorized"`; `LinkGone(_) => "gone"`; `RateLimited { .. } => "rate_limited"`; `Unavailable | EmailDisabled => "unavailable"`; `TokenNameTaken => "token_name_taken"`.

`details()`:

```rust
            AppError::RegistrationClosed => json!({ "reason": "registration_closed" }),
            AppError::TokenExpired => json!({ "reason": "token_expired" }),
            AppError::TokenReadOnly => json!({ "reason": "token_read_only" }),
            AppError::SessionRequired => json!({ "reason": "session_required" }),
            AppError::LinkGone(reason) => json!({ "reason": reason }),
            AppError::RateLimited { retry_after_seconds } => {
                json!({ "retry_after_seconds": retry_after_seconds })
            }
            AppError::EmailDisabled => json!({ "reason": "email_disabled" }),
            AppError::TokenNameTaken => json!({ "reason": "token_name_taken" }),
```

`ErrorDetail.code` doc: add `gone`, `rate_limited`, `token_name_taken` to the list (22 codes) and, on `details`: "`reason` for a `forbidden` (`registration_closed`, `token_read_only`, `session_required`), an `unauthorized` (`token_expired`), a `gone` (`token_expired`, `token_used`), an `unavailable` (`email_disabled`) and a `token_name_taken`; `retry_after_seconds` for `rate_limited`."

`error_finalizer`: replace the 503-only block (lines 310–318) with one computed before `payload.details` is moved into the body:

```rust
    // Every 503 is the server out of capacity for the moment -- the memory budget, the database
    // pool, a lock, or a readiness check -- so every one says when to come back; set here rather
    // than by each producer so that a bare 503 from a layer carries it too. A 429 says how long
    // its own limiter asked for, which is in the details it is about to serialise.
    let retry_after = match status {
        StatusCode::SERVICE_UNAVAILABLE => Some(u64::from(crate::capacity::RETRY_AFTER_SECS)),
        StatusCode::TOO_MANY_REQUESTS => payload.details["retry_after_seconds"].as_u64(),
        _ => None,
    };
```

placed right after `let status = res.status();`, and after the `Connection` carry-over:

```rust
    if let Some(secs) = retry_after {
        out.headers_mut()
            .insert(header::RETRY_AFTER, header::HeaderValue::from(secs));
    }
```

- [ ] **Step 5: Run them, see them pass**

Run: `cargo test --lib config:: && cargo test --lib error::`
Expected: all pass. Mutations: return `Ok(None)` before the `TALDRO_SMTP_FROM` parse → `malformed_mail_values_are_named` fails on `TALDRO_SMTP_FROM`; drop the `TOO_MANY_REQUESTS` arm → Task 6's `Retry-After` assertion fails later (no unit test reaches the finalizer; the integration test in Task 6 does).

- [ ] **Step 6: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo deny --config ../deny.toml check && cargo nextest run`

```bash
git add Cargo.toml Cargo.lock src/config.rs src/error.rs
git commit -m "feat(api): registration and mail configuration, and the error answers the auth design adds"
```

---

## Task 4: `GET /api/v1/server` and `TALDRO_REGISTRATION`

**Files:**
- Create: `api/src/auth/server_info.rs`, `api/tests/registration_mode.rs`
- Modify: `api/src/auth/mod.rs` (routes), `api/src/auth/handlers.rs` (`register` lines 74–151), `api/tests/auth.rs` (`second_registration_needs_a_valid_invite`, lines 34–83), `api/tests/openapi.rs` (paths lines 18–43, `public` lines 46–50, `RETURNS` lines 100–135)
- Branch: `feat/server-info-and-registration-mode`

**Interfaces:**
- Produces `GET /api/v1/server` → `200 { "version": String, "registration": "open" | "invite", "email": bool }` (anonymous, tag `server`, operationId `server_info`).
- `register` in `invite` mode: no code on a non-empty instance → `AppError::RegistrationClosed` before the password is hashed; in `open` mode: no code → `create_home`.

- [ ] **Step 1: The failing tests**

Create `api/tests/registration_mode.rs`:

```rust
//! `TALDRO_REGISTRATION` (design, "Registration") and `GET /server`, which tells a client which
//! mode it is looking at.

mod common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::config::{Config, Registration};
use uuid::Uuid;

fn body(email: &str, code: Option<&str>) -> Value {
    let mut b = json!({ "email": email, "password": "correct horse", "display_name": "Member" });
    if let Some(c) = code {
        b["invite_code"] = json!(c);
    }
    b
}

fn invite_mode(pool: PgPool) -> App {
    App::with_config(
        pool,
        Config {
            registration: Registration::Invite,
            ..Config::for_tests()
        },
    )
}

/// `open`: a second person needs nobody's invite and gets a `Home` of their own, the way the
/// first user does. Mutation: drop the `(None, Registration::Open)` arm -> this is a 403.
#[sqlx::test]
async fn open_registration_gives_a_newcomer_a_home_of_their_own(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let created = app
        .post_anon("/auth/register", body("b@example.com", None))
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(created["inventory"]["name"], "Home");
    assert_eq!(created["inventory"]["role"], "owner");
    assert_ne!(created["inventory"]["id"], s.inventory_id.to_string());
    let list = app
        .get("/inventories", created["token"].as_str().unwrap())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(list.as_array().unwrap().len(), 1, "their Home and nothing of the owner's");
}

/// `invite`: no code is a 403 that names its reason, and no account comes of it.
/// Mutation: drop the `(None, Registration::Invite)` arm -> a Home is created and this is a 201.
#[sqlx::test]
async fn invite_mode_refuses_a_registration_without_a_code(pool: PgPool) {
    let app = invite_mode(pool);
    bootstrap(&app).await;
    let res = app
        .post_anon("/auth/register", body("b@example.com", None))
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden");
    assert_eq!(res.json()["error"]["details"]["reason"], "registration_closed");
    let login = app
        .post_anon(
            "/auth/login",
            json!({ "email": "b@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(login.status, StatusCode::UNAUTHORIZED, "no account was created");
}

/// An empty instance bootstraps in both modes: otherwise an invite-only server could never get
/// its first user.
#[sqlx::test]
async fn invite_mode_still_bootstraps_an_empty_instance(pool: PgPool) {
    let app = invite_mode(pool);
    let s = bootstrap(&app).await;
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

/// With a code, `invite` mode is today's registration: unknown is 404, expired is 410, valid joins.
#[sqlx::test]
async fn invite_mode_answers_codes_as_before(pool: PgPool) {
    let app = invite_mode(pool.clone());
    let s = bootstrap(&app).await;
    let res = app
        .post_anon("/auth/register", body("b@example.com", Some("NOPE123456")))
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "invite");
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by, expires_at) values ($1, $2, 'EXPIRED000', 'viewer', $3, now() - interval '1 hour')")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    let res = app
        .post_anon("/auth/register", body("b@example.com", Some("EXPIRED000")))
        .await;
    assert_eq!(res.status, StatusCode::GONE);
    assert_eq!(res.code(), "invite_expired");
    let code = invite(&app, &s, s.inventory_id, "editor").await;
    let joined = app
        .post_anon("/auth/register", body("b@example.com", Some(&code)))
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(joined["inventory"]["id"], s.inventory_id.to_string());
    assert_eq!(joined["inventory"]["role"], "editor");
}

/// Exactly the three values, and nothing else: a client caches this per session and shows or
/// hides "Register", "Forgot password?", "Resend" and "Change email" by it.
#[sqlx::test]
async fn the_server_route_reports_version_registration_and_email(pool: PgPool) {
    let app = App::new(pool.clone());
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        info,
        json!({ "version": taldro::version(), "registration": "open", "email": false })
    );
    let info = invite_mode(pool)
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["registration"], "invite");
}
```

In `api/tests/auth.rs`, rewrite the first block of `second_registration_needs_a_valid_invite` (lines 39–48): the registration without a code is now `expect(StatusCode::CREATED)` with `assert_eq!(res.json()["inventory"]["name"], "Home")`, and rename the test `a_second_registration_joins_by_code_or_gets_its_own_home`. Keep the unknown-code 404 and the valid-code join as they are. Use a different email (`"c@example.com"`) for the no-code registration so the later join with `b@example.com` still creates.

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test registration_mode && cargo nextest run --test auth`
Expected: `open_registration_gives_a_newcomer_a_home_of_their_own` and the renamed auth test fail with 422 (`invite_code is required`); the invite-mode tests fail with 422 instead of 403; the server test fails with 404 `route`.

- [ ] **Step 3: Implement**

Create `api/src/auth/server_info.rs`:

```rust
use axum::Json;
use axum::extract::State;
use serde::Serialize;

use crate::AppState;
use crate::config::Registration;

/// What a client needs before it has an account: which actions to offer at all.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ServerInfo {
    /// The version the binary reports; the same string as this document's `info.version`.
    pub version: String,
    /// `invite`: registration needs an invite code, so a client shows the invite flow rather
    /// than a "Register" link.
    pub registration: Registration,
    /// Whether this server sends mail. "Forgot password?", "Resend verification" and "Change
    /// email" exist only when it does.
    pub email: bool,
}

/// The server's public settings: its version, its registration mode, whether it sends mail.
/// Only these three values, deliberately.
#[utoipa::path(get, path = "/server", tag = "server",
    responses((status = 200, description = "The server's public settings", body = ServerInfo)))]
pub async fn server_info(State(state): State<AppState>) -> Json<ServerInfo> {
    Json(ServerInfo {
        version: crate::version().to_owned(),
        registration: state.config.registration,
        email: state.config.mail.is_some(),
    })
}
```

`api/src/auth/mod.rs`: `pub mod server_info;` and `.routes(routes!(server_info::server_info))` first in the router.

`api/src/auth/handlers.rs`, `register`: add `use crate::config::Registration;` and, after `v.finish()?;` (line 110):

```rust
    // Before the hash, which is the expensive part: an `invite` server refuses a registration
    // without a code outright, unless the instance is empty. The count under the advisory lock
    // below is the one that decides; this read only spares the argon2 work for the common refusal.
    if state.config.registration == Registration::Invite && invite_code.is_none() {
        let existing = sqlx::query_scalar!(r#"select count(*) as "n!" from users"#)
            .fetch_one(&state.pool)
            .await?;
        if existing > 0 {
            return Err(AppError::RegistrationClosed);
        }
    }
```

and replace lines 134–139 with:

```rust
    let inventory = if existing_users == 0 {
        // The first user of an empty instance bootstraps in both modes, as before: an
        // invite-only server could otherwise never get the person who writes its first invite.
        create_home(&mut tx, user_id).await?
    } else {
        match (invite_code, state.config.registration) {
            (Some(code), _) => invites::redeem(&mut tx, &code, user_id).await?,
            (None, Registration::Open) => create_home(&mut tx, user_id).await?,
            (None, Registration::Invite) => return Err(AppError::RegistrationClosed),
        }
    };
```

Add to `register`'s `responses`: `(status = 403, description = "forbidden: this server registers by invite and no invite_code was given (reason registration_closed)", body = ErrorBody),` and change the summary doc to "Create an account: with an invite code, joining its inventory; without one, on an open server, with a `Home` of its own. The first user of an empty instance bootstraps either way."

`api/tests/openapi.rs`: add `"/api/v1/server"` to the paths list; `("get", "/api/v1/server")` to `public`; in `RETURNS` (now `[&str; 35]`) add the row `"GET    /server                               "` and put `forbidden` into the register row after `bad_request`.

- [ ] **Step 4: Run them, see them pass**

Run: `cargo sqlx prepare && cargo nextest run --test registration_mode --test auth --test openapi`
Expected: all pass.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add src/auth/server_info.rs src/auth/mod.rs src/auth/handlers.rs tests/registration_mode.rs tests/auth.rs tests/openapi.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): GET /server, and TALDRO_REGISTRATION open or invite"
```

---

## Task 5: The mail module, and the verification mail at registration

**Files:**
- Create: `api/src/mail/mod.rs`, `api/src/mail/smtp.rs`, `api/src/mail/sink.rs`, `api/src/mail/link.rs`, `api/src/mail/template.rs`, `api/src/mail/templates/verify.txt`, `api/src/mail/templates/reset.txt`, `api/src/mail/templates/email_change.txt`, `api/tests/mail.rs`
- Modify: `api/src/lib.rs` (`pub mod mail;`, `AppState` lines 43–60), `api/src/main.rs` (lines 60 and 137), `api/src/auth/handlers.rs` (`register`), `api/tests/common/mod.rs` (`App`, `with_config`, `on_pool`; new helpers), `api/tests/health.rs` (lines 11, 126, 137), `api/tests/mailpit.rs` (append), `api/tests/registration_mode.rs` (append)
- Branch: `feat/mail-module`

**Interfaces:**
- Produces (`api/src/mail/mod.rs`):
  ```rust
  pub const SEND_TIMEOUT: Duration = Duration::from_secs(10);
  pub struct Mail { pub to: String, pub subject: String, pub body: String }
  pub enum MailError { Smtp(String), Timeout }
  pub type SendFuture<'a> = Pin<Box<dyn Future<Output = Result<(), MailError>> + Send + 'a>>;
  pub trait Mailer: Send + Sync + 'static { fn send<'a>(&'a self, mail: Mail) -> SendFuture<'a>; }
  pub struct Outgoing<'a> { pub user_id: Uuid, pub to: &'a str, pub display_name: &'a str, pub kind: Kind, pub new_email: Option<&'a str> }
  pub async fn send_link(state: &AppState, out: Outgoing<'_>) -> AppResult<()>
  pub async fn cooldown_remaining(exec: impl PgExecutor<'_>, user_id: Uuid, cooldown: Duration) -> AppResult<Option<u64>>
  ```
  `link.rs`: `pub enum Kind { Verify, Reset, EmailChange }` (`sqlx::Type` text, snake_case), `pub struct LinkToken { pub plain: String, pub hash: Vec<u8> }`, `pub fn generate() -> LinkToken`, `pub fn hash_of(plain: &str) -> Vec<u8>`, `pub fn url(public_ui_url: &str, kind: Kind, plain: &str) -> String`, `pub struct Consumed { pub user_id: Uuid, pub kind: Kind, pub new_email: Option<String> }`, `pub async fn consume(tx: &mut PgTransaction<'_>, kinds: &[Kind], plain: &str) -> AppResult<Consumed>`.
  `template.rs`: `pub fn render(kind: Kind, display_name: &str, link: &str, ttl: Duration) -> (String, String)` (subject, body), `pub fn subject(kind: Kind) -> String`, `pub fn format_ttl(ttl: Duration) -> String`.
  `smtp.rs`: `pub struct SmtpMailer`, `pub fn new(config: &MailConfig) -> anyhow::Result<SmtpMailer>`, `impl Mailer`.
  `sink.rs`: `pub struct MailSink` (`Default`), `pub fn sent(&self) -> Vec<Mail>`, `pub fn last_to(&self, to: &str) -> Option<Mail>`, `pub fn set_failing(&self, failing: bool)`, `impl Mailer`.
- `AppState { pool, config, budget, mailer: Option<Arc<dyn Mailer>> }`; `AppState::new(pool, config) -> anyhow::Result<AppState>`; `AppState::with_mailer(pool, config, mailer: Option<Arc<dyn Mailer>>) -> AppState`; `AppState::mail(&self) -> Option<(&MailConfig, &Arc<dyn Mailer>)>`.
- SQL: `insert into mail_tokens (id, user_id, kind, token_hash, new_email, expires_at) values ($1, $2, $3, $4, $5, now() + make_interval(secs => $6))`.
- Metric: `taldro_mail_failures_total`.
- Harness: `App.mail: Option<Arc<MailSink>>`, `App::with_mail(pool)`, `App::with_mail_config(pool, config)`, `App::with_mail_no_cooldown(pool)`, `App::mail(&self) -> &MailSink`, `pub fn link_token(mail: &Mail) -> String`, `pub async fn bootstrap_verified(app: &App) -> Session` (verifies through the link; the verify route is Task 6 — until then the helper is defined but unused).

- [ ] **Step 1: The failing tests**

Create `api/tests/mail.rs`:

```rust
//! The verification mail at registration, the sink the tests read, and what a failed send does.

mod common;

use common::*;
use http::StatusCode;
use sha2::{Digest, Sha256};
use sqlx::PgPool;
use time::OffsetDateTime;

/// Registering on a server with mail sends exactly one `verify` mail, whose link carries a token
/// that is stored only as its SHA-256, and leaves the account unverified until that link is used.
/// Mutation: store `token.plain.as_bytes()` instead of the hash -> the hash assertion fails.
#[sqlx::test]
async fn registering_sends_one_verify_mail_and_stores_its_token_hashed(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;

    let sent = app.mail().sent();
    assert_eq!(sent.len(), 1, "{sent:?}");
    let mail = &sent[0];
    assert_eq!(mail.to, "owner@example.com");
    assert_eq!(mail.subject, "[taldro] Verify your email");
    assert!(mail.body.contains("Hi Owner,"), "{}", mail.body);
    assert!(mail.body.contains("24 hours"), "the TTL is stated: {}", mail.body);
    assert_eq!(mail.body.matches("https://").count(), 1, "one link per mail");
    let token = link_token(mail);
    assert!(mail.body.contains(&format!("https://ui.test/verify?token={token}")));
    assert_eq!(token.len(), 43, "32 bytes, base64url, no padding");

    let row = sqlx::query!(
        r#"select kind, token_hash, new_email, used_at, created_at, expires_at
           from mail_tokens where user_id = $1"#,
        s.user_id
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(row.kind, "verify");
    assert_eq!(row.token_hash, Sha256::digest(token.as_bytes()).to_vec());
    assert!(row.new_email.is_none() && row.used_at.is_none());
    let ttl = row.expires_at - row.created_at;
    assert!(ttl > time::Duration::hours(23) && ttl <= time::Duration::hours(24), "{ttl}");

    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(me["email_verified_at"].is_null(), "unverified until the link is used: {me}");
    app.get("/inventories", &s.token).await.expect(StatusCode::OK);
}

/// A send that fails changes nothing the caller can see: 201, the account exists, and no token is
/// stored -- so the next Resend is not blocked by a cooldown for a mail that never left.
/// Mutation: insert the token before the send -> the "no row" assertion fails.
#[sqlx::test]
async fn a_failed_send_still_answers_created_and_stores_nothing(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    app.mail().set_failing(true);
    let s = bootstrap(&app).await;
    assert!(app.mail().sent().is_empty());
    let rows: i64 = sqlx::query_scalar("select count(*) from mail_tokens where user_id = $1")
        .bind(s.user_id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 0);
    let metrics = app
        .req("GET", "/metrics", None, None)
        .await
        .expect(StatusCode::OK)
        .text();
    assert!(
        metrics.contains("taldro_mail_failures_total 1"),
        "the failure is counted: {metrics}"
    );
}

/// The cooldown reads the newest stored token, whatever its kind.
#[sqlx::test]
async fn the_cooldown_is_measured_from_the_newest_stored_token(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let cooldown = std::time::Duration::from_secs(60);
    let left = taldro::mail::cooldown_remaining(&pool, s.user_id, cooldown)
        .await
        .unwrap()
        .expect("a mail just went out");
    assert!((1..=60).contains(&left), "{left}");
    sqlx::query("update mail_tokens set created_at = created_at - interval '61 seconds' where user_id = $1")
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    assert_eq!(
        taldro::mail::cooldown_remaining(&pool, s.user_id, cooldown).await.unwrap(),
        None
    );
    let nobody = uuid::Uuid::now_v7();
    assert_eq!(
        taldro::mail::cooldown_remaining(&pool, nobody, cooldown).await.unwrap(),
        None,
        "no token, no cooldown"
    );
    let _ = OffsetDateTime::now_utc();
}
```

Append to `api/tests/mailpit.rs`:

```rust
use taldro::config::{MailConfig, SmtpTls};
use taldro::mail::smtp::SmtpMailer;
use taldro::mail::{Mail, Mailer};
use uuid::Uuid;

/// The one test that speaks SMTP: the real transport, TLS off, against Mailpit. What it proves is
/// the part the sink cannot: the sender, the subject, that the body is text and only text.
/// Mutation: drop `ContentType::TEXT_PLAIN` -> lettre sends the body as-is without the header and
/// Mailpit's `Text` is empty; put a name-less From in -> the `From.Name` assertion fails.
#[tokio::test]
async fn the_smtp_mailer_delivers_a_text_mail_to_mailpit() {
    let (host, port) = common::mailpit::smtp();
    let config = MailConfig {
        smtp_host: host,
        smtp_port: port,
        smtp_tls: SmtpTls::None,
        ..MailConfig::for_tests()
    };
    let mailer = SmtpMailer::new(&config).expect("a transport");
    let to = format!("{}@mailpit.test", Uuid::now_v7());
    mailer
        .send(Mail {
            to: to.clone(),
            subject: "[taldro] hello".to_owned(),
            body: "line one\nhttps://ui.test/verify?token=abc\n".to_owned(),
        })
        .await
        .expect("sent");
    let msg = common::mailpit::wait_for_mail_to(&to).await;
    assert_eq!(msg["Subject"], "[taldro] hello");
    assert_eq!(msg["From"]["Name"], "taldro");
    assert_eq!(msg["From"]["Address"], "noreply@taldro.test");
    assert_eq!(msg["To"][0]["Address"], to);
    assert!(
        msg["Text"].as_str().unwrap().contains("https://ui.test/verify?token=abc"),
        "{msg}"
    );
    assert_eq!(msg["HTML"], "", "text/plain only");
}
```

Append to `api/tests/registration_mode.rs`:

```rust
#[sqlx::test]
async fn the_server_route_says_when_mail_is_on(pool: PgPool) {
    let info = App::with_mail(pool)
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["email"], true);
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test mail`
Expected: compile errors — `App::with_mail`, `link_token`, `taldro::mail` do not exist.

- [ ] **Step 3: The module**

`api/src/mail/templates/verify.txt`:

```
Hi {{display_name}},

Please confirm this email address for your taldro account by opening the link below. It is valid for {{ttl}}.

{{link}}

If you did not create a taldro account, you can ignore this mail.
```

`api/src/mail/templates/reset.txt`:

```
Hi {{display_name}},

Someone asked to reset the password of your taldro account. Open the link below to choose a new one. It is valid for {{ttl}} and works once.

{{link}}

If that was not you, ignore this mail: your password stays as it is.
```

`api/src/mail/templates/email_change.txt`:

```
Hi {{display_name}},

You asked to move your taldro account to this email address. Open the link below to confirm it; the address changes only after that. The link is valid for {{ttl}}.

{{link}}

If you did not ask for this, ignore this mail and nothing changes.
```

`api/src/mail/template.rs`:

```rust
//! The three mail texts. Plain files with three placeholders, no HTML, one link each.

use std::time::Duration;

use crate::mail::link::Kind;

const VERIFY: &str = include_str!("templates/verify.txt");
const RESET: &str = include_str!("templates/reset.txt");
const EMAIL_CHANGE: &str = include_str!("templates/email_change.txt");

pub const SUBJECT_PREFIX: &str = "[taldro] ";

pub fn subject(kind: Kind) -> String {
    let what = match kind {
        Kind::Verify => "Verify your email",
        Kind::Reset => "Reset your password",
        Kind::EmailChange => "Confirm your new email",
    };
    format!("{SUBJECT_PREFIX}{what}")
}

/// The subject and the body of one mail.
///
/// The display name is substituted last, after the link and the TTL: it is the one value a person
/// typed, and a name that happens to contain `{{link}}` must land in the mail as those characters,
/// not as a second copy of the link.
pub fn render(kind: Kind, display_name: &str, link: &str, ttl: Duration) -> (String, String) {
    let template = match kind {
        Kind::Verify => VERIFY,
        Kind::Reset => RESET,
        Kind::EmailChange => EMAIL_CHANGE,
    };
    let body = template
        .replace("{{link}}", link)
        .replace("{{ttl}}", &format_ttl(ttl))
        .replace("{{display_name}}", display_name);
    (subject(kind), body)
}

/// `24 hours`, `90 minutes`, `45 seconds`, `7 days`: the largest unit that divides the duration
/// exactly, with days only from two days up so the default reads as the "24h" it was set as.
pub fn format_ttl(ttl: Duration) -> String {
    let s = ttl.as_secs();
    let (n, unit) = if s >= 2 * 86_400 && s % 86_400 == 0 {
        (s / 86_400, "day")
    } else if s > 0 && s % 3600 == 0 {
        (s / 3600, "hour")
    } else if s > 0 && s % 60 == 0 {
        (s / 60, "minute")
    } else {
        (s, "second")
    };
    format!("{n} {unit}{}", if n == 1 { "" } else { "s" })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_template_has_one_link_and_states_the_ttl() {
        for kind in [Kind::Verify, Kind::Reset, Kind::EmailChange] {
            let (subject, body) = render(kind, "Kim", "https://ui.test/x?token=T", Duration::from_secs(3600));
            assert!(subject.starts_with("[taldro] "), "{subject}");
            assert_eq!(body.matches("https://ui.test/x?token=T").count(), 1, "{body}");
            assert!(body.contains("1 hour"), "{body}");
            assert!(body.contains("Hi Kim,"), "{body}");
            assert!(!body.contains("{{"), "a placeholder survived: {body}");
            assert!(!body.contains('<'), "no HTML: {body}");
        }
    }

    #[test]
    fn a_display_name_is_never_expanded() {
        let (_, body) = render(Kind::Verify, "{{link}}", "https://ui.test/v?token=T", Duration::from_secs(60));
        assert_eq!(body.matches("https://ui.test/v?token=T").count(), 1);
        assert!(body.contains("Hi {{link}},"), "{body}");
    }

    #[test]
    fn ttls_read_naturally() {
        assert_eq!(format_ttl(Duration::from_secs(45)), "45 seconds");
        assert_eq!(format_ttl(Duration::from_secs(60)), "1 minute");
        assert_eq!(format_ttl(Duration::from_secs(5400)), "90 minutes");
        assert_eq!(format_ttl(Duration::from_secs(3600)), "1 hour");
        assert_eq!(format_ttl(Duration::from_secs(86_400)), "24 hours");
        assert_eq!(format_ttl(Duration::from_secs(7 * 86_400)), "7 days");
    }
}
```

`api/src/mail/link.rs`:

```rust
//! The tokens in the links: how they are made, hashed, addressed and redeemed.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use rand::RngCore;
use sha2::{Digest, Sha256};
use sqlx::PgTransaction;
use uuid::Uuid;

use crate::error::{AppError, AppResult};

/// Which mail a token belongs to. Stored as text with a check constraint, like `Role`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, sqlx::Type)]
#[sqlx(type_name = "text", rename_all = "snake_case")]
pub enum Kind {
    Verify,
    Reset,
    EmailChange,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Verify => "verify",
            Kind::Reset => "reset",
            Kind::EmailChange => "email_change",
        }
    }
}

pub struct LinkToken {
    pub plain: String,
    pub hash: Vec<u8>,
}

/// 32 random bytes, base64url without padding in the link (43 characters), SHA-256 of that string
/// in the database. No `tal_` prefix: this is not a bearer and must never pass as one.
pub fn generate() -> LinkToken {
    let mut bytes = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut bytes);
    let plain = URL_SAFE_NO_PAD.encode(bytes);
    let hash = hash_of(&plain);
    LinkToken { plain, hash }
}

pub fn hash_of(plain: &str) -> Vec<u8> {
    Sha256::digest(plain.as_bytes()).to_vec()
}

/// The page a link opens. An `email_change` opens the same page as a `verify`: the token carries
/// the new address, the page only posts the token.
pub fn url(public_ui_url: &str, kind: Kind, plain: &str) -> String {
    let page = match kind {
        Kind::Reset => "reset",
        Kind::Verify | Kind::EmailChange => "verify",
    };
    format!("{public_ui_url}/{page}?token={plain}")
}

pub struct Consumed {
    pub user_id: Uuid,
    pub kind: Kind,
    pub new_email: Option<String>,
}

/// Redeems `plain` if it names a token of one of `kinds`, marks it used, and marks every other
/// open token of the same kind for the same user used with it -- a person who asked twice and
/// clicked once has no second link left to click.
///
/// `for update` on the row: two uses of one link at the same instant cannot both pass; the second
/// waits for the first to commit and finds `used_at` set. The order of the checks is the order
/// of usefulness to a person: "already used" says more than "expired", and a token of the wrong
/// kind is as unknown as one that never existed.
pub async fn consume(tx: &mut PgTransaction<'_>, kinds: &[Kind], plain: &str) -> AppResult<Consumed> {
    let hash = hash_of(plain);
    let row = sqlx::query!(
        r#"select user_id, kind as "kind: Kind", new_email, used_at,
                  expires_at <= now() as "expired!"
           from mail_tokens where token_hash = $1 for update"#,
        hash
    )
    .fetch_optional(&mut **tx)
    .await?
    .ok_or(AppError::NotFound("token"))?;
    if !kinds.contains(&row.kind) {
        return Err(AppError::NotFound("token"));
    }
    if row.used_at.is_some() {
        return Err(AppError::LinkGone("token_used"));
    }
    if row.expired {
        return Err(AppError::LinkGone("token_expired"));
    }
    sqlx::query!(
        "update mail_tokens set used_at = now() where user_id = $1 and kind = $2 and used_at is null",
        row.user_id,
        row.kind.as_str()
    )
    .execute(&mut **tx)
    .await?;
    Ok(Consumed {
        user_id: row.user_id,
        kind: row.kind,
        new_email: row.new_email,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tokens_are_43_url_safe_characters_hashed_with_sha256() {
        let a = generate();
        let b = generate();
        assert_eq!(a.plain.len(), 43);
        assert!(a.plain.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_'));
        assert_ne!(a.plain, b.plain);
        assert_eq!(a.hash.len(), 32);
        assert_eq!(a.hash, hash_of(&a.plain));
        assert!(!a.plain.starts_with("tal_"));
    }

    #[test]
    fn links_open_the_page_of_their_kind() {
        assert_eq!(url("https://ui.test", Kind::Verify, "T"), "https://ui.test/verify?token=T");
        assert_eq!(url("https://ui.test", Kind::EmailChange, "T"), "https://ui.test/verify?token=T");
        assert_eq!(url("https://ui.test", Kind::Reset, "T"), "https://ui.test/reset?token=T");
    }
}
```

`api/src/mail/sink.rs`:

```rust
//! The mailer the tests use: it keeps every mail it was handed and can be told to fail.
//! In the crate rather than under `tests/` because the integration tests are a separate crate and
//! hand it to `AppState::with_mailer`.

use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};

use crate::mail::{Mail, MailError, Mailer, SendFuture};

#[derive(Default)]
pub struct MailSink {
    sent: Mutex<Vec<Mail>>,
    failing: AtomicBool,
}

impl MailSink {
    pub fn sent(&self) -> Vec<Mail> {
        self.sent.lock().expect("the sink").clone()
    }

    /// The newest mail to `to`, if any.
    pub fn last_to(&self, to: &str) -> Option<Mail> {
        self.sent().into_iter().rev().find(|m| m.to == to)
    }

    /// Whether every send from now on fails, the way an unreachable relay would.
    pub fn set_failing(&self, failing: bool) {
        self.failing.store(failing, Ordering::SeqCst);
    }
}

impl Mailer for MailSink {
    fn send<'a>(&'a self, mail: Mail) -> SendFuture<'a> {
        Box::pin(async move {
            if self.failing.load(Ordering::SeqCst) {
                return Err(MailError::Smtp("the sink was told to fail".to_owned()));
            }
            self.sent.lock().expect("the sink").push(mail);
            Ok(())
        })
    }
}
```

`api/src/mail/smtp.rs`:

```rust
//! The real mailer: lettre over SMTP, one connection per send.

use anyhow::Context;
use lettre::message::Mailbox;
use lettre::message::header::ContentType;
use lettre::transport::smtp::authentication::Credentials;
use lettre::transport::smtp::client::{Tls, TlsParameters};
use lettre::{AsyncSmtpTransport, AsyncTransport, Message, Tokio1Executor};

use crate::config::{MailConfig, SmtpTls};
use crate::mail::{Mail, MailError, Mailer, SEND_TIMEOUT, SendFuture};

pub struct SmtpMailer {
    transport: AsyncSmtpTransport<Tokio1Executor>,
    from: Mailbox,
}

impl SmtpMailer {
    /// Builds the transport; nothing is dialled until the first send. The `From` was already
    /// parsed once by the configuration, so a failure here is a bug rather than a typo.
    pub fn new(config: &MailConfig) -> anyhow::Result<SmtpMailer> {
        let from: Mailbox = config.from.parse().context("TALDRO_SMTP_FROM")?;
        let tls = match config.smtp_tls {
            SmtpTls::StartTls => Tls::Required(TlsParameters::new(config.smtp_host.clone())?),
            SmtpTls::Tls => Tls::Wrapper(TlsParameters::new(config.smtp_host.clone())?),
            SmtpTls::None => Tls::None,
        };
        // `builder_dangerous` is lettre's name for "I will say what TLS to use myself", which is
        // what the three-way `TALDRO_SMTP_TLS` needs; the `_dangerous` is about `Tls::None`.
        let mut builder = AsyncSmtpTransport::<Tokio1Executor>::builder_dangerous(&config.smtp_host)
            .port(config.smtp_port)
            .tls(tls)
            .timeout(Some(SEND_TIMEOUT));
        if let Some((user, password)) = &config.smtp_credentials {
            builder = builder.credentials(Credentials::new(user.clone(), password.clone()));
        }
        Ok(SmtpMailer {
            transport: builder.build(),
            from,
        })
    }
}

impl Mailer for SmtpMailer {
    fn send<'a>(&'a self, mail: Mail) -> SendFuture<'a> {
        Box::pin(async move {
            let to: Mailbox = mail
                .to
                .parse()
                .map_err(|e| MailError::Smtp(format!("recipient: {e}")))?;
            let message = Message::builder()
                .from(self.from.clone())
                .to(to)
                .subject(mail.subject)
                .header(ContentType::TEXT_PLAIN)
                .body(mail.body)
                .map_err(|e| MailError::Smtp(format!("building the message: {e}")))?;
            self.transport
                .send(message)
                .await
                .map(drop)
                .map_err(|e| MailError::Smtp(e.to_string()))
        })
    }
}
```

`api/src/mail/mod.rs`:

```rust
//! Outgoing mail: the link mails of the auth design, what sends them, and what the tests read.

pub mod link;
pub mod sink;
pub mod smtp;
pub mod template;

use std::future::Future;
use std::pin::Pin;
use std::time::Duration;

use sqlx::PgExecutor;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppResult};
pub use link::Kind;

/// How long one send may take, connect and handshake included, before it is given up on and
/// counted as failed. On the request path, so bounded well inside the 30 s request timeout.
pub const SEND_TIMEOUT: Duration = Duration::from_secs(10);

/// One message. `text/plain` only; the design has no HTML.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Mail {
    pub to: String,
    pub subject: String,
    pub body: String,
}

#[derive(Debug, thiserror::Error)]
pub enum MailError {
    #[error("smtp: {0}")]
    Smtp(String),
    #[error("the send did not finish within {} s", SEND_TIMEOUT.as_secs())]
    Timeout,
}

pub type SendFuture<'a> = Pin<Box<dyn Future<Output = Result<(), MailError>> + Send + 'a>>;

/// Something that delivers a `Mail`: SMTP in every real process, the sink in tests. A boxed
/// future rather than `async fn` in the trait so the state can hold it as `dyn Mailer`.
pub trait Mailer: Send + Sync + 'static {
    fn send<'a>(&'a self, mail: Mail) -> SendFuture<'a>;
}

/// What a link mail is about.
pub struct Outgoing<'a> {
    pub user_id: Uuid,
    /// Where it goes: the account's address, or the new one an `email_change` confirms.
    pub to: &'a str,
    pub display_name: &'a str,
    pub kind: Kind,
    /// Stored with the token for an `email_change`, so redeeming it knows what to write.
    pub new_email: Option<&'a str>,
}

/// Sends one link mail and, only if it went out, stores the link token.
///
/// Never an error for the caller's sake. A send that fails is logged -- the request id is a field
/// of the surrounding span -- and counted in `taldro_mail_failures_total`, and then swallowed, so
/// the endpoint answers as if the mail had been sent: the caller learns neither whether the
/// address exists nor whether the relay is up. Nothing is stored for a failed send, which is what
/// lets **Resend** recover a lost mail: the cooldown reads the newest stored token, and there is
/// none. The recipient's address is not in the log line; the kind is.
pub async fn send_link(state: &AppState, out: Outgoing<'_>) -> AppResult<()> {
    let (config, mailer) = state
        .mail()
        .ok_or_else(|| AppError::Internal(anyhow::anyhow!("send_link with mail disabled")))?;
    let ttl = match out.kind {
        Kind::Reset => config.reset_ttl,
        Kind::Verify | Kind::EmailChange => config.verify_ttl,
    };
    let token = link::generate();
    let url = link::url(&config.public_ui_url, out.kind, &token.plain);
    let (subject, body) = template::render(out.kind, out.display_name, &url, ttl);
    let mail = Mail {
        to: out.to.to_owned(),
        subject,
        body,
    };
    let sent = tokio::time::timeout(SEND_TIMEOUT, mailer.send(mail))
        .await
        .unwrap_or(Err(MailError::Timeout));
    if let Err(e) = sent {
        metrics::counter!("taldro_mail_failures_total").increment(1);
        tracing::error!(error = %e, kind = out.kind.as_str(), "mail send failed; answering as if sent");
        return Ok(());
    }
    sqlx::query!(
        "insert into mail_tokens (id, user_id, kind, token_hash, new_email, expires_at)
         values ($1, $2, $3, $4, $5, now() + make_interval(secs => $6))",
        Uuid::now_v7(),
        out.user_id,
        out.kind.as_str(),
        token.hash,
        out.new_email,
        ttl.as_secs_f64()
    )
    .execute(&state.pool)
    .await?;
    Ok(())
}

/// Seconds until the account may be sent another mail, or `None` when it may be sent one now.
///
/// Keyed on the account, over every kind: the newest stored token is the newest mail that went
/// out, because a token is stored only for a mail that did. A failed send therefore starts no
/// cooldown, which is what the design's "a lost mail is recoverable by Resend" needs.
pub async fn cooldown_remaining(
    exec: impl PgExecutor<'_>,
    user_id: Uuid,
    cooldown: Duration,
) -> AppResult<Option<u64>> {
    let remaining = sqlx::query_scalar!(
        r#"select extract(epoch from (max(created_at) + make_interval(secs => $2) - now()))::float8 as "remaining"
           from mail_tokens where user_id = $1"#,
        user_id,
        cooldown.as_secs_f64()
    )
    .fetch_one(exec)
    .await?;
    Ok(remaining.filter(|r| *r > 0.0).map(|r| r.ceil() as u64))
}
```

`api/src/lib.rs`: `pub mod mail;` and

```rust
#[derive(Clone)]
pub struct AppState {
    pub pool: sqlx::PgPool,
    pub config: Arc<config::Config>,
    /// The process-wide memory budget every argon2 operation and image decode draws from. One per
    /// process: every clone of the state shares it.
    pub budget: capacity::Budget,
    /// What sends mail, or `None` when `TALDRO_SMTP_HOST` is unset and every mail feature is off.
    /// Always present together with `config.mail`; `mail()` hands out the pair.
    pub mailer: Option<Arc<dyn mail::Mailer>>,
}

impl AppState {
    /// The state a real process runs on: SMTP when the configuration says so.
    pub fn new(pool: sqlx::PgPool, config: config::Config) -> anyhow::Result<AppState> {
        let mailer = match &config.mail {
            Some(mail) => Some(Arc::new(mail::smtp::SmtpMailer::new(mail)?) as Arc<dyn mail::Mailer>),
            None => None,
        };
        Ok(AppState::with_mailer(pool, config, mailer))
    }

    /// The state with a mailer of the caller's choosing: the tests hand a `MailSink` in.
    pub fn with_mailer(
        pool: sqlx::PgPool,
        config: config::Config,
        mailer: Option<Arc<dyn mail::Mailer>>,
    ) -> AppState {
        let budget = capacity::Budget::new(capacity::BLOCKING_BUDGET_MIB, config.blocking_wait);
        AppState {
            pool,
            config: Arc::new(config),
            budget,
            mailer,
        }
    }

    /// The mail configuration and the mailer, together or not at all.
    pub fn mail(&self) -> Option<(&config::MailConfig, &Arc<dyn mail::Mailer>)> {
        self.config.mail.as_ref().zip(self.mailer.as_ref())
    }
}
```

`api/src/main.rs` line 60: `let state = AppState::new(pool, config)?;`; line 137: `taldro::build(AppState::new(pool, config)?)`. `api/tests/health.rs` lines 11, 126, 137: `AppState::new(pool, config).expect("a state without mail")` (and the same for the other two).

`api/src/auth/handlers.rs`, `register`: the insert takes `$5`:

```rust
    // Verified from the start only where no verification mail can be sent (design, "Email
    // disabled"); with mail on, `null` until the link is used.
    let verified_now = state.mail().is_none();
    let inserted = sqlx::query!(
        "insert into users (id, email, password_hash, display_name, email_verified_at)
         values ($1, $2, $3, $4, case when $5 then now() end) on conflict (email) do nothing",
        user_id,
        email,
        password_hash,
        display_name,
        verified_now
    )
```

and after `tx.commit().await?;`:

```rust
    // After the commit: the account exists whatever happens to the mail, and a send that fails is
    // answered as if it had not (see `mail::send_link`).
    if state.mail().is_some() {
        mail::send_link(
            &state,
            mail::Outgoing {
                user_id,
                to: &email,
                display_name: &display_name,
                kind: mail::Kind::Verify,
                new_email: None,
            },
        )
        .await?;
    }
```

with `use crate::mail;` at the top.

`api/tests/common/mod.rs`:

```rust
use std::sync::Arc;
use taldro::mail::Mailer;
use taldro::mail::sink::MailSink;

pub struct App {
    pub router: Router,
    pub state: AppState,
    /// Every mail the app sent, when it was built with `App::with_mail`; `None` means mail is
    /// off, as `Config::for_tests` has it.
    pub mail: Option<Arc<MailSink>>,
}

impl App {
    pub fn new(pool: PgPool) -> App {
        App::with_config(pool, Config::for_tests())
    }

    pub fn with_config(pool: PgPool, config: Config) -> App {
        let app_pool = app_pool(&pool, &config);
        App::on_pool(app_pool, config)
    }

    pub fn on_pool(pool: PgPool, config: Config) -> App {
        let state = AppState::new(pool, config).expect("the test configuration builds a state");
        App {
            router: router(state.clone()),
            state,
            mail: None,
        }
    }

    /// The app with mail on, delivered to a sink this returns through `mail()`.
    pub fn with_mail(pool: PgPool) -> App {
        App::with_mail_config(pool, Config::for_tests_with_mail())
    }

    /// `with_mail` without the cooldown, for the tests that send twice to one address on purpose.
    pub fn with_mail_no_cooldown(pool: PgPool) -> App {
        let mut config = Config::for_tests_with_mail();
        config.mail.as_mut().expect("mail on").resend_cooldown = std::time::Duration::ZERO;
        App::with_mail_config(pool, config)
    }

    pub fn with_mail_config(pool: PgPool, config: Config) -> App {
        assert!(config.mail.is_some(), "with_mail_config needs mail on");
        let sink = Arc::new(MailSink::default());
        let app_pool = app_pool(&pool, &config);
        let state = AppState::with_mailer(app_pool, config, Some(sink.clone() as Arc<dyn Mailer>));
        App {
            router: router(state.clone()),
            state,
            mail: Some(sink),
        }
    }

    pub fn mail(&self) -> &MailSink {
        self.mail.as_deref().expect("built with App::with_mail")
    }
    // req, get, post, ... unchanged
}

/// The app's own pool against the test database. (Move the whole comment that sits on
/// `with_config` today -- the reaper, the thirty-second deadline, the 503s -- onto this function.)
fn app_pool(pool: &PgPool, config: &Config) -> PgPool {
    let app_pool = taldro::db::pool_options(config)
        .min_connections(1)
        .idle_timeout(None::<std::time::Duration>)
        .max_lifetime(None::<std::time::Duration>)
        .connect_lazy_with(taldro::db::connect_options(
            config,
            (*pool.connect_options()).clone(),
        ));
    let (source, owned) = (pool.clone(), app_pool.clone());
    tokio::spawn(async move {
        source.close_event().await;
        owned.close().await;
    });
    app_pool
}

/// The `token=` value of the one link in a mail.
pub fn link_token(mail: &taldro::mail::Mail) -> String {
    let start = mail.body.find("token=").expect("a link with a token") + "token=".len();
    mail.body[start..]
        .split(char::is_whitespace)
        .next()
        .unwrap()
        .to_owned()
}

/// `bootstrap` on an app built with `App::with_mail`, then its verify link: the verified owner
/// most mail tests start from. Needs `POST /auth/verify` (Task 6).
pub async fn bootstrap_verified(app: &App) -> Session {
    let s = bootstrap(app).await;
    let mail = app
        .mail()
        .last_to("owner@example.com")
        .expect("the registration sent a verify mail");
    app.post_anon("/auth/verify", serde_json::json!({ "token": link_token(&mail) }))
        .await
        .expect(StatusCode::NO_CONTENT);
    s
}
```

- [ ] **Step 4: Run them, see them pass**

Run: `cargo sqlx prepare && cargo test --lib mail:: && cargo nextest run --test mail --test mailpit --test registration_mode --test auth --test health`
Expected: all pass (`bootstrap_verified` is unused until Task 6; `#![allow(dead_code)]` covers it). Mutations as named in the tests, plus: remove the `tokio::time::timeout` wrapper → no test fails (the sink never hangs), which is why the 10 s is a constant with a doc comment rather than a tested path.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo deny --config ../deny.toml check && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add Cargo.lock src/mail src/lib.rs src/main.rs src/auth/handlers.rs tests/common/mod.rs tests/mail.rs tests/mailpit.rs tests/registration_mode.rs tests/health.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): the mail module, and a verification mail at registration"
```

---

## Task 6: `POST /auth/verify` and `POST /me/verification/resend`

**Files:**
- Create: `api/src/auth/verify.rs`, `api/tests/verify.rs`
- Modify: `api/src/auth/mod.rs`, `api/tests/openapi.rs`
- Branch: `feat/email-verification`

**Interfaces:**
- `POST /auth/verify { token }` → `204`; `404 not_found` (resource `token`); `410 gone` reason `token_expired` | `token_used`; `409 email_taken` (email-change link whose address was taken meanwhile); `422 validation_failed`. Anonymous; works whether or not mail is on (it only redeems).
- `POST /me/verification/resend` (no body) → `202`; `429 rate_limited` + `details.retry_after_seconds` + `Retry-After`; `503 unavailable` reason `email_disabled`; already verified → `202`, nothing sent.
- DTO: `VerifyRequest { token: String }` (1–128).
- SQL: `update users set email_verified_at = now(), updated_at = now() where id = $1`; for an email change `update users set email = $2, email_verified_at = now(), updated_at = now() where id = $1` with a unique violation mapped to `EmailTaken`.

- [ ] **Step 1: The failing tests**

Create `api/tests/verify.rs`:

```rust
//! Email verification (design, "Email verification and change"): the link, its single use, its
//! expiry, and the resend with its cooldown.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

async fn verify(app: &App, token: &str) -> Resp {
    app.post_anon("/auth/verify", json!({ "token": token })).await
}

/// Mutation: drop the `update users set email_verified_at` -> `email_verified_at` stays null.
#[sqlx::test]
async fn the_verify_link_marks_the_address_verified(pool: PgPool) {
    let app = App::with_mail(pool);
    let s = bootstrap(&app).await;
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    verify(&app, &token).await.expect(StatusCode::NO_CONTENT);
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(me["email_verified_at"].as_str().is_some(), "{me}");
}

/// Mutation: drop `used_at is not null` -> the second use is a 204.
#[sqlx::test]
async fn a_verify_link_works_once(pool: PgPool) {
    let app = App::with_mail(pool);
    bootstrap(&app).await;
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    verify(&app, &token).await.expect(StatusCode::NO_CONTENT);
    let res = verify(&app, &token).await;
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.code(), "gone");
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");
}

/// Mutation: drop the `expired` check -> a 204 for a link past its TTL.
#[sqlx::test]
async fn an_expired_verify_link_is_gone(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    sqlx::query("update mail_tokens set expires_at = now() - interval '1 second' where user_id = $1")
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    let res = verify(&app, &token).await;
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "token_expired");
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(me["email_verified_at"].is_null());
}

/// An unknown token and a token of another kind are the same 404: a reset link is not a verify
/// link, and nothing says which of the two a string was.
#[sqlx::test]
async fn an_unknown_or_wrong_kind_token_is_not_found(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let res = verify(&app, "definitely-not-a-token").await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["resource"], "token");
    let reset = taldro::mail::link::generate();
    sqlx::query("insert into mail_tokens (id, user_id, kind, token_hash, expires_at) values ($1, $2, 'reset', $3, now() + interval '1 hour')")
        .bind(uuid::Uuid::now_v7())
        .bind(s.user_id)
        .bind(reset.hash)
        .execute(&pool)
        .await
        .unwrap();
    let res = verify(&app, &reset.plain).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    let res = verify(&app, "").await;
    res.expect_invalid("token");
}

/// Mutation: invalidate by `id` instead of by `(user_id, kind)` -> the first link still works.
#[sqlx::test]
async fn using_a_link_invalidates_the_other_open_links_of_its_kind(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap(&app).await;
    let first = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post("/me/verification/resend", &s.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    let second = link_token(&app.mail().last_to("owner@example.com").unwrap());
    assert_ne!(first, second);
    verify(&app, &second).await.expect(StatusCode::NO_CONTENT);
    let res = verify(&app, &first).await;
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");
}

/// The registration's mail started the cooldown. Mutation: drop the cooldown check in `resend`
/// -> the first resend is a 202.
#[sqlx::test]
async fn resend_within_the_cooldown_is_429_and_says_when(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let s = bootstrap(&app).await;
    let res = app
        .post("/me/verification/resend", &s.token, json!({}))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    let secs = res.json()["error"]["details"]["retry_after_seconds"]
        .as_u64()
        .expect("retry_after_seconds");
    assert!((1..=60).contains(&secs), "{secs}");
    assert_eq!(
        res.headers.get("retry-after").map(|v| v.to_str().unwrap().to_owned()),
        Some(secs.to_string())
    );
    assert_eq!(app.mail().sent().len(), 1);

    sqlx::query("update mail_tokens set created_at = created_at - interval '61 seconds' where user_id = $1")
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    app.post("/me/verification/resend", &s.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    let sent = app.mail().sent();
    assert_eq!(sent.len(), 2);
    assert_eq!(sent[1].subject, "[taldro] Verify your email");
    assert_ne!(link_token(&sent[0]), link_token(&sent[1]));
}

#[sqlx::test]
async fn resend_is_a_no_op_once_verified(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    app.post("/me/verification/resend", &s.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    assert_eq!(app.mail().sent().len(), 1, "nothing was sent to a verified address");
}

#[sqlx::test]
async fn resend_without_mail_is_503_email_disabled(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app
        .post("/me/verification/resend", &s.token, json!({}))
        .await;
    assert_eq!(res.status, StatusCode::SERVICE_UNAVAILABLE, "{}", res.text());
    assert_eq!(res.code(), "unavailable");
    assert_eq!(res.json()["error"]["details"]["reason"], "email_disabled");
    assert!(res.headers.contains_key("retry-after"), "every 503 carries Retry-After");
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test verify`
Expected: every test fails with 404 `route`.

- [ ] **Step 3: Implement**

Create `api/src/auth/verify.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::mail::{self, Kind, Outgoing, link};
use crate::validate::Validator;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct VerifyRequest {
    /// The `token` query parameter of the link in the mail.
    #[schema(min_length = 1, max_length = 128)]
    pub token: String,
}

/// Confirm an email address from its link -- or, for an email-change link, move the account to
/// the new address.
#[utoipa::path(post, path = "/auth/verify", tag = "auth", request_body = VerifyRequest,
    responses((status = 204, description = "The address is verified; for an email-change link the account now signs in with the new address"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 404, description = "not_found: no such token", body = ErrorBody),
              (status = 409, description = "email_taken: the new address was taken while the link was in the mail", body = ErrorBody),
              (status = 410, description = "gone: the link has expired (reason token_expired) or was already used (reason token_used)", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn verify(
    State(state): State<AppState>,
    AppJson(req): AppJson<VerifyRequest>,
) -> AppResult<StatusCode> {
    let mut v = Validator::new();
    let token = v.text("token", &req.token, 1, 128);
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    let consumed = link::consume(&mut tx, &[Kind::Verify, Kind::EmailChange], &token).await?;
    match consumed.new_email {
        None => {
            sqlx::query!(
                "update users set email_verified_at = now(), updated_at = now() where id = $1",
                consumed.user_id
            )
            .execute(&mut *tx)
            .await?;
        }
        Some(new_email) => {
            // The unique index on `users.email` is the check: a `select` first would still race
            // another account taking the address between the two statements. On the violation the
            // transaction is dropped, so the token stays unused and the old address stays.
            let updated = sqlx::query!(
                "update users set email = $2, email_verified_at = now(), updated_at = now() where id = $1",
                consumed.user_id,
                new_email
            )
            .execute(&mut *tx)
            .await;
            match updated {
                Ok(_) => {}
                Err(sqlx::Error::Database(db)) if db.is_unique_violation() => {
                    return Err(AppError::EmailTaken);
                }
                Err(e) => return Err(e.into()),
            }
        }
    }
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Send the verification mail again.
#[utoipa::path(post, path = "/me/verification/resend", tag = "account", security(("bearer" = [])),
    responses((status = 202, description = "A verification mail is on its way -- or the address was already verified and nothing was sent"),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 429, description = "rate_limited: a mail went to this account too recently; details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 503, description = "unavailable: mail is not configured on this server (reason email_disabled), or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn resend_verification(
    State(state): State<AppState>,
    current: CurrentUser,
) -> AppResult<StatusCode> {
    let (config, _) = state.mail().ok_or(AppError::EmailDisabled)?;
    let user = sqlx::query!(
        "select email, display_name, email_verified_at from users where id = $1",
        current.id
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("user"))?;
    if user.email_verified_at.is_some() {
        return Ok(StatusCode::ACCEPTED);
    }
    if let Some(secs) = mail::cooldown_remaining(&state.pool, current.id, config.resend_cooldown).await? {
        return Err(AppError::RateLimited {
            retry_after_seconds: secs,
        });
    }
    mail::send_link(
        &state,
        Outgoing {
            user_id: current.id,
            to: &user.email,
            display_name: &user.display_name,
            kind: Kind::Verify,
            new_email: None,
        },
    )
    .await?;
    Ok(StatusCode::ACCEPTED)
}
```

`api/src/auth/mod.rs`: `pub mod verify;`, `.routes(routes!(verify::verify))`, `.routes(routes!(verify::resend_verification))`.

`api/tests/openapi.rs`: paths `+ "/api/v1/auth/verify", "/api/v1/me/verification/resend"`; public `+ ("post", "/api/v1/auth/verify")`; `ERROR_CODES` becomes `[(&str, &str); 22]` with `("gone", "410")`, `("rate_limited", "429")`, `("token_name_taken", "409")` (the last one is documented in Task 11; listing it now makes the test insist that some row answers it — so add it to `ERROR_CODES` in Task 11 instead, and add `gone` and `rate_limited` now, `[(&str, &str); 21]`); `RETURNS` (`[&str; 37]`) gains:

```
    "POST   /auth/verify                          bad_request not_found email_taken gone payload_too_large validation_failed",
    "POST   /me/verification/resend               unauthorized rate_limited unavailable",
```

- [ ] **Step 4: Run them, see them pass**

Run: `cargo sqlx prepare && cargo nextest run --test verify --test openapi`
Expected: all pass.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add src/auth/verify.rs src/auth/mod.rs tests/verify.rs tests/openapi.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): verify an email address from its link, and resend the link"
```

---

## Task 7: `POST /auth/forgot` and `POST /auth/reset`

**Files:**
- Create: `api/src/auth/reset.rs`, `api/tests/reset.rs`
- Modify: `api/src/auth/mod.rs`, `api/src/auth/handlers.rs` (`check_password` line 20 → `pub(crate)`), `api/tests/openapi.rs`
- Branch: `feat/password-reset`

**Interfaces:**
- `POST /auth/forgot { email }` → always `202` (empty) once mail is on; `503 unavailable` reason `email_disabled` when it is not. Sends only for an existing **and verified** account, outside the cooldown; every one of those decisions is silent.
- `POST /auth/reset { token, new_password }` → `204`; `404` / `410 gone` as verify; `422` on the password (same rule as register: 8–128 chars) **before** the token is touched; deletes every `api_tokens` row of the user.
- SQL for forgot: `select id, display_name from users where email = $1 and email_verified_at is not null`.

- [ ] **Step 1: The failing tests**

Create `api/tests/reset.rs`:

```rust
//! Password reset (design, "Password reset"): who gets a mail, and what the link does.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

const RESET_SUBJECT: &str = "[taldro] Reset your password";

async fn forgot(app: &App, email: &str) -> Resp {
    app.post_anon("/auth/forgot", json!({ "email": email })).await
}

fn reset_mails(app: &App, to: &str) -> usize {
    app.mail()
        .sent()
        .iter()
        .filter(|m| m.to == to && m.subject == RESET_SUBJECT)
        .count()
}

/// Unknown, unverified, verified: three identical 202s, and one mail.
/// Mutation: remove `and email_verified_at is not null` from the lookup -> the unverified member
/// gets a reset link.
#[sqlx::test]
async fn forgot_sends_a_reset_mail_only_to_a_verified_account(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    let code = invite(&app, &s, s.inventory_id, "viewer").await;
    register_with_invite(&app, &code, "unverified@example.com").await;

    for email in ["nobody@example.com", "unverified@example.com", "owner@example.com"] {
        let res = forgot(&app, email).await.expect(StatusCode::ACCEPTED);
        assert!(res.body.is_empty(), "{email}: an empty body, whoever asked");
    }
    assert_eq!(reset_mails(&app, "nobody@example.com"), 0);
    assert_eq!(reset_mails(&app, "unverified@example.com"), 0);
    assert_eq!(reset_mails(&app, "owner@example.com"), 1);
    let mail = app.mail().last_to("owner@example.com").unwrap();
    assert!(mail.body.contains("https://ui.test/reset?token="), "{}", mail.body);
    assert!(mail.body.contains("1 hour"), "{}", mail.body);
}

/// Neither a malformed address nor a relay that is down changes the answer.
#[sqlx::test]
async fn forgot_answers_202_for_anything_and_says_nothing_about_the_relay(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap_verified(&app).await;
    forgot(&app, "not an address").await.expect(StatusCode::ACCEPTED);
    app.mail().set_failing(true);
    forgot(&app, "owner@example.com").await.expect(StatusCode::ACCEPTED);
    let stored: i64 = sqlx::query_scalar("select count(*) from mail_tokens where user_id = $1 and kind = 'reset'")
        .bind(s.user_id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(stored, 0, "no token for a mail that never left");
}

/// The cooldown holds here too, silently: a 429 would say the address exists.
/// Mutation: drop the cooldown check in `forgot` -> a second reset mail appears.
#[sqlx::test]
async fn forgot_within_the_cooldown_sends_nothing_and_still_answers_202(pool: PgPool) {
    let app = App::with_mail(pool);
    bootstrap_verified(&app).await;
    forgot(&app, "owner@example.com").await.expect(StatusCode::ACCEPTED);
    assert_eq!(reset_mails(&app, "owner@example.com"), 0, "the verify mail was seconds ago");
}

#[sqlx::test]
async fn forgot_without_mail_is_503_email_disabled(pool: PgPool) {
    let app = App::new(pool);
    let res = forgot(&app, "owner@example.com").await;
    assert_eq!(res.status, StatusCode::SERVICE_UNAVAILABLE, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "email_disabled");
}

/// Mutation: keep `delete from api_tokens ... and id <> $2` from `change_password` -> the second
/// session survives.
#[sqlx::test]
async fn reset_sets_the_password_and_revokes_every_token(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    let other = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "tablet" }),
        )
        .await
        .expect(StatusCode::OK)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    forgot(&app, "owner@example.com").await.expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon("/auth/reset", json!({ "token": token, "new_password": "brand new pass" }))
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get("/me", &s.token).await.status, StatusCode::UNAUTHORIZED);
    assert_eq!(app.get("/me", &other).await.status, StatusCode::UNAUTHORIZED);
    app.post_anon(
        "/auth/login",
        json!({ "email": "owner@example.com", "password": "brand new pass", "token_name": "x" }),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
}

/// Mutation: move `v.finish()?` below `link::consume` -> the good password afterwards is a 410.
#[sqlx::test]
async fn reset_refuses_a_weak_password_without_spending_the_link(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    bootstrap_verified(&app).await;
    forgot(&app, "owner@example.com").await.expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon("/auth/reset", json!({ "token": token, "new_password": "short" }))
        .await
        .expect_invalid("new_password");
    app.post_anon("/auth/reset", json!({ "token": token, "new_password": "long enough now" }))
        .await
        .expect(StatusCode::NO_CONTENT);
}

#[sqlx::test]
async fn reset_links_are_single_use_expire_and_are_reset_links_only(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap(&app).await;
    let verify_token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    let res = app
        .post_anon("/auth/reset", json!({ "token": verify_token, "new_password": "long enough now" }))
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "a verify link is not a reset link");
    app.post_anon("/auth/verify", json!({ "token": verify_token }))
        .await
        .expect(StatusCode::NO_CONTENT);

    forgot(&app, "owner@example.com").await.expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon("/auth/reset", json!({ "token": token, "new_password": "long enough now" }))
        .await
        .expect(StatusCode::NO_CONTENT);
    let res = app
        .post_anon("/auth/reset", json!({ "token": token, "new_password": "long enough now" }))
        .await;
    assert_eq!(res.status, StatusCode::GONE);
    assert_eq!(res.json()["error"]["details"]["reason"], "token_used");

    forgot(&app, "owner@example.com").await.expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    sqlx::query("update mail_tokens set expires_at = now() - interval '1 second' where user_id = $1 and used_at is null")
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    let res = app
        .post_anon("/auth/reset", json!({ "token": token, "new_password": "long enough now" }))
        .await;
    assert_eq!(res.status, StatusCode::GONE);
    assert_eq!(res.json()["error"]["details"]["reason"], "token_expired");

    let res = app
        .post_anon("/auth/reset", json!({ "token": "nope", "new_password": "long enough now" }))
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "token");
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test reset`
Expected: every test fails with 404 `route` on `/auth/forgot`.

- [ ] **Step 3: Implement**

`api/src/auth/handlers.rs` line 20: `pub(crate) fn check_password(...)`.

Create `api/src/auth/reset.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;

use crate::AppState;
use crate::auth::handlers::check_password;
use crate::auth::password;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::mail::{self, Kind, Outgoing, link};
use crate::validate::{Validator, normalize_email};

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ForgotRequest {
    /// Looked up, never validated: an address this cannot make sense of is answered 202 like an
    /// unknown one, so nothing in the answer says anything about the address. No `format` and no
    /// bounds for the reason `LoginRequest::email` has none.
    pub email: String,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ResetRequest {
    /// The `token` query parameter of the link in the mail.
    #[schema(min_length = 1, max_length = 128)]
    pub token: String,
    #[schema(min_length = 8, max_length = 128)]
    pub new_password: String,
}

/// Ask for a password-reset mail.
///
/// Everything after the mail check answers 202: the shape of the address, whether it has an
/// account, whether that account is verified, the cooldown, and the send itself all decide in
/// silence. An unverified address never gets a reset link -- a typo at registration would
/// otherwise hand the account to a stranger -- and a cooldown that answered 429 here would say
/// the address exists. What this cannot hide is time: a send takes longer than a lookup, and the
/// design puts the send on the request path knowingly.
#[utoipa::path(post, path = "/auth/forgot", tag = "auth", request_body = ForgotRequest,
    responses((status = 202, description = "Answered alike whether or not the address has an account; if it has a verified one, a mail is on its way"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 503, description = "unavailable: mail is not configured on this server (reason email_disabled), or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn forgot(
    State(state): State<AppState>,
    AppJson(req): AppJson<ForgotRequest>,
) -> AppResult<StatusCode> {
    let (config, _) = state.mail().ok_or(AppError::EmailDisabled)?;
    let Ok(email) = normalize_email(&req.email) else {
        return Ok(StatusCode::ACCEPTED);
    };
    let Some(user) = sqlx::query!(
        "select id, display_name from users where email = $1 and email_verified_at is not null",
        email
    )
    .fetch_optional(&state.pool)
    .await?
    else {
        return Ok(StatusCode::ACCEPTED);
    };
    if mail::cooldown_remaining(&state.pool, user.id, config.resend_cooldown)
        .await?
        .is_some()
    {
        return Ok(StatusCode::ACCEPTED);
    }
    mail::send_link(
        &state,
        Outgoing {
            user_id: user.id,
            to: &email,
            display_name: &user.display_name,
            kind: Kind::Reset,
            new_email: None,
        },
    )
    .await?;
    Ok(StatusCode::ACCEPTED)
}

/// Set a new password from a reset link. Revokes every token of the account.
#[utoipa::path(post, path = "/auth/reset", tag = "auth", request_body = ResetRequest,
    responses((status = 204, description = "Password changed; every session and API token of the account is revoked"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 404, description = "not_found: no such token", body = ErrorBody),
              (status = 410, description = "gone: the link has expired (reason token_expired) or was already used (reason token_used)", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed: the new password breaks the rule register applies", body = ErrorBody),
              (status = 503, description = "unavailable: the memory budget for password hashing is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn reset(
    State(state): State<AppState>,
    AppJson(req): AppJson<ResetRequest>,
) -> AppResult<StatusCode> {
    let mut v = Validator::new();
    let token = v.text("token", &req.token, 1, 128);
    check_password(&mut v, "new_password", &req.new_password);
    // Before the token is touched: a weak password must not spend the one link the person has.
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    // The token before the hash: an anonymous caller with a made-up token costs a row lookup, not
    // an argon2 run on the memory budget. The hash then runs with the token's row locked, which
    // only a second use of the same link could ever wait on.
    let consumed = link::consume(&mut tx, &[Kind::Reset], &token).await?;
    let new_hash = password::hash_async(&state.budget, req.new_password).await?;
    sqlx::query!(
        "update users set password_hash = $2, updated_at = now() where id = $1",
        consumed.user_id,
        new_hash
    )
    .execute(&mut *tx)
    .await?;
    // Every token, both kinds: on an anonymous route there is no "current" one to keep.
    sqlx::query!("delete from api_tokens where user_id = $1", consumed.user_id)
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
```

`api/src/auth/mod.rs`: `pub mod reset;`, `.routes(routes!(reset::forgot))`, `.routes(routes!(reset::reset))`.

`api/tests/openapi.rs`: paths `+ "/api/v1/auth/forgot", "/api/v1/auth/reset"`; public `+ ("post", "/api/v1/auth/forgot"), ("post", "/api/v1/auth/reset")`; `RETURNS` (`[&str; 39]`):

```
    "POST   /auth/forgot                          bad_request payload_too_large unavailable",
    "POST   /auth/reset                           bad_request not_found gone payload_too_large validation_failed",
```

- [ ] **Step 4: Run them, see them pass**

Run: `cargo sqlx prepare && cargo nextest run --test reset --test openapi`
Expected: all pass.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add src/auth/reset.rs src/auth/mod.rs src/auth/handlers.rs tests/reset.rs tests/openapi.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): password reset by mail — forgot and reset"
```

---

## Task 8: `POST /me/email`

**Files:**
- Create: `api/src/auth/email_change.rs`, `api/tests/email_change.rs`
- Modify: `api/src/auth/mod.rs`, `api/tests/openapi.rs`
- Branch: `feat/email-change`

**Interfaces:**
- `POST /me/email { new_email, current_password }` → `202`; `422` (`new_email` malformed or the current address); `401 invalid_credentials`; `409 email_taken`; `429 rate_limited`; `503 email_disabled`. The mail goes to the new address; the account's `email` changes only when `POST /auth/verify` redeems the link (Task 6).
- Check order, and why: shape (422, cheap) → password (401; the expensive check, and the gate before anything about other accounts is revealed) → taken (409) → cooldown (429) → send.

- [ ] **Step 1: The failing tests**

Create `api/tests/email_change.rs`:

```rust
//! Changing the login address (design, "Email verification and change"): the account moves only
//! when the new address confirms, and only with the password.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

async fn change(app: &App, token: &str, new_email: &str, password: &str) -> Resp {
    app.post(
        "/me/email",
        token,
        json!({ "new_email": new_email, "current_password": password }),
    )
    .await
}

/// Mutation: write `email = $2` in `change_email` itself -> `GET /me` shows the new address
/// before the link is used.
#[sqlx::test]
async fn the_account_moves_when_the_new_address_confirms(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    change(&app, &s.token, " New@Example.com ", "correct horse")
        .await
        .expect(StatusCode::ACCEPTED);
    let mail = app.mail().last_to("new@example.com").expect("a mail to the new address");
    assert_eq!(mail.subject, "[taldro] Confirm your new email");
    assert!(mail.body.contains("https://ui.test/verify?token="), "{}", mail.body);
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com", "not yet");

    app.post_anon("/auth/verify", json!({ "token": link_token(&mail) }))
        .await
        .expect(StatusCode::NO_CONTENT);
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "new@example.com");
    assert!(me["email_verified_at"].as_str().is_some());
    app.post_anon(
        "/auth/login",
        json!({ "email": "new@example.com", "password": "correct horse", "token_name": "x" }),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "the old address is gone");
}

/// Mutation: move the password check below the taken check -> the taken case with a wrong
/// password answers 409 instead
of 401, and a stolen session can probe addresses.
#[sqlx::test]
async fn a_wrong_password_or_a_taken_same_or_malformed_address_is_refused(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap_verified(&app).await;
    direct_member(&pool, s.inventory_id, "taken@example.com", "viewer").await;
    let sent_before = app.mail().sent().len();

    let res = change(&app, &s.token, "new@example.com", "wrong").await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
    assert_eq!(res.code(), "invalid_credentials");

    let res = change(&app, &s.token, "taken@example.com", "wrong").await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "the password comes before the taken check");

    let res = change(&app, &s.token, "taken@example.com", "correct horse").await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.code(), "email_taken");

    change(&app, &s.token, "owner@example.com", "correct horse")
        .await
        .expect_invalid("new_email");
    change(&app, &s.token, "nope", "correct horse")
        .await
        .expect_invalid("new_email");

    assert_eq!(app.mail().sent().len(), sent_before, "nothing was sent for any of them");
}

/// The unique index decides at confirmation time, and the failed confirmation leaves the link
/// unused so the person sees why. Mutation: map the unique violation to a 500 instead -> this
/// reads `internal`.
#[sqlx::test]
async fn an_address_taken_meanwhile_is_a_409_at_confirmation(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap_verified(&app).await;
    change(&app, &s.token, "fresh@example.com", "correct horse")
        .await
        .expect(StatusCode::ACCEPTED);
    let mail = app.mail().last_to("fresh@example.com").unwrap();
    direct_member(&pool, s.inventory_id, "fresh@example.com", "viewer").await;

    let res = app
        .post_anon("/auth/verify", json!({ "token": link_token(&mail) }))
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.code(), "email_taken");
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com");
    let unused: bool = sqlx::query_scalar(
        "select used_at is null from mail_tokens where user_id = $1 and kind = 'email_change'",
    )
    .bind(s.user_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert!(unused, "the failed confirmation did not spend the link");
}

/// The verification mail at registration started the cooldown.
#[sqlx::test]
async fn change_email_within_the_cooldown_is_429(pool: PgPool) {
    let app = App::with_mail(pool);
    let s = bootstrap_verified(&app).await;
    let res = change(&app, &s.token, "new@example.com", "correct horse").await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    assert!(res.json()["error"]["details"]["retry_after_seconds"].as_u64().is_some());
}

#[sqlx::test]
async fn change_email_without_mail_is_503_email_disabled(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = change(&app, &s.token, "new@example.com", "correct horse").await;
    assert_eq!(res.status, StatusCode::SERVICE_UNAVAILABLE, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "email_disabled");
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test email_change`
Expected: every test fails with 404 `route` on `/me/email`.

- [ ] **Step 3: Implement**

Create `api/src/auth/email_change.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::auth::password;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::mail::{self, Kind, Outgoing};
use crate::validate::{Validator, normalize_email};

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ChangeEmailRequest {
    /// Trimmed and lowercased, then held to the same shape and bounds as `RegisterRequest::email`.
    #[schema(format = Email, min_length = 3, max_length = 254)]
    pub new_email: String,
    /// Verified, not validated; a wrong one is a 401.
    pub current_password: String,
}

/// Ask to move the account to another address. The login address changes only when the link in
/// the mail to the new address is used (`POST /auth/verify`).
///
/// The order of the checks is the order of what they reveal. The shape is the caller's own input.
/// The password is next, before anything about *other* accounts: `email_taken` says an address
/// has an account, and a stolen session must not get to ask that without the password. The
/// cooldown is last, so it never hides a wrong password or a taken address behind a 429.
#[utoipa::path(post, path = "/me/email", tag = "account", security(("bearer" = [])), request_body = ChangeEmailRequest,
    responses((status = 202, description = "A confirmation mail is on its way to the new address; the account changes only when its link is used"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized, or invalid_credentials when the current password is wrong", body = ErrorBody),
              (status = 409, description = "email_taken: another account already uses the new address", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed: new_email is malformed or is already the account's address", body = ErrorBody),
              (status = 429, description = "rate_limited: a mail went to this account too recently; details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 503, description = "unavailable: mail is not configured on this server (reason email_disabled), the memory budget for password hashing is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn change_email(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<ChangeEmailRequest>,
) -> AppResult<StatusCode> {
    let (config, _) = state.mail().ok_or(AppError::EmailDisabled)?;
    let mut v = Validator::new();
    let new_email = match normalize_email(&req.new_email) {
        Ok(e) => e,
        Err(msg) => {
            v.fail("new_email", msg);
            String::new()
        }
    };
    v.finish()?;
    let user = sqlx::query!(
        "select email, display_name, password_hash from users where id = $1",
        current.id
    )
    .fetch_one(&state.pool)
    .await?;
    if new_email == user.email {
        return Err(AppError::field("new_email", "is already the account's address"));
    }
    if !password::verify_async(&state.budget, req.current_password, user.password_hash).await? {
        return Err(AppError::InvalidCredentials);
    }
    let taken = sqlx::query_scalar!(
        r#"select exists(select 1 from users where email = $1) as "taken!""#,
        new_email
    )
    .fetch_one(&state.pool)
    .await?;
    if taken {
        return Err(AppError::EmailTaken);
    }
    if let Some(secs) =
        mail::cooldown_remaining(&state.pool, current.id, config.resend_cooldown).await?
    {
        return Err(AppError::RateLimited {
            retry_after_seconds: secs,
        });
    }
    mail::send_link(
        &state,
        Outgoing {
            user_id: current.id,
            to: &new_email,
            display_name: &user.display_name,
            kind: Kind::EmailChange,
            new_email: Some(&new_email),
        },
    )
    .await?;
    Ok(StatusCode::ACCEPTED)
}
```

`api/src/auth/mod.rs`: `pub mod email_change;`, `.routes(routes!(email_change::change_email))`.

`api/tests/openapi.rs`: paths `+ "/api/v1/me/email"`; `RETURNS` (`[&str; 40]`):

```
    "POST   /me/email                             bad_request unauthorized invalid_credentials email_taken payload_too_large validation_failed rate_limited unavailable",
```

- [ ] **Step 4: Run them, see them pass**

Run: `cargo sqlx prepare && cargo nextest run --test email_change --test openapi`
Expected: all pass.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add src/auth/email_change.rs src/auth/mod.rs tests/email_change.rs tests/openapi.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): change the login address, confirmed from the new one"
```

---

## Task 9: The per-IP limiter and the client address

**Files:**
- Create: `api/src/mail/limit.rs`, `api/tests/rate_limits.rs`
- Modify: `api/src/mail/mod.rs` (`pub mod limit;`), `api/src/lib.rs` (`AppState.ip_limiter`), `api/src/main.rs` (line 73, connect info), `api/src/auth/handlers.rs` (`register`), `api/src/auth/reset.rs` (`forgot`), `api/src/auth/verify.rs` (`resend_verification`), `api/src/auth/email_change.rs` (`change_email`), `api/tests/common/mod.rs` (`req`), `api/tests/openapi.rs`
- Branch: `feat/mail-ip-limit`

**Interfaces:**
- ```rust
  pub struct IpLimiter { /* Arc<Mutex<HashMap<String, VecDeque<Instant>>>>, IpLimit */ }
  impl IpLimiter {
      pub fn new(limit: IpLimit) -> IpLimiter
      pub fn hit(&self, key: &str) -> Result<(), AppError>              // Err = RateLimited { retry_after_seconds }
      pub fn hit_at(&self, key: &str, now: Instant) -> Result<(), AppError>
  }
  pub struct ClientIp(pub String);   // FromRequestParts, never rejects
  ```
- `AppState.ip_limiter: IpLimiter`, built from `config.mail.ip_limit` or `IpLimit::UNLIMITED`.
- Counted, after the body validates and before any work: `register` (only when mail is on), `forgot`, `resend_verification`, `change_email`. Attempts are counted, not deliveries.
- Client address: the **last** entry of `x-forwarded-for` (the one the nearest trusted proxy appended — Traefik at the edge; `ui/server/src/proxy.rs` forwards the header untouched), else the peer address (`ConnectInfo<SocketAddr>`, which `main.rs` now provides), else `"unknown"`.
- Harness: `App::req_with_headers(method, full_path, token, body, headers: &[(&str, &str)])`, `App::post_anon_from(ip, path, body)`, `App::post_from(ip, path, token, body)`.

- [ ] **Step 1: The failing tests**

Create `api/tests/rate_limits.rs`:

```rust
//! The per-IP limit on the four mail-triggering routes (design, "Rate limits").

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::{Config, IpLimit, MailConfig};

fn with_ip_limit(pool: PgPool, count: u32) -> App {
    App::with_mail_config(
        pool,
        Config {
            mail: Some(MailConfig {
                ip_limit: IpLimit {
                    count,
                    window: std::time::Duration::from_secs(3600),
                },
                ..MailConfig::for_tests()
            }),
            ..Config::for_tests_with_mail()
        },
    )
}

/// The default, 10/1h: the eleventh forgot from one address is a 429 that says how long, and a
/// second address is not affected. Every attempt counts, existing address or not.
/// Mutation: count only when a mail went out -> ten forgots for an unknown address never trip it.
#[sqlx::test]
async fn the_eleventh_attempt_from_one_address_is_429_with_retry_after(pool: PgPool) {
    let app = App::with_mail(pool);
    for _ in 0..10 {
        app.post_anon_from("198.51.100.7", "/auth/forgot", json!({ "email": "nobody@example.com" }))
            .await
            .expect(StatusCode::ACCEPTED);
    }
    let res = app
        .post_anon_from("198.51.100.7", "/auth/forgot", json!({ "email": "nobody@example.com" }))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    let secs = res.json()["error"]["details"]["retry_after_seconds"].as_u64().unwrap();
    assert!((1..=3600).contains(&secs), "{secs}");
    assert_eq!(
        res.headers.get("retry-after").map(|v| v.to_str().unwrap().to_owned()),
        Some(secs.to_string())
    );
    app.post_anon_from("198.51.100.8", "/auth/forgot", json!({ "email": "nobody@example.com" }))
        .await
        .expect(StatusCode::ACCEPTED);
}

/// Registration counts only where it sends a mail. Mutation: hit the limiter in `register`
/// unconditionally -> the third registration without mail is a 429.
#[sqlx::test]
async fn registration_counts_toward_the_limit_only_when_mail_is_on(pool: PgPool) {
    let body = |i: usize| {
        json!({ "email": format!("p{i}@example.com"), "password": "correct horse", "display_name": "P" })
    };
    let app = with_ip_limit(pool.clone(), 2);
    app.post_anon_from("203.0.113.1", "/auth/register", body(1))
        .await
        .expect(StatusCode::CREATED);
    app.post_anon_from("203.0.113.1", "/auth/register", body(2))
        .await
        .expect(StatusCode::CREATED);
    let res = app
        .post_anon_from("203.0.113.1", "/auth/register", body(3))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    let login = app
        .post_anon(
            "/auth/login",
            json!({ "email": "p3@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(login.status, StatusCode::UNAUTHORIZED, "the refused registration created nothing");

    let off = App::with_config(pool, Config::for_tests());
    for i in 4..7 {
        off.post_anon_from("203.0.113.1", "/auth/register", body(i))
            .await
            .expect(StatusCode::CREATED);
    }
}

/// Resend and email change count too, from the session's address.
#[sqlx::test]
async fn resend_and_email_change_count_toward_the_limit(pool: PgPool) {
    let app = with_ip_limit(pool, 1);
    let s = bootstrap(&app).await;
    let res = app
        .post_from("192.0.2.9", "/me/verification/resend", &s.token, json!({}))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "the cooldown 429 would also fit; check the reason: {}", res.text());
    assert!(res.json()["error"]["details"]["retry_after_seconds"].as_u64().unwrap() > 60,
        "the IP window, not the 60 s cooldown, is what answered");
    let res = app
        .post_from(
            "192.0.2.9",
            "/me/email",
            &s.token,
            json!({ "new_email": "new@example.com", "current_password": "correct horse" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
}

/// The last forwarded entry is the client: it is the one the trusted edge appended.
/// Mutation: take the first entry -> the `10.0.0.1` requests share the exhausted key.
#[sqlx::test]
async fn the_client_address_is_the_last_forwarded_entry(pool: PgPool) {
    let app = with_ip_limit(pool, 1);
    app.post_anon_from("10.0.0.1, 203.0.113.9", "/auth/forgot", json!({ "email": "x@example.com" }))
        .await
        .expect(StatusCode::ACCEPTED);
    let res = app
        .post_anon_from("203.0.113.9", "/auth/forgot", json!({ "email": "x@example.com" }))
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS);
    app.post_anon_from("10.0.0.1", "/auth/forgot", json!({ "email": "x@example.com" }))
        .await
        .expect(StatusCode::ACCEPTED);
    // No header at all is one shared bucket, `unknown`: a bare `cargo run` still limits.
    app.post_anon("/auth/forgot", json!({ "email": "x@example.com" }))
        .await
        .expect(StatusCode::ACCEPTED);
    let res = app.post_anon("/auth/forgot", json!({ "email": "x@example.com" })).await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS);
}
```

Note for `resend_and_email_change_count_toward_the_limit`: the bootstrap registration counted as the one allowed hit only if it came from `192.0.2.9`; `bootstrap` sends no header, so its key is `unknown`. Make the first resend the counted one: call `post_from` twice and assert the **second** is the 429; the first is the cooldown's 429 (registration mail seconds ago) — to keep the reasons apart use `with_ip_limit` on `App::with_mail_no_cooldown`-style config: set `resend_cooldown: Duration::ZERO` in `with_ip_limit`'s `MailConfig`. Do that: add `resend_cooldown: std::time::Duration::ZERO,` to the `MailConfig` literal in `with_ip_limit`, and in the test expect the first resend `202` and the second `429` with `retry_after_seconds > 0`, then the email change `429`.

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test rate_limits`
Expected: compile error — `post_anon_from` does not exist; after adding the harness helpers alone, every 429 assertion fails with 202/201.

- [ ] **Step 3: Implement**

Create `api/src/mail/limit.rs`:

```rust
//! The per-IP limit on the routes that send mail, and where a request's IP comes from.

use std::collections::{HashMap, VecDeque};
use std::convert::Infallible;
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use axum::extract::{ConnectInfo, FromRequestParts};
use axum::http::request::Parts;

use crate::config::IpLimit;
use crate::error::AppError;

/// Above this many keys the whole map is swept on the next hit, so a flood of made-up addresses
/// cannot grow it without bound. Every key that still has a hit inside the window survives.
const SWEEP_AT: usize = 10_000;

/// A sliding-window counter per client address, in memory. One API replica today; if that
/// changes the limit becomes per replica, which the design accepts for a nuisance limiter.
#[derive(Clone, Debug)]
pub struct IpLimiter {
    hits: Arc<Mutex<HashMap<String, VecDeque<Instant>>>>,
    limit: IpLimit,
}

impl IpLimiter {
    pub fn new(limit: IpLimit) -> IpLimiter {
        IpLimiter {
            hits: Arc::new(Mutex::new(HashMap::new())),
            limit,
        }
    }

    /// Counts one attempt from `key`, or refuses it with the seconds until the window has room.
    ///
    /// Attempts, not deliveries: a limiter that only counted the mails that went out would tell
    /// an anonymous caller, ten requests in, which addresses have an account.
    pub fn hit(&self, key: &str) -> Result<(), AppError> {
        self.hit_at(key, Instant::now())
    }

    pub fn hit_at(&self, key: &str, now: Instant) -> Result<(), AppError> {
        let window = self.limit.window;
        let mut map = self.hits.lock().expect("the limiter map");
        if map.len() > SWEEP_AT {
            map.retain(|_, hits| {
                prune(hits, now, window);
                !hits.is_empty()
            });
        }
        let hits = map.entry(key.to_owned()).or_default();
        prune(hits, now, window);
        if hits.len() >= self.limit.count as usize {
            let oldest = *hits.front().expect("count is at least 1");
            let wait = (oldest + window).saturating_duration_since(now);
            let secs = wait.as_secs() + u64::from(wait.subsec_nanos() > 0);
            return Err(AppError::RateLimited {
                retry_after_seconds: secs.max(1),
            });
        }
        hits.push_back(now);
        Ok(())
    }
}

fn prune(hits: &mut VecDeque<Instant>, now: Instant, window: Duration) {
    while hits
        .front()
        .is_some_and(|t| now.duration_since(*t) >= window)
    {
        hits.pop_front();
    }
}

/// The address the limiter keys on.
///
/// The last entry of `x-forwarded-for`: the one the nearest trusted proxy appended, which is
/// Traefik at the edge -- the UI container forwards the header as it received it
/// (`ui/server/src/proxy.rs`), so the entry is the same on both paths. The first entry would be
/// whatever the client chose to send. Without the header, the peer address when the listener
/// was started with connect info (`main.rs`); without that, one shared bucket. The API is only
/// reachable through the ingress in a deployment (NetworkPolicy), so the header is always there;
/// the fallbacks are for a bare `cargo run` and for tests.
pub struct ClientIp(pub String);

impl<S: Send + Sync> FromRequestParts<S> for ClientIp {
    type Rejection = Infallible;

    async fn from_request_parts(parts: &mut Parts, _state: &S) -> Result<Self, Infallible> {
        let forwarded = parts
            .headers
            .get("x-forwarded-for")
            .and_then(|v| v.to_str().ok())
            .and_then(|v| v.rsplit(',').map(str::trim).find(|s| !s.is_empty()))
            .map(str::to_owned);
        let peer = parts
            .extensions
            .get::<ConnectInfo<SocketAddr>>()
            .map(|c| c.0.ip().to_string());
        Ok(ClientIp(
            forwarded.or(peer).unwrap_or_else(|| "unknown".to_owned()),
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn limiter(count: u32, window_secs: u64) -> IpLimiter {
        IpLimiter::new(IpLimit {
            count,
            window: Duration::from_secs(window_secs),
        })
    }

    fn retry(err: AppError) -> u64 {
        match err {
            AppError::RateLimited { retry_after_seconds } => retry_after_seconds,
            other => panic!("{other:?}"),
        }
    }

    #[test]
    fn the_limit_admits_count_hits_then_refuses_until_the_window_slides() {
        let l = limiter(2, 60);
        let t0 = Instant::now();
        l.hit_at("a", t0).unwrap();
        l.hit_at("a", t0 + Duration::from_secs(10)).unwrap();
        assert_eq!(retry(l.hit_at("a", t0 + Duration::from_secs(20)).unwrap_err()), 40);
        // Ceiling, never zero: a client told "0" would retry at once into the same answer.
        assert_eq!(retry(l.hit_at("a", t0 + Duration::from_millis(59_500)).unwrap_err()), 1);
        l.hit_at("a", t0 + Duration::from_secs(60)).unwrap();
        assert_eq!(retry(l.hit_at("a", t0 + Duration::from_secs(61)).unwrap_err()), 9);
    }

    #[test]
    fn keys_are_independent() {
        let l = limiter(1, 60);
        let t0 = Instant::now();
        l.hit_at("a", t0).unwrap();
        l.hit_at("b", t0).unwrap();
        assert!(l.hit_at("a", t0).is_err());
    }

    #[test]
    fn a_full_map_is_swept_of_keys_outside_the_window() {
        let l = limiter(1, 60);
        let t0 = Instant::now();
        for i in 0..=SWEEP_AT {
            l.hit_at(&i.to_string(), t0).unwrap();
        }
        assert_eq!(l.hits.lock().unwrap().len(), SWEEP_AT + 1);
        l.hit_at("late", t0 + Duration::from_secs(61)).unwrap();
        assert_eq!(l.hits.lock().unwrap().len(), 1, "only the fresh key survives the sweep");
    }
}
```

`api/src/mail/mod.rs`: `pub mod limit;`.

`api/src/lib.rs`, `AppState`: field `pub ip_limiter: mail::limit::IpLimiter,` with the doc "The per-IP limiter of the mail-triggering routes. Process-wide, like the budget: every clone shares it."; in `with_mailer`:

```rust
        let ip_limiter = mail::limit::IpLimiter::new(
            config
                .mail
                .as_ref()
                .map(|m| m.ip_limit)
                .unwrap_or(config::IpLimit::UNLIMITED),
        );
```

`api/src/main.rs` line 73:

```rust
    let server = axum::serve(
        listener,
        taldro::router(state).into_make_service_with_connect_info::<std::net::SocketAddr>(),
    )
    .with_graceful_shutdown(async move {
```

Handlers — add `ip: mail::limit::ClientIp` as the parameter before the `AppJson` body (or last, on `resend_verification`) and the hit:

- `register`, after the registration-closed pre-check: `if state.mail().is_some() { state.ip_limiter.hit(&ip.0)?; }` with the comment `// Counted only where a mail would go out: without mail a registration triggers nothing.`; add `(status = 429, description = "rate_limited: too many mail-triggering requests from this address; details.retry_after_seconds says when to try again", body = ErrorBody, headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))` to its responses.
- `forgot`, right after the `EmailDisabled` check: `state.ip_limiter.hit(&ip.0)?;` and the same 429 response line.
- `resend_verification`, after the already-verified early return: `state.ip_limiter.hit(&ip.0)?;` (its 429 description gains "or too many mail-triggering requests from this address").
- `change_email`, after `v.finish()?` and the same-address check, before the password: `state.ip_limiter.hit(&ip.0)?;` (same description addition). Update the doc comment's order paragraph: "The address limit is before the password so a flood of wrong passwords costs no argon2 run".

`api/tests/common/mod.rs`:

```rust
    pub async fn req(&self, method: &str, full_path: &str, token: Option<&str>, body: Option<Value>) -> Resp {
        self.req_with_headers(method, full_path, token, body, &[]).await
    }

    /// `req` with extra request headers: `x-forwarded-for` is how a test is somebody in
    /// particular to the per-IP limiter.
    pub async fn req_with_headers(
        &self,
        method: &str,
        full_path: &str,
        token: Option<&str>,
        body: Option<Value>,
        headers: &[(&str, &str)],
    ) -> Resp {
        let mut builder = Request::builder()
            .method(Method::from_bytes(method.as_bytes()).unwrap())
            .uri(full_path);
        for (name, value) in headers {
            builder = builder.header(*name, *value);
        }
        // ... the rest of today's `req` body, unchanged
    }

    pub async fn post_anon_from(&self, ip: &str, path: &str, body: Value) -> Resp {
        self.req_with_headers("POST", &format!("/api/v1{path}"), None, Some(body), &[("x-forwarded-for", ip)])
            .await
    }
    pub async fn post_from(&self, ip: &str, path: &str, token: &str, body: Value) -> Resp {
        self.req_with_headers("POST", &format!("/api/v1{path}"), Some(token), Some(body), &[("x-forwarded-for", ip)])
            .await
    }
```

`api/tests/openapi.rs`: register row `+ rate_limited`; forgot row `+ rate_limited`.

- [ ] **Step 4: Run them, see them pass**

Run: `cargo test --lib mail::limit && cargo sqlx prepare && cargo nextest run --test rate_limits --test openapi --test verify --test reset --test email_change --test registration_mode`
Expected: all pass. The existing `account_limits_accept_the_maximum_and_refuse_one_more` (eight registrations from one bucket) still passes because `App::new` has no mail and register does not count then.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add src/mail/limit.rs src/mail/mod.rs src/lib.rs src/main.rs src/auth/handlers.rs src/auth/reset.rs src/auth/verify.rs src/auth/email_change.rs tests/common/mod.rs tests/rate_limits.rs tests/openapi.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): a per-address limit on the routes that send mail"
```

---

## Task 10: Token kind, expiry and read-only in the extractor; the hourly purge

**Files:**
- Create: `api/tests/api_tokens.rs`
- Modify: `api/src/auth/extract.rs` (lines 10–14, 42–66), `api/src/auth/dto.rs` (`TokenDto`, lines 66–75), `api/src/auth/handlers.rs` (`list_tokens`, lines 360–387), `api/src/auth/tokens.rs` (`purge_expired`), `api/src/tasks.rs` (whole file), `api/src/main.rs` (lines 59 and 84–86)
- Branch: `feat/token-expiry-and-read-only`

**Interfaces:**
- `CurrentUser { id, token_id, kind: TokenKind, read_only: bool }`.
- Extractor: expired → delete the row, `AppError::TokenExpired`; `read_only && method ∉ {GET, HEAD}` → `AppError::TokenReadOnly`; both before any handler, cached in extensions afterwards as today.
- `TokenDto` gains `kind: TokenKind`, `expires_at: Option<OffsetDateTime>`, `read_only: bool` (all `#[schema(required = false)]` for the committed clients, with the plain comment); the list omits tokens past their expiry.
- `pub async fn purge_expired(pool: &PgPool) -> AppResult<u64>` in `auth/tokens.rs`: `delete from api_tokens where expires_at is not null and expires_at <= now()` plus `delete from mail_tokens where expires_at < now() - interval '7 days'`.
- `pub fn spawn_hourly(pool: PgPool, retention_days: u32) -> JoinHandle<()>` replaces `spawn_purge_loop`: **the trash retention job runs on a schedule (hourly, `tasks.rs:8–34`) but `0` switches the whole loop off (`compose.test.yml` runs with 0), so the token sweep cannot ride on it as the spec hoped; one loop now runs both, the trash half only when retention is set.** Metrics `taldro_token_purge_rows_total`, `taldro_token_purge_failures_total`.

- [ ] **Step 1: The failing tests**

Create `api/tests/api_tokens.rs`:

```rust
//! API tokens (design, "API tokens"): the extractor's rules and the sweep in this task; creation
//! in Task 11.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

/// Inserts an `api` token the way `POST /me/tokens` will, and returns the bearer.
pub async fn insert_api_token(
    pool: &PgPool,
    user_id: Uuid,
    name: &str,
    expires_in: Option<&str>,
    read_only: bool,
) -> String {
    let t = taldro::auth::token::generate();
    sqlx::query(
        "insert into api_tokens (id, user_id, token_hash, name, kind, expires_at, read_only)
         values ($1, $2, $3, $4, 'api', case when $5::text is null then null else now() + $5::interval end, $6)",
    )
    .bind(Uuid::now_v7())
    .bind(user_id)
    .bind(t.hash)
    .bind(name)
    .bind(expires_in)
    .bind(read_only)
    .execute(pool)
    .await
    .unwrap();
    t.plain
}

/// Mutation: drop the `delete` in the extractor -> the row survives; drop the `expired` check
/// -> a 200.
#[sqlx::test]
async fn an_expired_token_is_refused_with_its_reason_and_deleted(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let expired = insert_api_token(&pool, s.user_id, "old", Some("-1 minute"), false).await;
    let res = app.get("/me", &expired).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
    assert_eq!(res.code(), "unauthorized");
    assert_eq!(res.json()["error"]["details"]["reason"], "token_expired");
    let left: i64 = sqlx::query_scalar("select count(*) from api_tokens where name = 'old'")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(left, 0, "an expired token is deleted on the request that met it");
    let live = insert_api_token(&pool, s.user_id, "fresh", Some("1 hour"), false).await;
    app.get("/me", &live).await.expect(StatusCode::OK);
}

/// Every method but GET and HEAD, on routes the token could otherwise use, and on routes it never
/// could: the refusal comes from the extractor, so it is the same 403 before any handler.
/// Mutation: enforce it in one handler instead -> every other route answers something else.
#[sqlx::test]
async fn a_read_only_token_may_only_get_and_head(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let ro = insert_api_token(&pool, s.user_id, "reader", None, true).await;
    let inv = s.inventory_id;
    let item = create_item(&app, &s, inv, json!({ "name": "Drill" })).await;

    app.get("/me", &ro).await.expect(StatusCode::OK);
    app.get(&format!("/inventories/{inv}/items"), &ro).await.expect(StatusCode::OK);
    app.req("HEAD", "/api/v1/me", Some(&ro), None).await.expect(StatusCode::OK);

    let attempts: Vec<(&str, String, Option<serde_json::Value>)> = vec![
        ("POST", "/api/v1/inventories".to_owned(), Some(json!({ "name": "Shed" }))),
        ("PATCH", "/api/v1/me".to_owned(), Some(json!({ "display_name": "Hacked" }))),
        ("DELETE", format!("/api/v1/inventories/{inv}/items/{item}"), None),
        ("POST", "/api/v1/auth/logout".to_owned(), None),
        ("POST", "/api/v1/me/verification/resend".to_owned(), None),
        ("POST", "/api/v1/me/tokens".to_owned(), Some(json!({ "name": "x" }))),
    ];
    for (method, path, body) in attempts {
        let res = app.req(method, &path, Some(&ro), body).await;
        assert_eq!(res.status, StatusCode::FORBIDDEN, "{method} {path}: {}", res.text());
        assert_eq!(res.code(), "forbidden", "{method} {path}");
        assert_eq!(res.json()["error"]["details"]["reason"], "token_read_only", "{method} {path}");
    }
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["display_name"], "Owner", "nothing was written");
    app.get("/me", &ro).await.expect(StatusCode::OK, );
}

/// The list carries the three new fields and leaves an expired token out.
#[sqlx::test]
async fn the_list_shows_kind_expiry_and_read_only_and_omits_the_expired(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    insert_api_token(&pool, s.user_id, "ci", Some("30 days"), true).await;
    insert_api_token(&pool, s.user_id, "gone", Some("-1 day"), false).await;
    let list = app.get("/me/tokens", &s.token).await.expect(StatusCode::OK).json();
    let names: Vec<&str> = list.as_array().unwrap().iter().map(|t| t["name"].as_str().unwrap()).collect();
    assert_eq!(names, ["test", "ci"], "created order, the expired one absent");
    let session = &list[0];
    assert_eq!(session["kind"], "session");
    assert!(session["expires_at"].is_null());
    assert_eq!(session["read_only"], false);
    assert_eq!(session["current"], true);
    let ci = &list[1];
    assert_eq!(ci["kind"], "api");
    assert!(ci["expires_at"].as_str().is_some_and(|t| t.ends_with('Z')));
    assert_eq!(ci["read_only"], true);
    assert!(ci.get("token").is_none(), "the secret is never listed");
}

/// Mutation: drop `- interval '7 days'` on the mail_tokens delete -> 3 rows, not 2.
#[sqlx::test]
async fn the_hourly_sweep_purges_expired_tokens_and_week_old_links(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    insert_api_token(&pool, s.user_id, "expired", Some("-1 minute"), false).await;
    let live = insert_api_token(&pool, s.user_id, "live", Some("1 day"), false).await;
    for (age, label) in [("-8 days", "old"), ("-1 day", "recent"), ("1 hour", "live")] {
        sqlx::query("insert into mail_tokens (id, user_id, kind, token_hash, expires_at) values ($1, $2, 'verify', $3, now() + $4::interval)")
            .bind(Uuid::now_v7())
            .bind(s.user_id)
            .bind(format!("hash-{label}").into_bytes())
            .bind(age)
            .execute(&pool)
            .await
            .unwrap();
    }
    let removed = taldro::auth::tokens::purge_expired(&pool).await.unwrap();
    assert_eq!(removed, 2, "one expired bearer, one week-old link");
    app.get("/me", &live).await.expect(StatusCode::OK);
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    let links: i64 = sqlx::query_scalar("select count(*) from mail_tokens").fetch_one(&pool).await.unwrap();
    assert_eq!(links, 2, "the recent and the live link stay, so a late click still reads token_expired");
    assert_eq!(taldro::auth::tokens::purge_expired(&pool).await.unwrap(), 0);
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test api_tokens`
Expected: `an_expired_token...` — 200 where 401 was expected; `a_read_only_token...` — 201/200/204 where 403 was expected; the list test — no `kind`; the sweep — compile error, `purge_expired` does not exist.

- [ ] **Step 3: Implement**

`api/src/auth/extract.rs`:

```rust
use axum::extract::FromRequestParts;
use axum::http::Method;
use axum::http::header::AUTHORIZATION;
use axum::http::request::Parts;
use uuid::Uuid;

use crate::AppState;
use crate::auth::token;
use crate::auth::tokens::TokenKind;
use crate::error::AppError;

#[derive(Clone, Debug)]
pub struct CurrentUser {
    pub id: Uuid,
    pub token_id: Uuid,
    pub kind: TokenKind,
    pub read_only: bool,
}
```

and, replacing the query and what follows it (lines 40–66):

```rust
        let hash = token::hash_of(plain);
        // One round trip: read the token and, when its last use is older than five minutes
        // or unset, stamp it. The data-modifying CTE runs even though nothing selects from it.
        // Whether the token is past its `expires_at` is answered by the same clock as the stamp.
        let row = sqlx::query!(
            r#"
            with found as (
                select id, user_id, kind, expires_at, read_only, last_used_at
                from api_tokens where token_hash = $1
            ),
            touched as (
                update api_tokens set last_used_at = now()
                where id = (select id from found)
                  and (last_used_at is null or last_used_at < now() - interval '5 minutes')
            )
            select id, user_id, kind as "kind: TokenKind", read_only,
                   coalesce(expires_at <= now(), false) as "expired!"
            from found
            "#,
            hash
        )
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::Unauthorized)?;
        if row.expired {
            // Gone for good on the request that met it: the hourly sweep would remove it within
            // the hour anyway, and a token that keeps answering "expired" is a token that keeps
            // being tried.
            sqlx::query!("delete from api_tokens where id = $1", row.id)
                .execute(&state.pool)
                .await?;
            return Err(AppError::TokenExpired);
        }
        let user = CurrentUser {
            id: row.user_id,
            token_id: row.id,
            kind: row.kind,
            read_only: row.read_only,
        };
        // By method and in one place, so a write route added later cannot forget it: HEAD is the
        // GET it stands for, and everything else changes something.
        if user.read_only && !matches!(parts.method, Method::GET | Method::HEAD) {
            return Err(AppError::TokenReadOnly);
        }
        tracing::Span::current().record("user_id", tracing::field::display(user.id));
        parts.extensions.insert(user.clone());
        Ok(user)
```

`api/src/auth/dto.rs`, `TokenDto`:

```rust
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct TokenDto {
    pub id: Uuid,
    pub name: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub last_used_at: Option<OffsetDateTime>,
    pub current: bool,
    // The three below are on every response and still declared optional in the document, for
    // the reason `UserDto::email_verified_at` is: the committed clients build `TokenDto` values
    // in their tests. The web and Android plans drop `required = false` once they carry them.
    /// `session`: a login; `api`: a named token created with `POST /me/tokens`.
    #[schema(required = false)]
    pub kind: TokenKind,
    /// When the token stops working; `null` for one that never does. A token past it is not listed.
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = false)]
    pub expires_at: Option<OffsetDateTime>,
    /// A read-only token may only GET and HEAD.
    #[schema(required = false)]
    pub read_only: bool,
}
```

with `use crate::auth::tokens::TokenKind;`.

`api/src/auth/handlers.rs`, `list_tokens`:

```rust
    let rows = sqlx::query!(
        // The id breaks ties: two tokens minted in the same instant share a `created_at`, and
        // sorting on that alone leaves their order up to the plan. A token past its expiry is
        // left out: it cannot authenticate, and the sweep removes it within the hour.
        r#"select id, name, created_at, last_used_at, kind as "kind: TokenKind", expires_at, read_only
           from api_tokens
           where user_id = $1 and (expires_at is null or expires_at > now())
           order by created_at, id"#,
        current.id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(
        rows.into_iter()
            .map(|r| TokenDto {
                current: r.id == current.token_id,
                id: r.id,
                name: r.name,
                created_at: r.created_at,
                last_used_at: r.last_used_at,
                kind: r.kind,
                expires_at: r.expires_at,
                read_only: r.read_only,
            })
            .collect(),
    ))
```

with `use crate::auth::tokens::TokenKind;`.

`api/src/auth/tokens.rs`, append:

```rust
use sqlx::PgPool;

use crate::error::AppResult;

/// Deletes every API token past its `expires_at`, and every link token that expired more than a
/// week ago -- kept that long so a late click on an old link still reads `token_expired` rather
/// than `not_found`. Returns the rows removed. Run hourly by `tasks::spawn_hourly`; the extractor
/// also deletes an expired bearer the moment one is presented.
pub async fn purge_expired(pool: &PgPool) -> AppResult<u64> {
    let bearers = sqlx::query!("delete from api_tokens where expires_at is not null and expires_at <= now()")
        .execute(pool)
        .await?
        .rows_affected();
    let links = sqlx::query!("delete from mail_tokens where expires_at < now() - interval '7 days'")
        .execute(pool)
        .await?
        .rows_affected();
    Ok(bearers + links)
}
```

`api/src/tasks.rs`, whole file:

```rust
use sqlx::PgPool;
use std::time::Duration;
use tokio::task::JoinHandle;

use crate::auth::tokens;
use crate::items::trash;

/// The hourly housekeeping: trash older than `retention_days`, and expired tokens.
///
/// One loop for both, because the trash half can be switched off (`0`, which the fuzz stack does)
/// and expired tokens have to go regardless -- the design's hope that the token sweep could ride
/// on the retention job held only while that job was always on.
pub fn spawn_hourly(pool: PgPool, retention_days: u32) -> JoinHandle<()> {
    if retention_days == 0 {
        tracing::info!("trash retention disabled");
    }
    tokio::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(3600));
        loop {
            interval.tick().await;
            if retention_days > 0 {
                // Counted before the sweep, so a run that fails is still a run: a stalled
                // `taldro_purge_runs_total` has to mean "the loop stopped", nothing else.
                metrics::counter!("taldro_purge_runs_total").increment(1);
                match trash::purge_older_than(&pool, retention_days).await {
                    Ok(rows) => {
                        metrics::counter!("taldro_purge_rows_total").increment(rows);
                        if rows > 0 {
                            tracing::info!(rows, "purged old trash");
                        }
                    }
                    Err(e) => {
                        metrics::counter!("taldro_purge_failures_total").increment(1);
                        tracing::error!(error = %e, "purge run failed");
                    }
                }
            }
            match tokens::purge_expired(&pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_token_purge_rows_total").increment(rows);
                    if rows > 0 {
                        tracing::info!(rows, "purged expired tokens");
                    }
                }
                Err(e) => {
                    metrics::counter!("taldro_token_purge_failures_total").increment(1);
                    tracing::error!(error = %e, "token purge failed");
                }
            }
        }
    })
}
```

`api/src/main.rs` line 59: `let housekeeping = taldro::tasks::spawn_hourly(pool.clone(), config.trash_retention_days);` and lines 84–86 become `housekeeping.abort();`.

- [ ] **Step 4: Run them, see them pass**

Run: `cargo sqlx prepare && cargo nextest run --test api_tokens --test auth --test trash`
Expected: all pass (`trash.rs`'s purge tests call `purge_older_than` directly and are untouched).

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add src/auth/extract.rs src/auth/dto.rs src/auth/handlers.rs src/auth/tokens.rs src/tasks.rs src/main.rs tests/api_tokens.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): token kind, expiry and read-only in the extractor, and an hourly token sweep"
```

---

## Task 11: `POST /me/tokens`

**Files:**
- Modify: `api/src/auth/tokens.rs`, `api/src/auth/mod.rs` (the `/me/tokens` group), `api/tests/api_tokens.rs` (append), `api/tests/openapi.rs`
- Branch: `feat/create-api-token`

**Interfaces:**
- `POST /me/tokens { name, expires_in_days?, read_only? }` → `201 CreatedTokenDto { token, id, name, kind: "api", created_at, expires_at, read_only }`; `403 forbidden` reason `session_required` from an `api` token (reason `token_read_only` from a read-only one, via the extractor); `409 token_name_taken` (details.reason the same); `422` on `name` (1–64, trimmed, no control characters) and `expires_in_days` (1–3650).
- SQL: `insert into api_tokens (id, user_id, token_hash, name, kind, expires_at, read_only) values ($1, $2, $3, $4, 'api', $5, $6) on conflict (user_id, name) where kind = 'api' do nothing returning id, name, created_at, expires_at, read_only`.

- [ ] **Step 1: The failing tests**

Append to `api/tests/api_tokens.rs`:

```rust
async fn create(app: &App, token: &str, body: serde_json::Value) -> Resp {
    app.post("/me/tokens", token, body).await
}

/// Mutation: return the secret from `GET /me/tokens` too -> the "never listed" assertion fails.
#[sqlx::test]
async fn a_session_creates_an_api_token_whose_secret_is_shown_once(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let created = create(&app, &s.token, json!({ "name": " CI ", "expires_in_days": 30, "read_only": true }))
        .await
        .expect(StatusCode::CREATED)
        .json();
    let secret = created["token"].as_str().unwrap();
    assert!(secret.starts_with("tal_") && secret.len() == 47, "{secret}");
    assert_eq!(created["name"], "CI");
    assert_eq!(created["kind"], "api");
    assert_eq!(created["read_only"], true);
    let created_at = time::OffsetDateTime::parse(created["created_at"].as_str().unwrap(), &time::format_description::well_known::Rfc3339).unwrap();
    let expires_at = time::OffsetDateTime::parse(created["expires_at"].as_str().unwrap(), &time::format_description::well_known::Rfc3339).unwrap();
    let life = expires_at - created_at;
    assert!(life > time::Duration::days(29) && life <= time::Duration::days(30), "{life}");

    let list = app.get("/me/tokens", secret).await.expect(StatusCode::OK).json();
    let mine = list.as_array().unwrap().iter().find(|t| t["name"] == "CI").unwrap();
    assert_eq!(mine["current"], true);
    assert_eq!(mine["id"], created["id"]);
    assert!(mine.get("token").is_none(), "the secret is never listed");

    let forever = create(&app, &s.token, json!({ "name": "forever" }))
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert!(forever["expires_at"].is_null());
    assert_eq!(forever["read_only"], false);
}

/// Mutation: drop the kind check -> a 201.
#[sqlx::test]
async fn an_api_token_cannot_mint_tokens(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let api = create(&app, &s.token, json!({ "name": "script" }))
        .await
        .expect(StatusCode::CREATED)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    let res = create(&app, &api, json!({ "name": "another" })).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden");
    assert_eq!(res.json()["error"]["details"]["reason"], "session_required");
}

/// Mutation: drop the partial index's `where kind = 'api'` from the `on conflict` -> a session
/// named "phone" twice is what breaks, in `login_issues_a_new_token...` (tests/auth.rs).
#[sqlx::test]
async fn names_are_unique_among_an_accounts_api_tokens(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    create(&app, &s.token, json!({ "name": "phone" })).await.expect(StatusCode::CREATED);
    let res = create(&app, &s.token, json!({ "name": "phone" })).await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.code(), "token_name_taken");
    assert_eq!(res.json()["error"]["details"]["reason"], "token_name_taken");
    // A session may share the name, and so may another account's API token.
    app.post_anon("/auth/login", json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "phone" }))
        .await
        .expect(StatusCode::OK);
    let other = direct_member(&pool, s.inventory_id, "other@example.com", "viewer").await;
    create(&app, &other.token, json!({ "name": "phone" })).await.expect(StatusCode::CREATED);
}

#[sqlx::test]
async fn token_creation_validates_name_and_expiry(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    create(&app, &s.token, json!({ "name": "" })).await.expect_invalid("name");
    create(&app, &s.token, json!({ "name": "n".repeat(65) })).await.expect_invalid("name");
    create(&app, &s.token, json!({ "name": "bell\u{7}" })).await.expect_invalid("name");
    create(&app, &s.token, json!({ "name": "ok", "expires_in_days": 0 })).await.expect_invalid("expires_in_days");
    create(&app, &s.token, json!({ "name": "ok", "expires_in_days": 3651 })).await.expect_invalid("expires_in_days");
    create(&app, &s.token, json!({ "name": "n".repeat(64), "expires_in_days": 3650 }))
        .await
        .expect(StatusCode::CREATED);
}

/// The design's own note: a read-only token cannot log itself out; a session revokes it.
#[sqlx::test]
async fn a_read_only_token_is_revoked_from_a_session(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let created = create(&app, &s.token, json!({ "name": "reader", "read_only": true }))
        .await
        .expect(StatusCode::CREATED)
        .json();
    let ro = created["token"].as_str().unwrap();
    let res = app.post("/auth/logout", ro, json!({})).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    assert_eq!(res.json()["error"]["details"]["reason"], "token_read_only");
    app.delete(&format!("/me/tokens/{}", created["id"].as_str().unwrap()), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get("/me", ro).await.status, StatusCode::UNAUTHORIZED);
}

/// "Every token" in the reset includes API tokens. Mutation: `delete ... where kind = 'session'`
/// in `reset` -> the API token survives.
#[sqlx::test]
async fn a_password_reset_revokes_api_tokens_as_well(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    let api = create(&app, &s.token, json!({ "name": "script" }))
        .await
        .expect(StatusCode::CREATED)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    app.post_anon("/auth/forgot", json!({ "email": "owner@example.com" }))
        .await
        .expect(StatusCode::ACCEPTED);
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon("/auth/reset", json!({ "token": token, "new_password": "brand new pass" }))
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get("/me", &api).await.status, StatusCode::UNAUTHORIZED);
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test api_tokens`
Expected: the new tests fail with 404 `route` on `POST /me/tokens` (the read-only test of Task 10 that posts to `/me/tokens` already passed because the extractor answers first).

- [ ] **Step 3: Implement**

Append to `api/src/auth/tokens.rs`:

```rust
use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::auth::token;
use crate::error::{AppError, AppJson, ErrorBody};
use crate::validate::Validator;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct CreateTokenRequest {
    /// Trimmed; no control characters; unique among the account's API tokens.
    #[schema(min_length = 1, max_length = 64)]
    pub name: String,
    /// Days until the token stops working; omitted means never.
    #[schema(minimum = 1, maximum = 3650)]
    pub expires_in_days: Option<i64>,
    /// A read-only token may only GET and HEAD. Off unless asked for.
    #[serde(default)]
    pub read_only: bool,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct CreatedTokenDto {
    /// The secret. It appears in this response and nowhere else.
    pub token: String,
    pub id: Uuid,
    pub name: String,
    pub kind: TokenKind,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub expires_at: Option<OffsetDateTime>,
    pub read_only: bool,
}

/// Create an API token: a named credential that acts as the account, optionally read-only,
/// optionally expiring. Only a login session may; a token that could mint tokens would be a
/// token that cannot be revoked.
#[utoipa::path(post, path = "/me/tokens", tag = "account", security(("bearer" = [])), request_body = CreateTokenRequest,
    responses((status = 201, description = "The token; its secret is in this response and nowhere else", body = CreatedTokenDto),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: the caller is an API token, and only a session may create tokens (reason session_required)", body = ErrorBody),
              (status = 409, description = "token_name_taken: the account already has an API token with this name", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn create_token(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<CreateTokenRequest>,
) -> AppResult<(StatusCode, Json<CreatedTokenDto>)> {
    if current.kind != TokenKind::Session {
        return Err(AppError::SessionRequired);
    }
    let mut v = Validator::new();
    let name = v.text("name", &req.name, 1, 64);
    if let Some(d) = req.expires_in_days
        && !(1..=3650).contains(&d)
    {
        v.fail("expires_in_days", "must be between 1 and 3650");
    }
    v.finish()?;
    let expires_at = req
        .expires_in_days
        .map(|d| OffsetDateTime::now_utc() + time::Duration::days(d));
    let t = token::generate();
    // The partial unique index (migration 0003) is the uniqueness check; `do nothing` turns the
    // race between two creates of one name into a 409 for the second, never a 500.
    let row = sqlx::query!(
        r#"insert into api_tokens (id, user_id, token_hash, name, kind, expires_at, read_only)
           values ($1, $2, $3, $4, 'api', $5, $6)
           on conflict (user_id, name) where kind = 'api' do nothing
           returning id, name, created_at, expires_at, read_only"#,
        Uuid::now_v7(),
        current.id,
        t.hash,
        name,
        expires_at,
        req.read_only
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::TokenNameTaken)?;
    Ok((
        StatusCode::CREATED,
        Json(CreatedTokenDto {
            token: t.plain,
            id: row.id,
            name: row.name,
            kind: TokenKind::Api,
            created_at: row.created_at,
            expires_at: row.expires_at,
            read_only: row.read_only,
        }),
    ))
}
```

`api/src/auth/mod.rs`: `.routes(routes!(handlers::list_tokens, tokens::create_token))`.

`api/tests/openapi.rs`: `ERROR_CODES` `[(&str, &str); 22]` `+ ("token_name_taken", "409")`; `RETURNS` (`[&str; 41]`):

```
    "POST   /me/tokens                            bad_request unauthorized forbidden token_name_taken payload_too_large validation_failed",
```

- [ ] **Step 4: Run them, see them pass**

Run: `cargo sqlx prepare && cargo nextest run --test api_tokens --test openapi --test auth`
Expected: all pass.

- [ ] **Step 5: Gate and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && cd api && cargo nextest run`

```bash
git add src/auth/tokens.rs src/auth/mod.rs tests/api_tokens.rs tests/openapi.rs .sqlx openapi.json ../ui/web/src/api/schema.d.ts ../app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): POST /me/tokens — named, optionally expiring, optionally read-only"
```

---

## Task 12: Fuzz configuration

**Files:**
- Modify: `scripts/schemathesis.toml` (after the `restore_item` block, lines 150–153; the register comment lines 169–181), `scripts/fuzz.sh` (the `restore_item` guard, lines 138–149; the comment at lines 180–181)
- Branch: `ci/fuzz-mail-routes`

**Interfaces:**
- Held out of the stateful phase by operationId: `forgot`, `resend_verification`, `change_email`. The guard in `fuzz.sh` fails the run if any of the four held-out ids (`restore_item` included) is missing from `/openapi.json`.

- [ ] **Step 1: The failing check**

There is no unit test for a shell script; the failing run is the guard itself. Change the guard first (below), run `scripts/fuzz.sh` from the repository root with `TALDRO_FUZZ_URL` unset, and watch it refuse: with the config not yet holding the three ids out, the guard passes and the stateful phase spends its cases on 429s — the run's summary shows `resend_verification` "mostly rejected generated data" with 429s from the stateful phase. That is the observation the holdout removes.

- [ ] **Step 2: Implement**

`scripts/schemathesis.toml`, after the `restore_item` block:

```toml
# The three operations that send a mail. Each answers 429 once the per-address cooldown is
# reached -- 60 s between two mails to one account, and the stateful phase chains hundreds of
# requests through the one fuzzing account -- so in that phase they are a wall of 429s that is
# the API working as designed, and a scenario that expects a 202 after a 202 fails. Held out of
# the stateful phase only; the other phases still reach them, where the 429 is documented and the
# per-IP limit is raised by compose.test.yml so it does not bite from one address.
[[operations]]
include-operation-id = "forgot"
phases.stateful.enabled = false

[[operations]]
include-operation-id = "resend_verification"
phases.stateful.enabled = false

[[operations]]
include-operation-id = "change_email"
phases.stateful.enabled = false
```

and rewrite the register paragraph's last sentences (lines 176–181): "`invite_code` is optional, and compose.test.yml runs the API with `TALDRO_REGISTRATION=open`, so a body without one registers a newcomer with a Home of their own rather than failing -- registration reaches its handler on every case either way."

`scripts/fuzz.sh`, the guard (lines 145–149) becomes a loop:

```bash
for op in restore_item forgot resend_verification change_email; do
  if ! python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); ids={o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}; sys.exit(0 if sys.argv[2] in ids else 1)' "$SCHEMA" "$op"; then
    echo "operationId '$op' not found in /openapi.json; scripts/schemathesis.toml holds it out of the stateful phase by that name and would now be inert" >&2
    python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(sorted({o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}))' "$SCHEMA" >&2
    exit 1
  fi
done
```

with the comment above it widened: "…and so do the three mail-sending operations, for the reason given beside them there." Update the comment at lines 180–181 ("a registration that is not the first needs an invite code") to "a registration with a code that names nothing".

- [ ] **Step 3: Run the fuzz**

Run (repository root): `scripts/fuzz.sh`
Expected: exit 0; the Schemathesis summary lists `forgot`, `resend_verification`, `change_email`, `verify`, `reset`, `create_token`, `server_info` among the tested operations with no `5xx` and no `status_code_conformance` failure; "numbering invariants: 0 violations". If `create_token` reports `token_name_taken` 409s, that is the fuzzer reusing short names and is documented.

- [ ] **Step 4: Gate and commit**

Run: `cd .. && mise run workflows:lint` (shellcheck runs on `fuzz.sh` through actionlint only for workflow bodies; run `shellcheck scripts/fuzz.sh` directly too).

```bash
git add scripts/schemathesis.toml scripts/fuzz.sh
git commit -m "ci(api): hold the mail-sending operations out of the fuzzer's stateful phase"
```

---

## Task 13: The document, and the generated clients

**Files:**
- Modify: `api/src/openapi.rs` (description, lines 8–16), `api/tests/openapi.rs` (`capacity_statuses_are_documented_where_they_are_reachable`, lines 296–303), `api/tests/body_shape.rs` (the route list, lines 85–95 and 117)
- Branch: `docs/openapi-auth-surfaces`

**Interfaces:**
- The document states once, in `info.description`, the two answers every authenticated operation can give: `401 unauthorized` with reason `token_expired`, `403 forbidden` with reason `token_read_only`.
- Final `tests/openapi.rs` state: paths list with the six new paths, `public` with `GET /server`, `POST /auth/forgot`, `POST /auth/reset`, `POST /auth/verify`; `ERROR_CODES` 22 rows; `RETURNS` 41 rows; the budgeted list `+ ("post", "/api/v1/auth/reset"), ("post", "/api/v1/me/email")`.

- [ ] **Step 1: The failing tests**

In `api/tests/openapi.rs`, add to `budgeted`: `("post", "/api/v1/auth/reset"), ("post", "/api/v1/me/email"),` — before the two item rows, so `&budgeted[6..]` names the item rows for the pixel-budget check (change `&budgeted[4..]` to `&budgeted[6..]`). Add a test:

```rust
/// Two answers are possible on every operation that takes a bearer and are stated once, on the
/// document, rather than on forty responses: a client reads them from `info.description`.
#[sqlx::test]
async fn the_extractor_wide_answers_are_stated_on_the_document(pool: PgPool) {
    let app = App::new(pool);
    let doc = app.req("GET", "/openapi.json", None, None).await.expect(StatusCode::OK).json();
    let description = doc["info"]["description"].as_str().unwrap_or_default();
    for reason in ["token_expired", "token_read_only"] {
        assert!(names(description, reason), "info.description does not mention {reason}");
    }
}
```

In `api/tests/body_shape.rs`, add to `routes`: `("POST", "/me/email".to_owned()), ("POST", "/me/tokens".to_owned()),` and to the anonymous list: `"/auth/forgot", "/auth/reset", "/auth/verify"`.

- [ ] **Step 2: Run them, see them fail**

Run: `cargo nextest run --test openapi --test body_shape`
Expected: `the_extractor_wide_answers_are_stated_on_the_document` fails (no mention); `body_shape` passes already (the guard is in `AppJson`) — it is here so the list stays the list of every object body.

- [ ] **Step 3: Implement**

`api/src/openapi.rs`, append to the description string (after the operational-routes sentence):

```
            \n\nTwo more answers are possible on every operation that takes a bearer, and are \
            stated here rather than on each: `401 unauthorized` with `details.reason` \
            `token_expired` when the token is past its `expires_at` (it is deleted on that \
            request), and `403 forbidden` with `details.reason` `token_read_only` on any method \
            but GET and HEAD when the token is read-only. `GET /api/v1/server` says which of the \
            optional features -- invite-only registration, mail -- this server has.
```

- [ ] **Step 4: Run them, see them pass**

Run: `cargo nextest run --test openapi --test body_shape`
Expected: all pass.

- [ ] **Step 5: Regenerate and lint**

Run (repository root): `mise run api:openapi && mise run api:openapi:check && mise run ui:client && mise run app:client && mise run ui:client:check && mise run app:client:check`
Expected: `api/openapi.json is fresh`; redocly reports no errors; both client checks pass. Then `cd ui/web && npm run typecheck && npm run test` (the schema types are additive) and, with the Android toolchain present, `mise run app:check` (the generated Kotlin models gain nullable-with-default properties for the `required = false` fields, so the committed fixtures compile).

- [ ] **Step 6: Commit**

```bash
git add api/src/openapi.rs api/tests/openapi.rs api/tests/body_shape.rs api/openapi.json ui/web/src/api/schema.d.ts app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "docs(api): the auth surfaces in the OpenAPI document and the generated clients"
```

---

## Task 14: Chart values, the SOPS secret keys, SMTP egress

**Files:**
- Modify: `deploy/helm/taldro/values.yaml` (`config:` lines 19–26, `networkPolicy:` lines 134–143), `deploy/helm/taldro/templates/configmap.yaml`, `deploy/helm/taldro/templates/deployment.yaml` (env, lines 49–54), `deploy/helm/taldro/templates/networkpolicy.yaml` (egress, lines 49–65), `deploy/helm/examples/staging.yaml`, `deploy/helm/examples/prod.yaml`, `deploy/helm/goldens/staging-no-ui.yaml`, `deploy/helm/goldens/prod-no-ui.yaml`, `scripts/chart-lint.sh`
- Branch: `feat/chart-mail-settings`

**Interfaces:**
- Values: `config.registration` (default `invite` — the chart's default is the private-instance setting even though the binary's is `open`), `config.publicUiUrl`, `config.smtp.{host,port,tls,from,auth}`, `config.mail.{verifyTtl,resetTtl,resendCooldown,ipLimit}`, `networkPolicy.smtpCidr`.
- ConfigMap: `TALDRO_REGISTRATION` always; the `TALDRO_SMTP_HOST/PORT/TLS/FROM`, `TALDRO_PUBLIC_UI_URL`, `TALDRO_MAIL_*` block only when `config.smtp.host` is set (`required` on `from` and `publicUiUrl` then).
- Deployment: `TALDRO_SMTP_USER` / `TALDRO_SMTP_PASSWORD` from keys `smtp-user` / `smtp-password` of `existingSecret` when `config.smtp.host` and `config.smtp.auth`.
- NetworkPolicy: an egress rule to `networkPolicy.smtpCidr` on `config.smtp.port` when the host is set — **without it the API pod's egress is DNS and Postgres only (`networkpolicy.yaml:49–65`) and every send would time out.**
- SOPS secret shape (in the k8s repo, `~/Sync/code/k8s/clusters/main-ha/apps/taldro-*`, not this one): the `taldro-staging` / `taldro-prod` Secrets gain `smtp-user` and `smtp-password`; the ArgoCD values set `config.smtp.host`, `config.smtp.from`, `config.publicUiUrl`. Record this in the PR description as the follow-up the owner does with the SMTP account.

- [ ] **Step 1: The failing check**

Add to `scripts/chart-lint.sh`, inside the per-environment loop after `want_secret_ref "$env"`:

```bash
  want_in "$env" configmap '^  TALDRO_REGISTRATION: "invite"$' 'invite-only registration'
  want_in "$env" configmap "^  TALDRO_PUBLIC_UI_URL: \"https://${ui_host//./\\.}\"\$" "the mail links pointing at $ui_host"
  want_in "$env" configmap '^  TALDRO_SMTP_PORT: "587"$' 'a literal TALDRO_SMTP_PORT'
  # The SMTP credentials come from the same SOPS Secret as DATABASE_URL, under their own keys.
  block=$(grep -E -A4 '^ {12}- name: TALDRO_SMTP_PASSWORD$' "$tmp/$env.deployment.yaml") || true
  grep -qE "^ {18}name: $name\$" <<<"$block" && grep -qE '^ {18}key: smtp-password$' <<<"$block" \
    || { echo "chart-lint: deployment in the $env render does not read TALDRO_SMTP_PASSWORD from key smtp-password of the $name Secret" >&2; exit 1; }
  # Without this rule the API pod's egress is DNS and Postgres only, and every mail times out.
  grep -A6 -E '^ {8}- ipBlock:$' "$tmp/$env.networkpolicy.yaml" | grep -qE '^ {10}port: 587$' \
    || { echo "chart-lint: the $env -api NetworkPolicy has no SMTP egress rule on port 587" >&2; exit 1; }
```

Run (repository root): `mise run chart:lint`
Expected: fails on `TALDRO_REGISTRATION`.

- [ ] **Step 2: Implement**

`deploy/helm/taldro/values.yaml`, `config:`:

```yaml
config:
  bind: "0.0.0.0:8080"
  dbMaxConnections: 10
  maxImageBytes: 10485760
  trashRetentionDays: 30
  docs: true
  logFormat: json
  rustLog: info
  # `invite`: registration needs an invite code. The binary's own default is `open`; the chart's is
  # the private-instance setting, so an environment has to opt into open registration.
  registration: invite
  # The base of the links in mails, e.g. https://ui.taldro.com. Required when smtp.host is set.
  publicUiUrl: ""
  smtp:
    # Empty switches every mail feature off (design 2026-09-16, "Email disabled").
    host: ""
    port: 587
    # starttls, tls or none (none is for a local sink only).
    tls: starttls
    # `Name <addr>`; an address the SMTP account may send as. Required when host is set.
    from: ""
    # Read TALDRO_SMTP_USER and TALDRO_SMTP_PASSWORD from the keys `smtp-user` and
    # `smtp-password` of existingSecret. Off for a relay that takes no credentials -- and off
    # for a development install without existingSecret, whose Secret has no such keys.
    auth: true
  mail:
    verifyTtl: 24h
    resetTtl: 1h
    resendCooldown: 60s
    ipLimit: 10/1h
```

and under `networkPolicy:`:

```yaml
  # Where the API may open SMTP connections to, when smtp.host is set. A NetworkPolicy cannot
  # name a hostname; narrow this to the provider's published ranges if it has any.
  smtpCidr: 0.0.0.0/0
```

`templates/configmap.yaml`, after `RUST_LOG`:

```yaml
  TALDRO_REGISTRATION: {{ .Values.config.registration | quote }}
  {{- if .Values.config.smtp.host }}
  TALDRO_SMTP_HOST: {{ .Values.config.smtp.host | quote }}
  TALDRO_SMTP_PORT: {{ .Values.config.smtp.port | int64 | quote }}
  TALDRO_SMTP_TLS: {{ .Values.config.smtp.tls | quote }}
  TALDRO_SMTP_FROM: {{ required "config.smtp.from is required when config.smtp.host is set" .Values.config.smtp.from | quote }}
  TALDRO_PUBLIC_UI_URL: {{ required "config.publicUiUrl is required when config.smtp.host is set" .Values.config.publicUiUrl | quote }}
  TALDRO_MAIL_VERIFY_TTL: {{ .Values.config.mail.verifyTtl | quote }}
  TALDRO_MAIL_RESET_TTL: {{ .Values.config.mail.resetTtl | quote }}
  TALDRO_MAIL_RESEND_COOLDOWN: {{ .Values.config.mail.resendCooldown | quote }}
  TALDRO_MAIL_IP_LIMIT: {{ .Values.config.mail.ipLimit | quote }}
  {{- end }}
```

`templates/deployment.yaml`, after the `DATABASE_URL` env entry:

```yaml
            {{- if and .Values.config.smtp.host .Values.config.smtp.auth }}
            - name: TALDRO_SMTP_USER
              valueFrom:
                secretKeyRef:
                  name: {{ include "taldro.secretName" . }}
                  key: smtp-user
            - name: TALDRO_SMTP_PASSWORD
              valueFrom:
                secretKeyRef:
                  name: {{ include "taldro.secretName" . }}
                  key: smtp-password
            {{- end }}
```

`templates/networkpolicy.yaml`, in the `-api` policy's `egress:` after the Postgres rule:

```yaml
    {{- if .Values.config.smtp.host }}
    {{- /* The relay. Everything else the API pod may reach is in this namespace or kube-dns; a
    NetworkPolicy cannot name a hostname, so this is a CIDR on one port. */}}
    - to:
        - ipBlock:
            cidr: {{ .Values.networkPolicy.smtpCidr }}
      ports:
        - protocol: TCP
          port: {{ .Values.config.smtp.port | int64 }}
    {{- end }}
```

`deploy/helm/examples/staging.yaml` and `prod.yaml`, under `config:`:

```yaml
  registration: invite
  publicUiUrl: https://staging.ui.taldro.com   # prod: https://ui.taldro.com
  smtp:
    host: smtp.example.com   # the real host is in the k8s repository's ArgoCD values, with the SOPS secret
    from: "taldro <noreply@taldro.com>"
```

Regenerate the goldens deliberately, with the command in `scripts/chart-lint.sh` lines 179–184, and read `git diff deploy/helm/goldens`: it must show only `TALDRO_REGISTRATION` and the SMTP block in the ConfigMap, the two env entries on the API container, and the egress rule — nothing else.

- [ ] **Step 3: Run it, see it pass**

Run: `mise run chart:lint`
Expected: `chart ok (...)`. Also `helm template taldro deploy/helm/taldro --set postgresql.auth.password=devpw --set config.smtp.host=x` must fail with `config.smtp.from is required`.

- [ ] **Step 4: Commit**

```bash
git add deploy/helm/taldro/values.yaml deploy/helm/taldro/templates/configmap.yaml deploy/helm/taldro/templates/deployment.yaml deploy/helm/taldro/templates/networkpolicy.yaml deploy/helm/examples deploy/helm/goldens scripts/chart-lint.sh
git commit -m "feat(chart): registration mode, SMTP and mail settings, the smtp-user/smtp-password secret keys"
```

PR description: name the follow-up in the k8s repo (the two secret keys in the SOPS files of `taldro-staging` and `taldro-prod`; `config.smtp.host`, `config.smtp.from`, `config.publicUiUrl` in the ArgoCD values) and the owner's open items from the spec (the SMTP account and the sender address).

---

## Task 15: The whole gate, and the PR checklist

**Files:** none new; this task runs everything and fixes what it finds.
- Branch: `chore/auth-email-tokens-gate` (only if something needs fixing; otherwise no PR)

- [ ] **Step 1: The API gate**

Run (repository root): `mise run api:lint && mise run api:openapi:check && mise run api:test`
Expected: fmt, clippy, deny and `cargo sqlx prepare --check` clean; document fresh and lint-clean; every test green including `tests/mailpit.rs` against the local Mailpit.

- [ ] **Step 2: The fuzz**

Run: `mise run api:fuzz`
Expected: exit 0, as in Task 12.

- [ ] **Step 3: The rest**

Run: `mise run chart:lint && mise run workflows:lint && mise run app:client:check && mise run ui:client:check && mise run ui:check` and, with the Android toolchain, `mise run app:check`; or simply `mise run check` where everything is installed.

- [ ] **Step 4: The mutation pass**

For each "Mutation:" line in Tasks 2–11, apply it, run the named test, see red, revert. Record any test that stayed green — that is a test to fix before the release.

- [ ] **Step 5: Staging**

After the last merge: watch `staging.api.taldro.com/api/v1/server` answer `{"version":"sha-…","registration":"invite","email":false}` (mail off until the k8s repo's values and secret land), then `true` once they do; register a throwaway account there, receive the verification mail, use the link; `POST /auth/forgot` for it and reset from the mail. Only then the release (0.10.0, after the web and Android plans).

**PR checklist** (every PR of this plan):
- Conventional title with scope; the body says what the task does, the command run and its summary line, and what is left out.
- `api/.sqlx/` committed if a query changed; `api/openapi.json`, `ui/web/src/api/schema.d.ts` and the Kotlin client committed if a handler or DTO changed.
- No secret in the diff (`git diff --cached | grep -i -E 'password|secret' `; the only allowed matches are the test constant `correct horse`, the `smtp-password` key name and field names).
- `gh pr checks <url> --watch --fail-fast` green, then `gh pr merge --squash`.

---

## Self-review

| Spec requirement | Task |
|---|---|
| Configuration table: every variable, default, "refuses to start on a malformed value" | 3 (unit tests `malformed_mail_values_are_named`, `durations_and_ip_limits_parse_their_units`) |
| Email disabled: registration sends nothing, accounts verified; forgot/resend/email change → 503 `email_disabled` | 2 (`without_mail_an_account_is_verified_at_registration`), 6, 7, 8 (the three `..._without_mail_is_503_email_disabled` tests) |
| `GET /api/v1/server` with exactly three values | 4 (`the_server_route_reports_version_registration_and_email`), 5 (`email: true`) |
| Registration `open` / `invite`, 403 `registration_closed`, 404, 410 | 4 |
| Verification mail after register, unchanged 201, login while unverified, `email_verified_at` null | 5 (`registering_sends_one_verify_mail_and_stores_its_token_hashed`) |
| lettre, async, text/plain, `[taldro]` subject, one link, TTL in text, templates with the three placeholders | 5 (template unit tests, `the_smtp_mailer_delivers_a_text_mail_to_mailpit`) |
| Request-path send, 10 s timeout, log + `taldro_mail_failures_total`, answer as if sent, token stored only on success | 5 (`a_failed_send_still_answers_created_and_stores_nothing`) |
| Tokens: 32 bytes, base64url, SHA-256, single use, invalidation of the same kind | 5 (link unit tests), 6 (`a_verify_link_works_once`, `using_a_link_invalidates_the_other_open_links_of_its_kind`) |
| Forgot: always 202, mail only for existing and verified | 7 (`forgot_sends_a_reset_mail_only_to_a_verified_account`) |
| Reset: 204 / 410 reasons / 404 / 422; revokes every token | 7, 11 (`a_password_reset_revokes_api_tokens_as_well`) |
| Verify: 204, email change replaces `email`, 409 `email_taken` | 6, 8 (`an_address_taken_meanwhile_is_a_409_at_confirmation`) |
| Resend: 202, cooldown 429 with `retry_after_seconds` | 6 |
| `POST /me/email`: 202, 409, requires the password | 8 |
| `api_tokens` kind/expires_at/read_only; login unchanged | 2, 10 |
| `POST /me/tokens` from a session only; the response shape; `token` shown once | 11 |
| `GET /me/tokens` fields; `DELETE /me/tokens/{id}` for both kinds | 10, 11 |
| Extractor: expired → 401 `token_expired` + delete; hourly purge | 10 |
| Read-only = GET/HEAD in the extractor, 403 `token_read_only` | 10 (`a_read_only_token_may_only_get_and_head`) |
| Names 1–64, unique per user, 409 | 11 |
| Cooldown per address (DB, newest `mail_tokens` row) | 5 (`the_cooldown_is_measured_from_the_newest_stored_token`), 6, 7, 8 |
| Per-IP limit in memory, 429 + `retry_after_seconds`, forwarded-header IP | 9 |
| Migration `0003_auth_email_tokens.sql` | 2 |
| No account enumeration | 7 (identical 202s), 9 (attempts counted, not deliveries), 8 (password before `email_taken`) |
| Mailpit in compose and CI, pinned; tests read through its HTTP API | 1, 5 |
| Every listed API test | 4–11 |
| Fuzz: new routes learned, `forgot` and `resend` held out of the stateful phase | 12 |
| Chart `config.registration`, `config.smtp.*`, `config.publicUiUrl`, `config.mail.*`, secret keys `smtp-user`, `smtp-password` | 14 |
| Regenerated OpenAPI document | every handler task, consolidated in 13 |
| Rollout behind configuration; staging verification | 14, 15 |

**Deviations from the spec, each deliberate:**

1. **`open` registration creates a `Home`.** The spec says "`open`: as today", and today a non-first registration without a code is a 422. Read literally, `open` and `invite` would differ only in the status of one refusal, `GET /server`'s `registration` would hide nothing, and the web spec's "invite code field required when `registration` is `invite`" would have no open counterpart. The plan reads `open` as self-service registration with a `Home` of one's own (the bootstrap path, generalised) and keeps the empty-instance bootstrap in both modes. If the owner meant the literal reading, Task 4's `(None, Registration::Open)` arm becomes the existing `AppError::field("invite_code", "is required")` and `open_registration_gives_a_newcomer_a_home_of_their_own` asserts the 422.
2. **The hourly token purge is its own loop half, not the trash job.** `tasks.rs` runs hourly, but `TALDRO_TRASH_RETENTION_DAYS=0` switches the whole task off (and the fuzz stack runs with 0), so Task 10 restructures it into one loop that always sweeps tokens and sweeps trash only when retention is set — the spec's "or a new hourly task" clause.
3. **`409` for a duplicate token name has code `token_name_taken`.** The spec names only the reason. Every 409 in this crate has a code of its own (`email_taken`, `tag_taken`), the OpenAPI test insists each code maps to one status, and a bare `409` with no code does not exist here; the reason is set as well, so a client branching on either finds it.
4. **One index beyond the spec's migration text**: `api_tokens_api_name_idx`, partial on `kind = 'api'`, so the uniqueness rule is atomic under two concurrent creates. Session token names stay free to repeat, as they do today.
5. **`session_required` reason.** The spec says an API token may not mint tokens but names no reason; the plan answers `403 forbidden` with `details.reason = "session_required"` so the clients' error table can say it.
6. **Expired tokens are omitted from `GET /me/tokens`.** The spec lists `expires_at` on the list; it does not say whether a token past it is listed. Omitting it keeps "listed" and "can authenticate" the same set, and the sweep removes the row within the hour anyway.
7. **Week-old link tokens are purged with the bearers.** Not in the spec; without it `mail_tokens` grows by one row per mail forever. Seven days after expiry keeps `token_expired` (rather than `not_found`) for a late click.
8. **`register` under the IP limit refuses with 429 before creating the account** (rather than creating it and skipping the mail); and `forgot`/`resend`/`change_email` count attempts, not deliveries — the one reading under which the limiter is not an oracle for which addresses exist.
9. **The chart's `config.registration` defaults to `invite`** while the binary defaults to `open`: the spec's "chart values set `invite` for staging and prod" is met by the default rather than by two example files, so a new environment is private unless it opts out.
10. **The forwarded IP is the last `x-forwarded-for` entry**, not the first: the spec says only "the existing forwarded-header handling"; the last entry is the one the trusted edge appended, and `ui/server/src/proxy.rs` forwards the header untouched.
11. **`GET /server` exposes `email` as `config.mail.is_some()`** — configuration, not relay reachability, which is what the clients need to decide whether to show the actions.
12. **The 10 s send timeout is untested** (the sink never hangs); it is a named constant with its reason on it.

### Critical Files for Implementation

- /home/schaurian/Sync/code/taldro/.claude/worktrees/auth-email-tokens-api-plan/api/src/auth/handlers.rs
- /home/schaurian/Sync/code/taldro/.claude/worktrees/auth-email-tokens-api-plan/api/src/auth/extract.rs
- /home/schaurian/Sync/code/taldro/.claude/worktrees/auth-email-tokens-api-plan/api/src/config.rs
- /home/schaurian/Sync/code/taldro/.claude/worktrees/auth-email-tokens-api-plan/api/src/error.rs
- /home/schaurian/Sync/code/taldro/.claude/worktrees/auth-email-tokens-api-plan/api/tests/common/mod.rs