# AI slice 1, API: autofill from photo and the usage ledger — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the taldro API its first AI feature — `POST /inventories/{inv}/ai/draft`, a photo in and a drafted item out — behind a provider switch that is environment configuration only, with a provider trait over Anthropic and any OpenAI-compatible host, a `ai_usage` ledger that records every provider call with its tokens and its cost, a race-safe access check (everyone, or a lifetime taste allowance per verified user with an instance-wide daily cap), the two discovery surfaces clients need (`GET /api/v1/server`'s `ai` object and `GET /me/ai`), a fake provider that drives the whole path in tests and in the fuzz and e2e stacks, a regenerated document with both clients, an evaluation command that measures accuracy and cost per draft, chart values for every setting, and staging switched on through the k8s repository.

**Architecture:** One new module `api/src/ai/` owns everything about AI: `provider.rs` holds the `AiProvider` trait, `Usage`, `Photo` and `AiError`; `anthropic.rs` and `openai.rs` are the two implementations, plain `reqwest` with serde types and no SDK; `fake.rs` is the in-process provider the tests hand to `AppState`; `prompt.rs` holds the system turn, the user turn and the JSON schema both providers constrain their output with; `draft.rs` holds `RawDraft` (what a provider is asked for), `AiDraft` (what a client receives) and `normalise`, which is where every owner ruling about a draft lives; `ledger.rs` owns `ai_usage` — reserve before the call, settle or release after it — and the cost arithmetic; `limit.rs` is the per-user sliding window; `handlers.rs` is thin, as every handler in this crate is. `AppState` carries `Option<Arc<dyn AiProvider>>` — `None` is the "no provider configured" mode, exactly as `mailer` is for mail — and a process-wide `UserLimiter`. Enforcement that must never be forgotten is in one place: `ledger::reserve` is the only door to a provider call, it runs before the provider is dialled, and under `taste` it runs inside a transaction holding one advisory lock, so two concurrent calls cannot both spend the last action. Every failure rides through the existing `AppError` → `error_finalizer` path with its reason in `details`.

**Tech Stack:** Rust 2024 (toolchain 1.94.1, `rust-version = "1.88"`), axum 0.8, sqlx 0.8 (Postgres, offline query data in `api/.sqlx/`), utoipa 5 + utoipa-axum 0.2, serde, serde_json, base64, time, tokio, metrics 0.24; new: `reqwest` 0.12 with `default-features = false` and features `json`, `charset`, `http2`, `rustls-tls-webpki-roots` — the whole TLS stack it needs (`rustls`, `tokio-rustls`, `webpki-roots`), `hyper`, `hyper-util`, `http-body-util`, `sync_wrapper`, `url`, `percent-encoding`, `futures-util` and `tower-service` are already in `api/Cargo.lock`, so the new packages are `reqwest`, `hyper-rustls` and `ipnet`, all MIT/Apache-2.0. The Anthropic Messages API (`POST /v1/messages`, `anthropic-version: 2023-06-01`), model `claude-sonnet-5`. `python:3.13-alpine` running `scripts/fake-ai/server.py` in compose. Helm 3, kubeconform; Schemathesis 4.26.1 via `scripts/fuzz.sh`.

**Spec:** docs/superpowers/specs/2026-09-17-ai-first-release-design.md, sections *Configuration*, *Autofill from photo*, *Privacy copy*, *Testing*, *Rollout*. Money rules: docs/strategy/2026-09-17-plan.md, *How it earns money* and *The AI*. (There is no `docs/strategy/2026-09-18-pricing-and-licence.md` on `main` today; the money rules this plan implements are the owner's, restated in the constraints below.)

## Coordinator rulings (2026-09-18) — these win over the task text below

1. **`ai_usage.user_id` is nullable with `on delete set null`, not `not null … on delete cascade`.** The ledger
   is the cost record the price list is built on; deleting an account anonymises its rows and must not remove
   what was spent. Adjust the migration in Task 5, the `query_as` tuple types that read `user_id` (it becomes
   `Option<Uuid>`), deviation 9 in the self-review and the comment in Task 14 step 7. Known limit, accepted: an
   address that deletes its account and registers again gets a new taste; the daily cap and the provider's spend
   limit bound it.
2. **Task 14 step 5 does not register a throwaway account.** By then staging is invite-only with mail on. Use
   the staging owner account (Bitwarden item "taldro staging seed owner") and set `config.ai.unlimitedEmails` on
   staging to that account's address, so smoke and e2e runs never exhaust its taste. The owner adds personal
   addresses later.
3. **The k8s merge request is opened with git push options** (`-o merge_request.create -o merge_request.target=main
   -o merge_request.merge_when_pipeline_succeeds -o merge_request.remove_source_branch`), not `glab mr create`.
4. **Read-only `kubectl` needs `--context admin@k8s`.**

## Global Constraints

- **Server settings are environment variables only. There is no admin UI, and there never will be one for these.** The apps never hold a provider key: the key reaches the API from the SOPS secret and nowhere else.
- **AI is invisible when no provider is configured.** `TALDRO_AI_PROVIDER` unset means: no provider is built, `GET /api/v1/server` answers `"ai": {"drafts": false, "ask": false, "generic": false}`, `POST /inventories/{inv}/ai/draft` answers `503 unavailable` with `details.reason = "ai_disabled"`, and not one row is ever written to `ai_usage`. A test proves each of those, and the prod chart render stays byte-identical to its committed golden.
- Configuration, exactly the spec's table minus `TALDRO_EMBEDDINGS`, plus the money settings. Absent means disabled or the default; a malformed value makes the API refuse to start, and every value is parsed whether or not a provider is set:

  | Variable | Values | Default | Meaning |
  |---|---|---|---|
  | `TALDRO_AI_PROVIDER` | `anthropic`, `openai-compatible`, unset | unset | Unset = no AI anywhere. |
  | `TALDRO_AI_ENDPOINT` | full http(s) URL of the completion endpoint | `https://api.anthropic.com/v1/messages` for `anthropic` | Required for `openai-compatible`. |
  | `TALDRO_AI_API_KEY` | | unset | Required for `anthropic`; optional for `openai-compatible` (a local Ollama takes none). |
  | `TALDRO_AI_MODEL` | model id | `claude-sonnet-5` for `anthropic` | Required for `openai-compatible`. |
  | `TALDRO_AI_TIMEOUT` | duration | `25s` | Per provider call; at least `1s`, strictly below `REQUEST_TIMEOUT` (30 s). |
  | `TALDRO_AI_GENERIC` | bool | `false` for `anthropic`, `true` otherwise | The apps show a "generic model" label when true. |
  | `TALDRO_AI_DRAFTS_PER_MIN` | int ≥ 1 | `20` | Per user, in memory, per replica; `429 rate_limited`. |
  | `TALDRO_AI_ASKS_PER_MIN` | int ≥ 1 | `10` | Parsed and held; `ask` is not built in this slice. |
  | `TALDRO_AI_PRICE_INPUT_PER_MTOK` | decimal USD | unset | Both or neither; unset means the ledger's cost is `NULL`. |
  | `TALDRO_AI_PRICE_OUTPUT_PER_MTOK` | decimal USD | unset | " |
  | `TALDRO_AI_ACCESS` | `all`, `taste` | `all` | `all`: everyone on the instance may use AI (the self-hosted case). `taste`: each **verified** user gets `TALDRO_AI_TASTE_ACTIONS` lifetime AI actions. |
  | `TALDRO_AI_TASTE_ACTIONS` | int ≥ 1 | `25` | Lifetime AI actions per user under `taste`. |
  | `TALDRO_AI_TASTE_DAILY_CAP` | int ≥ 1 | `500` | All taste actions of the instance per UTC day. |
  | `TALDRO_AI_UNLIMITED_EMAILS` | comma-separated addresses | empty | Exempt from the allowance and from the daily cap, until plan keys exist. |

- **The money rules, as enforced:** `all` is the self-hosted instance — no allowance, no cap, one ledger row per call anyway. `taste` is the hosted instance — a verified account gets `TALDRO_AI_TASTE_ACTIONS` AI actions for its lifetime; an exhausted allowance is `403 forbidden` with `details.reason = "ai_allowance_used"`; an unverified account is `403 forbidden` with `details.reason = "email_unverified"`; the instance-wide daily cap is `503 unavailable` with `details.reason = "ai_busy"`. Addresses in `TALDRO_AI_UNLIMITED_EMAILS` are exempt from both counters and their rows carry `taste = false`, so they never consume anyone else's cap.
- **Every provider call writes a row in `ai_usage`, including a failed call that consumed tokens.** The row is inserted *before* the call (that insert is the reservation that makes the allowance race-safe) and settled with the real token counts after it; a failure that consumed nothing releases the row, so the action is not spent for nothing.
- **The access check runs before the provider is dialled and is race-safe.** Under `taste` the reservation runs in one transaction holding `pg_advisory_xact_lock(2, 0)`, so two concurrent calls cannot both spend the last action and cannot both cross the daily cap.
- `POST /inventories/{inv}/ai/draft`: editor role or above, the existing image limits (`TALDRO_MAX_IMAGE_BYTES`, PNG or JPEG only, at most 8 000 000 pixels), the rate limit `TALDRO_AI_DRAFTS_PER_MIN`. The answer is `AiDraft { name, description, properties, tags, serial, barcode, confidence, from_image, model, generic }`. **Owner ruling: at most five properties**, and six in means the five lexicographically first out, never a rejection. The prompt forbids inventing a serial or a barcode — only text visible in the image — and never proposes a location.
- Upstream failures map to the spec's errors and are **logged, never echoed**: `502 bad_gateway` with `details.reason = "ai_provider"`, the provider's status and a truncated body in the log line beside the request id, nothing of either in the response.
- `GET /api/v1/server` gains `"ai": { "drafts": bool, "ask": false, "generic": bool }`; `ask` is false in this slice and is a literal, not a setting. `GET /me/ai` answers `{ access: "all"|"taste", taste_remaining: number|null }`, `null` meaning "no allowance applies to you".
- Testing: an **in-process fake provider** (`ai::fake::FakeProvider`) drives the whole path deterministically; the two real HTTP clients are proved against in-test axum servers speaking each wire shape; the fuzz and Android e2e stacks run `scripts/fake-ai/server.py` as a compose service. `draft` is held out of the fuzzer's stateful phase and the `fuzz.sh` guard fails the run if that operationId ever goes missing.
- **Nothing heavy runs on the workstation.** Every `cargo`, `gradle` and `npm` gate runs on the build host: push the ref, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'` and read the `EXIT=` line. Only `git`, `helm`, `kubeconform`, `docker compose` and editors run locally.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Never copy a tree back from the build host — only the named generated files (`api/openapi.json`, `api/.sqlx/`, `ui/web/src/api/schema.d.ts`, the Kotlin client directory). Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only the paths the task names.
- Every rule ships with a test that fails when the rule is removed; each task names the mutation and quotes the assertion it must break. The PR body says which mutation was run.
- `cargo sqlx prepare` after any `sqlx::query!` change, and commit `api/.sqlx/`. Integration tests use the runtime query API (`sqlx::query(...).bind(...)`), never the macros. `mise run api:openapi`, then `mise run ui:client` and `mise run app:client`, after any handler or DTO change; commit all three artefacts.
- Migrations are additive. **`0004` is reserved for a parked localisation migration**: the highest existing is `0005_export_cooldown.sql`, so this slice's migration is `0006_ai_usage.sql`.
- PRs against `main` with conventional titles, squash merge, the merge gate `gh pr checks <url> --watch --fail-fast` in the foreground. Four PRs, each leaving `main` green and deployable.
- Never commit a secret. The Anthropic key lives in Bitwarden and in the k8s repository's SOPS files; `.env` is gitignored.

---

## File structure

Every path is relative to the repository root.

**Created**

- `api/migrations/0006_ai_usage.sql` — the ledger table and its three indexes (Task 5).
- `api/src/ai/mod.rs` — the module, `routes(image_body_limit)` and `user_routes()`.
- `api/src/ai/provider.rs` — `Usage`, `Photo`, `AiError`, `DraftFuture`, the `AiProvider` trait, `build`.
- `api/src/ai/anthropic.rs` — `AnthropicProvider`: the Messages API request and response as serde types.
- `api/src/ai/openai.rs` — `OpenAiProvider`: chat completions with a data-URL image.
- `api/src/ai/fake.rs` — `FakeProvider`: the in-process provider the tests hand to `AppState`.
- `api/src/ai/prompt.rs` — `SYSTEM`, `USER`, `schema()`, `MAX_TOKENS`.
- `api/src/ai/draft.rs` — `RawDraft`, `AiDraft`, `normalise`, the draft limits.
- `api/src/ai/ledger.rs` — `Kind`, `Reservation`, `reserve`, `settle`, `release`, `cost_micro_usd`, `taste_remaining`.
- `api/src/ai/limit.rs` — `UserLimiter`, the per-user sliding window.
- `api/src/ai/handlers.rs` — `DraftRequest`, `draft`, `MyAi`, `my_ai`.
- `api/src/bin/ai_eval.rs` — the evaluation command: accuracy, tokens and cost per draft per model.
- `api/tests/ai_draft.rs` — the endpoint: role, image limits, disabled, upstream, rate limit, the ledger row.
- `api/tests/ai_access.rs` — taste, the daily cap, the unlimited list, unverified, the race, the cost.
- `api/tests/ai_server.rs` — the `ai` object on `/server`, `/me/ai`, and the unset-provider proof.
- `api/tests/fake_provider.rs` — both real HTTP clients against in-test servers of each wire shape.
- `scripts/fake-ai/server.py` — the fake provider for the fuzz and e2e stacks.
- `ai/eval/README.md` — what a photo set looks like and how the numbers are read.

**Modified**

- `api/Cargo.toml` — the `reqwest` dependency.
- `api/src/lib.rs` — `pub mod ai`; `AppState.ai`, `AppState.ai_limiter`, `AppState::with_parts`, `AppState::ai()`; `api_routes` merges the two AI routers.
- `api/src/config.rs` — `AiProviderKind`, `AiAccess`, `Price`, `parse_price`, `AiConfig`, `ai_config`, `ai_from_env`, `Config.ai`, `Config::for_tests_with_ai`.
- `api/src/error.rs` — `AiDisabled`, `AiUpstream`, `AiAllowanceUsed`, `AiBusy`, `EmailUnverified`, their statuses, codes, reasons, and the `ErrorDetail.code` prose.
- `api/src/auth/server_info.rs` — `ServerInfo.ai` and `AiInfo`.
- `api/tests/common/mod.rs` — `App.ai`, `App::with_ai`, `App::with_ai_config`, `App::ai()`, `unverify`.
- `api/tests/registration_mode.rs` — the `/server` body assertion gains `ai`.
- `api/tests/openapi.rs` — the paths list, `ERROR_CODES` (21 rows), `RETURNS` (39 rows), `budgeted`.
- `api/tests/body_shape.rs` — the draft route in the object-body list.
- `api/src/openapi.rs` — one sentence in `info.description` about the AI answers.
- `compose.yml`, `compose.test.yml`, `.mise.toml`, `.env.example` — the fake provider service and the local `TALDRO_AI_*` block.
- `scripts/schemathesis.toml`, `scripts/fuzz.sh` — `draft` held out of the stateful phase and its guard.
- `deploy/helm/taldro/values.yaml`, `templates/configmap.yaml`, `templates/deployment.yaml`, `templates/networkpolicy.yaml`, `deploy/helm/examples/staging.yaml`, `deploy/helm/goldens/staging-no-ui.yaml`, `scripts/chart-lint.sh` — the AI settings, the `ai-api-key` secret key, the egress rule, the assertions.
- `api/.sqlx/*`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` — regenerated artefacts.
- In `~/Sync/code/k8s` (Task 14, a merge request, never `kubectl`): `clusters/main-ha/secrets/taldro-staging-secrets.yaml`, `clusters/main-ha/apps/taldro-staging/application.yaml`.

## Conventions for every task

- **Four PRs, fourteen tasks.** Each task names its branch and whether it opens the PR. Tasks sharing a branch are sequential commits on it; the last task of each group opens the PR, waits for `gh pr checks <url> --watch --fail-fast` and merges with `gh pr merge --squash`. Start each group with `git switch main && git pull && git switch -c <branch>`.
- **TDD exactly as written:** the failing test first, run it and see it fail for the stated reason, implement, run again, then the mutation, then the commit. Test code here is complete; adjust only what does not compile.
- **Every cargo command runs on the build host.** The shape is always: `git push -u origin <branch>` (or `git push`), then
  `w0-build <branch> 'cd api && cargo nextest run --test ai_draft; echo "EXIT=$?"'`
  and the expected output is quoted per step. Nothing in this plan runs `cargo` locally.
- **Gate steps**, in this order and only the ones a task needs: `cargo fmt`, `cargo clippy --all-targets -- -D warnings`, `cargo sqlx prepare` (commit `api/.sqlx/`), `mise run api:openapi && mise run ui:client && mise run app:client` (commit the three artefacts), then the tests — all on the build host.
- **Mutation lines:** apply the named change, run the named test on the build host, see red, revert. That is the check that the test tests the rule.
- Doc comments in this crate explain *why*. Keep that voice.

---

## Task 1: Configuration and the new error answers

**Files:**
- Modify: `api/src/config.rs` (the type block after `IpLimit`, `Config`, `from_lookup`, `for_tests`, and `mod tests`), `api/src/error.rs` (`AppError` variants, `status`, `code`, `details`, the `ErrorDetail.code` doc)
- Branch: `feat/ai-config-provider` (shared with Tasks 2–4; the PR opens at the end of Task 4)

**Interfaces:**
- Produces `config::AiProviderKind { Anthropic, OpenAiCompatible }` with `fn as_str(self) -> &'static str` → `"anthropic"` / `"openai-compatible"`.
- Produces `config::AiAccess { All, Taste }`, `Serialize` as `"all"` / `"taste"`, `utoipa::ToSchema`.
- Produces `config::Price(pub u64)` — pico-USD per token — and `config::parse_price(raw: &str) -> Result<Price, String>`.
- Produces `config::AiConfig` (fields listed below), `AiConfig::for_tests() -> AiConfig`, `AiConfig::is_unlimited(&self, email: &str) -> bool`.
- Produces `config::Config.ai: Option<AiConfig>`, `Config::for_tests_with_ai() -> Config`, `config::ai_from_env() -> Result<Option<AiConfig>, ConfigError>`.
- Produces `AppError::{AiDisabled, AiUpstream, AiAllowanceUsed, AiBusy, EmailUnverified}` → `503 unavailable` reason `ai_disabled`, `502 bad_gateway` reason `ai_provider`, `403 forbidden` reason `ai_allowance_used`, `503 unavailable` reason `ai_busy`, `403 forbidden` reason `email_unverified`.

- [ ] **Step 1: The failing tests**

Append to `api/src/config.rs`'s `mod tests`:

```rust
    /// The price is decimal USD per million tokens, which is how providers publish it, and is
    /// held as pico-USD per token, which is what makes the ledger's cost integer arithmetic.
    /// One token at $2 per million costs exactly 2 micro-USD, so `Price` is the price times 1e6.
    /// Mutation: multiply by 100_000 instead of 1_000_000 -> `parse_price("2")` is 200_000 and
    /// the first assertion fails.
    #[test]
    fn a_price_is_pico_usd_per_token() {
        assert_eq!(parse_price("2").unwrap(), Price(2_000_000));
        assert_eq!(parse_price("10").unwrap(), Price(10_000_000));
        assert_eq!(parse_price("2.5").unwrap(), Price(2_500_000));
        assert_eq!(parse_price("0.25").unwrap(), Price(250_000));
        assert_eq!(parse_price(" 0.000001 ").unwrap(), Price(1));
        assert!(parse_price("0.0000001").is_err(), "seven decimals is below a pico-USD a token");
        assert!(parse_price("-1").is_err());
        assert!(parse_price("").is_err());
        assert!(parse_price("2,5").is_err());
        assert!(parse_price("two").is_err());
        assert!(parse_price("2000000").is_err(), "a price that large would overflow the ledger");
    }

    /// Unset provider: no AI anywhere, and every other value is still parsed -- a deployment that
    /// sets a malformed price and no provider must be told now, not the day it sets one.
    /// Mutation: return `Ok(None)` before the values are parsed -> the second assertion fails.
    #[test]
    fn no_provider_means_no_ai_but_the_values_are_still_read() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(c.ai.is_none());
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_TASTE_ACTIONS", "nought"),
            ]))
            .is_err(),
            "a malformed value refuses to start whether or not a provider reads it"
        );
    }

    /// Anthropic's defaults are the spec's: its own endpoint, `claude-sonnet-5`, not generic.
    /// A key is required, because a Messages call without one is a 401 nobody can act on.
    /// Mutation: drop the `api_key` requirement -> the last assertion fails.
    #[test]
    fn the_anthropic_provider_defaults_to_sonnet_and_needs_a_key() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "sk-ant-test"),
        ]))
        .unwrap();
        let ai = c.ai.expect("a provider");
        assert_eq!(ai.provider, AiProviderKind::Anthropic);
        assert_eq!(ai.endpoint, ANTHROPIC_ENDPOINT);
        assert_eq!(ai.model, ANTHROPIC_MODEL);
        assert_eq!(ai.api_key.as_deref(), Some("sk-ant-test"));
        assert!(!ai.generic, "a frontier vision model is not the generic label");
        assert_eq!(ai.timeout, Duration::from_secs(25));
        assert_eq!(ai.drafts_per_min, 20);
        assert_eq!(ai.asks_per_min, 10);
        assert_eq!(ai.access, AiAccess::All);
        assert_eq!(ai.taste_actions, 25);
        assert_eq!(ai.taste_daily_cap, 500);
        assert!(ai.price_input.is_none() && ai.price_output.is_none(), "no price means no cost");
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "anthropic"),
            ]))
            .is_err(),
            "anthropic with no key would 401 on every draft"
        );
    }

    /// An OpenAI-compatible host is somebody else's: it has no default endpoint and no default
    /// model, and whatever it runs is labelled a generic model unless the operator says otherwise.
    /// Mutation: default `generic` to false for every provider -> the `assert!(ai.generic)` fails.
    #[test]
    fn an_openai_compatible_host_needs_its_endpoint_and_model_and_is_generic() {
        for missing in ["TALDRO_AI_ENDPOINT", "TALDRO_AI_MODEL"] {
            let mut pairs = vec![
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "openai-compatible"),
                ("TALDRO_AI_ENDPOINT", "http://ollama:11434/v1/chat/completions"),
                ("TALDRO_AI_MODEL", "llava"),
            ];
            pairs.retain(|(k, _)| *k != missing);
            assert!(Config::from_lookup(lookup(&pairs)).is_err(), "{missing} is required");
        }
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "openai-compatible"),
            ("TALDRO_AI_ENDPOINT", "http://ollama:11434/v1/chat/completions/"),
            ("TALDRO_AI_MODEL", "llava"),
            ("TALDRO_AI_GENERIC", "false"),
        ]))
        .unwrap();
        let ai = c.ai.expect("a provider");
        assert_eq!(ai.endpoint, "http://ollama:11434/v1/chat/completions", "no trailing slash");
        assert!(ai.api_key.is_none(), "a local model takes no key");
        assert!(!ai.generic, "the operator said otherwise, and the operator wins");
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "openai-compatible"),
            ("TALDRO_AI_ENDPOINT", "http://ollama:11434/v1/chat/completions"),
            ("TALDRO_AI_MODEL", "llava"),
        ]))
        .unwrap();
        assert!(c.ai.expect("a provider").generic);
    }

    /// The timeout has to fire before the request timeout does, or a hung provider is a 408 with
    /// no reason and no ledger row instead of the 502 the spec asks for.
    /// Mutation: drop the upper bound -> `30s` parses and the last assertion fails.
    #[test]
    fn the_provider_timeout_stays_below_the_request_timeout() {
        let ok = |v: &str| {
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "anthropic"),
                ("TALDRO_AI_API_KEY", "k"),
                ("TALDRO_AI_TIMEOUT", v),
            ]))
        };
        assert_eq!(ok("29s").unwrap().ai.unwrap().timeout, Duration::from_secs(29));
        assert!(ok("0s").is_err());
        assert!(ok("1h").is_err());
        assert!(ok("30s").is_err(), "equal to REQUEST_TIMEOUT is a 408, not a 502");
    }

    /// The money settings. Half a price list would put a cost in the ledger that is wrong by the
    /// half nobody configured, which is worse than no cost at all.
    /// Mutation: allow one price alone -> the two `is_err` assertions fail.
    #[test]
    fn the_money_settings_are_read_whole() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "k"),
            ("TALDRO_AI_ACCESS", "taste"),
            ("TALDRO_AI_TASTE_ACTIONS", "12"),
            ("TALDRO_AI_TASTE_DAILY_CAP", "300"),
            ("TALDRO_AI_PRICE_INPUT_PER_MTOK", "2"),
            ("TALDRO_AI_PRICE_OUTPUT_PER_MTOK", "10"),
            ("TALDRO_AI_UNLIMITED_EMAILS", "Owner@Example.com, second@example.com ,"),
        ]))
        .unwrap();
        let ai = c.ai.expect("a provider");
        assert_eq!(ai.access, AiAccess::Taste);
        assert_eq!(ai.taste_actions, 12);
        assert_eq!(ai.taste_daily_cap, 300);
        assert_eq!(ai.price_input, Some(Price(2_000_000)));
        assert_eq!(ai.price_output, Some(Price(10_000_000)));
        assert!(ai.is_unlimited("OWNER@example.com"), "the list is compared lowercased");
        assert!(ai.is_unlimited("second@example.com"));
        assert!(!ai.is_unlimited("third@example.com"));
        let half = |k: &'static str| {
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "anthropic"),
                ("TALDRO_AI_API_KEY", "k"),
                (k, "2"),
            ]))
        };
        assert!(half("TALDRO_AI_PRICE_INPUT_PER_MTOK").is_err());
        assert!(half("TALDRO_AI_PRICE_OUTPUT_PER_MTOK").is_err());
    }

    /// Every value that has a shape is refused by name when it does not have it. The message
    /// names the variable, because a pod that will not start says only what this error says.
    /// Mutation: drop the `count == 0` guard on `TALDRO_AI_DRAFTS_PER_MIN` -> `"0"` parses and
    /// `assert!(bad("TALDRO_AI_DRAFTS_PER_MIN", "0"))` fails.
    #[test]
    fn malformed_ai_values_are_named() {
        let bad = |key: &'static str, value: &'static str| {
            let err = Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "anthropic"),
                ("TALDRO_AI_API_KEY", "k"),
                (key, value),
            ]))
            .expect_err(&format!("{key}={value} must be refused"));
            format!("{err}").contains(key)
        };
        assert!(bad("TALDRO_AI_PROVIDER", "openai"));
        assert!(bad("TALDRO_AI_ENDPOINT", "ollama:11434"));
        assert!(bad("TALDRO_AI_TIMEOUT", "soon"));
        assert!(bad("TALDRO_AI_GENERIC", "sometimes"));
        assert!(bad("TALDRO_AI_DRAFTS_PER_MIN", "0"));
        assert!(bad("TALDRO_AI_ASKS_PER_MIN", "0"));
        assert!(bad("TALDRO_AI_ACCESS", "free"));
        assert!(bad("TALDRO_AI_TASTE_ACTIONS", "0"));
        assert!(bad("TALDRO_AI_TASTE_DAILY_CAP", "0"));
        assert!(bad("TALDRO_AI_UNLIMITED_EMAILS", "owner@localhost"));
    }
```

Add to the same `mod tests` a check on the error answers, in `api/src/error.rs`'s `mod tests` — append:

```rust
    /// The five AI answers, each with the status and the reason the design names. A client
    /// branches on `code` and then on `details.reason`, so both halves are asserted.
    /// Mutation: map `AiBusy` to `AiAllowanceUsed`'s status -> the `ai_busy` row fails.
    #[test]
    fn the_ai_failures_carry_their_status_and_their_reason() {
        for (error, status, code, reason) in [
            (AppError::AiDisabled, StatusCode::SERVICE_UNAVAILABLE, "unavailable", "ai_disabled"),
            (AppError::AiUpstream, StatusCode::BAD_GATEWAY, "bad_gateway", "ai_provider"),
            (AppError::AiAllowanceUsed, StatusCode::FORBIDDEN, "forbidden", "ai_allowance_used"),
            (AppError::AiBusy, StatusCode::SERVICE_UNAVAILABLE, "unavailable", "ai_busy"),
            (AppError::EmailUnverified, StatusCode::FORBIDDEN, "forbidden", "email_unverified"),
        ] {
            assert_eq!(error.status(), status, "{code}");
            assert_eq!(error.code(), code, "{reason}");
            assert_eq!(error.details()["reason"], reason);
        }
    }
```

`details` is private; make it `pub(crate) fn details(&self) -> Value` in the same edit (it is already only called from this module and its tests).

- [ ] **Step 2: Run them, see them fail**

Run: `git push -u origin feat/ai-config-provider` then
`w0-build feat/ai-config-provider 'cd api && cargo nextest run --lib config:: error::tests; echo "EXIT=$?"'`
Expected: the build fails to compile — `cannot find type 'Price' in this scope`, `no variant named 'AiDisabled' found for enum 'AppError'`, `no field 'ai' on type 'Config'`. `EXIT=101`.

- [ ] **Step 3: Implement the configuration**

In `api/src/config.rs`, after the `IpLimit` block, add:

```rust
/// Which provider the API talks to. Never serialised: a client learns from `GET /server` whether
/// AI exists and from `ai.generic` whether it is a generic model, and nothing anywhere tells it
/// which vendor -- that is the operator's business and the privacy copy's sentence.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AiProviderKind {
    Anthropic,
    OpenAiCompatible,
}

impl AiProviderKind {
    /// What every `ai_usage` row records, so a ledger read months later says what produced the
    /// numbers even after the environment has moved on.
    pub fn as_str(self) -> &'static str {
        match self {
            AiProviderKind::Anthropic => "anthropic",
            AiProviderKind::OpenAiCompatible => "openai-compatible",
        }
    }
}

/// Who on this instance may use AI. `All` is the self-hosted case -- the instance is somebody's
/// own, and their own key pays for it. `Taste` is the hosted case until plan keys exist: each
/// verified account gets a fixed number of AI actions for its lifetime, and the instance has a
/// daily ceiling so one busy day cannot spend a month of budget.
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum AiAccess {
    All,
    Taste,
}

/// A provider price, in pico-USD per token.
///
/// Providers publish prices as decimal US dollars per million tokens, and one token at `P` USD
/// per million costs exactly `P` MICRO-USD -- so a price with up to six decimal places is an
/// exact whole number of pico-USD per token. Holding it that way makes the ledger's cost a
/// multiplication and one rounded division of integers, which two people reading the same row a
/// year apart can reproduce; a float would give them each a slightly different answer.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Price(pub u64);

/// Decimal places accepted in a price. Six is one pico-USD per token, which is far below any
/// published figure and is where the integer representation stops being exact.
pub const PRICE_DECIMALS: usize = 6;

/// The largest USD-per-million-tokens figure accepted. Anything above it is a typo, and
/// accepting it would let one draft overflow the ledger's `bigint` cost.
pub const MAX_PRICE_PER_MTOK: u64 = 1_000_000;

/// Anthropic's Messages endpoint, the default when the provider is `anthropic`.
pub const ANTHROPIC_ENDPOINT: &str = "https://api.anthropic.com/v1/messages";

/// The vision model the design names, and the default for `anthropic`.
pub const ANTHROPIC_MODEL: &str = "claude-sonnet-5";

/// `<integer>[.<up to six digits>]` US dollars per million tokens, as `Price`.
pub fn parse_price(raw: &str) -> Result<Price, String> {
    let raw = raw.trim();
    let (whole, fraction) = raw.split_once('.').unwrap_or((raw, ""));
    let digits = |s: &str| s.bytes().all(|b| b.is_ascii_digit());
    if whole.is_empty() || !digits(whole) || !digits(fraction) {
        return Err(format!("expected US dollars per million tokens, got {raw:?}"));
    }
    if fraction.len() > PRICE_DECIMALS {
        return Err(format!("at most {PRICE_DECIMALS} decimal places, got {raw:?}"));
    }
    let whole: u64 = whole
        .parse()
        .map_err(|_| format!("{raw:?} is too large to be a price"))?;
    if whole > MAX_PRICE_PER_MTOK {
        return Err(format!("must be at most {MAX_PRICE_PER_MTOK}"));
    }
    let mut padded = fraction.to_owned();
    while padded.len() < PRICE_DECIMALS {
        padded.push('0');
    }
    let fraction: u64 = padded.parse().expect("six ascii digits");
    Ok(Price(whole * 1_000_000 + fraction))
}

/// Everything about AI. Present exactly when `TALDRO_AI_PROVIDER` is set, which is what "no AI"
/// means: `GET /server` reports `ai.drafts false`, the draft route answers 503 `ai_disabled`, and
/// not one `ai_usage` row is ever written.
#[derive(Clone, Debug)]
pub struct AiConfig {
    pub provider: AiProviderKind,
    /// The FULL URL of the completion endpoint, no trailing slash: Anthropic's messages endpoint,
    /// or for `openai-compatible` the chat-completions URL of the host (Ollama's is
    /// `http://host:11434/v1/chat/completions`). A full URL rather than a base, because the two
    /// providers carry their path differently and deriving one is how a deployment ends up
    /// posting to `/v1/v1/chat/completions` and reading a 404 as "the model is down".
    pub endpoint: String,
    pub api_key: Option<String>,
    pub model: String,
    /// Per provider call. Bounded strictly below [`REQUEST_TIMEOUT`]: at or above it the outer
    /// timeout layer fires first, and a hung provider becomes a 408 with no reason and -- worse --
    /// no settled ledger row, because the handler was dropped.
    pub timeout: Duration,
    pub generic: bool,
    pub drafts_per_min: u32,
    /// Read and held, not used: `ask` is not in this slice. Parsed anyway, because the spec's
    /// table has it and a deployment that sets it must not be refused later.
    pub asks_per_min: u32,
    pub access: AiAccess,
    pub taste_actions: u32,
    pub taste_daily_cap: u32,
    /// Lowercased addresses exempt from the allowance and from the daily cap, until plan keys
    /// exist. Their rows carry `taste = false`, so an exempt account never eats the cap the
    /// paying-to-be users share.
    pub unlimited_emails: Vec<String>,
    pub price_input: Option<Price>,
    pub price_output: Option<Price>,
}

impl AiConfig {
    pub fn is_unlimited(&self, email: &str) -> bool {
        let email = email.trim().to_lowercase();
        self.unlimited_emails.iter().any(|e| *e == email)
    }

    /// AI as the tests run it. The endpoint is one nothing dials: every test that uses this hands
    /// the state a `FakeProvider` (`App::with_ai`), and the tests that speak HTTP build their own
    /// provider against a server they started themselves.
    pub fn for_tests() -> AiConfig {
        AiConfig {
            provider: AiProviderKind::OpenAiCompatible,
            endpoint: "http://ai.invalid/v1/chat/completions".to_owned(),
            api_key: None,
            model: "fake-vision".to_owned(),
            timeout: Duration::from_secs(25),
            generic: true,
            drafts_per_min: 20,
            asks_per_min: 10,
            access: AiAccess::All,
            taste_actions: 25,
            taste_daily_cap: 500,
            unlimited_emails: Vec::new(),
            price_input: None,
            price_output: None,
        }
    }
}
```

Add the parser beside `mail_config`:

```rust
/// The `TALDRO_AI_*` block. Every value is parsed whether or not a provider is set -- the same
/// rule the mail block follows, and for the same reason: a malformed value nobody reads today is
/// read the day somebody sets a provider, and by then the person who mistyped it has gone.
fn ai_config(get: &impl Fn(&str) -> Option<String>) -> Result<Option<AiConfig>, ConfigError> {
    let non_empty = |key: &str| {
        get(key)
            .map(|v| v.trim().to_owned())
            .filter(|v| !v.is_empty())
    };
    let positive = |key: &'static str, default: u32| -> Result<u32, ConfigError> {
        let n: u32 = parse(get, key, default)?;
        if n == 0 {
            return Err(ConfigError::Invalid(key, "must be at least 1".to_owned()));
        }
        Ok(n)
    };

    let timeout = {
        let raw = get("TALDRO_AI_TIMEOUT").unwrap_or_else(|| "25s".to_owned());
        let d = parse_duration(&raw).map_err(|e| ConfigError::Invalid("TALDRO_AI_TIMEOUT", e))?;
        if d.is_zero() || d >= REQUEST_TIMEOUT {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_TIMEOUT",
                format!(
                    "must be at least 1s and under the {} s request timeout",
                    REQUEST_TIMEOUT.as_secs()
                ),
            ));
        }
        d
    };
    let drafts_per_min = positive("TALDRO_AI_DRAFTS_PER_MIN", 20)?;
    let asks_per_min = positive("TALDRO_AI_ASKS_PER_MIN", 10)?;
    let taste_actions = positive("TALDRO_AI_TASTE_ACTIONS", 25)?;
    let taste_daily_cap = positive("TALDRO_AI_TASTE_DAILY_CAP", 500)?;
    let access = match get("TALDRO_AI_ACCESS").as_deref().map(str::trim) {
        None | Some("all") => AiAccess::All,
        Some("taste") => AiAccess::Taste,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_ACCESS",
                format!("expected all or taste, got {other}"),
            ));
        }
    };
    let mut unlimited_emails = Vec::new();
    for entry in non_empty("TALDRO_AI_UNLIMITED_EMAILS")
        .unwrap_or_default()
        .split(',')
        .map(str::trim)
        .filter(|e| !e.is_empty())
    {
        let normalized = crate::validate::normalize_email(entry)
            .map_err(|e| ConfigError::Invalid("TALDRO_AI_UNLIMITED_EMAILS", format!("{entry:?}: {e}")))?;
        unlimited_emails.push(normalized);
    }
    let price = |key: &'static str| -> Result<Option<Price>, ConfigError> {
        match non_empty(key) {
            None => Ok(None),
            Some(raw) => parse_price(&raw)
                .map(Some)
                .map_err(|e| ConfigError::Invalid(key, e)),
        }
    };
    let price_input = price("TALDRO_AI_PRICE_INPUT_PER_MTOK")?;
    let price_output = price("TALDRO_AI_PRICE_OUTPUT_PER_MTOK")?;
    // Half a price list is worse than none: the ledger would carry a cost wrong by exactly the
    // half nobody configured, and nothing downstream could tell it from a real one.
    if price_input.is_some() != price_output.is_some() {
        return Err(ConfigError::Invalid(
            "TALDRO_AI_PRICE_INPUT_PER_MTOK",
            "TALDRO_AI_PRICE_INPUT_PER_MTOK and TALDRO_AI_PRICE_OUTPUT_PER_MTOK must be set together"
                .to_owned(),
        ));
    }
    let endpoint = match non_empty("TALDRO_AI_ENDPOINT") {
        None => None,
        Some(v) if v.starts_with("http://") || v.starts_with("https://") => {
            Some(v.trim_end_matches('/').to_owned())
        }
        Some(v) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_ENDPOINT",
                format!("expected an http(s) URL of the completion endpoint, got {v}"),
            ));
        }
    };
    let generic_set: Option<bool> = match non_empty("TALDRO_AI_GENERIC") {
        None => None,
        Some(raw) => Some(
            raw.parse()
                .map_err(|_| ConfigError::Invalid("TALDRO_AI_GENERIC", format!("expected true or false, got {raw}")))?,
        ),
    };

    let provider = match get("TALDRO_AI_PROVIDER").as_deref().map(str::trim) {
        None | Some("") => return Ok(None),
        Some("anthropic") => AiProviderKind::Anthropic,
        Some("openai-compatible") => AiProviderKind::OpenAiCompatible,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_PROVIDER",
                format!("expected anthropic or openai-compatible, got {other}"),
            ));
        }
    };
    let api_key = non_empty("TALDRO_AI_API_KEY");
    let (endpoint, model) = match provider {
        AiProviderKind::Anthropic => {
            // A Messages call with no key is a 401 on every draft, discovered by the first person
            // who takes a photo rather than by the pod that will not start.
            if api_key.is_none() {
                return Err(ConfigError::Missing("TALDRO_AI_API_KEY"));
            }
            (
                endpoint.unwrap_or_else(|| ANTHROPIC_ENDPOINT.to_owned()),
                non_empty("TALDRO_AI_MODEL").unwrap_or_else(|| ANTHROPIC_MODEL.to_owned()),
            )
        }
        AiProviderKind::OpenAiCompatible => (
            endpoint.ok_or(ConfigError::Missing("TALDRO_AI_ENDPOINT"))?,
            non_empty("TALDRO_AI_MODEL").ok_or(ConfigError::Missing("TALDRO_AI_MODEL"))?,
        ),
    };
    Ok(Some(AiConfig {
        provider,
        endpoint,
        api_key,
        model,
        timeout,
        // A frontier vision model is not what the apps label "generic"; anything else is, unless
        // the operator says otherwise, because only they know what their endpoint runs.
        generic: generic_set.unwrap_or(provider != AiProviderKind::Anthropic),
        drafts_per_min,
        asks_per_min,
        access,
        taste_actions,
        taste_daily_cap,
        unlimited_emails,
        price_input,
        price_output,
    }))
}

/// The AI block alone, read from the process environment: what `api/src/bin/ai_eval.rs` boots
/// from, which has no database and needs no `DATABASE_URL` to measure a model.
pub fn ai_from_env() -> Result<Option<AiConfig>, ConfigError> {
    ai_config(&|key| std::env::var(key).ok())
}
```

In `Config`, add the field with its doc:

```rust
    /// `Some` exactly when `TALDRO_AI_PROVIDER` is set. See [`AiConfig`].
    pub ai: Option<AiConfig>,
```

In `from_lookup`, add `let ai = ai_config(&get)?;` beside `let mail = ...` and `ai,` to the struct literal. In `for_tests`, add `// No provider: `App::new` is a server with AI switched off, which is what most of the\n            // suite is about. `Config::for_tests_with_ai` is the other half.\n            ai: None,`. After `for_tests_with_mail`, add:

```rust
    /// `for_tests` with AI on. See [`AiConfig::for_tests`] for what "on" means here.
    pub fn for_tests_with_ai() -> Config {
        Config {
            ai: Some(AiConfig::for_tests()),
            ..Config::for_tests()
        }
    }
```

- [ ] **Step 4: Implement the error answers**

In `api/src/error.rs`, add to `AppError` after `EmailDisabled`:

```rust
    /// `TALDRO_AI_PROVIDER` is unset, so nothing that calls a provider can be done here. A 503
    /// `unavailable` with a reason rather than a code of its own, exactly as `EmailDisabled` is:
    /// `GET /server` is where a client learns this before it offers the action at all.
    #[error("AI is not configured on this server")]
    AiDisabled,
    /// The provider answered with something that is not a draft, or did not answer in time. The
    /// message is logged with the request id; nothing of it reaches the caller, because it is a
    /// third party's prose about a request the caller never made.
    #[error("the AI provider did not answer with a draft")]
    AiUpstream,
    /// A `taste` instance, and this account has spent every AI action it will ever have.
    #[error("this account has used its free AI actions")]
    AiAllowanceUsed,
    /// A `taste` instance at its daily ceiling: not this account's fault and not permanent, which
    /// is exactly what 503 already means.
    #[error("the server's AI budget for today is used up")]
    AiBusy,
    /// A `taste` instance and an address nobody has confirmed. Verification is what stops one
    /// person collecting allowances by the dozen.
    #[error("confirm your email address to use AI")]
    EmailUnverified,
```

Extend the three matches:

- `status`: `Forbidden | RegistrationClosed | TokenReadOnly | SessionRequired | AiAllowanceUsed | EmailUnverified => StatusCode::FORBIDDEN`; `Unavailable | EmailDisabled | AiDisabled | AiBusy => StatusCode::SERVICE_UNAVAILABLE`; and a new arm `AiUpstream => StatusCode::BAD_GATEWAY`.
- `code`: the same groupings, plus `AiUpstream => "bad_gateway"`.
- `details`: `AppError::AiDisabled => json!({ "reason": "ai_disabled" })`, `AppError::AiUpstream => json!({ "reason": "ai_provider" })`, `AppError::AiAllowanceUsed => json!({ "reason": "ai_allowance_used" })`, `AppError::AiBusy => json!({ "reason": "ai_busy" })`, `AppError::EmailUnverified => json!({ "reason": "email_unverified" })`.

Make `details` `pub(crate)`. In the `ErrorDetail.code` doc comment, add `bad_gateway` to the code list and extend the `details` doc: "…a `forbidden` (`registration_closed`, `token_read_only`, `session_required`, `ai_allowance_used`, `email_unverified`), … an `unavailable` (`email_disabled`, `ai_disabled`, `ai_busy`) and a `bad_gateway` (`ai_provider`)".

- [ ] **Step 5: Run them, see them pass**

Run: `git push` then
`w0-build feat/ai-config-provider 'cd api && cargo nextest run --lib config:: error::tests; echo "EXIT=$?"'`
Expected: all config and error unit tests pass, `EXIT=0`.

- [ ] **Step 6: The mutations**

Apply each, push, run the named test, see red, revert:
1. In `parse_price`, `whole * 100_000` instead of `whole * 1_000_000` → `a_price_is_pico_usd_per_token` fails on `assert_eq!(parse_price("2").unwrap(), Price(2_000_000))`.
2. In `ai_config`, drop `if d.is_zero() || d >= REQUEST_TIMEOUT` → `the_provider_timeout_stays_below_the_request_timeout` fails on `assert!(ok("30s").is_err(), "equal to REQUEST_TIMEOUT is a 408, not a 502")`.
3. In `ai_config`, drop the `price_input.is_some() != price_output.is_some()` guard → `the_money_settings_are_read_whole` fails on `assert!(half("TALDRO_AI_PRICE_INPUT_PER_MTOK").is_err())`.
4. In `ai_config`, `generic: generic_set.unwrap_or(false)` → `an_openai_compatible_host_needs_its_endpoint_and_model_and_is_generic` fails on `assert!(c.ai.expect("a provider").generic)`.
5. In `error.rs`, `AiBusy => StatusCode::FORBIDDEN` → `the_ai_failures_carry_their_status_and_their_reason` fails on `assert_eq!(error.status(), status, "{code}")` for the `ai_busy` row.

- [ ] **Step 7: Gate and commit**

Run: `w0-build feat/ai-config-provider 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add api/src/config.rs api/src/error.rs
git commit -m "feat(api): AI configuration and the five AI failure answers"
```

---

## Task 2: The prompt, the draft shape and the normaliser

**Files:**
- Create: `api/src/ai/mod.rs`, `api/src/ai/prompt.rs`, `api/src/ai/draft.rs`
- Modify: `api/src/lib.rs` (`pub mod ai;`)
- Branch: `feat/ai-config-provider` (continues Task 1)

**Interfaces:**
- Produces `ai::prompt::SYSTEM: &str`, `ai::prompt::USER: &str`, `ai::prompt::schema() -> serde_json::Value`, `ai::prompt::MAX_TOKENS: u32 = 1024`.
- Produces `ai::draft::RawDraft` (`Deserialize`), `ai::draft::AiDraft` (`Serialize`, `ToSchema`), `ai::draft::normalise(raw: RawDraft, model: &str, generic: bool) -> Result<AiDraft, String>`, `MAX_DRAFT_PROPERTIES = 5`, `MAX_DRAFT_TAGS = 3`.
- Consumes `crate::items::queries::{NAME_MAX, DESCRIPTION_MAX, PROPERTY_KEY_MAX, PROPERTY_VALUE_MAX}`, `crate::items::tags::TAG_MAX`, `crate::validate::{has_nul, has_control}`.

- [ ] **Step 1: The failing tests**

Create `api/src/ai/draft.rs` containing only its `mod tests` for now (the implementation follows in Step 3), or write the whole file and let it fail to compile — either way these are the tests:

```rust
#[cfg(test)]
mod tests {
    use super::*;

    fn raw(json: &str) -> RawDraft {
        serde_json::from_str(json).expect("the fixture parses")
    }

    /// The owner's ruling: at most five properties, and six in means five out. A draft with one
    /// property too many is still a good name, a good description and five good properties, and
    /// throwing all of that away would spend an AI action on nothing and make the person type the
    /// item from scratch. Which five is decided by key order rather than by cleverness, because
    /// no rule here can know which of six a person wanted.
    /// Mutation: raise MAX_DRAFT_PROPERTIES to 6 -> the length assertion fails.
    #[test]
    fn six_properties_in_are_the_five_first_by_key_out() {
        let d = normalise(
            raw(r#"{"name":"Drill","properties":{"Weight":"1.2 kg","brand":"Bosch","colour":"blue",
                    "material":"plastic","size":"18V","model":"GSB 18"}}"#),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.properties.len(), MAX_DRAFT_PROPERTIES);
        assert_eq!(
            d.properties.keys().cloned().collect::<Vec<_>>(),
            ["brand", "colour", "material", "model", "size"],
            "the five first by key, with `weight` -- lowercased -- the sixth and dropped"
        );
    }

    /// Keys are lowercased and trimmed, and a property the item rules would refuse is dropped
    /// rather than carried into a form that cannot be saved.
    /// Mutation: drop `.to_lowercase()` on the key -> the `brand` assertion fails.
    #[test]
    fn property_keys_are_lowercased_and_the_unsavable_ones_dropped() {
        let long_key = "k".repeat(crate::items::queries::PROPERTY_KEY_MAX + 1);
        let long_value = "v".repeat(crate::items::queries::PROPERTY_VALUE_MAX + 1);
        let d = normalise(
            raw(&format!(
                r#"{{"name":"Drill","properties":{{" Brand ":" Bosch ","":"x","{long_key}":"y",
                    "weight":"{long_value}","ok\u{{009b}}":"z"}}}}"#
            )),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.properties.get("brand").map(String::as_str), Some("Bosch"));
        assert!(!d.properties.contains_key(""), "an empty key is not a property");
        assert_eq!(d.properties.len(), 1, "every other entry breaks an item rule: {:?}", d.properties);
    }

    /// Tags: lowercased, deduplicated, at most three -- the spec's number.
    /// Mutation: raise MAX_DRAFT_TAGS to 4 -> the length assertion fails.
    #[test]
    fn tags_are_lowercased_deduplicated_and_capped_at_three() {
        let d = normalise(
            raw(r#"{"name":"Drill","tags":["Tool","tool"," power ","cordless","blue"]}"#),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.tags, ["tool", "power", "cordless"]);
        assert_eq!(d.tags.len(), MAX_DRAFT_TAGS);
    }

    /// A name is the one field a draft cannot be without: the form has nothing to show and the
    /// person has nothing to correct, so this is the provider having failed, not a thin draft.
    /// Mutation: return `Ok` with an empty name -> the `is_err` assertion fails.
    #[test]
    fn a_draft_without_a_name_is_not_a_draft() {
        assert!(normalise(raw(r#"{"name":"   "}"#), "m", false).is_err());
        assert!(normalise(raw(r#"{"name":"\u{0000}"}"#), "m", false).is_err());
        assert!(normalise(raw(r#"{"name":"Drill"}"#), "m", false).is_ok());
    }

    /// Everything from a provider is untrusted text. The item rules refuse NUL anywhere and
    /// control characters in short text, so a draft carrying either would be a form that answers
    /// 422 the moment it is saved.
    /// Mutation: drop the control-character strip from `short` -> the name assertion fails.
    #[test]
    fn control_characters_are_stripped_and_long_text_is_cut_to_the_item_limits() {
        let d = normalise(
            raw("{\"name\":\"Dr\u{009b}ill\",\"description\":\"line\\u0000one\"}"),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.name, "Drill");
        assert_eq!(d.description, "lineone");
        let long = "n".repeat(crate::items::queries::NAME_MAX + 50);
        let d = normalise(raw(&format!(r#"{{"name":"{long}"}}"#)), "m", false).expect("a draft");
        assert_eq!(d.name.chars().count(), crate::items::queries::NAME_MAX);
    }

    /// A serial or barcode of nothing is not a serial, and a confidence outside 0..=1 is a number
    /// no client can draw. `from_image` names only fields this API has.
    /// Mutation: drop the `clamp` -> the confidence assertion fails.
    #[test]
    fn empty_identifiers_vanish_and_confidence_is_a_fraction() {
        let d = normalise(
            raw(r#"{"name":"Drill","serial":"  ","barcode":" 4006381333931 ","confidence":7.5,
                   "from_image":["name","name","location","barcode"]}"#),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.serial, None);
        assert_eq!(d.barcode.as_deref(), Some("4006381333931"));
        assert_eq!(d.confidence, 1.0);
        assert_eq!(d.from_image, ["name", "barcode"], "`location` is not a field of this API");
    }

    /// The model and the generic flag come from the server, never from the provider's own words:
    /// a client's "generic model" label must say what the operator configured.
    /// Mutation: read `model` out of `RawDraft` instead -> the assertion fails.
    #[test]
    fn the_model_and_the_generic_label_come_from_the_server() {
        let d = normalise(raw(r#"{"name":"Drill"}"#), "claude-sonnet-5", true).expect("a draft");
        assert_eq!(d.model, "claude-sonnet-5");
        assert!(d.generic);
    }
}
```

And in `api/src/ai/prompt.rs`:

```rust
#[cfg(test)]
mod tests {
    use super::*;

    /// Three rules the prompt must state, because they are the three the model gets wrong and
    /// they are the three a person cannot check from a photo they did not take.
    /// Mutation: delete the serial sentence from SYSTEM -> the first assertion fails.
    #[test]
    fn the_prompt_states_the_rules_a_draft_is_judged_by() {
        let system = SYSTEM.to_lowercase();
        assert!(
            system.contains("only if it is visible in the image"),
            "the prompt must forbid inventing a serial or a barcode"
        );
        assert!(
            system.contains("never guess where the item is kept"),
            "a location is the one thing the photo cannot know and the person already knows"
        );
        assert!(system.contains("lowercase"), "property keys are normalised to lowercase");
        assert!(system.contains("at most five"), "the owner's ruling is in the prompt, not only in the code");
        assert!(!system.contains("{"), "the prompt is a constant, not a template with holes");
    }

    /// The schema is what both providers constrain their output with, and structured output
    /// refuses a schema with anything but `additionalProperties: false` on every object.
    /// Mutation: drop the `additionalProperties` line -> the assertion fails.
    #[test]
    fn the_schema_is_one_a_provider_will_accept() {
        let s = schema();
        assert_eq!(s["type"], "object");
        assert_eq!(s["additionalProperties"], false);
        assert_eq!(s["required"], serde_json::json!(["name"]));
        for field in ["name", "description", "properties", "tags", "serial", "barcode", "confidence", "from_image"] {
            assert!(s["properties"][field].is_object(), "{field} is missing from the schema");
        }
        assert_eq!(s["properties"]["properties"]["additionalProperties"]["type"], "string");
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build feat/ai-config-provider 'cd api && cargo nextest run --lib ai::; echo "EXIT=$?"'`
Expected: compilation fails — `failed to resolve: use of undeclared crate or module 'ai'` until `pub mod ai;` is added, then `cannot find function 'normalise' in this scope`. `EXIT=101`.

- [ ] **Step 3: Implement**

`api/src/lib.rs`: add `pub mod ai;` as the first module declaration (alphabetically before `auth`).

Create `api/src/ai/mod.rs`:

```rust
//! Autofill from photo: the provider switch, the prompt, the draft, and the ledger every provider
//! call is written into.

pub mod draft;
pub mod prompt;
```

(Its `routes` function and the rest of the modules arrive in Tasks 3, 6 and 8.)

Create `api/src/ai/prompt.rs`:

```rust
//! The one prompt this slice has. A constant, not a template: nothing about the caller, their
//! inventory or their other items reaches the provider, so what leaves this server is one photo
//! and these words -- which is exactly the sentence the clients' privacy copy makes.

/// The upper bound on a draft's output tokens. A draft is a name, a sentence and five short
/// properties; 1024 leaves several times that and keeps a runaway response from becoming a bill.
pub const MAX_TOKENS: u32 = 1024;

pub const SYSTEM: &str = "\
You catalogue household and workshop items from a single photograph for a home inventory.
Answer with the JSON object the schema describes and nothing else.

Rules:
- name: what a person would call this thing, two to four words, no marketing copy.
- description: one sentence about what it is and its condition. Leave it empty if the photo says nothing worth a sentence.
- properties: at most five, and only facts the photo shows or the object plainly is. Keys are lowercase single words such as brand, colour, material, model, size. No key about where the item is kept.
- tags: at most three lowercase words a person would search for.
- serial, barcode: copy the characters only if it is visible in the image. Never guess, never infer from the model name, never complete a partly hidden one. Leave them out when you cannot read them.
- Never guess where the item is kept: no room, no shelf, no box, no location of any kind, in any field.
- confidence: 0 to 1, how sure you are of the name.
- from_image: the field names whose value you read off the photo rather than inferred.
- If the photo shows several things, describe the one in the foreground.
";

/// The user turn. Separate from the system turn because both providers put them in different
/// places, and because a provider that ignores a system turn still gets the instruction.
pub const USER: &str = "Draft the inventory item in this photograph.";

/// The JSON schema both providers constrain the answer with: Anthropic through
/// `output_config.format`, an OpenAI-compatible host through `response_format` and this text.
///
/// `additionalProperties: false` on every object and no numeric or string constraints anywhere:
/// that is the subset structured output accepts, and a schema outside it is a 400 at the provider
/// rather than a tighter draft.
pub fn schema() -> serde_json::Value {
    serde_json::json!({
        "type": "object",
        "additionalProperties": false,
        "required": ["name"],
        "properties": {
            "name": { "type": "string" },
            "description": { "type": "string" },
            "properties": { "type": "object", "additionalProperties": { "type": "string" } },
            "tags": { "type": "array", "items": { "type": "string" } },
            "serial": { "type": "string" },
            "barcode": { "type": "string" },
            "confidence": { "type": "number" },
            "from_image": { "type": "array", "items": { "type": "string" } }
        }
    })
}
```

Create `api/src/ai/draft.rs`:

```rust
//! What a provider is asked for, what a client receives, and the one function between them.
//!
//! Everything a provider returns is untrusted text from a third party. `normalise` is where that
//! text becomes something the item form can hold: the owner's rulings about a draft live here and
//! nowhere else, and so does every rule that keeps a drafted field from being one the item
//! endpoints would answer 422 to.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

use crate::items::queries::{DESCRIPTION_MAX, NAME_MAX, PROPERTY_KEY_MAX, PROPERTY_VALUE_MAX};
use crate::items::tags::TAG_MAX;

/// Owner ruling, 2026-09-18: at most five properties on a draft. The item endpoints take a
/// hundred; a draft is a form somebody is about to read, and five is what fits on a phone before
/// anyone scrolls.
pub const MAX_DRAFT_PROPERTIES: usize = 5;

/// The spec's number.
pub const MAX_DRAFT_TAGS: usize = 3;

/// The field names a draft may claim to have read off the photo. `location` is deliberately not
/// among them: nothing in this API drafts one.
pub const DRAFTABLE_FIELDS: [&str; 6] = [
    "name",
    "description",
    "properties",
    "tags",
    "serial",
    "barcode",
];

/// Exactly what a provider is asked to produce. Every field but `name` defaults, because a
/// provider that omits one has drafted a thinner item, not a failure.
#[derive(Debug, Default, Deserialize)]
pub struct RawDraft {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub properties: BTreeMap<String, String>,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub serial: Option<String>,
    #[serde(default)]
    pub barcode: Option<String>,
    #[serde(default)]
    pub confidence: f64,
    #[serde(default)]
    pub from_image: Vec<String>,
}

/// The draft a client fills its form from. `model` and `generic` are the server's own answer, not
/// the provider's: a "generic model" label has to say what the operator configured.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AiDraft {
    /// What to call the item. Never empty: a draft without one is refused upstream of here.
    pub name: String,
    pub description: String,
    /// At most five, keys lowercase.
    pub properties: BTreeMap<String, String>,
    /// At most three, lowercase.
    pub tags: Vec<String>,
    /// Only when the characters are visible in the photo.
    pub serial: Option<String>,
    /// Only when the characters are visible in the photo.
    pub barcode: Option<String>,
    /// 0 to 1, the provider's own confidence in the name.
    pub confidence: f64,
    /// The field names read off the photo rather than inferred; a client marks these "drafted".
    pub from_image: Vec<String>,
    /// The model id this came from, as configured.
    pub model: String,
    /// True when the apps should show the "generic model" label.
    pub generic: bool,
}

/// Trims, strips what the item rules refuse, and cuts to `max` characters.
///
/// NUL is refused by every `text` column and by `jsonb` with a different SQLSTATE; control
/// characters are refused in short text by spec section 10. A provider that emits either has not
/// failed -- it has emitted text a person would not notice and the save would.
fn short(value: &str, max: usize) -> String {
    let cleaned: String = value
        .chars()
        .filter(|c| *c != '\u{0}' && !c.is_control())
        .collect();
    cleaned.trim().chars().take(max).collect()
}

/// As [`short`], keeping every control character but NUL: a description is as likely to be a
/// pasted paragraph as an item's is, and the item rules treat it the same way.
fn long(value: &str, max: usize) -> String {
    let cleaned: String = value.chars().filter(|c| *c != '\u{0}').collect();
    cleaned.trim().chars().take(max).collect()
}

/// The provider's answer as a draft, or the reason it is not one.
///
/// `Err` has exactly one cause: no name. Everything else is repaired rather than refused, because
/// a thin draft still saves the person most of the typing and a refusal spends an AI action on an
/// empty form.
pub fn normalise(raw: RawDraft, model: &str, generic: bool) -> Result<AiDraft, String> {
    let name = short(&raw.name, NAME_MAX);
    if name.is_empty() {
        return Err("the draft has no name".to_owned());
    }
    let mut properties = BTreeMap::new();
    for (key, value) in raw.properties {
        let key = short(&key, PROPERTY_KEY_MAX + 1).to_lowercase();
        let value = long(&value, PROPERTY_VALUE_MAX + 1);
        // Dropped, not truncated: a key cut to 64 characters is a different key, and a value cut
        // at 4096 is half a sentence nobody asked for. Either is the provider ignoring the schema.
        if key.is_empty()
            || key.chars().count() > PROPERTY_KEY_MAX
            || value.is_empty()
            || value.chars().count() > PROPERTY_VALUE_MAX
        {
            continue;
        }
        properties.insert(key, value);
    }
    // Five, by key order. Any five of six is a judgement nobody here can make for the person who
    // is about to read the form, so the rule is deterministic instead of clever.
    while properties.len() > MAX_DRAFT_PROPERTIES {
        let last = properties
            .keys()
            .next_back()
            .cloned()
            .expect("non-empty while over the limit");
        properties.remove(&last);
    }
    let mut tags: Vec<String> = Vec::new();
    for tag in raw.tags {
        let tag = short(&tag, TAG_MAX).to_lowercase();
        if tag.is_empty() || tags.contains(&tag) {
            continue;
        }
        tags.push(tag);
        if tags.len() == MAX_DRAFT_TAGS {
            break;
        }
    }
    let identifier = |v: Option<String>| {
        v.map(|s| short(&s, PROPERTY_VALUE_MAX))
            .filter(|s| !s.is_empty())
    };
    let mut from_image: Vec<String> = Vec::new();
    for field in raw.from_image {
        let field = field.trim().to_lowercase();
        if DRAFTABLE_FIELDS.contains(&field.as_str()) && !from_image.contains(&field) {
            from_image.push(field);
        }
    }
    Ok(AiDraft {
        name,
        description: long(&raw.description, DESCRIPTION_MAX),
        properties,
        tags,
        serial: identifier(raw.serial),
        barcode: identifier(raw.barcode),
        // A number outside 0..=1 is one no client can draw, and a provider that produced it has
        // told us nothing about its confidence either way.
        confidence: raw.confidence.clamp(0.0, 1.0),
        from_image,
        model: model.to_owned(),
        generic,
    })
}
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push` then
`w0-build feat/ai-config-provider 'cd api && cargo nextest run --lib ai::; echo "EXIT=$?"'`
Expected: nine unit tests pass, `EXIT=0`.

- [ ] **Step 5: The mutations**

1. `MAX_DRAFT_PROPERTIES = 6` → `six_properties_in_are_the_five_first_by_key_out` fails on `assert_eq!(d.properties.len(), MAX_DRAFT_PROPERTIES)` (the list assertion goes first and fails on the six-key vector).
2. Drop `.to_lowercase()` on the property key → `property_keys_are_lowercased_and_the_unsavable_ones_dropped` fails on `assert_eq!(d.properties.get("brand").map(String::as_str), Some("Bosch"))`.
3. `MAX_DRAFT_TAGS = 4` → `tags_are_lowercased_deduplicated_and_capped_at_three` fails on `assert_eq!(d.tags, ["tool", "power", "cordless"])`.
4. In `short`, drop `&& !c.is_control()` → `control_characters_are_stripped_and_long_text_is_cut_to_the_item_limits` fails on `assert_eq!(d.name, "Drill")`.
5. Replace `raw.confidence.clamp(0.0, 1.0)` with `raw.confidence` → `empty_identifiers_vanish_and_confidence_is_a_fraction` fails on `assert_eq!(d.confidence, 1.0)`.
6. Delete the "Never guess where the item is kept" line from `SYSTEM` → `the_prompt_states_the_rules_a_draft_is_judged_by` fails on `assert!(system.contains("never guess where the item is kept"), ...)`.

- [ ] **Step 6: Gate and commit**

Run: `w0-build feat/ai-config-provider 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add api/src/lib.rs api/src/ai/mod.rs api/src/ai/prompt.rs api/src/ai/draft.rs
git commit -m "feat(api): the draft prompt, the draft shape and its normaliser"
```

---

## Task 3: The provider trait, `anthropic`, `openai-compatible` and the in-process fake

**Files:**
- Create: `api/src/ai/provider.rs`, `api/src/ai/anthropic.rs`, `api/src/ai/openai.rs`, `api/src/ai/fake.rs`
- Modify: `api/Cargo.toml` (reqwest), `api/src/ai/mod.rs` (the four module declarations)
- Branch: `feat/ai-config-provider` (continues Task 2)

**Interfaces:**
- Produces `ai::provider::Usage { input_tokens: i64, output_tokens: i64 }` (`Clone, Copy, Debug, Default, PartialEq, Eq`).
- Produces `ai::provider::Photo { mime: &'static str, bytes: Vec<u8> }`.
- Produces `ai::provider::AiError::{Upstream { message: String, usage: Option<Usage> }, Timeout(Duration)}` and `AiError::usage(&self) -> Option<Usage>`.
- Produces `ai::provider::DraftFuture<'a> = Pin<Box<dyn Future<Output = Result<(RawDraft, Usage), AiError>> + Send + 'a>>`.
- Produces `trait AiProvider: Send + Sync + 'static { fn name(&self) -> &'static str; fn model(&self) -> &str; fn draft<'a>(&'a self, system: &'a str, user: &'a str, photo: &'a Photo) -> DraftFuture<'a>; }`.
- Produces `ai::provider::build(cfg: &AiConfig) -> anyhow::Result<Arc<dyn AiProvider>>`.
- Produces `ai::anthropic::AnthropicProvider::new(&AiConfig) -> anyhow::Result<AnthropicProvider>` and `ai::openai::OpenAiProvider::new(&AiConfig) -> anyhow::Result<OpenAiProvider>`.
- Produces `ai::fake::FakeProvider::new(model: &str)`, `CANNED_DRAFT: &str`, and `succeed`, `set_body`, `set_usage`, `fail_upstream`, `fail_timeout`, `calls`.

- [ ] **Step 1: The failing tests**

In `api/src/ai/anthropic.rs`, the tests that pin the wire shapes without a network:

```rust
#[cfg(test)]
mod tests {
    use super::*;

    /// The Messages API request, field by field, because every one of them is a 400 or a wrong
    /// answer when it is missing: the image block before the text block, the base64 source with
    /// the sniffed media type, the system turn as a top-level field, the schema in
    /// `output_config.format`, and thinking switched off -- a draft is a short extraction, and
    /// thinking would spend billed output tokens and seconds against a 25 s deadline.
    /// Mutation: send the photo as `{"type":"text"}` -> the `source` assertion fails.
    #[test]
    fn the_request_is_the_messages_api_shape() {
        let photo = Photo { mime: "image/jpeg", bytes: vec![1, 2, 3] };
        let body = request_body("claude-sonnet-5", "sys", "usr", &photo);
        let v = serde_json::to_value(&body).expect("serialises");
        assert_eq!(v["model"], "claude-sonnet-5");
        assert_eq!(v["max_tokens"], crate::ai::prompt::MAX_TOKENS);
        assert_eq!(v["system"], "sys");
        assert_eq!(v["thinking"]["type"], "disabled");
        assert_eq!(v["output_config"]["format"]["type"], "json_schema");
        assert_eq!(v["output_config"]["format"]["schema"], crate::ai::prompt::schema());
        let content = &v["messages"][0]["content"];
        assert_eq!(v["messages"][0]["role"], "user");
        assert_eq!(content[0]["type"], "image");
        assert_eq!(content[0]["source"]["type"], "base64");
        assert_eq!(content[0]["source"]["media_type"], "image/jpeg");
        assert_eq!(content[0]["source"]["data"], "AQID");
        assert_eq!(content[1]["type"], "text");
        assert_eq!(content[1]["text"], "usr");
    }

    /// The response: the draft is the first text block's text, and the usage is the two counts
    /// the API bills on. A `refusal` or a `max_tokens` stop is a call that cost tokens and
    /// produced no draft -- the exact case the ledger has to keep a row for.
    /// Mutation: return `usage: None` for a refusal -> the `Some(Usage ...)` assertion fails.
    #[test]
    fn the_response_yields_a_draft_or_a_priced_failure() {
        let ok = r#"{"id":"msg_1","model":"claude-sonnet-5","stop_reason":"end_turn",
            "content":[{"type":"text","text":"{\"name\":\"Cordless drill\"}"}],
            "usage":{"input_tokens":1200,"output_tokens":80}}"#;
        let (raw, usage) = parse_response(ok).expect("a draft");
        assert_eq!(raw.name, "Cordless drill");
        assert_eq!(usage, Usage { input_tokens: 1200, output_tokens: 80 });

        let refused = r#"{"id":"msg_2","model":"claude-sonnet-5","stop_reason":"refusal",
            "content":[],"usage":{"input_tokens":1200,"output_tokens":4}}"#;
        let err = parse_response(refused).expect_err("not a draft");
        assert_eq!(err.usage(), Some(Usage { input_tokens: 1200, output_tokens: 4 }));

        let cut = r#"{"id":"msg_3","model":"claude-sonnet-5","stop_reason":"max_tokens",
            "content":[{"type":"text","text":"{\"name\":\"Cord"}],
            "usage":{"input_tokens":1200,"output_tokens":1024}}"#;
        assert!(parse_response(cut).is_err(), "half a JSON object is not a draft");

        let prose = r#"{"id":"msg_4","model":"claude-sonnet-5","stop_reason":"end_turn",
            "content":[{"type":"text","text":"I am afraid I cannot."}],
            "usage":{"input_tokens":1200,"output_tokens":9}}"#;
        let err = parse_response(prose).expect_err("not a draft");
        assert_eq!(err.usage(), Some(Usage { input_tokens: 1200, output_tokens: 9 }));
    }
}
```

In `api/src/ai/openai.rs`:

```rust
#[cfg(test)]
mod tests {
    use super::*;

    /// The chat-completions shape every OpenAI-compatible host takes, Ollama included: the system
    /// turn as its own message, the image as a data URL beside the text, and `json_object` rather
    /// than a schema -- `json_schema` is the newer field and a host that does not know it answers
    /// 400, while the schema is in the prompt for every host either way.
    /// Mutation: send the image as `{"type":"image","source":...}` -> the `image_url` fails.
    #[test]
    fn the_request_is_the_chat_completions_shape() {
        let photo = Photo { mime: "image/png", bytes: vec![1, 2, 3] };
        let v = serde_json::to_value(request_body("llava", "sys", "usr", &photo)).unwrap();
        assert_eq!(v["model"], "llava");
        assert_eq!(v["max_tokens"], crate::ai::prompt::MAX_TOKENS);
        assert_eq!(v["response_format"]["type"], "json_object");
        assert_eq!(v["messages"][0]["role"], "system");
        assert_eq!(v["messages"][0]["content"], "sys");
        assert_eq!(v["messages"][1]["role"], "user");
        assert_eq!(v["messages"][1]["content"][0]["type"], "text");
        assert_eq!(v["messages"][1]["content"][0]["text"], "usr");
        assert_eq!(v["messages"][1]["content"][1]["type"], "image_url");
        assert_eq!(
            v["messages"][1]["content"][1]["image_url"]["url"],
            "data:image/png;base64,AQID"
        );
    }

    /// The answer, and the two names the same two counts go by here.
    /// Mutation: read `usage.input_tokens` -> the `Usage` assertion fails.
    #[test]
    fn the_response_yields_a_draft_and_its_two_token_counts() {
        let ok = r#"{"id":"chatcmpl-1","choices":[{"index":0,"finish_reason":"stop",
            "message":{"role":"assistant","content":"{\"name\":\"Cordless drill\"}"}}],
            "usage":{"prompt_tokens":1200,"completion_tokens":80,"total_tokens":1280}}"#;
        let (raw, usage) = parse_response(ok).expect("a draft");
        assert_eq!(raw.name, "Cordless drill");
        assert_eq!(usage, Usage { input_tokens: 1200, output_tokens: 80 });

        // A host that reports no usage at all is still a host: the draft is worth having and the
        // ledger row is worth writing, with the zeroes that are the honest answer.
        let no_usage = r#"{"choices":[{"message":{"content":"{\"name\":\"Hammer\"}"}}]}"#;
        assert_eq!(parse_response(no_usage).expect("a draft").1, Usage::default());

        assert!(parse_response(r#"{"choices":[]}"#).is_err(), "no choice is no draft");
        let fenced = r#"{"choices":[{"message":{"content":"```json\n{\"name\":\"Saw\"}\n```"}}]}"#;
        assert_eq!(
            parse_response(fenced).expect("a draft").0.name,
            "Saw",
            "a local model fencing its JSON is the commonest failure there is"
        );
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build feat/ai-config-provider 'cd api && cargo nextest run --lib ai::; echo "EXIT=$?"'`
Expected: `cannot find function 'request_body' in this scope` and `unresolved import 'reqwest'`. `EXIT=101`.

- [ ] **Step 3: Implement**

`api/Cargo.toml`, after `rand`:

```toml
# The HTTP client the two AI providers speak. No SDK: both wire shapes are a request object and a
# response object, and serde types for them are shorter and more auditable than a dependency that
# carries a client, a retry policy and an opinion about streaming. `default-features = false`
# keeps native-tls (and openssl) out; the rustls stack, hyper, hyper-util, http-body-util,
# webpki-roots and sync_wrapper are all already in the lock file from sqlx, axum and lettre, so
# the new packages are reqwest, hyper-rustls and ipnet -- all MIT/Apache-2.0.
reqwest = { version = "0.12", default-features = false, features = ["json", "charset", "http2", "rustls-tls-webpki-roots"] }
```

`api/src/ai/mod.rs`: add `pub mod anthropic;`, `pub mod fake;`, `pub mod openai;`, `pub mod provider;` to the module list.

Create `api/src/ai/provider.rs`:

```rust
//! What an AI provider is, from the API's side: one call, one draft, and what the call cost.

use std::future::Future;
use std::pin::Pin;
use std::sync::Arc;
use std::time::Duration;

use crate::ai::draft::RawDraft;
use crate::config::{AiConfig, AiProviderKind};

/// What one provider call cost, as the provider itself reported it. Never computed here: the
/// ledger's numbers have to be the ones the invoice will be built from.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Usage {
    pub input_tokens: i64,
    pub output_tokens: i64,
}

/// One image on its way to a provider: the file exactly as it was uploaded, and the type sniffed
/// from its own bytes rather than the one the client claimed.
pub struct Photo {
    pub mime: &'static str,
    pub bytes: Vec<u8>,
}

#[derive(Debug, thiserror::Error)]
pub enum AiError {
    /// The provider answered and it was not a draft: a non-2xx status, a body that did not parse,
    /// a refusal, or content that is not the JSON the schema asked for. `message` is for the log
    /// and never for the caller. `usage` is `Some` exactly when the call was billed -- a 200 that
    /// produced no draft still cost tokens, and the ledger has to say so.
    #[error("{message}")]
    Upstream {
        message: String,
        usage: Option<Usage>,
    },
    /// Nothing came back inside `TALDRO_AI_TIMEOUT`. Nothing is billed for a request whose answer
    /// never arrived, so it carries no usage and the allowance is handed back.
    #[error("the provider did not answer within {0:?}")]
    Timeout(Duration),
}

impl AiError {
    pub fn usage(&self) -> Option<Usage> {
        match self {
            AiError::Upstream { usage, .. } => *usage,
            AiError::Timeout(_) => None,
        }
    }
}

pub type DraftFuture<'a> =
    Pin<Box<dyn Future<Output = Result<(RawDraft, Usage), AiError>> + Send + 'a>>;

/// Something that drafts an item from one photograph: HTTP in every real process, the in-process
/// fake in the tests. A boxed future rather than an `async fn` in the trait, so the state can hold
/// it as `dyn AiProvider`, exactly as it holds `dyn Mailer`.
pub trait AiProvider: Send + Sync + 'static {
    /// The provider id written into every `ai_usage` row.
    fn name(&self) -> &'static str;
    /// The model id written into every `ai_usage` row and onto every draft.
    fn model(&self) -> &str;
    fn draft<'a>(&'a self, system: &'a str, user: &'a str, photo: &'a Photo) -> DraftFuture<'a>;
}

/// The provider a real process runs on.
///
/// Fallible, because a configuration whose client cannot be built is a process that would boot,
/// look healthy, and answer 502 to every draft.
pub fn build(cfg: &AiConfig) -> anyhow::Result<Arc<dyn AiProvider>> {
    Ok(match cfg.provider {
        AiProviderKind::Anthropic => Arc::new(crate::ai::anthropic::AnthropicProvider::new(cfg)?),
        AiProviderKind::OpenAiCompatible => Arc::new(crate::ai::openai::OpenAiProvider::new(cfg)?),
    })
}

/// The shared client settings. One `reqwest::Client` per provider, built once: it owns the
/// connection pool, and building one per call would pay a TLS handshake on every photograph.
pub(crate) fn http_client(timeout: Duration) -> reqwest::Result<reqwest::Client> {
    reqwest::Client::builder()
        // The whole call, connect and body included. This is the deadline the configuration
        // names, and it is strictly below the request timeout so this is what fires first.
        .timeout(timeout)
        .connect_timeout(Duration::from_secs(5))
        .user_agent(concat!("taldro/", env!("CARGO_PKG_VERSION")))
        .build()
}

/// What goes into a log line about a provider's body. Providers answer with prose, with HTML from
/// a proxy in front of them, and occasionally with a page of it; a log line is for finding out
/// what happened, not for keeping a copy.
pub(crate) fn for_the_log(body: &str) -> String {
    body.chars().take(400).collect()
}
```

Create `api/src/ai/anthropic.rs`:

```rust
//! The Anthropic Messages API: `POST /v1/messages`, one image block, one text block, and the
//! answer constrained to the draft schema. Shapes taken from the Messages API reference, not from
//! memory: `x-api-key` and `anthropic-version: 2023-06-01` are required headers, the image is a
//! base64 `source` with its media type, structured output is `output_config.format`, and the two
//! token counts are `usage.input_tokens` and `usage.output_tokens`.

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use serde::{Deserialize, Serialize};
use std::time::Duration;

use crate::ai::draft::RawDraft;
use crate::ai::prompt;
use crate::ai::provider::{AiError, AiProvider, DraftFuture, Photo, Usage, for_the_log, http_client};
use crate::config::AiConfig;

/// The API version this crate's request and response types were written against. A pinned string,
/// because the header is what stops a future wire change from arriving unannounced.
pub const API_VERSION: &str = "2023-06-01";

pub struct AnthropicProvider {
    http: reqwest::Client,
    endpoint: String,
    api_key: String,
    model: String,
    timeout: Duration,
}

impl AnthropicProvider {
    pub fn new(cfg: &AiConfig) -> anyhow::Result<AnthropicProvider> {
        Ok(AnthropicProvider {
            http: http_client(cfg.timeout)?,
            endpoint: cfg.endpoint.clone(),
            api_key: cfg
                .api_key
                .clone()
                .ok_or_else(|| anyhow::anyhow!("the anthropic provider needs TALDRO_AI_API_KEY"))?,
            model: cfg.model.clone(),
            timeout: cfg.timeout,
        })
    }
}

#[derive(Serialize)]
struct Request<'a> {
    model: &'a str,
    max_tokens: u32,
    system: &'a str,
    messages: [Message<'a>; 1],
    /// Off, deliberately. A draft is a short extraction from one image; thinking would spend
    /// billed output tokens and seconds against a deadline that has to stay under 30 s, and there
    /// is nothing here to reason about that the schema does not already state.
    thinking: Thinking,
    output_config: OutputConfig,
}

#[derive(Serialize)]
struct Thinking {
    #[serde(rename = "type")]
    kind: &'static str,
}

#[derive(Serialize)]
struct OutputConfig {
    format: Format,
}

#[derive(Serialize)]
struct Format {
    #[serde(rename = "type")]
    kind: &'static str,
    schema: serde_json::Value,
}

#[derive(Serialize)]
struct Message<'a> {
    role: &'static str,
    content: [Content<'a>; 2],
}

#[derive(Serialize)]
#[serde(tag = "type")]
enum Content<'a> {
    /// First, before the text: the reference puts the image ahead of the question it is about.
    #[serde(rename = "image")]
    Image { source: Source },
    #[serde(rename = "text")]
    Text { text: &'a str },
}

#[derive(Serialize)]
struct Source {
    #[serde(rename = "type")]
    kind: &'static str,
    media_type: &'static str,
    data: String,
}

fn request_body<'a>(model: &'a str, system: &'a str, user: &'a str, photo: &Photo) -> Request<'a> {
    Request {
        model,
        max_tokens: prompt::MAX_TOKENS,
        system,
        messages: [Message {
            role: "user",
            content: [
                Content::Image {
                    source: Source {
                        kind: "base64",
                        media_type: photo.mime,
                        data: STANDARD.encode(&photo.bytes),
                    },
                },
                Content::Text { text: user },
            ],
        }],
        thinking: Thinking { kind: "disabled" },
        output_config: OutputConfig {
            format: Format {
                kind: "json_schema",
                schema: prompt::schema(),
            },
        },
    }
}

#[derive(Deserialize)]
struct Answer {
    #[serde(default)]
    content: Vec<Block>,
    #[serde(default)]
    stop_reason: Option<String>,
    usage: AnswerUsage,
}

#[derive(Deserialize)]
#[serde(tag = "type")]
enum Block {
    #[serde(rename = "text")]
    Text { text: String },
    /// Any other block type the API may add. Ignored rather than refused: a new block beside the
    /// text is not a failed draft.
    #[serde(other)]
    Other,
}

#[derive(Deserialize)]
struct AnswerUsage {
    input_tokens: i64,
    output_tokens: i64,
}

fn parse_response(body: &str) -> Result<(RawDraft, Usage), AiError> {
    let answer: Answer = serde_json::from_str(body).map_err(|e| AiError::Upstream {
        message: format!("the answer is not a Messages response ({e}): {}", for_the_log(body)),
        usage: None,
    })?;
    let usage = Usage {
        input_tokens: answer.usage.input_tokens,
        output_tokens: answer.usage.output_tokens,
    };
    let stop = answer.stop_reason.as_deref().unwrap_or("");
    if stop == "refusal" || stop == "max_tokens" {
        // Both cost tokens and neither produced a draft, which is exactly the case the ledger
        // keeps a row for: the call was billed whatever the caller got.
        return Err(AiError::Upstream {
            message: format!("stop_reason {stop}"),
            usage: Some(usage),
        });
    }
    let text = answer
        .content
        .into_iter()
        .find_map(|b| match b {
            Block::Text { text } => Some(text),
            Block::Other => None,
        })
        .ok_or_else(|| AiError::Upstream {
            message: "the answer has no text block".to_owned(),
            usage: Some(usage),
        })?;
    let raw = serde_json::from_str::<RawDraft>(&text).map_err(|e| AiError::Upstream {
        message: format!("the text block is not a draft ({e}): {}", for_the_log(&text)),
        usage: Some(usage),
    })?;
    Ok((raw, usage))
}

impl AiProvider for AnthropicProvider {
    fn name(&self) -> &'static str {
        "anthropic"
    }

    fn model(&self) -> &str {
        &self.model
    }

    fn draft<'a>(&'a self, system: &'a str, user: &'a str, photo: &'a Photo) -> DraftFuture<'a> {
        Box::pin(async move {
            let response = self
                .http
                .post(&self.endpoint)
                .header("x-api-key", &self.api_key)
                .header("anthropic-version", API_VERSION)
                .json(&request_body(&self.model, system, user, photo))
                .send()
                .await
                .map_err(|e| {
                    if e.is_timeout() {
                        AiError::Timeout(self.timeout)
                    } else {
                        AiError::Upstream {
                            message: format!("the request failed: {e}"),
                            usage: None,
                        }
                    }
                })?;
            let status = response.status();
            let body = response.text().await.unwrap_or_default();
            if !status.is_success() {
                // A non-2xx is not a billed call: no tokens were spent, so the allowance goes
                // back and the row is released.
                return Err(AiError::Upstream {
                    message: format!("the provider answered {status}: {}", for_the_log(&body)),
                    usage: None,
                });
            }
            parse_response(&body)
        })
    }
}
```

Create `api/src/ai/openai.rs` — the same structure against chat completions:

```rust
//! Any OpenAI-compatible host: Ollama, vLLM, llama.cpp's server, a hosted endpoint. One POST to
//! the configured chat-completions URL, the image as a data URL, and `response_format`
//! `json_object` -- the one format every such host understands. The schema itself rides in the
//! prompt, which is what makes the same prompt work on a host that constrains nothing.

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use serde::{Deserialize, Serialize};
use std::time::Duration;

use crate::ai::draft::RawDraft;
use crate::ai::prompt;
use crate::ai::provider::{AiError, AiProvider, DraftFuture, Photo, Usage, for_the_log, http_client};
use crate::config::AiConfig;

pub struct OpenAiProvider {
    http: reqwest::Client,
    endpoint: String,
    api_key: Option<String>,
    model: String,
    timeout: Duration,
}

impl OpenAiProvider {
    pub fn new(cfg: &AiConfig) -> anyhow::Result<OpenAiProvider> {
        Ok(OpenAiProvider {
            http: http_client(cfg.timeout)?,
            endpoint: cfg.endpoint.clone(),
            api_key: cfg.api_key.clone(),
            model: cfg.model.clone(),
            timeout: cfg.timeout,
        })
    }
}

#[derive(Serialize)]
struct Request<'a> {
    model: &'a str,
    max_tokens: u32,
    response_format: ResponseFormat,
    messages: [Message<'a>; 2],
}

#[derive(Serialize)]
struct ResponseFormat {
    #[serde(rename = "type")]
    kind: &'static str,
}

#[derive(Serialize)]
#[serde(untagged)]
enum Message<'a> {
    Text {
        role: &'static str,
        content: &'a str,
    },
    Parts {
        role: &'static str,
        content: [Part<'a>; 2],
    },
}

#[derive(Serialize)]
#[serde(tag = "type")]
enum Part<'a> {
    #[serde(rename = "text")]
    Text { text: &'a str },
    #[serde(rename = "image_url")]
    ImageUrl { image_url: ImageUrl },
}

#[derive(Serialize)]
struct ImageUrl {
    url: String,
}

fn request_body<'a>(model: &'a str, system: &'a str, user: &'a str, photo: &Photo) -> Request<'a> {
    Request {
        model,
        max_tokens: prompt::MAX_TOKENS,
        response_format: ResponseFormat { kind: "json_object" },
        messages: [
            Message::Text { role: "system", content: system },
            Message::Parts {
                role: "user",
                content: [
                    Part::Text { text: user },
                    Part::ImageUrl {
                        image_url: ImageUrl {
                            url: format!("data:{};base64,{}", photo.mime, STANDARD.encode(&photo.bytes)),
                        },
                    },
                ],
            },
        ],
    }
}

#[derive(Deserialize)]
struct Answer {
    #[serde(default)]
    choices: Vec<Choice>,
    #[serde(default)]
    usage: Option<AnswerUsage>,
}

#[derive(Deserialize)]
struct Choice {
    message: ChoiceMessage,
}

#[derive(Deserialize)]
struct ChoiceMessage {
    #[serde(default)]
    content: String,
}

#[derive(Deserialize)]
struct AnswerUsage {
    #[serde(default)]
    prompt_tokens: i64,
    #[serde(default)]
    completion_tokens: i64,
}

/// A local model that was asked for JSON and answered with a fenced code block is the commonest
/// failure of this path, and it is one character of repair rather than a spent draft.
fn unfence(text: &str) -> &str {
    let text = text.trim();
    let Some(rest) = text.strip_prefix("```") else {
        return text;
    };
    let rest = rest.strip_prefix("json").unwrap_or(rest);
    rest.trim().trim_end_matches("```").trim()
}

fn parse_response(body: &str) -> Result<(RawDraft, Usage), AiError> {
    let answer: Answer = serde_json::from_str(body).map_err(|e| AiError::Upstream {
        message: format!("the answer is not a chat completion ({e}): {}", for_the_log(body)),
        usage: None,
    })?;
    // A host that reports nothing is still a host: zeroes are the honest ledger entry, and the
    // draft is worth having.
    let usage = answer.usage.map_or(Usage::default(), |u| Usage {
        input_tokens: u.prompt_tokens,
        output_tokens: u.completion_tokens,
    });
    let content = answer
        .choices
        .into_iter()
        .next()
        .map(|c| c.message.content)
        .ok_or_else(|| AiError::Upstream {
            message: "the answer has no choice".to_owned(),
            usage: Some(usage),
        })?;
    let raw = serde_json::from_str::<RawDraft>(unfence(&content)).map_err(|e| AiError::Upstream {
        message: format!("the message is not a draft ({e}): {}", for_the_log(&content)),
        usage: Some(usage),
    })?;
    Ok((raw, usage))
}

impl AiProvider for OpenAiProvider {
    fn name(&self) -> &'static str {
        "openai-compatible"
    }

    fn model(&self) -> &str {
        &self.model
    }

    fn draft<'a>(&'a self, system: &'a str, user: &'a str, photo: &'a Photo) -> DraftFuture<'a> {
        Box::pin(async move {
            let mut request = self
                .http
                .post(&self.endpoint)
                .json(&request_body(&self.model, system, user, photo));
            if let Some(key) = &self.api_key {
                request = request.bearer_auth(key);
            }
            let response = request.send().await.map_err(|e| {
                if e.is_timeout() {
                    AiError::Timeout(self.timeout)
                } else {
                    AiError::Upstream {
                        message: format!("the request failed: {e}"),
                        usage: None,
                    }
                }
            })?;
            let status = response.status();
            let body = response.text().await.unwrap_or_default();
            if !status.is_success() {
                return Err(AiError::Upstream {
                    message: format!("the provider answered {status}: {}", for_the_log(&body)),
                    usage: None,
                });
            }
            parse_response(&body)
        })
    }
}
```

Create `api/src/ai/fake.rs`:

```rust
//! The provider the tests use: it answers whatever it was told to answer, and counts the calls.
//! In the crate rather than under `tests/` because the integration tests are a separate crate and
//! hand it to `AppState::with_parts` -- the same reason `mail::sink::MailSink` lives here.

use std::sync::Mutex;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;

use crate::ai::provider::{AiError, AiProvider, DraftFuture, Photo, Usage};

/// What the fake answers until a test says otherwise: a full draft with six properties, so the
/// five-property ruling is exercised by the default and not only where a test remembers it.
pub const CANNED_DRAFT: &str = r#"{
  "name": "Cordless drill",
  "description": "An 18 V cordless drill with a keyless chuck.",
  "properties": {"brand":"Bosch","colour":"green","material":"plastic","model":"PSB 1800",
                 "size":"18V","weight":"1.2 kg"},
  "tags": ["tool", "power", "cordless"],
  "serial": "SN-4711",
  "barcode": "4006381333931",
  "confidence": 0.82,
  "from_image": ["name", "serial", "barcode"]
}"#;

/// The tokens the fake reports until a test says otherwise. Deliberately not round numbers: a
/// cost assertion that passes on 1000 and 100 would pass on a formula that swapped them.
pub const CANNED_USAGE: Usage = Usage {
    input_tokens: 1234,
    output_tokens: 87,
};

enum Outcome {
    Draft(String, Usage),
    Upstream(String, Option<Usage>),
    Timeout,
}

pub struct FakeProvider {
    model: String,
    outcome: Mutex<Outcome>,
    calls: AtomicUsize,
    /// The photo of the last call, so a test can prove the bytes that arrived are the bytes that
    /// were uploaded rather than a thumbnail or a re-encode.
    last_photo: Mutex<Option<(String, Vec<u8>)>>,
}

impl FakeProvider {
    pub fn new(model: &str) -> FakeProvider {
        FakeProvider {
            model: model.to_owned(),
            outcome: Mutex::new(Outcome::Draft(CANNED_DRAFT.to_owned(), CANNED_USAGE)),
            calls: AtomicUsize::new(0),
            last_photo: Mutex::new(None),
        }
    }

    pub fn succeed(&self) {
        *self.outcome.lock().expect("the fake") = Outcome::Draft(CANNED_DRAFT.to_owned(), CANNED_USAGE);
    }

    /// The exact JSON the provider "returned", for the draft-shape tests.
    pub fn set_body(&self, json: &str) {
        let usage = self.usage_now();
        *self.outcome.lock().expect("the fake") = Outcome::Draft(json.to_owned(), usage);
    }

    pub fn set_usage(&self, usage: Usage) {
        let body = match &*self.outcome.lock().expect("the fake") {
            Outcome::Draft(body, _) => body.clone(),
            _ => CANNED_DRAFT.to_owned(),
        };
        *self.outcome.lock().expect("the fake") = Outcome::Draft(body, usage);
    }

    /// A provider that answered and did not draft. `usage` is `Some` when the call was billed.
    pub fn fail_upstream(&self, message: &str, usage: Option<Usage>) {
        *self.outcome.lock().expect("the fake") = Outcome::Upstream(message.to_owned(), usage);
    }

    pub fn fail_timeout(&self) {
        *self.outcome.lock().expect("the fake") = Outcome::Timeout;
    }

    pub fn calls(&self) -> usize {
        self.calls.load(Ordering::SeqCst)
    }

    /// `(mime, bytes)` of the last photo handed to this provider.
    pub fn last_photo(&self) -> Option<(String, Vec<u8>)> {
        self.last_photo.lock().expect("the fake").clone()
    }

    fn usage_now(&self) -> Usage {
        match &*self.outcome.lock().expect("the fake") {
            Outcome::Draft(_, usage) => *usage,
            _ => CANNED_USAGE,
        }
    }
}

impl AiProvider for FakeProvider {
    fn name(&self) -> &'static str {
        "fake"
    }

    fn model(&self) -> &str {
        &self.model
    }

    fn draft<'a>(&'a self, _system: &'a str, _user: &'a str, photo: &'a Photo) -> DraftFuture<'a> {
        Box::pin(async move {
            self.calls.fetch_add(1, Ordering::SeqCst);
            *self.last_photo.lock().expect("the fake") =
                Some((photo.mime.to_owned(), photo.bytes.clone()));
            match &*self.outcome.lock().expect("the fake") {
                Outcome::Draft(body, usage) => {
                    let raw = serde_json::from_str(body).map_err(|e| AiError::Upstream {
                        message: format!("the fake was given a body that is not a draft: {e}"),
                        usage: Some(*usage),
                    })?;
                    Ok((raw, *usage))
                }
                Outcome::Upstream(message, usage) => Err(AiError::Upstream {
                    message: message.clone(),
                    usage: *usage,
                }),
                Outcome::Timeout => Err(AiError::Timeout(Duration::from_secs(25))),
            }
        })
    }
}
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push` then
`w0-build feat/ai-config-provider 'cd api && cargo nextest run --lib ai:: && cargo deny --config ../deny.toml check; echo "EXIT=$?"'`
Expected: thirteen unit tests pass, `cargo deny` reports no licence or advisory failure for the three new packages, `EXIT=0`.

- [ ] **Step 5: The mutations**

1. In `anthropic::request_body`, replace the `Content::Image` entry with `Content::Text { text: "a photo" }` → `the_request_is_the_messages_api_shape` fails on `assert_eq!(content[0]["type"], "image")`.
2. In `anthropic::parse_response`, return `usage: None` for `stop == "refusal"` → `the_response_yields_a_draft_or_a_priced_failure` fails on `assert_eq!(err.usage(), Some(Usage { input_tokens: 1200, output_tokens: 4 }))`.
3. In `openai::parse_response`, read `u.prompt_tokens` into `output_tokens` and `u.completion_tokens` into `input_tokens` → `the_response_yields_a_draft_and_its_two_token_counts` fails on `assert_eq!(usage, Usage { input_tokens: 1200, output_tokens: 80 })`.
4. Delete `unfence` and parse `&content` directly → the same test fails on `assert_eq!(parse_response(fenced).expect("a draft").0.name, "Saw", ...)`.

- [ ] **Step 6: Gate and commit**

Run: `w0-build feat/ai-config-provider 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add api/Cargo.toml api/Cargo.lock api/src/ai/mod.rs api/src/ai/provider.rs \
        api/src/ai/anthropic.rs api/src/ai/openai.rs api/src/ai/fake.rs
git commit -m "feat(api): the AI provider trait, anthropic, openai-compatible and the fake"
```

---

## Task 4: The two clients over real HTTP, and the fake provider service

**Files:**
- Create: `api/tests/fake_provider.rs`, `scripts/fake-ai/server.py`
- Modify: `compose.yml`, `compose.test.yml`, `.mise.toml` (`db` task), `.env.example`
- Branch: `feat/ai-config-provider` (continues Task 3) — **opens PR 1**

**Interfaces:**
- Consumes `ai::anthropic::AnthropicProvider::new`, `ai::openai::OpenAiProvider::new`, `AiConfig`.
- Produces the compose service `fake-ai`, an OpenAI-compatible host on container port 8080, published on host port 8095 by `compose.yml` and reachable inside `compose.test.yml` as `http://fake-ai:8080/v1/chat/completions`.

- [ ] **Step 1: The failing test**

Create `api/tests/fake_provider.rs`:

```rust
//! The two real HTTP clients against servers this test starts itself.
//!
//! Everything else about AI is driven by `ai::fake::FakeProvider`, which never opens a socket --
//! so without this file the reqwest clients, the headers, the wire shapes and the base64 of the
//! photo would be covered by unit tests of their serde types alone. This is the counterpart of
//! `tests/mailpit.rs`: the one place the transport itself is proved.
//!
//! No external service: an axum server on 127.0.0.1:0 per test, torn down with the test. The
//! compose service `fake-ai` exists for the fuzz and e2e stacks, which drive the API rather than
//! the client.

use axum::Json;
use axum::extract::State;
use axum::http::HeaderMap;
use axum::routing::post;
use serde_json::{Value, json};
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use taldro::ai::provider::{AiError, AiProvider, Photo};
use taldro::config::{AiConfig, AiProviderKind};

/// The request the server was sent, so a test can assert what actually went over the wire.
type Seen = Arc<Mutex<Option<(HeaderMap, Value)>>>;

/// Starts a one-route server answering `answer` and returns its base URL and what it saw.
async fn serve(path: &'static str, answer: Value) -> (String, Seen) {
    let seen: Seen = Arc::new(Mutex::new(None));
    let state = (seen.clone(), answer);
    let app = axum::Router::new()
        .route(
            path,
            post(
                |State((seen, answer)): State<(Seen, Value)>, headers: HeaderMap, Json(body): Json<Value>| async move {
                    *seen.lock().unwrap() = Some((headers, body));
                    Json(answer)
                },
            ),
        )
        .with_state(state);
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr: SocketAddr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}"), seen)
}

fn config(kind: AiProviderKind, endpoint: String, key: Option<&str>) -> AiConfig {
    AiConfig {
        provider: kind,
        endpoint,
        api_key: key.map(str::to_owned),
        model: "test-model".to_owned(),
        timeout: Duration::from_secs(5),
        ..AiConfig::for_tests()
    }
}

fn photo() -> Photo {
    Photo { mime: "image/jpeg", bytes: vec![1, 2, 3] }
}

/// The Anthropic client end to end: the two required headers, the body, and the answer read back
/// as a draft with its tokens.
/// Mutation: drop the `anthropic-version` header -> `assert_eq!(headers["anthropic-version"], ...)`
/// fails.
#[tokio::test]
async fn the_anthropic_client_sends_the_documented_request_and_reads_the_answer() {
    let (base, seen) = serve(
        "/v1/messages",
        json!({"id":"msg_1","model":"test-model","stop_reason":"end_turn",
               "content":[{"type":"text","text":"{\"name\":\"Cordless drill\"}"}],
               "usage":{"input_tokens":1200,"output_tokens":80}}),
    )
    .await;
    let cfg = config(AiProviderKind::Anthropic, format!("{base}/v1/messages"), Some("sk-ant-test"));
    let provider = taldro::ai::anthropic::AnthropicProvider::new(&cfg).expect("a provider");
    let (raw, usage) = provider
        .draft(taldro::ai::prompt::SYSTEM, taldro::ai::prompt::USER, &photo())
        .await
        .expect("a draft");
    assert_eq!(raw.name, "Cordless drill");
    assert_eq!(usage.input_tokens, 1200);
    assert_eq!(usage.output_tokens, 80);
    let (headers, body) = seen.lock().unwrap().clone().expect("the server was called");
    assert_eq!(headers["x-api-key"], "sk-ant-test");
    assert_eq!(headers["anthropic-version"], taldro::ai::anthropic::API_VERSION);
    assert_eq!(body["model"], "test-model");
    assert_eq!(body["messages"][0]["content"][0]["source"]["data"], "AQID");
    assert_eq!(body["output_config"]["format"]["type"], "json_schema");
}

/// The OpenAI-compatible client end to end, with no key: a local model takes none, and sending an
/// empty bearer is how a proxy in front of one answers 401.
/// Mutation: always call `.bearer_auth` -> `assert!(!headers.contains_key("authorization"))` fails.
#[tokio::test]
async fn the_openai_client_sends_a_data_url_and_no_bearer_without_a_key() {
    let (base, seen) = serve(
        "/v1/chat/completions",
        json!({"choices":[{"message":{"content":"{\"name\":\"Hammer\"}"}}],
               "usage":{"prompt_tokens":10,"completion_tokens":4}}),
    )
    .await;
    let cfg = config(AiProviderKind::OpenAiCompatible, format!("{base}/v1/chat/completions"), None);
    let provider = taldro::ai::openai::OpenAiProvider::new(&cfg).expect("a provider");
    let (raw, usage) = provider
        .draft(taldro::ai::prompt::SYSTEM, taldro::ai::prompt::USER, &photo())
        .await
        .expect("a draft");
    assert_eq!(raw.name, "Hammer");
    assert_eq!(usage.input_tokens, 10);
    let (headers, body) = seen.lock().unwrap().clone().expect("the server was called");
    assert!(!headers.contains_key("authorization"), "no key means no bearer");
    assert_eq!(
        body["messages"][1]["content"][1]["image_url"]["url"],
        "data:image/jpeg;base64,AQID"
    );
}

/// A provider that answers 500 is an upstream failure with nothing billed, so nothing of its body
/// reaches the caller and the allowance is not spent.
/// Mutation: set `usage: Some(Usage::default())` on the non-2xx arm -> `assert!(e.usage().is_none())`
/// fails.
#[tokio::test]
async fn a_provider_error_status_is_an_unbilled_upstream_failure() {
    let (base, _seen) = serve("/v1/chat/completions", json!({"error": "out of capacity"})).await;
    // The route answers 200 with that body, so make the failure real by pointing at a path the
    // server does not serve: axum answers 404, which is the non-2xx branch under test.
    let cfg = config(AiProviderKind::OpenAiCompatible, format!("{base}/v1/nope"), None);
    let provider = taldro::ai::openai::OpenAiProvider::new(&cfg).expect("a provider");
    let e = provider
        .draft(taldro::ai::prompt::SYSTEM, taldro::ai::prompt::USER, &photo())
        .await
        .expect_err("not a draft");
    assert!(e.usage().is_none(), "a non-2xx was never billed");
    assert!(matches!(e, AiError::Upstream { .. }));
}
```

- [ ] **Step 2: Run it, see it fail**

Run: `git push` then
`w0-build feat/ai-config-provider 'cd api && cargo nextest run --test fake_provider; echo "EXIT=$?"'`
Expected: it compiles and passes only after Task 3's code is in place; if run before the modules are public it fails with `module 'ai' is private`. With Task 3 merged into the branch it passes on the first run — the failing state to observe is the *deliberate* one: comment out the `.header("anthropic-version", API_VERSION)` line, run, and see `the_anthropic_client_sends_the_documented_request_and_reads_the_answer` fail on `assert_eq!(headers["anthropic-version"], ...)`; restore it. Record that run in the PR body as the proof that the test can go red.

- [ ] **Step 3: Implement the fake provider service**

Create `scripts/fake-ai/server.py`:

```python
#!/usr/bin/env python3
"""An OpenAI-compatible host that always answers the same draft.

The fuzz stack and the Android e2e stack drive the API, and the API needs something at the other
end of TALDRO_AI_ENDPOINT. This is that something: forty lines with no dependencies beyond the
standard library, so the service image is a pinned python:3.13-alpine with this file mounted and
nothing to build, and the healthcheck is python itself rather than a curl that may not be there.

Not used by the Rust tests: those drive `ai::fake::FakeProvider` in process, and the two real HTTP
clients are proved against servers `api/tests/fake_provider.rs` starts itself.

POST /v1/chat/completions -> the canned draft, with token counts that are not round numbers so a
cost assertion cannot pass by accident.
POST /v1/chat/completions?fail=1 -> 500, for driving the 502 path from an e2e flow.
GET /healthz -> ok.
"""

import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

DRAFT = {
    "name": "Cordless drill",
    "description": "An 18 V cordless drill with a keyless chuck.",
    "properties": {"brand": "Bosch", "colour": "green", "material": "plastic",
                   "model": "PSB 1800", "size": "18V", "weight": "1.2 kg"},
    "tags": ["tool", "power", "cordless"],
    "serial": "SN-4711",
    "barcode": "4006381333931",
    "confidence": 0.82,
    "from_image": ["name", "serial", "barcode"],
}
USAGE = {"prompt_tokens": 1234, "completion_tokens": 87, "total_tokens": 1321}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _send(self, status, payload):
        body = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("content-type", "application/json")
        self.send_header("content-length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if urlparse(self.path).path == "/healthz":
            self._send(200, {"status": "ok"})
        else:
            self._send(404, {"error": "no such path"})

    def do_POST(self):
        url = urlparse(self.path)
        # Read the body whatever happens: a request left unread makes the client's connection
        # unusable, which is the same trap api/src/lib.rs::close_on_unread_body exists for.
        length = int(self.headers.get("content-length") or 0)
        self.rfile.read(length)
        if url.path != "/v1/chat/completions":
            self._send(404, {"error": "no such path"})
            return
        if parse_qs(url.query).get("fail"):
            self._send(500, {"error": "the fake provider was asked to fail"})
            return
        self._send(200, {
            "id": "chatcmpl-fake",
            "object": "chat.completion",
            "model": "fake-vision",
            "choices": [{"index": 0, "finish_reason": "stop",
                         "message": {"role": "assistant", "content": json.dumps(DRAFT)}}],
            "usage": USAGE,
        })

    def log_message(self, fmt, *args):
        print("fake-ai %s" % (fmt % args), flush=True)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8080), Handler).serve_forever()
```

`compose.yml`, after the `mailpit` service:

```yaml
  # The fake AI provider: an OpenAI-compatible host that always answers the same draft, for
  # running the API locally with AI on without a key and without a bill. Pinned like every other
  # image here; the script is mounted read-only, so there is nothing to build.
  fake-ai:
    image: python:3.13-alpine@sha256:<resolve with the command in the step below>
    command: ["python3", "/srv/server.py"]
    volumes:
      - ./scripts/fake-ai:/srv:ro
    ports:
      - "8095:8080"
    healthcheck:
      test: ["CMD", "python3", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/healthz')"]
      interval: 2s
      timeout: 2s
      retries: 30
```

Resolve the digest with `docker buildx imagetools inspect python:3.13-alpine --format '{{.Manifest.Digest}}'` and write the value it prints; do not invent one. Use the same digest in `compose.test.yml`.

`compose.test.yml`, after the `mailpit` service:

```yaml
  # The fake AI provider the fuzz run and the Android e2e flows draft against. No host port: the
  # fuzzer reaches it through the API, and the e2e flows do too.
  fake-ai:
    image: python:3.13-alpine@sha256:<the same digest>
    command: ["python3", "/srv/server.py"]
    volumes:
      - ./scripts/fake-ai:/srv:ro
    healthcheck:
      test: ["CMD", "python3", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/healthz')"]
      interval: 2s
      timeout: 2s
      retries: 30
```

and in the same file's `api` service, after `TALDRO_MAIL_IP_LIMIT`:

```yaml
      TALDRO_AI_PROVIDER: openai-compatible
      TALDRO_AI_ENDPOINT: http://fake-ai:8080/v1/chat/completions
      TALDRO_AI_MODEL: fake-vision
      TALDRO_AI_GENERIC: "true"
      # Schemathesis fires hundreds of drafts from the one fuzzing account, and the default 20/min
      # would turn nearly all of them into 429s -- a status the operation documents, so the run
      # would stay green while testing nothing. The limiter's own behaviour is covered by
      # api/tests/ai_draft.rs, not by this stack.
      TALDRO_AI_DRAFTS_PER_MIN: "100000"
      TALDRO_AI_ACCESS: all
```

and add `fake-ai: { condition: service_healthy }` to the `api` service's `depends_on` in both files.

`.mise.toml`, the `db` task: `run = "docker compose up -d postgres mailpit fake-ai"`, and the description becomes `"Start Postgres, Mailpit and the fake AI provider for local development"`.

`.env.example`, after the Mailpit block:

```
# --- the fake AI provider (`mise run db` starts it beside Postgres). Uncomment to run the API
# with AI on locally: no key, no bill, always the same draft.
#TALDRO_AI_PROVIDER=openai-compatible
#TALDRO_AI_ENDPOINT=http://127.0.0.1:8095/v1/chat/completions
#TALDRO_AI_MODEL=fake-vision
#TALDRO_AI_ACCESS=all
```

- [ ] **Step 4: Run it, see it work**

Run (locally, docker only):

```bash
docker compose up -d fake-ai
docker compose ps fake-ai
curl -sS -X POST http://127.0.0.1:8095/v1/chat/completions -H 'content-type: application/json' -d '{}' | head -c 200
curl -sS -o /dev/null -w '%{http_code}\n' -X POST 'http://127.0.0.1:8095/v1/chat/completions?fail=1' -d '{}'
docker compose down
```
Expected: `ps` shows `healthy`; the first curl prints a chat completion whose `message.content` is the drill draft; the second prints `500`.

Then on the build host: `git push` and
`w0-build feat/ai-config-provider 'cd api && cargo nextest run --test fake_provider; echo "EXIT=$?"'` → three tests pass, `EXIT=0`.

- [ ] **Step 5: Gate, commit and open PR 1**

Run: `w0-build feat/ai-config-provider 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo nextest run; echo "EXIT=$?"'` → the whole suite green, `EXIT=0`.
Run locally: `mise run --skip-tools workflows:lint` and `shellcheck` is not applicable (the new script is Python); run `python3 -m py_compile scripts/fake-ai/server.py` → no output.

```bash
git add api/tests/fake_provider.rs scripts/fake-ai/server.py compose.yml compose.test.yml \
        .mise.toml .env.example
git commit -m "test(api): the two AI clients over HTTP, and the fake provider service"
git push
gh pr create --title "feat(api): AI configuration, the provider switch and the fake provider" --fill
gh pr diff <n> --name-only        # only the paths of Tasks 1-4
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: the four commits, the mutations run (Task 1 steps 6.1–6.5, Task 2 step 5.1–5.6, Task 3 step 5.1–5.4, Task 4 step 2), the three new packages (`reqwest`, `hyper-rustls`, `ipnet`) and the `cargo deny` line, and the statement that no route and no behaviour changed yet: this PR adds configuration nobody reads and a provider nobody calls.

---

## Task 5: Migration `0006_ai_usage.sql` and the cost arithmetic

**Files:**
- Create: `api/migrations/0006_ai_usage.sql`, `api/src/ai/ledger.rs`
- Modify: `api/src/ai/mod.rs` (`pub mod ledger;`)
- Branch: `feat/ai-draft-and-ledger` (shared with Tasks 6–8; the PR opens at the end of Task 8)

**Interfaces:**
- Produces the table `ai_usage (id, user_id, inventory_id, kind, provider, model, input_tokens, output_tokens, cost_micro_usd, taste, created_at)`.
- Produces `ai::ledger::Kind { Draft, Ask }` with `as_str`, and `ai::ledger::cost_micro_usd(usage: Usage, ai: &AiConfig) -> Option<i64>`.
-
**Interfaces (continued):**
- Produces `ai::ledger::Reservation { id: Uuid, taste: bool }`, `reserve`, `settle`, `release`, `taste_remaining` — the last four arrive in Tasks 6 and 7; this task lands the table, `Kind` and the arithmetic only.

- [ ] **Step 1: The failing test**

Create `api/src/ai/ledger.rs` with its `mod tests`:

```rust
#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::Price;

    fn priced(input: &str, output: &str) -> AiConfig {
        AiConfig {
            price_input: Some(crate::config::parse_price(input).unwrap()),
            price_output: Some(crate::config::parse_price(output).unwrap()),
            ..AiConfig::for_tests()
        }
    }

    /// One token at $P per million tokens costs exactly P micro-USD, so a whole draft's cost in
    /// micro-USD is `input * price_input + output * price_output` with no scaling anywhere. The
    /// numbers below are hand-checked: 1200 input at $2/MTok is $0.0024, 80 output at $10/MTok is
    /// $0.0008, together $0.0032 -- 3200 micro-USD.
    /// Mutation: divide the sum by 1000 -> the first assertion reads 3 instead of 3200.
    #[test]
    fn a_cost_is_the_tokens_times_the_price_in_micro_usd() {
        let ai = priced("2", "10");
        assert_eq!(
            cost_micro_usd(Usage { input_tokens: 1200, output_tokens: 80 }, &ai),
            Some(3200)
        );
        assert_eq!(
            cost_micro_usd(Usage { input_tokens: 1_000_000, output_tokens: 0 }, &ai),
            Some(2_000_000),
            "a million input tokens at $2/MTok is $2"
        );
        assert_eq!(cost_micro_usd(Usage::default(), &ai), Some(0));
    }

    /// A fractional price rounds half up, once, at the end -- so two rows of the same call always
    /// sum to the same total however they were split.
    /// Mutation: truncate instead of rounding -> the `Some(1)` assertion reads `Some(0)`.
    #[test]
    fn a_fraction_of_a_micro_usd_rounds_half_up() {
        let ai = priced("0.5", "0.5");
        assert_eq!(cost_micro_usd(Usage { input_tokens: 1, output_tokens: 0 }, &ai), Some(1));
        assert_eq!(cost_micro_usd(Usage { input_tokens: 0, output_tokens: 3 }, &ai), Some(2));
        assert_eq!(cost_micro_usd(Usage { input_tokens: 100, output_tokens: 0 }, &ai), Some(50));
    }

    /// No price list means no cost, not a zero: a row with `cost_micro_usd = 0` says the call was
    /// free, and the only honest answer for an instance that never configured prices is "unknown".
    /// Mutation: return `Some(0)` when a price is missing -> `assert_eq!(..., None)` fails.
    #[test]
    fn no_price_list_means_no_cost_rather_than_a_free_call() {
        let ai = AiConfig::for_tests();
        assert!(ai.price_input.is_none());
        assert_eq!(cost_micro_usd(Usage { input_tokens: 9, output_tokens: 9 }, &ai), None);
    }

    /// Nothing a provider reports can overflow the ledger's bigint: a negative count is nonsense
    /// read as zero, and a count nobody could have spent saturates rather than wrapping into a
    /// small positive number.
    /// Mutation: use `*` and `+` instead of the saturating forms -> this panics in a debug build.
    #[test]
    fn absurd_token_counts_do_not_overflow_the_ledger() {
        let ai = priced("1000000", "1000000");
        assert_eq!(
            cost_micro_usd(Usage { input_tokens: -5, output_tokens: -5 }, &ai),
            Some(0),
            "a negative count is a provider bug, not a refund"
        );
        assert_eq!(
            cost_micro_usd(Usage { input_tokens: i64::MAX, output_tokens: i64::MAX }, &ai),
            Some(i64::MAX)
        );
    }

    /// The two kinds are the two the table's check constraint admits, spelled the same way here
    /// and there. `ask` exists as a value in this slice and as nothing else.
    /// Mutation: rename `Draft`'s string to "drafts" -> the insert in `reserve` violates the
    /// constraint and every draft test fails; this assertion fails first.
    #[test]
    fn the_kinds_are_the_two_the_table_admits() {
        assert_eq!(Kind::Draft.as_str(), "draft");
        assert_eq!(Kind::Ask.as_str(), "ask");
    }
}
```

- [ ] **Step 2: Run it, see it fail**

Run: `git switch main && git pull && git switch -c feat/ai-draft-and-ledger`, add the file, `git push -u origin feat/ai-draft-and-ledger`, then
`w0-build feat/ai-draft-and-ledger 'cd api && cargo nextest run --lib ai::ledger; echo "EXIT=$?"'`
Expected: `cannot find function 'cost_micro_usd' in this scope`, `cannot find type 'Kind' in this scope`. `EXIT=101`.

- [ ] **Step 3: Write the migration**

Create `api/migrations/0006_ai_usage.sql` (0004 stays reserved for the parked localisation migration; 0005 is the export cooldown):

```sql
-- The AI usage ledger (AI design 2026-09-17, "Autofill from photo"; the money rules of
-- docs/strategy/2026-09-17-plan.md). One row per provider call, written BEFORE the call and
-- settled after it -- which is what makes the row a reservation as well as a record: two
-- concurrent calls cannot both spend the last free action, because the first one's row is
-- already there when the second one counts.
--
-- Additive, like every migration here.
create table ai_usage (
  id             uuid primary key,
  user_id        uuid not null references users (id) on delete cascade,
  -- Nullable, and set null rather than cascade: a deleted inventory must not take the cost of
  -- the calls it caused out of the ledger, because the bill for them was still paid.
  inventory_id   uuid references inventories (id) on delete set null,
  kind           text not null check (kind in ('draft','ask')),
  -- The provider and model as they were at the time, not a foreign key into the configuration:
  -- the configuration is environment and changes without telling anyone, and a ledger read a
  -- year later has to say what actually produced the numbers.
  provider       text not null,
  model          text not null,
  input_tokens   integer not null default 0 check (input_tokens >= 0),
  output_tokens  integer not null default 0 check (output_tokens >= 0),
  -- Micro-USD, because one token at $P per million tokens costs exactly P micro-USD, so every
  -- cost here is whole-number arithmetic two people can reproduce. NULL means the instance
  -- configured no price list -- "unknown", which is not the same statement as "free".
  cost_micro_usd bigint check (cost_micro_usd >= 0),
  -- True exactly when this row counted against a taste allowance and the instance's daily cap.
  -- An `all` instance and an address on TALDRO_AI_UNLIMITED_EMAILS both write false, so an
  -- exempt account never eats the ceiling the taste accounts share.
  taste          boolean not null default false,
  created_at     timestamptz not null default now()
);

-- What a person's own usage list reads.
create index ai_usage_user_idx on ai_usage (user_id, created_at desc);
-- The lifetime allowance: a count per user over taste rows only, which is the statement every
-- reservation under `taste` makes.
create index ai_usage_taste_user_idx on ai_usage (user_id) where taste;
-- The instance's daily cap: a count over one UTC day of taste rows.
create index ai_usage_taste_day_idx on ai_usage (created_at) where taste;
```

- [ ] **Step 4: Write the module's head and the arithmetic**

`api/src/ai/mod.rs`: add `pub mod ledger;`.

Create `api/src/ai/ledger.rs` above its `mod tests`:

```rust
//! `ai_usage`: one row per provider call, and the access rules that decide whether a call happens.
//!
//! The row is inserted before the provider is dialled and settled afterwards. That order is the
//! whole design: it is what makes "every provider call writes a row" true even for a call that
//! failed halfway, and it is what makes the taste allowance race-safe -- the reservation exists
//! before anything slow happens, so a second request counting the allowance sees it.

use sqlx::PgPool;
use uuid::Uuid;

use crate::ai::provider::Usage;
use crate::config::AiConfig;
use crate::error::AppResult;

/// Which AI action a row records. `Ask` has no endpoint in this slice; it is here because the
/// table's check constraint admits it and a ledger with one kind would have to be migrated the
/// day the second one arrives.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Draft,
    Ask,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Draft => "draft",
            Kind::Ask => "ask",
        }
    }
}

/// What one call cost, in micro-USD, or `None` when the instance configured no price list.
///
/// The identity this rests on: a token priced at `P` US dollars per million tokens costs `P`
/// micro-USD, so the whole cost is `input * price_input + output * price_output` with no scaling.
/// [`crate::config::Price`] holds the price as pico-USD per token -- the same figure times a
/// thousand -- so the sum is divided by 1e6 once, rounding half up, at the end.
pub fn cost_micro_usd(usage: Usage, ai: &AiConfig) -> Option<i64> {
    let (input_price, output_price) = (ai.price_input?, ai.price_output?);
    // A negative count is a provider bug and never a refund; a count nobody could have spent
    // saturates rather than wrapping into a plausible small number.
    let input = u64::try_from(usage.input_tokens).unwrap_or(0);
    let output = u64::try_from(usage.output_tokens).unwrap_or(0);
    let pico = input
        .saturating_mul(input_price.0)
        .saturating_add(output.saturating_mul(output_price.0));
    // Half up, once, at the end: two rows of the same call then always sum to the same total
    // however the call was split.
    let micro = pico.saturating_add(500_000) / 1_000_000;
    Some(i64::try_from(micro).unwrap_or(i64::MAX))
}
```

`reserve`, `settle`, `release` and `taste_remaining` arrive in Tasks 6 and 7; `PgPool` and `Uuid` are imported here so those tasks add functions and not imports. If clippy flags the two unused imports in this commit, move them into Task 6's diff instead — the gate step below is what decides.

- [ ] **Step 5: Run it, see it pass**

Run: `git push` then
`w0-build feat/ai-draft-and-ledger 'cd api && mise run db:migrate 2>/dev/null; cargo nextest run --lib ai::ledger; echo "EXIT=$?"'`
Expected: five unit tests pass, `EXIT=0`.

Then prove the migration applies against a real database:
`w0-build feat/ai-draft-and-ledger 'cd api && cargo nextest run --test db --test ci_database; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 6: The mutations**

1. In `cost_micro_usd`, `pico / 1_000_000_000` instead of the half-up division by `1_000_000` → `a_cost_is_the_tokens_times_the_price_in_micro_usd` fails on `assert_eq!(cost_micro_usd(Usage { input_tokens: 1200, output_tokens: 80 }, &ai), Some(3200))`.
2. Replace `pico.saturating_add(500_000) / 1_000_000` with `pico / 1_000_000` → `a_fraction_of_a_micro_usd_rounds_half_up` fails on `assert_eq!(cost_micro_usd(Usage { input_tokens: 1, output_tokens: 0 }, &ai), Some(1))`.
3. Replace the two `?` on the prices with `unwrap_or(Price(0))` → `no_price_list_means_no_cost_rather_than_a_free_call` fails on `assert_eq!(cost_micro_usd(Usage { input_tokens: 9, output_tokens: 9 }, &ai), None)`.
4. Replace `saturating_mul`/`saturating_add` with `*`/`+` → `absurd_token_counts_do_not_overflow_the_ledger` panics with `attempt to multiply with overflow`.
5. `Kind::Draft.as_str()` → `"drafts"` → `the_kinds_are_the_two_the_table_admits` fails on `assert_eq!(Kind::Draft.as_str(), "draft")`.

- [ ] **Step 7: Gate and commit**

Run: `w0-build feat/ai-draft-and-ledger 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add api/migrations/0006_ai_usage.sql api/src/ai/mod.rs api/src/ai/ledger.rs
git commit -m "feat(api): the ai_usage ledger table and its cost arithmetic"
```

---

## Task 6: `POST /inventories/{inv}/ai/draft`, the ledger row and the per-user rate limit

**Files:**
- Create: `api/src/ai/limit.rs`, `api/src/ai/handlers.rs`, `api/tests/ai_draft.rs`
- Modify: `api/src/ai/mod.rs` (`pub mod handlers; pub mod limit;` and `routes`), `api/src/ai/ledger.rs` (`Reservation`, `reserve`, `settle`, `release` — the `All` path only), `api/src/lib.rs` (`AppState.ai`, `AppState.ai_limiter`, `with_parts`, `ai()`, `api_routes`), `api/tests/common/mod.rs` (`App.ai`, `with_ai`, `with_ai_config`, `ai()`)
- Branch: `feat/ai-draft-and-ledger` (continues Task 5)

**Interfaces:**
- Produces `POST /api/v1/inventories/{inv}/ai/draft`, operationId `draft`, tag `ai`, body `DraftRequest { image: ImageWrite }`, answer `200 AiDraft`.
- Produces `ai::limit::UserLimiter::new(per_minute: u32)` and `fn take(&self, user: Uuid) -> Result<(), u64>` (the `Err` is whole seconds until a slot frees).
- Produces `ai::ledger::Reservation { pub id: Uuid, pub taste: bool }`, `reserve(state: &AppState, user_id: Uuid, inventory_id: Option<Uuid>, kind: Kind) -> AppResult<Reservation>`, `settle(pool: &PgPool, id: Uuid, usage: Usage, ai: &AiConfig) -> AppResult<()>`, `release(pool: &PgPool, id: Uuid) -> AppResult<()>`.
- Produces `AppState::with_parts(pool, config, mailer, ai)` and `AppState::ai(&self) -> Option<(&AiConfig, &Arc<dyn AiProvider>)>`.
- Consumes `images::decode::{decode_base64, probe}`, `inventories::extract::{Member, Editor}`, `error::AppJson`.

- [ ] **Step 1: The failing tests**

Create `api/tests/ai_draft.rs`:

```rust
//! `POST /inventories/{inv}/ai/draft`: who may ask, what the image rules are, what a provider
//! failure looks like, and the ledger row every call leaves behind.

mod common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::provider::Usage;
use taldro::config::Config;
use uuid::Uuid;

fn body() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/ai/draft")
}

async fn rows(pool: &PgPool) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
        .fetch_one(pool)
        .await
        .unwrap()
}

/// The happy path, end to end: the draft the provider produced, normalised by this API's rules,
/// with the model and the generic label the server configured -- and exactly one ledger row
/// carrying the provider's own token counts.
/// Mutation: drop the `settle` call -> the `input_tokens` assertion reads 0, not 1234.
#[sqlx::test]
async fn a_photo_becomes_a_draft_and_one_ledger_row(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let draft = app
        .post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(draft["name"], "Cordless drill");
    assert_eq!(draft["model"], "fake-vision");
    assert_eq!(draft["generic"], true);
    assert_eq!(
        draft["properties"].as_object().unwrap().len(),
        5,
        "the fake drafts six properties; at most five reach a client"
    );
    assert_eq!(draft["tags"], json!(["tool", "power", "cordless"]));
    assert_eq!(draft["serial"], "SN-4711");
    assert_eq!(app.ai().calls(), 1);

    let row = sqlx::query_as::<_, (Uuid, Option<Uuid>, String, String, String, i32, i32, Option<i64>, bool)>(
        "select user_id, inventory_id, kind, provider, model, input_tokens, output_tokens,
                cost_micro_usd, taste from ai_usage",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(row.0, s.user_id);
    assert_eq!(row.1, Some(s.inventory_id));
    assert_eq!(row.2, "draft");
    assert_eq!(row.3, "fake");
    assert_eq!(row.4, "fake-vision");
    assert_eq!(row.5, 1234, "the provider's own input count, not one this API computed");
    assert_eq!(row.6, 87);
    assert_eq!(row.7, None, "no price list is configured, so the cost is unknown");
    assert!(!row.8, "an `all` instance spends no taste allowance");
}

/// The photo that reaches the provider is the file that was uploaded: not a thumbnail, not a
/// re-encode, and typed by what its own bytes say rather than by what the client claimed.
/// Mutation: send the thumbnail instead -> the byte-equality assertion fails.
#[sqlx::test]
async fn the_provider_is_handed_the_uploaded_file(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let uploaded = png_base64();
    app.post(
        &path(s.inventory_id),
        &s.token,
        json!({ "image": { "base64": uploaded, "mime": "image/jpeg" } }),
    )
    .await
    .expect(StatusCode::OK);
    let (mime, bytes) = app.ai().last_photo().expect("the provider was called");
    assert_eq!(mime, "image/png", "the type is sniffed, never the client's word");
    use base64::Engine;
    assert_eq!(
        base64::engine::general_purpose::STANDARD.encode(&bytes),
        uploaded,
        "the bytes the provider saw are the bytes that were uploaded"
    );
}

/// A server with no provider offers nothing: 503 with the reason a client reads, no provider call
/// and no row. This is the "unset means no behaviour change" rule at its sharpest.
/// Mutation: drop the `ok_or(AppError::AiDisabled)` -> the handler panics or answers 500, and the
/// `assert_eq!(res.json()["error"]["details"]["reason"], "ai_disabled")` fails.
#[sqlx::test]
async fn without_a_provider_the_route_is_503_ai_disabled(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::SERVICE_UNAVAILABLE, "{}", res.text());
    assert_eq!(res.code(), "unavailable");
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_disabled");
    assert_eq!(res.headers["retry-after"], "1");
    assert_eq!(rows(&pool).await, 0, "a server with no AI writes no ledger");
}

/// Drafting is a write in everything but name: it spends the instance's money and fills a form
/// somebody is about to save. A viewer may not.
/// Mutation: `Member<Viewer>` -> the viewer's 403 becomes a 200 and the first assertion fails.
#[sqlx::test]
async fn a_viewer_may_not_draft_and_a_stranger_sees_no_inventory(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let viewer = direct_member(&pool, s.inventory_id, "viewer@example.com", "viewer").await;
    let res = app.post(&path(s.inventory_id), &viewer.token, body()).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden");
    let editor = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    app.post(&path(s.inventory_id), &editor.token, body())
        .await
        .expect(StatusCode::OK);
    let other = App::with_ai(pool.clone());
    let elsewhere = create_inventory(&other, &s, "Shed").await;
    let res = other.post(&path(elsewhere), &viewer.token, body()).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "a non-member is told nothing exists");
    assert_eq!(app.ai().calls(), 1, "only the editor's call reached the provider");
}

/// The image rules are the item endpoints' rules, and they apply before anything is reserved or
/// spent: a body that is not base64 is a 400, a GIF is a 415, a file past the byte limit is a 413.
/// Mutation: skip `probe` -> the GIF is handed to the provider and the 415 assertion fails.
#[sqlx::test]
async fn the_image_limits_are_the_item_limits_and_they_bite_first(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let cases = [
        (json!({"image": {"base64": "not base64!!"}}), StatusCode::BAD_REQUEST),
        (json!({"image": {"base64": "R0lGODlhAQABAAAAACw="}}), StatusCode::UNSUPPORTED_MEDIA_TYPE),
        (
            json!({"image": {"base64": "A".repeat(4 * (Config::for_tests().max_image_bytes + 1024) / 3)}}),
            StatusCode::PAYLOAD_TOO_LARGE,
        ),
    ];
    for (body, status) in cases {
        let res = app.post(&path(s.inventory_id), &s.token, body).await;
        assert_eq!(res.status, status, "{}", res.text());
    }
    assert_eq!(app.ai().calls(), 0, "no provider call for an image this API would not store");
    assert_eq!(rows(&pool).await, 0, "and no reservation either");
}

/// A provider that answered and did not draft: 502 with the spec's reason, nothing of the
/// provider's own words in the body, and -- because those tokens were spent -- a settled row.
/// Mutation: answer `AppError::Internal` -> the `bad_gateway` assertion fails.
#[sqlx::test]
async fn a_billed_upstream_failure_is_502_and_still_costs_a_row(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai().fail_upstream(
        "quota exceeded for organisation acme, contact sales@example.com",
        Some(Usage { input_tokens: 1200, output_tokens: 4 }),
    );
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(res.code(), "bad_gateway");
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_provider");
    let text = res.text();
    assert!(!text.contains("acme") && !text.contains("sales@"), "nothing of the provider is echoed: {text}");
    let (input, output) = sqlx::query_as::<_, (i32, i32)>(
        "select input_tokens, output_tokens from ai_usage",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!((input, output), (1200, 4), "tokens were spent, so the ledger says so");
}

/// A failure that cost nothing costs nothing: a timeout and a non-2xx both leave no row at all,
/// so nobody's allowance pays for a provider that was down.
/// Mutation: settle instead of release -> `assert_eq!(rows(&pool).await, 0)` fails.
#[sqlx::test]
async fn an_unbilled_failure_leaves_no_row(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    for prepare in [0, 1] {
        if prepare == 0 {
            app.ai().fail_timeout();
        } else {
            app.ai().fail_upstream("the provider answered 503", None);
        }
        let res = app.post(&path(s.inventory_id), &s.token, body()).await;
        assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
        assert_eq!(rows(&pool).await, 0, "nothing was billed, so nothing is charged");
    }
}

/// A draft with no name is a provider failure, not a form: there would be nothing to show and
/// nothing to correct.
/// Mutation: let `normalise`'s `Err` through as a 200 -> the status assertion fails.
#[sqlx::test]
async fn a_nameless_draft_is_an_upstream_failure(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai().set_body(r#"{"name":"   "}"#);
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(rows(&pool).await, 1, "the call was billed even though it drafted nothing");
}

/// `TALDRO_AI_DRAFTS_PER_MIN` per user, and the 429 says when to come back both in the body and
/// in the header a client library reads.
/// Mutation: drop the `take` call -> the third request is a 200 and the status assertion fails.
#[sqlx::test]
async fn the_rate_limit_is_per_user_and_says_when_to_return(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("ai on").drafts_per_min = 2;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let other = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    for _ in 0..2 {
        app.post(&path(s.inventory_id), &s.token, body())
            .await
            .expect(StatusCode::OK);
    }
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    let seconds = res.json()["error"]["details"]["retry_after_seconds"].as_u64().unwrap();
    assert!((1..=60).contains(&seconds), "a minute's window, never zero: {seconds}");
    assert_eq!(res.headers["retry-after"], seconds.to_string().as_str());
    assert_eq!(app.ai().calls(), 2, "a refused request never reaches the provider");
    app.post(&path(s.inventory_id), &other.token, body())
        .await
        .expect(StatusCode::OK, );
    assert_eq!(app.ai().calls(), 3, "the limit is per user, not per server");
}
```

And in `api/src/ai/limit.rs`, the unit tests of the window itself:

```rust
#[cfg(test)]
mod tests {
    use super::*;

    /// n per window, then a refusal that names whole seconds -- never zero, which reads as "now"
    /// and is what turns a limit into a hot loop.
    /// Mutation: return `Ok(())` unconditionally -> the third `take` succeeds and `is_err` fails.
    #[test]
    fn a_user_gets_n_slots_a_window_and_then_a_wait() {
        let limiter = UserLimiter::new(2);
        let user = Uuid::now_v7();
        assert!(limiter.take(user).is_ok());
        assert!(limiter.take(user).is_ok());
        let wait = limiter.take(user).expect_err("the third is refused");
        assert!((1..=60).contains(&wait), "{wait}");
        assert!(limiter.take(Uuid::now_v7()).is_ok(), "another user has their own slots");
    }

    /// The map cannot grow for ever: an account that took a slot and left is forgotten once its
    /// window has passed, or a server open to registration would leak one entry per account.
    /// Mutation: never remove an empty deque -> `assert_eq!(limiter.tracked(), 0)` fails.
    #[test]
    fn a_user_whose_window_has_passed_is_forgotten() {
        let limiter = UserLimiter::with_window(2, Duration::from_millis(1));
        let user = Uuid::now_v7();
        assert!(limiter.take(user).is_ok());
        assert_eq!(limiter.tracked(), 1);
        std::thread::sleep(Duration::from_millis(5));
        assert!(limiter.take(user).is_ok(), "the window has passed");
        limiter.forget_stale();
        std::thread::sleep(Duration::from_millis(5));
        limiter.forget_stale();
        assert_eq!(limiter.tracked(), 0);
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build feat/ai-draft-and-ledger 'cd api && cargo nextest run --test ai_draft --lib ai::limit; echo "EXIT=$?"'`
Expected: compilation fails — `no function or associated item named 'with_ai' found for struct 'App'`, `cannot find type 'UserLimiter'`. `EXIT=101`.

- [ ] **Step 3: Implement the limiter**

Create `api/src/ai/limit.rs`:

```rust
//! The per-user rate limit on AI actions: `TALDRO_AI_DRAFTS_PER_MIN` requests a minute, in memory.
//!
//! In memory and therefore per replica, which the design accepts for the mail limiter too: the
//! rule is a brake on one person's phone taking forty photographs a minute, not a budget -- the
//! budget is the ledger, and that is in Postgres where every replica sees it.
//!
//! One `Mutex<HashMap<..>>` rather than a lock-free structure: it is taken once per AI request,
//! for the length of a deque push, against a handler that is about to spend a second on a network
//! round trip.

use std::collections::{HashMap, VecDeque};
use std::sync::Mutex;
use std::time::{Duration, Instant};
use uuid::Uuid;

/// The window the configuration is expressed in.
pub const WINDOW: Duration = Duration::from_secs(60);

/// Entries above which a `take` also sweeps every user whose window has passed. High enough that
/// no ordinary instance ever reaches it, low enough that a flood of accounts cannot grow this map
/// without bound.
const SWEEP_AT: usize = 10_000;

pub struct UserLimiter {
    per_window: u32,
    window: Duration,
    seen: Mutex<HashMap<Uuid, VecDeque<Instant>>>,
}

impl UserLimiter {
    pub fn new(per_window: u32) -> UserLimiter {
        UserLimiter::with_window(per_window, WINDOW)
    }

    /// The window as a parameter only so a test need not wait a minute to see the window pass.
    pub fn with_window(per_window: u32, window: Duration) -> UserLimiter {
        UserLimiter {
            per_window: per_window.max(1),
            window,
            seen: Mutex::new(HashMap::new()),
        }
    }

    /// Takes one slot for `user`, or says how many whole seconds are left until the oldest
    /// attempt in the window falls out of it. Never zero: a `Retry-After: 0` reads as "now".
    pub fn take(&self, user: Uuid) -> Result<(), u64> {
        let now = Instant::now();
        let mut seen = self.seen.lock().expect("the AI limiter");
        if seen.len() > SWEEP_AT {
            seen.retain(|_, attempts| attempts.iter().any(|at| now.duration_since(*at) < self.window));
        }
        let attempts = seen.entry(user).or_default();
        while attempts
            .front()
            .is_some_and(|at| now.duration_since(*at) >= self.window)
        {
            attempts.pop_front();
        }
        if attempts.len() < self.per_window as usize {
            attempts.push_back(now);
            return Ok(());
        }
        let oldest = *attempts.front().expect("full, so not empty");
        let left = self.window.saturating_sub(now.duration_since(oldest));
        // An empty deque would be a user this map need not remember; a full one is not, so the
        // entry stays and the sweep above is what eventually drops it.
        Err(left.as_secs().max(1))
    }

    /// Drops every user whose window has passed. Called by the sweep above; public for the test
    /// that proves the map does not grow for ever.
    pub fn forget_stale(&self) {
        let now = Instant::now();
        let mut seen = self.seen.lock().expect("the AI limiter");
        seen.retain(|_, attempts| attempts.iter().any(|at| now.duration_since(*at) < self.window));
    }

    /// How many users this limiter is holding. For the test above and nothing else.
    pub fn tracked(&self) -> usize {
        self.seen.lock().expect("the AI limiter").len()
    }
}
```

- [ ] **Step 4: Implement the state, the reservation and the handler**

`api/src/lib.rs`, `AppState`:

```rust
    /// What drafts from a photo, or `None` when `TALDRO_AI_PROVIDER` is unset and every AI
    /// feature is off. Always present together with `config.ai`; `ai()` hands out the pair.
    pub ai: Option<Arc<dyn ai::provider::AiProvider>>,
    /// One per process, shared by every clone of the state: the per-user brake on AI actions.
    pub ai_limiter: Arc<ai::limit::UserLimiter>,
```

and, replacing the body of `with_mailer`:

```rust
    /// The state with a mailer of the caller's choosing and no AI: what the mail tests build.
    pub fn with_mailer(
        pool: sqlx::PgPool,
        config: config::Config,
        mailer: Option<Arc<dyn mail::Mailer>>,
    ) -> AppState {
        AppState::with_parts(pool, config, mailer, None)
    }

    /// Every optional part, chosen by the caller. One constructor with four arguments rather than
    /// four constructors with two: the tests need mail without AI, AI without mail, and neither,
    /// and a constructor per combination is a combinatorial pile nobody keeps in step.
    pub fn with_parts(
        pool: sqlx::PgPool,
        config: config::Config,
        mailer: Option<Arc<dyn mail::Mailer>>,
        ai: Option<Arc<dyn ai::provider::AiProvider>>,
    ) -> AppState {
        let budget = capacity::Budget::new(capacity::BLOCKING_BUDGET_MIB, config.blocking_wait);
        // Sized from the configuration it was built with. A limiter on a server with no provider
        // is never consulted, so 1 is the honest value for "not in use".
        let ai_limiter = Arc::new(ai::limit::UserLimiter::new(
            config.ai.as_ref().map_or(1, |a| a.drafts_per_min),
        ));
        AppState {
            pool,
            config: Arc::new(config),
            budget,
            mailer,
            ai,
            ai_limiter,
        }
    }

    /// The AI configuration and the provider, together or not at all -- the same pairing `mail()`
    /// makes, and for the same reason: a handler asking this is about to spend money, and a
    /// configuration with no provider behind it would let it reserve an action for a call that
    /// can never leave. Every AI route starts here and answers [`error::AppError::AiDisabled`]
    /// on `None`.
    pub fn ai(&self) -> Option<(&config::AiConfig, &Arc<dyn ai::provider::AiProvider>)> {
        self.config.ai.as_ref().zip(self.ai.as_ref())
    }
```

`AppState::new` builds the provider beside the mailer:

```rust
        let ai = match &config.ai {
            Some(cfg) => Some(ai::provider::build(cfg)?),
            None => None,
        };
        Ok(AppState::with_parts(pool, config, mailer, ai))
```

`api_routes` gains the two routers:

```rust
        .merge(ai::routes(image_body_limit))
        .merge(ai::user_routes())
```

`api/src/ai/mod.rs` gains:

```rust
use axum::extract::DefaultBodyLimit;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

/// `image_body_limit` is `Config::body_limit()`, the same limit item create and update carry: a
/// draft is sent the same compressed JPEG an item is, so it needs the same room and nothing else
/// on this router does.
pub fn routes(image_body_limit: usize) -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::draft))
        .layer(DefaultBodyLimit::max(image_body_limit))
}

/// The routes that are not scoped to one inventory, which keep the small default body limit.
pub fn user_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new().routes(routes!(handlers::my_ai))
}
```

(`handlers::my_ai` arrives in Task 8; until then `user_routes` returns `OpenApiRouter::new()` and the `routes!` line is added there.)

`api/src/ai/ledger.rs` gains the reservation — the `All` path only in this task:

```rust
/// A row already in `ai_usage`, waiting for the call it is about to pay for.
#[derive(Clone, Copy, Debug)]
pub struct Reservation {
    pub id: Uuid,
    /// Whether this row counted against a taste allowance. `settle` and `release` do not care;
    /// the field is here so a handler can say so in a log line.
    pub taste: bool,
}

/// Decides whether this caller may spend an AI action and, when they may, writes the row that
/// says they did -- before the provider is dialled, which is what makes the decision hold.
pub async fn reserve(
    state: &AppState,
    user_id: Uuid,
    inventory_id: Option<Uuid>,
    kind: Kind,
) -> AppResult<Reservation> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    let id = Uuid::now_v7();
    // `all`: the instance is somebody's own and their own key pays for it, so there is no
    // allowance to count and nothing to serialise -- one insert, and the ledger is a record
    // rather than a gate.
    sqlx::query!(
        "insert into ai_usage (id, user_id, inventory_id, kind, provider, model, taste)
         values ($1, $2, $3, $4, $5, $6, false)",
        id,
        user_id,
        inventory_id,
        kind.as_str(),
        provider.name(),
        provider.model(),
    )
    .execute(&state.pool)
    .await?;
    let _ = ai;
    Ok(Reservation { id, taste: false })
}

/// Writes what the call actually cost onto its row.
pub async fn settle(pool: &PgPool, id: Uuid, usage: Usage, ai: &AiConfig) -> AppResult<()> {
    let cost = cost_micro_usd(usage, ai);
    sqlx::query!(
        "update ai_usage set input_tokens = $2, output_tokens = $3, cost_micro_usd = $4
         where id = $1",
        id,
        i32::try_from(usage.input_tokens).unwrap_or(i32::MAX),
        i32::try_from(usage.output_tokens).unwrap_or(i32::MAX),
        cost,
    )
    .execute(pool)
    .await?;
    Ok(())
}

/// Hands the action back: the call cost nothing, so it charges nothing. The row is deleted rather
/// than zeroed, because a row of zeroes reads as a call that was free and this was a call that
/// never happened.
pub async fn release(pool: &PgPool, id: Uuid) -> AppResult<()> {
    sqlx::query!("delete from ai_usage where id = $1", id)
        .execute(pool)
        .await?;
    Ok(())
}
```

with `use crate::AppState;` and `use crate::error::{AppError, AppResult};` at the top.

Create `api/src/ai/handlers.rs`:

```rust
use axum::Json;
use axum::extract::State;
use serde::Deserialize;

use crate::AppState;
use crate::ai::draft::AiDraft;
use crate::ai::ledger::{self, Kind};
use crate::ai::prompt;
use crate::ai::provider::{AiError, Photo};
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::model::ImageWrite;

/// One photograph. The same `image` object item create and update take, so a client that already
/// compresses a JPEG for an item sends exactly that.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DraftRequest {
    pub image: ImageWrite,
}

/// Draft an item from a photograph.
///
/// The order of this handler is the whole rule set, and every step of it is before the expensive
/// one: no provider means nothing to offer, the limiter is a brake on one person's phone, the
/// image is checked by the item rules so nothing is reserved for a file this API would not store,
/// and only then is an action reserved and the provider dialled.
#[utoipa::path(post, path = "/inventories/{inv}/ai/draft", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = DraftRequest,
    responses((status = 200, description = "The drafted item; nothing is saved until the client writes it", body = AiDraft),
              (status = 400, description = "bad_request: the inventory id is not a UUID, the body is not valid JSON, or image.base64 is not base64", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required. With details.reason ai_allowance_used the account has spent its free AI actions; with email_unverified the address is not confirmed and this server grants AI to confirmed accounts only", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body or the inline image exceeds the byte limit, or the image is over 8 000 000 pixels (width times height)", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG", body = ErrorBody),
              (status = 429, description = "rate_limited: more drafts per minute than TALDRO_AI_DRAFTS_PER_MIN; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured on this server; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn draft(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<DraftRequest>,
) -> AppResult<Json<AiDraft>> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    state
        .ai_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited { retry_after_seconds })?;

    // The item rules, applied off the runtime: base64 of megabytes is CPU-bound, and the header
    // read is what answers 415 and the pixel 413 without decoding one pixel. Deliberately NOT a
    // full decode -- a draft stores nothing, so there is no thumbnail to make and no reason to
    // take permits from the memory budget for pixels nobody will keep.
    let max_bytes = state.config.max_image_bytes;
    let image = req.image;
    let photo = tokio::task::spawn_blocking(move || {
        let bytes = crate::images::decode::decode_base64(&image.base64, max_bytes)?;
        drop(image);
        let probe = crate::images::decode::probe(&bytes)?;
        Ok::<_, AppError>(Photo { mime: probe.mime, bytes })
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))??;

    let reservation = ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Draft).await?;
    match provider.draft(prompt::SYSTEM, prompt::USER, &photo).await {
        Ok((raw, usage)) => {
            // Settled before the draft is normalised: the tokens were spent whatever this API
            // makes of what came back.
            ledger::settle(&state.pool, reservation.id, usage, ai).await?;
            crate::ai::draft::normalise(raw, provider.model(), ai.generic)
                .map(Json)
                .map_err(|reason| {
                    tracing::warn!(reason, provider = provider.name(), "the provider drafted nothing usable");
                    metrics::counter!("taldro_ai_failures_total").increment(1);
                    AppError::AiUpstream
                })
        }
        Err(e) => {
            // The message is a third party's prose about a request the caller never made: it goes
            // to the log, where the request id is already a field of the surrounding span, and
            // nowhere near the response.
            tracing::warn!(error = %e, provider = provider.name(), model = provider.model(), "the AI provider failed");
            metrics::counter!("taldro_ai_failures_total").increment(1);
            match e.usage() {
                Some(usage) => ledger::settle(&state.pool, reservation.id, usage, ai).await?,
                None => ledger::release(&state.pool, reservation.id).await?,
            }
            Err(AppError::AiUpstream)
        }
    }
}
```

`api/src/ai/mod.rs`: add `pub mod handlers;` and `pub mod limit;`.

- [ ] **Step 5: Implement the harness helpers**

`api/tests/common/mod.rs`, on `App`:

```rust
    /// The fake provider this app drafts with, when it was built with `App::with_ai`; `None`
    /// means AI is off, as `Config::for_tests` has it.
    pub ai: Option<Arc<FakeProvider>>,
```

and the two constructors plus the accessor:

```rust
    /// The app with AI on, answered by a fake this returns through `ai()`.
    pub fn with_ai(pool: PgPool) -> App {
        App::with_ai_config(pool, Config::for_tests_with_ai())
    }

    /// `with_ai` with one value of the AI configuration changed: the allowance, the daily cap,
    /// the prices, the rate limit.
    pub fn with_ai_config(pool: PgPool, config: Config) -> App {
        let ai_config = config.ai.clone().expect("with_ai_config needs AI on");
        let provider = Arc::new(FakeProvider::new(&ai_config.model));
        let app_pool = app_pool(&pool, &config);
        let state = AppState::with_parts(
            app_pool,
            config,
            None,
            Some(provider.clone() as Arc<dyn AiProvider>),
        );
        App {
            router: router(state.clone()),
            state,
            mail: None,
            ai: Some(provider),
        }
    }

    /// The fake this app drafts with. Panics on an app built without AI, which is a test
    /// asserting about drafts on a server that has none.
    pub fn ai(&self) -> &FakeProvider {
        self.ai.as_deref().expect("built with App::with_ai")
    }
```

Add `ai: None` to the `App { .. }` literals in `on_pool` and `with_mail_config`, and the imports `use taldro::ai::fake::FakeProvider; use taldro::ai::provider::AiProvider;`.

- [ ] **Step 6: Run them, see them pass**

Run: `git push` then
`w0-build feat/ai-draft-and-ledger 'cd api && cargo sqlx prepare && cargo nextest run --test ai_draft --lib ai::limit; echo "EXIT=$?"'`
Expected: nine integration tests and two limiter unit tests pass, `EXIT=0`. Copy back only `api/.sqlx/` from the build host.

- [ ] **Step 7: The mutations**

1. In `draft`, delete the `ledger::settle` call in the `Ok` arm → `a_photo_becomes_a_draft_and_one_ledger_row` fails on `assert_eq!(row.5, 1234, "the provider's own input count, not one this API computed")`.
2. `Member<Editor>` → `Member<Viewer>` → `a_viewer_may_not_draft_and_a_stranger_sees_no_inventory` fails on `assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text())`.
3. Delete the `probe` call and hardcode `mime: "image/jpeg"` → `the_image_limits_are_the_item_limits_and_they_bite_first` fails on `assert_eq!(res.status, status, "{}", res.text())` for the GIF row.
4. In the `Err` arm, always `settle` → `an_unbilled_failure_leaves_no_row` fails on `assert_eq!(rows(&pool).await, 0, "nothing was billed, so nothing is charged")`.
5. Delete the `state.ai_limiter.take(...)` line → `the_rate_limit_is_per_user_and_says_when_to_return` fails on `assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text())`.
6. In `draft`'s `Ok` arm, map `normalise`'s `Err` to `Json(AiDraft { ..Default })` → `a_nameless_draft_is_an_upstream_failure` fails on `assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text())`.
7. In `UserLimiter::forget_stale`, replace the body with `()` → `a_user_whose_window_has_passed_is_forgotten` fails on `assert_eq!(limiter.tracked(), 0)`.

- [ ] **Step 8: Gate and commit**

Run: `w0-build feat/ai-draft-and-ledger 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo sqlx prepare --check; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add api/src/lib.rs api/src/ai/mod.rs api/src/ai/limit.rs api/src/ai/handlers.rs \
        api/src/ai/ledger.rs api/tests/ai_draft.rs api/tests/common/mod.rs api/.sqlx
git commit -m "feat(api): POST /inventories/{inv}/ai/draft, its ledger row and its rate limit"
```

---

## Task 7: The access check — taste, the daily cap, the unlimited list, race-safe

**Files:**
- Create: `api/tests/ai_access.rs`
- Modify: `api/src/ai/ledger.rs` (`reserve` gains the `Taste` branch; `taste_remaining`), `api/tests/common/mod.rs` (`unverify`)
- Branch: `feat/ai-draft-and-ledger` (continues Task 6)

**Interfaces:**
- Produces `ai::ledger::ADVISORY_CLASS: i32 = 2` and `ADVISORY_KEY: i32 = 0` — the two halves of `pg_advisory_xact_lock(2, 0)`, the lock every taste reservation serialises on.
- Produces `ai::ledger::taste_remaining(pool: &PgPool, ai: &AiConfig, user_id: Uuid, email: &str) -> AppResult<Option<i64>>`.
- Produces `common::unverify(pool: &PgPool, user_id: Uuid)`.
- Consumes `common::wait_until_lock_blocked`, `common::LOCK_WAIT`, `common::acquire`.

- [ ] **Step 1: The failing tests**

Create `api/tests/ai_access.rs`:

```rust
//! Who may spend an AI action on a `taste` instance, and what happens when the answer is no.
//!
//! These are the money rules: a verified account gets a fixed number of AI actions for its
//! lifetime, the instance has a daily ceiling, and a named address is exempt until plan keys
//! exist. Every one of them is decided BEFORE a provider is dialled, and the one that can be
//! raced is proved against a lock rather than against a stopwatch.

mod common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::config::{AiAccess, Config};
use uuid::Uuid;

fn body() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

fn taste(actions: u32, daily_cap: u32, unlimited: &[&str]) -> Config {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = actions;
    ai.taste_daily_cap = daily_cap;
    ai.unlimited_emails = unlimited.iter().map(|e| (*e).to_string()).collect();
    config
}

async fn taste_rows(pool: &PgPool) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from ai_usage where taste")
        .fetch_one(pool)
        .await
        .unwrap()
}

/// The allowance is a lifetime one and it is counted from the ledger, so it cannot drift from what
/// was actually spent. The last refusal names the reason a client shows.
/// Mutation: compare `used > actions` instead of `used >= actions` -> the third draft succeeds and
/// `assert_eq!(res.status, StatusCode::FORBIDDEN, ...)` fails.
#[sqlx::test]
async fn a_taste_account_gets_its_actions_and_then_a_403(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(2, 500, &[]));
    let s = bootstrap(&app).await;
    for _ in 0..2 {
        app.post(&format!("/inventories/{}/ai/draft", s.inventory_id), &s.token, body())
            .await
            .expect(StatusCode::OK);
    }
    let res = app
        .post(&format!("/inventories/{}/ai/draft", s.inventory_id), &s.token, body())
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden");
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_allowance_used");
    assert_eq!(app.ai().calls(), 2, "a refused request never reaches the provider");
    assert_eq!(taste_rows(&pool).await, 2, "and never writes a row either");
}

/// The daily cap is the instance's, not the account's: a second account on a spent day is told
/// "not now", which is what 503 already means, rather than "not you".
/// Mutation: count the caller's rows instead of the instance's -> the second account's draft is a
/// 200 and `assert_eq!(res.status, StatusCode::SERVICE_UNAVAILABLE, ...)` fails.
#[sqlx::test]
async fn the_daily_cap_is_the_whole_instance_and_is_503_ai_busy(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(25, 1, &[]));
    let s = bootstrap(&app).await;
    let other = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    app.post(&format!("/inventories/{}/ai/draft", s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK);
    let res = app
        .post(&format!("/inventories/{}/ai/draft", s.inventory_id), &other.token, body())
        .await;
    assert_eq!(res.status, StatusCode::SERVICE_UNAVAILABLE, "{}", res.text());
    assert_eq!(res.code(), "unavailable");
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_busy");
    assert_eq!(res.headers["retry-after"], "1");
    // Yesterday's rows are yesterday's: the cap is a UTC day, not a rolling window.
    sqlx::query("update ai_usage set created_at = now() - interval '2 days'")
        .execute(&pool)
        .await
        .unwrap();
    app.post(&format!("/inventories/{}/ai/draft", s.inventory_id), &other.token, body())
        .await
        .expect(StatusCode::OK);
}

/// An address on the unlimited list is exempt from both counters, and its rows carry `taste
/// false` -- so an exempt account never eats the ceiling the taste accounts share.
/// Mutation: write `taste = true` for an unlimited caller -> the `taste_rows` assertion reads 3.
#[sqlx::test]
async fn an_unlimited_address_spends_neither_counter(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(1, 1, &["owner@example.com"]));
    let s = bootstrap(&app).await;
    for _ in 0..3 {
        app.post(&format!("/inventories/{}/ai/draft", s.inventory_id), &s.token, body())
            .await
            .expect(StatusCode::OK);
    }
    assert_eq!(taste_rows(&pool).await, 0, "no row of theirs counts against anything");
    assert_eq!(
        sqlx::query_scalar::<_, i64>("select count(*) from ai_usage").fetch_one(&pool).await.unwrap(),
        3,
        "but every call is still in the ledger, because every call was still paid for"
    );
    // And the cap they did not spend is still there for somebody else.
    let other = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    app.post(&format!("/inventories/{}/ai/draft", s.inventory_id), &other.token, body())
        .await
        .expect(StatusCode::OK);
}

/// A `taste` instance grants AI to confirmed addresses only: verification is what stops one
/// person collecting allowances by the dozen. An `all` instance asks nothing of the sort.
/// Mutation: drop the verified check -> the first assertion reads 200.
#[sqlx::test]
async fn an_unverified_address_is_refused_under_taste_and_not_under_all(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(25, 500, &[]));
    let s = bootstrap(&app).await;
    unverify(&pool, s.user_id).await;
    let res = app
        .post(&format!("/inventories/{}/ai/draft", s.inventory_id), &s.token, body())
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "email_unverified");
    assert_eq!(app.ai().calls(), 0);

    let open = App::with_ai(pool.clone());
    open.post(&format!("/inventories/{}/ai/draft", s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK);
}

/// The race, proved against the lock rather than against a stopwatch.
///
/// The test holds `pg_advisory_xact_lock(2, 0)` on a transaction of its own, fires a draft, and
/// waits for that request to queue on the lock -- which is the proof that the reservation takes
/// it. While the request is queued the test spends the last action itself and commits; the
/// request then re-reads the count UNDER the lock and finds the allowance gone.
///
/// Mutation: remove the `pg_advisory_xact_lock` statement from `reserve` -> nothing ever queues,
/// and `wait_until_lock_blocked` panics with "nothing was waiting on a lock within ...: the
/// request under test never queued".
#[sqlx::test]
async fn two_calls_cannot_both_spend_the_last_action(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), taste(1, 500, &[]));
    let s = bootstrap(&app).await;
    let mut holder = acquire(&pool).await;
    let mut tx = holder.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock($1, $2)")
        .bind(taldro::ai::ledger::ADVISORY_CLASS)
        .bind(taldro::ai::ledger::ADVISORY_KEY)
        .execute(&mut *tx)
        .await
        .unwrap();

    let token = s.token.clone();
    let inv = s.inventory_id;
    let router = app.router.clone();
    let request = tokio::spawn(async move {
        let app = App { router, state: app.state.clone(), mail: None, ai: app.ai.clone() };
        app.post(&format!("/inventories/{inv}/ai/draft"), &token, body()).await
    });
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;

    // The other caller, who got there first: the single action, spent inside the lock this test
    // is holding.
    sqlx::query(
        "insert into ai_usage (id, user_id, kind, provider, model, taste)
         values ($1, $2, 'draft', 'fake', 'fake-vision', true)",
    )
    .bind(Uuid::now_v7())
    .bind(s.user_id)
    .execute(&mut *tx)
    .await
    .unwrap();
    tx.commit().await.unwrap();

    let res = request.await.unwrap();
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_allowance_used");
    assert_eq!(taste_rows(&pool).await, 1, "one action, spent once");
}

/// The cost arithmetic, through the whole path: the fake reports 1234 input and 87 output tokens,
/// the instance prices them at $2 and $10 per million, so the row reads 1234*2 + 87*10 = 3338
/// micro-USD -- a third of a US cent for a draft.
/// Mutation: swap the two prices in `cost_micro_usd` -> the row reads 12 427 and this fails.
#[sqlx::test]
async fn a_priced_instance_writes_the_cost_of_every_call(pool: PgPool) {
    let mut config = taste(25, 500, &[]);
    let ai = config.ai.as_mut().expect("ai on");
    ai.price_input = Some(taldro::config::parse_price("2").unwrap());
    ai.price_output = Some(taldro::config::parse_price("10").unwrap());
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    app.post(&format!("/inventories/{}/ai/draft", s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK);
    let cost = sqlx::query_scalar::<_, Option<i64>>("select cost_micro_usd from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(cost, Some(3338));
}
```

In `api/tests/common/mod.rs`, add the helper:

```rust
/// Takes a user's confirmation away. `Config::for_tests` has mail off, and registration marks an
/// account verified when there is no relay that could ever confirm it -- so a test about the
/// unverified case has to make one.
pub async fn unverify(pool: &PgPool, user_id: Uuid) {
    let mut conn = acquire(pool).await;
    sqlx::query("update users set email_verified_at = null where id = $1")
        .bind(user_id)
        .execute(&mut *conn)
        .await
        .unwrap();
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build feat/ai-draft-and-ledger 'cd api && cargo nextest run --test ai_access; echo "EXIT=$?"'`
Expected: `cannot find value 'ADVISORY_CLASS' in module 'taldro::ai::ledger'`; once that compiles, every taste test fails with `200 OK` where a 403 or 503 was expected, because `reserve` has only the `All` branch. `EXIT=101`.

- [ ] **Step 3: Implement the taste branch**

Replace `reserve` in `api/src/ai/ledger.rs`:

```rust
/// The advisory-lock namespace AI reservations serialise on. `1` is the registration lock in
/// `auth::handlers::register`; `2` is this.
pub const ADVISORY_CLASS: i32 = 2;

/// The second half of the key. One fixed value rather than a hash of the user id, deliberately:
/// the daily cap is a count over the WHOLE instance, so a per-user lock would serialise the
/// allowance and leave the cap racing. One lock held for three short statements against a handler
/// that is about to spend a second on a network round trip is a queue nobody can measure.
pub const ADVISORY_KEY: i32 = 0;

/// Decides whether this caller may spend an AI action and, when they may, writes the row that
/// says they did -- before the provider is dialled, which is what makes the decision hold.
///
/// Under `all` that is one insert: the instance is somebody's own and their own key pays for it,
/// so there is no allowance to count and nothing to serialise.
///
/// Under `taste` it is one transaction holding [`ADVISORY_KEY`]: read the account, refuse an
/// unconfirmed address, count this account's taste rows, count the instance's taste rows for this
/// UTC day, and insert. Every read and the insert are inside the lock, so two calls arriving
/// together cannot both see the last action free -- the first one's row is committed before the
/// second one counts.
pub async fn reserve(
    state: &AppState,
    user_id: Uuid,
    inventory_id: Option<Uuid>,
    kind: Kind,
) -> AppResult<Reservation> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    let id = Uuid::now_v7();
    if ai.access == AiAccess::All {
        sqlx::query!(
            "insert into ai_usage (id, user_id, inventory_id, kind, provider, model, taste)
             values ($1, $2, $3, $4, $5, $6, false)",
            id, user_id, inventory_id, kind.as_str(), provider.name(), provider.model(),
        )
        .execute(&state.pool)
        .await?;
        return Ok(Reservation { id, taste: false });
    }

    let mut tx = state.pool.begin().await?;
    sqlx::query!(
        "select pg_advisory_xact_lock($1, $2)",
        ADVISORY_CLASS,
        ADVISORY_KEY
    )
    .execute(&mut *tx)
    .await?;
    let account = sqlx::query!(
        r#"select email, (email_verified_at is not null) as "verified!" from users where id = $1"#,
        user_id
    )
    .fetch_optional(&mut *tx)
    .await?
    // The account was deleted between the extractor and here. There is no session any more, which
    // is what every other route says when a bearer names nobody.
    .ok_or(AppError::Unauthorized)?;
    if !account.verified {
        return Err(AppError::EmailUnverified);
    }
    let taste = !ai.is_unlimited(&account.email);
    if taste {
        let used = sqlx::query_scalar!(
            r#"select count(*) as "n!" from ai_usage where user_id = $1 and taste"#,
            user_id
        )
        .fetch_one(&mut *tx)
        .await?;
        if used >= i64::from(ai.taste_actions) {
            return Err(AppError::AiAllowanceUsed);
        }
        // A UTC day, not a rolling window: an operator reading the ledger and the API counting it
        // have to mean the same day, and "since midnight UTC" is the only boundary that needs no
        // explanation.
        let today = sqlx::query_scalar!(
            r#"select count(*) as "n!" from ai_usage
               where taste
                 and created_at >= date_trunc('day', now() at time zone 'utc') at time zone 'utc'"#
        )
        .fetch_one(&mut *tx)
        .await?;
        if today >= i64::from(ai.taste_daily_cap) {
            return Err(AppError::AiBusy);
        }
    }
    sqlx::query!(
        "insert into ai_usage (id, user_id, inventory_id, kind, provider, model, taste)
         values ($1, $2, $3, $4, $5, $6, $7)",
        id, user_id, inventory_id, kind.as_str(), provider.name(), provider.model(), taste,
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(Reservation { id, taste })
}

/// How many AI actions this account has left, or `None` when no allowance applies to it: an `all`
/// instance, or an address on the unlimited list. `None` is what a client shows as no counter at
/// all, rather than as a zero.
pub async fn taste_remaining(
    pool: &PgPool,
    ai: &AiConfig,
    user_id: Uuid,
    email: &str,
) -> AppResult<Option<i64>> {
    if ai.access == AiAccess::All || ai.is_unlimited(email) {
        return Ok(None);
    }
    let used = sqlx::query_scalar!(
        r#"select count(*) as "n!" from ai_usage where user_id = $1 and taste"#,
        user_id
    )
    .fetch_one(pool)
    .await?;
    Ok(Some((i64::from(ai.taste_actions) - used).max(0)))
}
```

with `use crate::config::AiAccess;` added to the imports.

- [ ] **Step 4: Run them, see them pass**

Run: `git push` then
`w0-build feat/ai-draft-and-ledger 'cd api && cargo sqlx prepare && cargo nextest run --test ai_access --test ai_draft; echo "EXIT=$?"'`
Expected: six access tests and the nine draft tests pass, `EXIT=0`. Copy back `api/.sqlx/`.

- [ ] **Step 5: The mutations**

1. `if used > i64::from(ai.taste_actions)` → `a_taste_account_gets_its_actions_and_then_a_403` fails on `assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text())`.
2. Add `and user_id = $1` to the daily-cap count → `the_daily_cap_is_the_whole_instance_and_is_503_ai_busy` fails on `assert_eq!(res.status, StatusCode::SERVICE_UNAVAILABLE, "{}", res.text())`.
3. `let taste = true;` → `an_unlimited_address_spends_neither_counter` fails on `assert_eq!(taste_rows(&pool).await, 0, "no row of theirs counts against anything")`.
4. Delete the `if !account.verified` branch → `an_unverified_address_is_refused_under_taste_and_not_under_all` fails on `assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text())`.
5. **Delete the `pg_advisory_xact_lock` statement** → `two_calls_cannot_both_spend_the_last_action` fails inside `wait_until_lock_blocked` with `nothing was waiting on a lock within 120s: the request under test never queued`.
6. In `cost_micro_usd`, swap `input_price` and `output_price` → `a_priced_instance_writes_the_cost_of_every_call` fails on `assert_eq!(cost, Some(3338))`.

- [ ] **Step 6: Gate and commit**

Run: `w0-build feat/ai-draft-and-ledger 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo sqlx prepare --check; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add api/src/ai/ledger.rs api/tests/ai_access.rs api/tests/common/mod.rs api/.sqlx
git commit -m "feat(api): the taste allowance, the daily cap and the unlimited list, race-safe"
```

---

## Task 8: `GET /api/v1/server`'s `ai` object and `GET /me/ai`

**Files:**
- Create: `api/tests/ai_server.rs`
- Modify: `api/src/auth/server_info.rs` (`ServerInfo`, `AiInfo`), `api/src/ai/handlers.rs` (`MyAi`, `my_ai`), `api/src/ai/mod.rs` (`user_routes`), `api/tests/registration_mode.rs` (`the_server_route_reports_version_registration_and_email`)
- Branch: `feat/ai-draft-and-ledger` (continues Task 7) — **opens PR 2**

**Interfaces:**
- Produces `auth::server_info::AiInfo { drafts: bool, ask: bool, generic: bool }` and `ServerInfo.ai: AiInfo`.
- Produces `GET /api/v1/me/ai`, operationId `my_ai`, tag `ai`, answer `200 MyAi { access: AiAccess, taste_remaining: Option<i64> }`.

- [ ] **Step 1: The failing tests**

Create `api/tests/ai_server.rs`:

```rust
//! What a client asks before it draws an AI button, and what it shows beside one.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::{AiAccess, Config};

/// A server with no provider says so in three booleans, and says nothing else different: this is
/// the "AI is invisible when no provider is configured" rule, as a client reads it.
/// Mutation: report `drafts: true` unconditionally -> the first assertion fails.
#[sqlx::test]
async fn without_a_provider_the_server_offers_no_ai(pool: PgPool) {
    let app = App::new(pool.clone());
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"], json!({ "drafts": false, "ask": false, "generic": false }));
    let s = bootstrap(&app).await;
    let mine = app.get("/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(mine, json!({ "access": "all", "taste_remaining": null }));
}

/// With a provider: drafts on, ask still off -- it is not in this release and a client must not
/// draw a chat that answers 404 -- and the generic label as configured.
/// Mutation: report `ask: state.ai.is_some()` -> the `"ask": false` assertion fails.
#[sqlx::test]
async fn with_a_provider_drafts_are_on_and_ask_is_not(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"], json!({ "drafts": true, "ask": false, "generic": true }));
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("ai on").generic = false;
    let frontier = App::with_ai_config(pool, config);
    let info = frontier
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"]["generic"], false);
}

/// The counter a client shows as "12 free drafts left": it falls with every action and stops at
/// zero rather than going negative.
/// Mutation: report `taste_actions` instead of the remainder -> the `2` assertion fails.
#[sqlx::test]
async fn me_ai_counts_down_the_taste_allowance(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 3;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let mine = app.get("/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(mine, json!({ "access": "taste", "taste_remaining": 3 }));
    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &s.token,
        json!({ "image": { "base64": png_base64() } }),
    )
    .await
    .expect(StatusCode::OK);
    let mine = app.get("/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(mine["taste_remaining"], 2);

    // Spend the rest and one more: the counter floors at zero, because "-1 drafts left" is not a
    // sentence.
    for _ in 0..2 {
        app.post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            json!({ "image": { "base64": png_base64() } }),
        )
        .await;
    }
    let mine = app.get("/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(mine["taste_remaining"], 0);
}

/// An unlimited address has no counter to show, which is `null` and not a large number: a client
/// that reads a number draws a number.
/// Mutation: return `Some(actions)` for an unlimited address -> the `null` assertion fails.
#[sqlx::test]
async fn an_unlimited_address_has_no_counter(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.unlimited_emails = vec!["owner@example.com".to_owned()];
    let app = App::with_ai_config(pool, config);
    let s = bootstrap(&app).await;
    let mine = app.get("/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(mine, json!({ "access": "taste", "taste_remaining": null }));
}

/// `/me/ai` is about the caller, so it needs the caller.
/// Mutation: take no extractor -> the 401 assertion fails.
#[sqlx::test]
async fn me_ai_needs_a_bearer(pool: PgPool) {
    let app = App::with_ai(pool);
    let res = app.req("GET", "/api/v1/me/ai", None, None).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
}
```

In `api/tests/registration_mode.rs`, rewrite the last test's first assertion (the exact-body comparison) and rename it to `the_server_route_reports_version_registration_email_and_ai`:

```rust
    assert_eq!(
        info,
        json!({
            "version": taldro::version(),
            "registration": "open",
            "email": false,
            "ai": { "drafts": false, "ask": false, "generic": false }
        })
    );
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build feat/ai-draft-and-ledger 'cd api && cargo nextest run --test ai_server --test registration_mode; echo "EXIT=$?"'`
Expected: `ai_server` fails with `404 route` on `/me/ai` and with `info["ai"]` being `null`; `registration_mode` fails on the exact-body assertion. `EXIT=100`.

- [ ] **Step 3: Implement**

`api/src/auth/server_info.rs`:

```rust
/// Which AI features this server has. Three booleans and nothing else: a client draws a button or
/// it does not, and nothing here says which provider or which model -- that is the operator's
/// business, and `generic` is the only part of it anyone needs.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AiInfo {
    /// Whether `POST /inventories/{inv}/ai/draft` exists on this server.
    pub drafts: bool,
    /// Whether "ask taldro" exists. Always false in this release: the endpoint is not built, and
    /// a client that drew a chat would draw one that answers 404.
    pub ask: bool,
    /// Whether the apps should show the "generic model" label beside AI results.
    pub generic: bool,
}
```

and on `ServerInfo`:

```rust
    /// Which AI features this server has. All three false means no provider is configured, which
    /// is the mode a client shows no AI at all in.
    pub ai: AiInfo,
```

and in the handler:

```rust
        ai: AiInfo {
            drafts: state.ai.is_some(),
            // Not in this release; a literal, not a setting, so nothing can switch it on by
            // accident before the endpoint exists.
            ask: false,
            generic: state.config.ai.as_ref().is_some_and(|ai| ai.generic),
        },
```

`api/src/ai/handlers.rs`:

```rust
/// What the caller's own AI allowance looks like.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct MyAi {
    /// `all`: everyone on this server may use AI. `taste`: each confirmed account gets a fixed
    /// number of AI actions for its lifetime.
    pub access: crate::config::AiAccess,
    /// How many AI actions are left, or `null` when no allowance applies to this account -- an
    /// `all` server, or an address the operator exempted. `null` is "no counter", never "none
    /// left".
    pub taste_remaining: Option<i64>,
}

/// The caller's AI allowance, so a client can show "12 free drafts left" before the person takes
/// the photograph rather than after.
#[utoipa::path(get, path = "/me/ai", tag = "ai", security(("bearer" = [])),
    responses((status = 200, description = "The caller's AI access and what is left of it", body = MyAi),
              (status = 401, description = "unauthorized", body = ErrorBody)))]
pub async fn my_ai(State(state): State<AppState>, user: CurrentUser) -> AppResult<Json<MyAi>> {
    // Answered from the configuration even when no provider is configured: a client asking this
    // is deciding what to draw, and "this server grants everyone AI, and has none" is the honest
    // pair of answers -- `GET /server` is where it learns the second half.
    let access = state.config.ai.as_ref().map_or(AiAccess::All, |ai| ai.access);
    let email = sqlx::query_scalar!("select email from users where id = $1", user.id)
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::Unauthorized)?;
    let taste_remaining = match state.config.ai.as_ref() {
        Some(ai) => ledger::taste_remaining(&state.pool, ai, user.id, &email).await?,
        None => None,
    };
    Ok(Json(MyAi { access, taste_remaining }))
}
```

with `use crate::auth::extract::CurrentUser;` and `use crate::config::AiAccess;` added.

`api/src/ai/mod.rs`: `pub fn user_routes() -> OpenApiRouter<AppState> { OpenApiRouter::new().routes(routes!(handlers::my_ai)) }`.

- [ ] **Step 4: Run them, see them pass**

Run: `git push` then
`w0-build feat/ai-draft-and-ledger 'cd api && cargo sqlx prepare && cargo nextest run --test ai_server --test registration_mode; echo "EXIT=$?"'` → `EXIT=0`. Copy back `api/.sqlx/`.

- [ ] **Step 5: The mutations**

1. `drafts: true` → `without_a_provider_the_server_offers_no_ai` fails on `assert_eq!(info["ai"], json!({ "drafts": false, "ask": false, "generic": false }))`.
2. `ask: state.ai.is_some()` → `with_a_provider_drafts_are_on_and_ask_is_not` fails on `assert_eq!(info["ai"], json!({ "drafts": true, "ask": false, "generic": true }))`.
3. In `taste_remaining`, return `Ok(Some(i64::from(ai.taste_actions)))` → `me_ai_counts_down_the_taste_allowance` fails on `assert_eq!(mine["taste_remaining"], 2)`.
4. In `taste_remaining`, drop the `ai.is_unlimited(email)` arm → `an_unlimited_address_has_no_counter` fails on `assert_eq!(mine, json!({ "access": "taste", "taste_remaining": null }))`.

- [ ] **Step 6: Gate, commit and open PR 2**

Run: `w0-build feat/ai-draft-and-ledger 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo sqlx prepare --check && cargo nextest run; echo "EXIT=$?"'` → the whole suite green, `EXIT=0`.

The document and the clients are regenerated in Task 9, deliberately: this PR changes handlers, so CI's `api:openapi:check` will fail on it — run `mise run api:openapi` on the build host now, copy back `api/openapi.json`, and run `mise run ui:client && mise run app:client` there too, copying back only `ui/web/src/api/schema.d.ts` and `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`. The `tests/openapi.rs` tables move in Task 9; if `openapi_document_lists_every_route_with_security` or `every_response_is_described_and_every_error_code_is_named` goes red here, **move the table edits of Task 9 Step 1 into this commit** rather than merging a red main — that is the one case where Task 9's first step runs early.

```bash
git add api/src/auth/server_info.rs api/src/ai/handlers.rs api/src/ai/mod.rs \
        api/tests/ai_server.rs api/tests/registration_mode.rs api/.sqlx \
        api/openapi.json ui/web/src/api/schema.d.ts \
        app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): the ai object on GET /server and GET /me/ai"
git push
gh pr create --title "feat(api): autofill from photo, the usage ledger and the AI allowance" --fill
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: the four commits; the mutations run (Task 5 step 6, Task 6 step 7, Task 7 step 5 — **naming the advisory-lock mutation explicitly**, Task 8 step 5); that migration `0006` is additive and `0004` stays reserved; and that with no provider configured nothing changes — the proof is `without_a_provider_the_server_offers_no_ai` and `without_a_provider_the_route_is_503_ai_disabled`.

---

## Task 9: The document, its tables and the generated clients

**Files:**
- Modify: `api/src/openapi.rs` (`info.description`), `api/tests/openapi.rs` (the paths list, `ERROR_CODES`, `RETURNS`, `budgeted`), `api/tests/body_shape.rs` (the route list)
- Branch: `docs/ai-openapi-fuzz-eval` (shared with Tasks 10–11; the PR opens at the end of Task 11)

**Interfaces:**
- Final `tests/openapi.rs` state: the paths list gains `/api/v1/inventories/{inv}/ai/draft` and `/api/v1/me/ai`; `ERROR_CODES` is 21 rows (`("bad_gateway", "502")` after `("forbidden", "403")`); `RETURNS` is 39 rows; `budgeted` gains `("post", "/api/v1/inventories/{inv}/ai/draft")` **after** the two item rows so `&budgeted[4..]` still names every operation whose 413 must cite the pixel budget.

- [ ] **Step 1: The failing tests**

In `api/tests/openapi.rs`:

- Add to the paths array, after `"/api/v1/me/tokens/{id}"`: `"/api/v1/me/ai",` and after `"/api/v1/inventories/{inv}/items/{id}/image"`: `"/api/v1/inventories/{inv}/ai/draft",`.
- `ERROR_CODES`: change the type to `[(&str, &str); 21]` and insert `("bad_gateway", "502"),` after the `("forbidden", "403")` row.
- `RETURNS`: change the type to `[&str; 39]` and add two rows:

```rust
    "GET    /me/ai                                unauthorized",
    "POST   /inventories/{inv}/ai/draft           bad_request unauthorized forbidden not_found payload_too_large unsupported_media_type rate_limited bad_gateway",
```

- `budgeted`: append `("post", "/api/v1/inventories/{inv}/ai/draft"),` after the `patch` item row, and add a sentence to the test's doc comment: "…and the draft, which reads an image header and answers the same 413 for a photograph over the pixel budget, and a 503 when no provider is configured or the day's AI budget is gone."
- Add the new test:

```rust
/// The AI answers a client cannot see on any one operation's response list, stated once on the
/// document: which reasons ride in `details` for the three statuses AI can produce.
/// Mutation: delete the sentence from `info.description` -> this fails on `ai_allowance_used`.
#[sqlx::test]
async fn the_ai_reasons_are_stated_on_the_document(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let description = doc["info"]["description"].as_str().unwrap_or_default();
    for reason in ["ai_disabled", "ai_provider", "ai_allowance_used", "ai_busy", "email_unverified"] {
        assert!(names(description, reason), "info.description does not mention {reason}");
    }
}
```

In `api/tests/body_shape.rs`, add to `routes`: `("POST", format!("/inventories/{inv}/ai/draft")),`.

- [ ] **Step 2: Run them, see them fail**

Run: `git switch main && git pull && git switch -c docs/ai-openapi-fuzz-eval`, apply the edits, `git push -u origin docs/ai-openapi-fuzz-eval`, then
`w0-build docs/ai-openapi-fuzz-eval 'cd api && cargo nextest run --test openapi --test body_shape; echo "EXIT=$?"'`
Expected: `the_ai_reasons_are_stated_on_the_document` fails with `info.description does not mention ai_disabled`; the other openapi tests pass, because Task 8 already regenerated the document. `EXIT=100`.

- [ ] **Step 3: Implement**

`api/src/openapi.rs`, appended to the `description` string after the operational-routes sentence:

```
            \n\nAI, when this server has a provider configured (`GET /api/v1/server` says so in \
            `ai.drafts`), answers three failures with a reason in `details`: `503 unavailable` \
            with `ai_disabled` when no provider is configured and `ai_busy` when the server's AI \
            budget for the day is used up; `502 bad_gateway` with `ai_provider` when the provider \
            failed or did not answer, whose cause is logged and never echoed; and `403 forbidden` \
            with `ai_allowance_used` when the account has spent its free AI actions or \
            `email_unverified` when this server grants AI to confirmed addresses only. \
            `GET /api/v1/me/ai` is where a client reads how many actions are left.
```

- [ ] **Step 4: Run them, see them pass, and regenerate**

Run: `git push` then
`w0-build docs/ai-openapi-fuzz-eval 'cd api && cargo nextest run --test openapi --test body_shape; echo "EXIT=$?"'` → `EXIT=0`.

Then regenerate on the build host and copy back only the four generated artefacts:
`w0-build docs/ai-openapi-fuzz-eval 'mise run api:openapi && mise run api:openapi:check && mise run ui:client && mise run app:client && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'`
Expected: `api/openapi.json is fresh`; redocly reports no errors; both client checks pass; `EXIT=0`.
Then `w0-build docs/ai-openapi-fuzz-eval 'cd ui/web && npm ci && npm run typecheck && npm run test; echo "EXIT=$?"'` → `EXIT=0`, and `w0-build docs/ai-openapi-fuzz-eval 'mise run app:check; echo "EXIT=$?"'` → `EXIT=0` (the generated Kotlin gains `AiDraft`, `DraftRequest`, `MyAi`, `AiInfo` and the nullable `taste_remaining`).

- [ ] **Step 5: The mutation**

Delete the `ai_allowance_used` clause from `info.description` → `the_ai_reasons_are_stated_on_the_document` fails on `assert!(names(description, reason), "info.description does not mention {reason}")`.

- [ ] **Step 6: Commit**

```bash
git add api/src/openapi.rs api/tests/openapi.rs api/tests/body_shape.rs api/openapi.json \
        ui/web/src/api/schema.d.ts app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "docs(api): the AI operations in the document and the generated clients"
```

---

## Task 10: Fuzz configuration

**Files:**
- Modify: `scripts/schemathesis.toml` (after the `restore_item` block), `scripts/fuzz.sh` (the `restore_item` guard)
- Branch: `docs/ai-openapi-fuzz-eval` (continues Task 9)

**Interfaces:**
- Held out of the stateful phase by operationId: `draft`. The guard in `fuzz.sh` fails the run when either held-out id (`restore_item`, `draft`) is missing from `/openapi.json`.

- [ ] **Step 1: The failing check**

There is no unit test for a shell script; the failing run is the guard itself. Change the guard first (Step 2), then run `scripts/fuzz.sh` from the repository root with the config change *not yet applied*: the run reaches the fuzzing phase and the summary reports `draft` among the operations, with the stateful phase chaining drafts through the one fuzzing account against the fake provider. That is the observation the holdout removes.

- [ ] **Step 2: Implement**

`scripts/schemathesis.toml`, after the `restore_item` block:

```toml
# The one operation that calls a provider. Held out of the stateful phase for the same shape of
# reason `restore_item` is: the state machine is inferred from the path structure, and a chain
# that drafts, drafts again and drafts again is not a sequence this API promises anything about --
# it is a sequence that spends an allowance, hits a per-minute limit, or (on a real provider)
# spends money. compose.test.yml raises TALDRO_AI_DRAFTS_PER_MIN and sets TALDRO_AI_ACCESS=all so
# the other phases still reach the 200, where the whole path -- the image rules, the ledger row,
# the normalised draft -- is exercised against scripts/fake-ai/server.py.
[[operations]]
include-operation-id = "draft"
phases.stateful.enabled = false
```

`scripts/fuzz.sh`, the `restore_item` guard becomes a loop over both ids:

```bash
# scripts/schemathesis.toml holds two operations out of the stateful phase, and it names them by
# operationId. A filter that matches nothing is not an error to Schemathesis -- the section is
# simply inert -- so renaming a handler would silently put the operation back into the state
# machine: for `restore_item` that returned `use_after_free` to failing about one run in three,
# and for `draft` it would put a provider call into a chained scenario. Checked here rather than
# trusted, for the same reason the exclusions above are.
for op in restore_item draft; do
  if ! python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); ids={o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}; sys.exit(0 if sys.argv[2] in ids else 1)' "$SCHEMA" "$op"; then
    echo "operationId '$op' not found in /openapi.json; scripts/schemathesis.toml holds it out of the stateful phase by that name and would now be inert" >&2
    python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(sorted({o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}))' "$SCHEMA" >&2
    exit 1
  fi
done
```

- [ ] **Step 3: Run the fuzz**

Run (repository root, locally — this is docker, not cargo): `scripts/fuzz.sh`
Expected: exit 0; the Schemathesis summary lists `draft` and `my_ai` among the tested operations with no 5xx and no `status_code_conformance` failure; `numbering invariants: 0 violations`. `draft` will report a share of 400/413/415 answers — generated base64 is rarely an image — and that is the documented behaviour, not a warning to fix.

Then prove the guard bites: temporarily rename the handler `draft` to `draft_item` in `api/src/ai/handlers.rs`, regenerate the document on the build host, rerun `scripts/fuzz.sh` and see it exit 1 with `operationId 'draft' not found in /openapi.json`. Revert both.

- [ ] **Step 4: Gate and commit**

Run: `mise run --skip-tools workflows:lint` and `shellcheck scripts/fuzz.sh` → no output.

```bash
git add scripts/schemathesis.toml scripts/fuzz.sh
git commit -m "ci(api): hold the draft operation out of the fuzzer's stateful phase"
```

---

## Task 11: The evaluation command

**Files:**
- Create: `api/src/bin/ai_eval.rs`, `ai/eval/README.md`
- Branch: `docs/ai-openapi-fuzz-eval` (continues Task 10) — **opens PR 3**

**Interfaces:**
- Produces the binary `ai_eval`: `cargo run --bin ai_eval -- --photos <dir> [--model <id>] [--limit <n>]`.
- Consumes `config::ai_from_env`, `ai::provider::{build, Photo}`, `ai::prompt`, `ai::draft::normalise`, `ai::ledger::cost_micro_usd`.
- Produces a TSV of per-photo scores on stdout and a summary block on stderr.

- [ ] **Step 1: The failing tests**

Create `api/src/bin/ai_eval.rs` with its scoring unit tests:

```rust
#[cfg(test)]
mod tests {
    use super::*;

    /// Two names for the same thing rarely match character for character, so both figures are
    /// reported: exact, which is the honest hard number, and token F1, which is what tells a
    /// cheap model apart from a wrong one.
    /// Mutation: return the harmonic mean of precision and recall swapped for their product ->
    /// `assert!((f1 - 0.8).abs() < 1e-9)` fails.
    #[test]
    fn a_name_is_scored_exactly_and_by_its_words() {
        assert!(exact("Cordless Drill", " cordless   drill "));
        assert!(!exact("Cordless drill", "drill"));
        assert!((token_f1("cordless drill", "cordless drill") - 1.0).abs() < 1e-9);
        assert!((token_f1("cordless drill", "drill") - 2.0 / 3.0).abs() < 1e-9);
        // two of three drafted words are right, two of two truth words are found: P=2/3, R=1,
        // F1 = 2 * (2/3) / (2/3 + 1) = 0.8
        let f1 = token_f1("cordless drill", "green cordless drill");
        assert!((f1 - 0.8).abs() < 1e-9, "{f1}");
        assert_eq!(token_f1("", "drill"), 0.0);
    }

    /// Property scoring is over the ground truth, never over the draft: a model that emits five
    /// properties nobody asked for must not score better than one that emits the two that matter.
    /// Mutation: divide by the draft's key count -> the recall assertion fails.
    #[test]
    fn properties_are_scored_against_the_truth_not_against_the_draft() {
        let truth = map(&[("brand", "Bosch"), ("colour", "green")]);
        let drafted = map(&[("brand", "bosch"), ("size", "18V"), ("weight", "1.2 kg")]);
        let score = property_score(&truth, &drafted);
        assert!((score.key_recall - 0.5).abs() < 1e-9, "one of two keys found");
        assert!((score.value_exact - 1.0).abs() < 1e-9, "and its value matches, case aside");
        let none = property_score(&truth, &map(&[]));
        assert_eq!(none.key_recall, 0.0);
        assert_eq!(none.value_exact, 0.0, "no key found is no value right");
        // A photo whose truth names no property scores neither way rather than scoring 100%.
        assert!(property_score(&map(&[]), &drafted).counted == false);
    }

    /// The cost the report quotes is the ledger's arithmetic, not a second copy of it: one
    /// function, so a number in the docs and a number in `ai_usage` can never disagree.
    /// Mutation: compute the mean over the wrong denominator -> the assertion fails.
    #[test]
    fn the_means_are_over_the_drafts_that_succeeded() {
        let mut totals = Totals::default();
        totals.add(1000, 100, Some(3000));
        totals.add(2000, 200, Some(6000));
        totals.failed += 1;
        assert_eq!(totals.drafted, 2);
        assert!((totals.mean_input() - 1500.0).abs() < 1e-9);
        assert!((totals.mean_output() - 150.0).abs() < 1e-9);
        assert!((totals.mean_cost_usd().unwrap() - 0.0045).abs() < 1e-9);
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build docs/ai-openapi-fuzz-eval 'cd api && cargo nextest run --bin ai_eval; echo "EXIT=$?"'`
Expected: `cannot find function 'token_f1' in this scope`. `EXIT=101`.

- [ ] **Step 3: Implement**

Create `api/src/bin/ai_eval.rs`:

```rust
//! Measure a model on a set of photographs with known answers.
//!
//! THIS IS MEASUREMENT, NOT TRAINING. Nothing here collects examples, stores anything, or feeds
//! anything back into a model: it runs the shipped draft prompt over a directory of photographs
//! whose right answers somebody wrote down, and reports how often the model got them, what it
//! spent in tokens, and what that costs at the configured price list. The cost per draft this
//! prints is the number the price list waits for.
//!
//!     cargo run --bin ai_eval -- --photos ~/photos/eval
//!
//! Configuration is the API's own `TALDRO_AI_*` environment, so a run measures exactly what a
//! deployment would do. No database: the ledger is not written here, because nothing was served.
//!
//! The photo set is private and lives outside this repository; `ai/eval/README.md` says what one
//! looks like.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

use taldro::ai::draft::normalise;
use taldro::ai::ledger::cost_micro_usd;
use taldro::ai::prompt;
use taldro::ai::provider::{Photo, Usage};
use taldro::config::AiConfig;

#[derive(clap::Parser)]
#[command(name = "ai_eval", about = "Score the draft prompt over a directory of photographs")]
struct Cli {
    /// A directory of `NAME.jpg` / `NAME.png` files, each beside a `NAME.json` ground truth.
    #[arg(long)]
    photos: PathBuf,
    /// Overrides `TALDRO_AI_MODEL`, so one command can sweep several models over one set.
    #[arg(long)]
    model: Option<String>,
    /// Stop after this many photographs. A sweep costs real money; this is the brake.
    #[arg(long)]
    limit: Option<usize>,
}

/// The right answer for one photograph, as somebody wrote it down.
#[derive(serde::Deserialize)]
struct Truth {
    name: String,
    #[serde(default)]
    properties: BTreeMap<String, String>,
}

fn normalise_text(s: &str) -> String {
    s.trim().to_lowercase().split_whitespace().collect::<Vec<_>>().join(" ")
}

fn exact(truth: &str, drafted: &str) -> bool {
    normalise_text(truth) == normalise_text(drafted)
}

/// Bag-of-words F1 between the two names. "Cordless drill" and "drill, cordless" are the same
/// answer to a person and are not the same string, and a report that counted only exact matches
/// would rank a model by its word order.
fn token_f1(truth: &str, drafted: &str) -> f64 {
    let words = |s: &str| -> Vec<String> {
        normalise_text(s)
            .split(|c: char| !c.is_alphanumeric())
            .filter(|w| !w.is_empty())
            .map(str::to_owned)
            .collect()
    };
    let (truth, drafted) = (words(truth), words(drafted));
    if truth.is_empty() || drafted.is_empty() {
        return 0.0;
    }
    let mut remaining = truth.clone();
    let mut hits = 0.0;
    for word in &drafted {
        if let Some(i) = remaining.iter().position(|w| w == word) {
            remaining.remove(i);
            hits += 1.0;
        }
    }
    let precision = hits / drafted.len() as f64;
    let recall = hits / truth.len() as f64;
    if precision + recall == 0.0 {
        return 0.0;
    }
    2.0 * precision * recall / (precision + recall)
}

#[derive(Default, Clone, Copy)]
struct PropertyScore {
    /// Of the keys the truth names, how many the draft has.
    key_recall: f64,
    /// Of the keys both have, how many values agree.
    value_exact: f64,
    /// False when the truth names no property, so the photo is left out of the mean rather than
    /// scoring 100% for having nothing to get wrong.
    counted: bool,
}

/// Scored over the TRUTH's keys, never over the draft's: a model that emits five properties
/// nobody asked for must not outrank one that emits the two that matter.
fn property_score(truth: &BTreeMap<String, String>, drafted: &BTreeMap<String, String>) -> PropertyScore {
    if truth.is_empty() {
        return PropertyScore::default();
    }
    let mut found = 0.0;
    let mut right = 0.0;
    for (key, value) in truth {
        let key = key.trim().to_lowercase();
        if let Some(got) = drafted.get(&key) {
            found += 1.0;
            if exact(value, got) {
                right += 1.0;
            }
        }
    }
    PropertyScore {
        key_recall: found / truth.len() as f64,
        value_exact: if found == 0.0 { 0.0 } else { right / found },
        counted: true,
    }
}

#[derive(Default)]
struct Totals {
    drafted: u32,
    failed: u32,
    name_exact: f64,
    name_f1: f64,
    key_recall: f64,
    value_exact: f64,
    property_photos: f64,
    input_tokens: i64,
    output_tokens: i64,
    cost_micro: Option<i64>,
}

impl Totals {
    fn add(&mut self, input: i64, output: i64, cost: Option<i64>) {
        self.drafted += 1;
        self.input_tokens += input;
        self.output_tokens += output;
        // Unknown for one draft is unknown for the set: a mean over the priced half would be a
        // number nobody could act on and everybody would quote.
        self.cost_micro = match (self.cost_micro, cost) {
            (Some(total), Some(c)) => Some(total + c),
            (None, Some(c)) if self.drafted == 1 => Some(c),
            _ => None,
        };
    }
    fn mean_input(&self) -> f64 {
        self.input_tokens as f64 / self.drafted.max(1) as f64
    }
    fn mean_output(&self) -> f64 {
        self.output_tokens as f64 / self.drafted.max(1) as f64
    }
    fn mean_cost_usd(&self) -> Option<f64> {
        self.cost_micro
            .map(|total| total as f64 / self.drafted.max(1) as f64 / 1e6)
    }
}

fn photo_files(dir: &Path, limit: Option<usize>) -> anyhow::Result<Vec<PathBuf>> {
    let mut files: Vec<PathBuf> = std::fs::read_dir(dir)?
        .filter_map(Result::ok)
        .map(|e| e.path())
        .filter(|p| {
            matches!(
                p.extension().and_then(|e| e.to_str()).map(str::to_lowercase).as_deref(),
                Some("jpg") | Some("jpeg") | Some("png")
            )
        })
        .collect();
    files.sort();
    if let Some(n) = limit {
        files.truncate(n);
    }
    Ok(files)
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let _ = dotenvy::dotenv();
    let cli = <Cli as clap::Parser>::parse();
    let mut ai: AiConfig = taldro::config::ai_from_env()?
        .ok_or_else(|| anyhow::anyhow!("set TALDRO_AI_PROVIDER and the rest of the TALDRO_AI_* block"))?;
    if let Some(model) = cli.model {
        ai.model = model;
    }
    let provider = taldro::ai::provider::build(&ai)?;
    let files = photo_files(&cli.photos, cli.limit)?;
    anyhow::ensure!(!files.is_empty(), "no .jpg or .png files in {}", cli.photos.display());

    println!("photo\tname_exact\tname_f1\tkey_recall\tvalue_exact\tinput_tokens\toutput_tokens\tcost_micro_usd\tdrafted_name");
    let mut totals = Totals::default();
    for file in files {
        let stem = file.file_stem().and_then(|s| s.to_str()).unwrap_or("?").to_owned();
        let truth_path = file.with_extension("json");
        let truth: Truth = match std::fs::read_to_string(&truth_path) {
            Ok(text) => serde_json::from_str(&text)?,
            Err(e) => {
                eprintln!("{stem}: no ground truth beside it ({e}); skipped");
                continue;
            }
        };
        let bytes = std::fs::read(&file)?;
        let probe = taldro::images::decode::probe(&bytes)
            .map_err(|_| anyhow::anyhow!("{stem}: not a JPEG or PNG this API would accept"))?;
        let photo = Photo { mime: probe.mime, bytes };
        match provider.draft(prompt::SYSTEM, prompt::USER, &photo).await {
            Ok((raw, usage)) => {
                let draft = match normalise(raw, &ai.model, ai.generic) {
                    Ok(d) => d,
                    Err(reason) => {
                        eprintln!("{stem}: {reason}");
                        totals.failed += 1;
                        continue;
                    }
                };
                let name_exact = if exact(&truth.name, &draft.name) { 1.0 } else { 0.0 };
                let name_f1 = token_f1(&truth.name, &draft.name);
                let props = property_score(&truth.properties, &draft.properties);
                let cost = cost_micro_usd(usage, &ai);
                println!(
                    "{stem}\t{name_exact:.0}\t{name_f1:.3}\t{:.3}\t{:.3}\t{}\t{}\t{}\t{}",
                    props.key_recall,
                    props.value_exact,
                    usage.input_tokens,
                    usage.output_tokens,
                    cost.map_or("-".to_owned(), |c| c.to_string()),
                    draft.name,
                );
                totals.name_exact += name_exact;
                totals.name_f1 += name_f1;
                if props.counted {
                    totals.key_recall += props.key_recall;
                    totals.value_exact += props.value_exact;
                    totals.property_photos += 1.0;
                }
                totals.add(usage.input_tokens, usage.output_tokens, cost);
            }
            Err(e) => {
                eprintln!("{stem}: the provider failed: {e}");
                totals.failed += 1;
            }
        }
    }

    let n = totals.drafted.max(1) as f64;
    let props = totals.property_photos.max(1.0);
    eprintln!("\n--- {} on {} photographs ---", ai.model, totals.drafted + totals.failed);
    eprintln!("drafted            {}", totals.drafted);
    eprintln!("failed             {}", totals.failed);
    eprintln!("name exact         {:.1}%", 100.0 * totals.name_exact / n);
    eprintln!("name token F1      {:.3}", totals.name_f1 / n);
    eprintln!("property recall    {:.1}% (over {} photographs whose truth names one)", 100.0 * totals.key_recall / props, totals.property_photos);
    eprintln!("property value     {:.1}%", 100.0 * totals.value_exact / props);
    eprintln!("mean input tokens  {:.0}", totals.mean_input());
    eprintln!("mean output tokens {:.0}", totals.mean_output());
    match totals.mean_cost_usd() {
        Some(usd) => eprintln!("mean cost / draft  ${usd:.6}  (1000 drafts: ${:.2})", usd * 1000.0),
        None => eprintln!("mean cost / draft  unknown: set TALDRO_AI_PRICE_INPUT_PER_MTOK and TALDRO_AI_PRICE_OUTPUT_PER_MTOK"),
    }
    Ok(())
}

// The test helper the unit tests above use.
#[cfg(test)]
fn map(pairs: &[(&str, &str)]) -> BTreeMap<String, String> {
    pairs.iter().map(|(k, v)| ((*k).to_owned(), (*v).to_owned())).collect()
}
```

Create `ai/eval/README.md`:

```markdown
# The draft evaluation set

Measurement, not training. Nothing here is ever sent anywhere but the provider under test, and
nothing that comes back is kept beyond the run.

## What a set looks like

A directory, outside this repository, of photographs with the right answers beside them:

    drill.jpg      drill.json
    kettle.jpg     kettle.json
    ...

Each `NAME.json` is what a careful person would have typed:

```json
{ "name": "Cordless drill", "properties": { "brand": "Bosch", "colour": "green" } }
```

Only `name` and `properties` are scored. A photograph whose truth names no property is left out of
the property means rather than counted as perfect.

A few dozen photographs are enough to tell two providers apart; a few hundred are enough to quote.
The owner's household set is private and is not in this repository, and never will be.

## Running it

```bash
export TALDRO_AI_PROVIDER=anthropic TALDRO_AI_API_KEY=... \
       TALDRO_AI_PRICE_INPUT_PER_MTOK=2 TALDRO_AI_PRICE_OUTPUT_PER_MTOK=10
cargo run --bin ai_eval -- --photos ~/photos/eval --model claude-sonnet-5 > sonnet-5.tsv
cargo run --bin ai_eval -- --photos ~/photos/eval --limit 10        # a cheap smoke run first
```

Per-photo scores go to stdout as TSV; the summary goes to stderr. **Every run spends real money at
the provider** — run `--limit 10` first and read the mean cost before the whole set.

## What the numbers are for

`mean cost / draft` is the figure the price list waits for: multiply it by the drafts a plan
includes and that is the floor under the plan. `name token F1` is what separates a cheap model
from a wrong one; `name exact` is the hard number to quote. Numbers from a run go into the docs
with the model id, the date and the size of the set beside them — a figure without those three is
not a measurement.
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push` then
`w0-build docs/ai-openapi-fuzz-eval 'cd api && cargo nextest run --bin ai_eval; echo "EXIT=$?"'` → three unit tests pass, `EXIT=0`.

Then a real smoke run against the fake provider, locally (docker only, no cargo — build it on the build host and run the binary there instead):
`w0-build docs/ai-openapi-fuzz-eval 'cd api && mkdir -p /tmp/evalset && cargo run -q --bin ai_eval -- --photos /tmp/evalset; echo "EXIT=$?"'`
Expected: `Error: no .jpg or .png files in /tmp/evalset`, `EXIT=1` — the argument handling and the configuration error path both proven without a provider key.

- [ ] **Step 5: The mutations**

1. In `token_f1`, `2.0 * precision * recall` → `precision * recall` → `a_name_is_scored_exactly_and_by_its_words` fails on `assert!((f1 - 0.8).abs() < 1e-9, "{f1}")`.
2. In `property_score`, `found / drafted.len() as f64` → `properties_are_scored_against_the_truth_not_against_the_draft` fails on `assert!((score.key_recall - 0.5).abs() < 1e-9, "one of two keys found")`.
3. In `Totals::mean_input`, divide by `self.drafted + self.failed` → `the_means_are_over_the_drafts_that_succeeded` fails on `assert!((totals.mean_input() - 1500.0).abs() < 1e-9)`.

- [ ] **Step 6: Gate, commit and open PR 3**

Run: `w0-build docs/ai-openapi-fuzz-eval 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo nextest run; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add api/src/bin/ai_eval.rs ai/eval/README.md
git commit -m "feat(api): an evaluation command for draft accuracy, tokens and cost"
git push
gh pr create --title "docs(api): the AI document, the fuzz holdout and the evaluation command" --fill
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: the three commits; the mutations run (Task 9 step 5, Task 10 step 3's guard proof, Task 11 step 5); the fuzz summary line from the local `scripts/fuzz.sh` run; and that `ai_eval` is measurement, never training, and is not built into the deployed image (`deploy/Dockerfile` builds `--bin taldro`).

---

## Task 12: Chart values, the `ai-api-key` secret key, AI egress

**Files:**
- Modify: `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/configmap.yaml`, `deploy/helm/taldro/templates/deployment.yaml`, `deploy/helm/taldro/templates/networkpolicy.yaml`, `deploy/helm/examples/staging.yaml`, `deploy/helm/goldens/staging-no-ui.yaml`, `scripts/chart-lint.sh`
- Branch: `feat/chart-ai-settings` — **opens PR 4**

**Rebase first.** A second lane is adding `config.smtp.*`, `config.mail.*` and `networkPolicy.smtpCidr` to the same four templates right now. Start with `git switch main && git pull` and check whether `config.smtp` is in `values.yaml`:
- **If it is:** put every AI block **after** the corresponding SMTP block — `config.ai` after `config.mail` in `values.yaml`, the `TALDRO_AI_*` stanza after the `TALDRO_MAIL_*` stanza in the ConfigMap, the `TALDRO_AI_API_KEY` env entry after `TALDRO_SMTP_PASSWORD`, the AI egress rule after the SMTP one, and the AI assertions after the SMTP ones in `chart-lint.sh`.
- **If it is not:** put them where this task says, and expect the SMTP lane to land above them.

Either way the two lanes touch disjoint lines and merge cleanly; never reorder or reformat a line this task does not own.

**Interfaces:**
- Values: `config.ai.{provider,endpoint,model,timeout,generic,draftsPerMin,access,tasteActions,tasteDailyCap,priceInputPerMtok,priceOutputPerMtok,unlimitedEmails,apiKeySecret}`, `networkPolicy.aiCidr`.
- ConfigMap: the `TALDRO_AI_*` block, rendered only when `config.ai.provider` is set; the optional-valued keys only when they are non-empty.
- Deployment: `TALDRO_AI_API_KEY` from key `ai-api-key` of `existingSecret`, when `config.ai.provider` and `config.ai.apiKeySecret` and `existingSecret` are all set.
- NetworkPolicy: an egress rule to `networkPolicy.aiCidr` on TCP 443, only when `config.ai.provider` is set.

- [ ] **Step 1: The failing checks**

Add to `scripts/chart-lint.sh`, inside the per-environment loop after `want_secret_ref "$env"`:

```bash
  # AI is on in staging and NOT in prod: this slice touches staging only, and the pair of
  # assertions is also the chart's proof that an unset provider changes nothing at all.
  case "$env" in
    staging)
      want_in "$env" configmap '^  TALDRO_AI_PROVIDER: "anthropic"$' 'the anthropic provider'
      want_in "$env" configmap '^  TALDRO_AI_MODEL: "claude-sonnet-5"$' 'the configured model'
      want_in "$env" configmap '^  TALDRO_AI_ACCESS: "taste"$' 'the taste allowance'
      want_in "$env" configmap '^  TALDRO_AI_TASTE_ACTIONS: "25"$' 'a literal TALDRO_AI_TASTE_ACTIONS'
      want_in "$env" configmap '^  TALDRO_AI_TASTE_DAILY_CAP: "500"$' 'a literal TALDRO_AI_TASTE_DAILY_CAP'
      want_in "$env" configmap '^  TALDRO_AI_DRAFTS_PER_MIN: "20"$' 'a literal TALDRO_AI_DRAFTS_PER_MIN'
      # The key comes from the same SOPS Secret as DATABASE_URL, under its own key. Without this
      # the pod sits in CreateContainerConfigError and ArgoCD reports Progressing for ever.
      block=$(grep -E -A4 '^ {12}- name: TALDRO_AI_API_KEY$' "$tmp/$env.deployment.yaml") || true
      grep -qE "^ {18}name: $name\$" <<<"$block" && grep -qE '^ {18}key: ai-api-key$' <<<"$block" \
        || { echo "chart-lint: deployment in the $env render does not read TALDRO_AI_API_KEY from key ai-api-key of the $name Secret" >&2; exit 1; }
      # Without this rule the API pod's egress is DNS and Postgres only, and every draft times out
      # -- with the only symptom a 502 whose cause is in the provider client's error, not the log
      # of anything in this cluster.
      np_egress=$(sed -n "/^  name: $name-api\$/,\$p" "$tmp/$env.networkpolicy.yaml" | sed -n '/^  egress:$/,$p')
      grep -qE '^ {12}cidr: 0\.0\.0\.0/0$' <<<"$np_egress" \
        || { echo "chart-lint: the $env -api NetworkPolicy has no AI egress ipBlock" >&2; exit 1; }
      grep -A4 -E '^ {12}cidr: 0\.0\.0\.0/0$' <<<"$np_egress" | grep -qE '^ {10}port: 443$' \
        || { echo "chart-lint: the $env AI egress peer does not open TCP 443" >&2; exit 1; }
      ;;
    prod)
      # Prod is deliberately untouched by the first AI slice, and this is what says so: with no
      # provider set the render carries no TALDRO_AI_ key at all and no AI egress.
      deny "$env" '^  TALDRO_AI_[A-Z_]+:' 'any TALDRO_AI_ key (prod has no provider in this slice)'
      deny "$env" '^ {12}cidr: 0\.0\.0\.0/0$' 'an AI egress ipBlock'
      ;;
  esac
```

Run (repository root, locally): `mise run chart:lint`
Expected: it fails with `chart-lint: configmap in the staging render is missing: the anthropic provider`.

- [ ] **Step 2: Implement**

`deploy/helm/taldro/values.yaml`, at the end of the `config:` map:

```yaml
  # AI (spec docs/superpowers/specs/2026-09-17-ai-first-release-design.md). Empty `provider`
  # switches every AI feature off: GET /api/v1/server reports ai.drafts false, the draft route
  # answers 503 ai_disabled, and the render carries no TALDRO_AI_ key at all -- which is the
  # golden-diff proof that a chart with AI in it changes nothing for a deployment without it.
  ai:
    # anthropic | openai-compatible
    provider: ""
    # The FULL URL of the completion endpoint. Empty means the provider's default, which exists
    # only for anthropic; required for openai-compatible, e.g.
    # http://ollama.ai.svc:11434/v1/chat/completions
    endpoint: ""
    # Empty means claude-sonnet-5 for anthropic; required for openai-compatible.
    model: ""
    timeout: 25s
    # Empty leaves the binary's per-provider default: false for anthropic, true otherwise.
    generic: ""
    draftsPerMin: 20
    # all: everyone on this instance may use AI (the self-hosted case).
    # taste: each confirmed account gets tasteActions AI actions for its lifetime.
    access: all
    tasteActions: 25
    tasteDailyCap: 500
    # Decimal US dollars per million tokens, both or neither. Empty means the ledger records no
    # cost -- "unknown", which is not the same statement as "free".
    priceInputPerMtok: ""
    priceOutputPerMtok: ""
    # Comma-separated addresses exempt from the allowance and the daily cap, until plan keys exist.
    unlimitedEmails: ""
    # Read TALDRO_AI_API_KEY from key `ai-api-key` of existingSecret. Switch off for a local model
    # that takes no key -- with it on and no such key in the Secret, the pod sits in
    # CreateContainerConfigError and nothing in the render says why.
    apiKeySecret: true
```

and under `networkPolicy:`:

```yaml
  # Where the API may open HTTPS connections to when config.ai.provider is set. A NetworkPolicy
  # cannot name a hostname, so this is a CIDR on one port; narrow it to the provider's published
  # ranges if it has any. A self-hosted endpoint on another port needs its own policy -- 443 is
  # the only port this rule opens, deliberately.
  aiCidr: 0.0.0.0/0
```

`templates/configmap.yaml`, at the end:

```yaml
  {{- if .Values.config.ai.provider }}
  TALDRO_AI_PROVIDER: {{ .Values.config.ai.provider | quote }}
  TALDRO_AI_TIMEOUT: {{ .Values.config.ai.timeout | quote }}
  TALDRO_AI_DRAFTS_PER_MIN: {{ .Values.config.ai.draftsPerMin | int64 | quote }}
  TALDRO_AI_ACCESS: {{ .Values.config.ai.access | quote }}
  TALDRO_AI_TASTE_ACTIONS: {{ .Values.config.ai.tasteActions | int64 | quote }}
  TALDRO_AI_TASTE_DAILY_CAP: {{ .Values.config.ai.tasteDailyCap | int64 | quote }}
  {{- /* The optional ones are rendered only when set: the binary refuses an empty value for each
  of them at startup, so an unconditional key would turn "leave the default" into a pod that will
  not boot. */}}
  {{- with .Values.config.ai.endpoint }}
  TALDRO_AI_ENDPOINT: {{ . | quote }}
  {{- end }}
  {{- with .Values.config.ai.model }}
  TALDRO_AI_MODEL: {{ . | quote }}
  {{- end }}
  {{- if ne (toString .Values.config.ai.generic) "" }}
  TALDRO_AI_GENERIC: {{ .Values.config.ai.generic | quote }}
  {{- end }}
  {{- with .Values.config.ai.priceInputPerMtok }}
  TALDRO_AI_PRICE_INPUT_PER_MTOK: {{ . | quote }}
  {{- end }}
  {{- with .Values.config.ai.priceOutputPerMtok }}
  TALDRO_AI_PRICE_OUTPUT_PER_MTOK: {{ . | quote }}
  {{- end }}
  {{- with .Values.config.ai.unlimitedEmails }}
  TALDRO_AI_UNLIMITED_EMAILS: {{ . | quote }}
  {{- end }}
  {{- end }}
```

`templates/deployment.yaml`, after the `DATABASE_URL` env entry (and after the SMTP block if the other lane has landed):

```yaml
            {{- if and .Values.config.ai.provider .Values.config.ai.apiKeySecret .Values.existingSecret }}
            - name: TALDRO_AI_API_KEY
              valueFrom:
                secretKeyRef:
                  name: {{ .Values.existingSecret }}
                  key: ai-api-key
            {{- end }}
```

`templates/networkpolicy.yaml`, in the `-api` policy's `egress:` after the database rules:

```yaml
    {{- if .Values.config.ai.provider }}
    {{- /* The AI provider. Everything else the API pod may reach is in this namespace or is
    kube-dns; a NetworkPolicy cannot name a hostname, so this is a CIDR on one port. Its own list
    entry, so it ORs with the peers above rather than ANDing into one of them. */}}
    - to:
        - ipBlock:
            cidr: {{ .Values.networkPolicy.aiCidr }}
      ports:
        - protocol: TCP
          port: 443
    {{- end }}
```

`deploy/helm/examples/staging.yaml`, under `config:`:

```yaml
  ai:
    provider: anthropic
    model: claude-sonnet-5
    access: taste
    priceInputPerMtok: "2"
    priceOutputPerMtok: "10"
```

`deploy/helm/examples/prod.yaml` is **not** touched: prod has no provider in this slice, and its golden proves it.

Regenerate the goldens deliberately, with the commands already in `scripts/chart-lint.sh`:

```bash
for env in staging prod; do
  helm template "taldro-$env" deploy/helm/taldro -f "deploy/helm/examples/$env.yaml" \
    --namespace "taldro-$env" --set ui.enabled=false \
    | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' \
    > "deploy/helm/goldens/$env-no-ui.yaml"
done
```

Then read `git diff deploy/helm/goldens`: **`prod-no-ui.yaml` and `bundled.yaml` must show no change at all**, and `staging-no-ui.yaml` must show only the six `TALDRO_AI_*` ConfigMap keys plus the three optional ones the example sets, the one env entry on the API container, and the one egress rule. Anything else in that diff is a bug in this task, not a golden to accept.

- [ ] **Step 3: Run it, see it pass**

Run: `mise run chart:lint`
Expected: `chart ok (staging and prod assertions pass; taldro and taldro-staging render identically apart from helm.sh/chart)`.

Also, by hand:

```bash
helm template taldro deploy/helm/taldro --set postgresql.auth.password=devpw \
  --set config.ai.provider=openai-compatible --show-only templates/deployment.yaml \
  | grep -c TALDRO_AI_API_KEY
```
Expected: `0` — a development install with no `existingSecret` renders no secret reference, so it starts.

```bash
helm template taldro deploy/helm/taldro --set existingSecret=taldro --set postgresql.enabled=false \
  --set externalDatabase.secretName=x --set config.ai.provider=openai-compatible \
  --set config.ai.apiKeySecret=false --show-only templates/deployment.yaml \
  | grep -c TALDRO_AI_API_KEY
```
Expected: `0` — `apiKeySecret: false` is how a local model with no key is deployed.

- [ ] **Step 4: The mutation**

Delete the `{{- if .Values.config.ai.provider }}` guard around the ConfigMap block so the keys render unconditionally, run `mise run chart:lint` → it fails with `chart-lint: the prod render must not contain: any TALDRO_AI_ key (prod has no provider in this slice)`. Revert.

- [ ] **Step 5: Commit and open PR 4**

```bash
git add deploy/helm/taldro/values.yaml deploy/helm/taldro/templates/configmap.yaml \
        deploy/helm/taldro/templates/deployment.yaml deploy/helm/taldro/templates/networkpolicy.yaml \
        deploy/helm/examples/staging.yaml deploy/helm/goldens/staging-no-ui.yaml scripts/chart-lint.sh
git commit -m "feat(chart): AI settings, the ai-api-key secret key and the provider egress rule"
git push
gh pr create --title "feat(chart): AI settings, the ai-api-key secret key and the provider egress" --fill
gh pr diff <n> --name-only     # deploy/ and scripts/chart-lint.sh only
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: the mutation run (Step 4); that `prod-no-ui.yaml` and `bundled.yaml` are byte-identical to before, which is the chart's proof of "unset changes nothing"; and the follow-up in the k8s repository (Task 14) named explicitly — the `ai-api-key` key in the SOPS Secret `taldro-staging` and the `config.ai` block in that environment's ArgoCD values, with the unlimited-emails list left for the owner.

---

## Task 13: The whole gate, and the PR checklist

**Files:** none new; this task runs everything and fixes what it finds.
- Branch: `chore/ai-slice-1-gate` (only if something needs fixing; otherwise no PR)

- [ ] **Step 1: The API gate**

Run: `git switch main && git pull && git push` (a no-op push to make the ref current on the build host), then
`w0-build main 'mise run api:lint && mise run api:openapi:check && mise run api:test; echo "EXIT=$?"'`
Expected: fmt, clippy, `cargo deny` and `cargo sqlx prepare --check` clean; the document fresh and redocly-clean; every test green, `ai_draft`, `ai_access`, `ai_server` and `fake_provider` among them. `EXIT=0`.

- [ ] **Step 2: The fuzz**

Run (locally, docker): `mise run api:fuzz`
Expected: exit 0, `numbering invariants: 0 violations`, `draft` and `my_ai` in the tested-operations summary, no 5xx.

- [ ] **Step 3: The rest**

Run: `mise run chart:lint && mise run --skip-tools workflows:lint` locally, and
`w0-build main 'mise run app:client:check && mise run ui:client:check && mise run ui:check && mise run app:check; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 4: The mutation pass**

For each "Mutation:" line in Tasks 1–12, apply it, run the named test on the build host, see red, revert. Record any test that stayed green — that is a test to fix before the release. The two that matter most and must be run whatever else is skipped:
- the advisory lock in `ledger::reserve` (Task 7, mutation 5) → `wait_until_lock_blocked` panics;
- the ConfigMap guard (Task 12, step 4) → `chart-lint` refuses the prod render.

- [ ] **Step 5: Staging** — Task 14.

**PR checklist** (every PR of this plan):
- Conventional title with scope; the body says what the task does, the command run and its `EXIT=` line, which mutations were run, and what is left out.
- `api/.sqlx/` committed if any `sqlx::query!` changed; `api/openapi.json`, `ui/web/src/api/schema.d.ts` and the Kotlin client committed if any handler or DTO changed.
- No secret in the diff: `git diff --cached | grep -i -E 'sk-ant|api[_-]?key|password|secret'` — the only allowed matches are the key NAMES (`ai-api-key`, `smtp-password`), the field names, `TALDRO_AI_API_KEY`, and the test constants `correct horse` and `sk-ant-test`.
- `gh pr diff <n> --name-only` shows only the task's paths; then `gh pr checks <url> --watch --fail-fast` green; then `gh pr merge --squash`.

---

## Task 14: Rollout — the k8s merge request, and one real draft against staging

**Repository:** `~/Sync/code/k8s` (GitLab, `schauer.to/k8s`). **Through a merge request, never `kubectl`.** Prod is not touched.
**Files:** `clusters/main-ha/secrets/taldro-staging-secrets.yaml`, `clusters/main-ha/apps/taldro-staging/application.yaml`
**Branch:** `taldro-staging-ai`

- [ ] **Step 1: The key, into SOPS**

The Anthropic key is Bitwarden item **"taldro Anthropic API key (taldro AI)"**, id `b815dbde-3a54-4f7a-81d5-6f72c7c34ad1`. Never echo it, never put it on a command line that a history file keeps.

```bash
cd ~/Sync/code/k8s
git switch main && git pull && git switch -c taldro-staging-ai
bw sync
KEY=$(bw get password b815dbde-3a54-4f7a-81d5-6f72c7c34ad1)
[ -n "$KEY" ] || { echo "the Bitwarden item gave nothing; unlock the vault"; }
sops --set "[\"stringData\"][\"ai-api-key\"] \"$KEY\"" clusters/main-ha/secrets/taldro-staging-secrets.yaml
unset KEY
```

Verify without printing the value:

```bash
grep -c '^    ai-api-key: ENC\[' clusters/main-ha/secrets/taldro-staging-secrets.yaml   # 1
sops -d clusters/main-ha/secrets/taldro-staging-secrets.yaml | grep -o '^  ai-api-key: sk-ant-' # sk-ant-
git diff --stat   # one file, one line added
```

The Secret already carries `POSTGRES_PASSWORD`, `DATABASE_URL`, `TALDRO_UI_COOKIE_KEY` and the two SMTP keys; `ai-api-key` joins them under the same age recipient, because `.sops.yaml`'s `clusters/main-ha/secrets/` rule covers the file.

- [ ] **Step 2: The staging values**

`clusters/main-ha/apps/taldro-staging/application.yaml`, inside `spec.source.helm.values`, in the `config:` block after `rustLog`:

```yaml
        config:
          trashRetentionDays: 7
          rustLog: "info,taldro=debug"
          # AI, first slice (2026-09-18): autofill from photo, on staging only. The key is
          # `ai-api-key` in the SOPS Secret taldro-staging.
          #
          # access: taste -- each CONFIRMED account on staging gets 25 lifetime AI actions and the
          # instance stops at 500 a day. The prices are Claude Sonnet 5's published figures in US
          # dollars per million tokens, and they are what puts a cost on every row of ai_usage;
          # they are a record of what was spent, not a bill anyone is sent.
          #
          # unlimitedEmails: LEFT EMPTY FOR THE OWNER TO FILL with the addresses that should be
          # exempt while plan keys do not exist yet. Until it is filled the owner's own staging
          # account has 25 drafts like anybody else's.
          ai:
            provider: anthropic
            model: claude-sonnet-5
            access: taste
            priceInputPerMtok: "2"
            priceOutputPerMtok: "10"
            unlimitedEmails: ""
```

Nothing else changes: `networkPolicy.aiCidr` keeps the chart default `0.0.0.0/0`, `config.ai.apiKeySecret` keeps its default `true`, and `existingSecret: taldro-staging` is already set — which is what makes the `ai-api-key` reference render.

- [ ] **Step 3: The merge request**

```bash
git add clusters/main-ha/secrets/taldro-staging-secrets.yaml \
        clusters/main-ha/apps/taldro-staging/application.yaml
git commit -m "taldro-staging: switch AI on (anthropic, claude-sonnet-5, taste)"
git push -u origin taldro-staging-ai
glab mr create --title "taldro-staging: switch AI on" --fill --remove-source-branch
```

Wait for the pipeline (`validate:manifests` and the SOPS check), then merge through GitLab. Do not `kubectl apply` anything; ArgoCD adopts the commit on the Git webhook within about 75 seconds.

- [ ] **Step 4: Watch it land**

```bash
kubectl -n taldro-staging get deploy taldro-staging -o jsonpath='{.status.readyReplicas}{"\n"}'
kubectl -n taldro-staging get cm taldro-staging -o jsonpath='{.data.TALDRO_AI_PROVIDER}{" "}{.data.TALDRO_AI_MODEL}{" "}{.data.TALDRO_AI_ACCESS}{"\n"}'
curl -sS https://staging.api.taldro.com/api/v1/server | python3 -m json.tool
```
Expected: one ready replica; `anthropic claude-sonnet-5 taste`; and `"ai": {"drafts": true, "ask": false, "generic": false}`. All read-only commands.

If the pod does not become ready, `kubectl -n taldro-staging logs deploy/taldro-staging | tail -40` — a missing `ai-api-key` shows as `CreateContainerConfigError` on the pod, and a malformed value shows as the API refusing to start with `TALDRO_AI_... is invalid: ...` in the first log line.

- [ ] **Step 5: One real draft**

```bash
API=https://staging.api.taldro.com/api/v1
# A throwaway account. Mail is off on staging until the SMTP lane lands, so registration marks the
# account confirmed -- which is what `taste` requires. Once mail is on, click the verification
# link first or this answers 403 email_unverified, and that is the rule working.
TOKEN=$(curl -sf -X POST "$API/auth/register" -H 'content-type: application/json' \
  -d '{"email":"ai-smoke@example.com","password":"correct horse battery","display_name":"AI smoke","token_name":"smoke"}' \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')
INV=$(curl -sf "$API/inventories" -H "authorization: Bearer $TOKEN" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["id"])')
curl -sS "$API/me/ai" -H "authorization: Bearer $TOKEN"     # {"access":"taste","taste_remaining":25}
python3 -c 'import base64,json,sys; print(json.dumps({"image":{"base64":base64.standard_b64encode(open(sys.argv[1],"rb").read()).decode(),"mime":"image/jpeg"}}))' ~/photos/test-item.jpg > /tmp/draft.json
curl -sS -X POST "$API/inventories/$INV/ai/draft" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' --data @/tmp/draft.json | python3 -m json.tool
curl -sS "$API/me/ai" -H "authorization: Bearer $TOKEN"     # taste_remaining is 24
rm -f /tmp/draft.json
```

Read the draft: the name should be the thing in the photograph, `properties` at most five with lowercase keys, `model` `claude-sonnet-5`, `generic` false, and **no property naming a room, a shelf or a box** — if one appears, the prompt needs a line and that is a follow-up issue, not a rollback.

- [ ] **Step 6: The ledger row**

```bash
kubectl -n taldro-staging exec -it taldro-staging-postgresql-1 -- \
  psql -U postgres -d taldro -c \
  "select kind, provider, model, input_tokens, output_tokens, cost_micro_usd, taste, created_at
     from ai_usage order by created_at desc limit 5;"
```
Expected: one row, `draft | anthropic | claude-sonnet-5`, both token counts non-zero, `cost_micro_usd` equal to `input_tokens * 2 + output_tokens * 10` (check it by hand — that is the arithmetic the price list will be built on), `taste` true. `kubectl exec` for a read is the one kubectl the k8s repository's rules allow.

Write the measured cost into the PR body of the k8s merge request and into `ai/eval/README.md`'s notes when a full evaluation run follows: **this single number is the first real datum for the price list.**

- [ ] **Step 7: Clean up and stop**

```bash
curl -sf -X DELETE "$API/me" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d '{"password":"correct horse battery"}'
```
The account goes, and its ledger rows go with it (`on delete cascade`). **Prod is not touched in this slice**: no prod values change, no prod Secret gains a key, and the prod chart render is the same bytes it was.

---

## Self-review

| Spec requirement (2026-09-17, *Autofill from photo* and around it) | Task |
|---|---|
| Configuration table, every variable, its default, "refuses to start on a malformed value" | 1 (`no_provider_means_no_ai_but_the_values_are_still_read`, `malformed_ai_values_are_named`, and the four shape tests) |
| `TALDRO_AI_PROVIDER` unset = no AI anywhere, no behaviour change | 6 (`without_a_provider_the_route_is_503_ai_disabled`), 8 (`without_a_provider_the_server_offers_no_ai`), 12 (the prod golden is byte-identical) |
| Provider trait with `anthropic` and `openai-compatible`, both returning the draft AND token usage | 3 (the four wire-shape unit tests), 4 (both clients over real HTTP) |
| Per-call timeout | 1 (`the_provider_timeout_stays_below_the_request_timeout`), 3 (`AiError::Timeout`), 6 (`an_unbilled_failure_leaves_no_row`) |
| Upstream failures map to the spec's errors, logged, never echoed | 1 (`the_ai_failures_carry_their_status_and_their_reason`), 6 (`a_billed_upstream_failure_is_502_and_still_costs_a_row`) |
| `POST /inventories/{inv}/ai/draft`, the `AiDraft` shape | 2 (the shape and `normalise`), 6 (the endpoint), 9 (the document) |
| Editor role or above | 6 (`a_viewer_may_not_draft_and_a_stranger_sees_no_inventory`) |
| The existing image limit | 6 (`the_image_limits_are_the_item_limits_and_they_bite_first`, `the_provider_is_handed_the_uploaded_file`) |
| `TALDRO_AI_DRAFTS_PER_MIN`, `429 rate_limited` | 6 (`the_rate_limit_is_per_user_and_says_when_to_return`, plus the two limiter unit tests) |
| Owner ruling: at most five properties; six in → five out | 2 (`six_properties_in_are_the_five_first_by_key_out`), 6 (the endpoint test asserts five reach a client) |
| The prompt forbids inventing serials/barcodes and never proposes a location | 2 (`the_prompt_states_the_rules_a_draft_is_judged_by`) |
| Property keys normalised to lowercase | 2 (`property_keys_are_lowercased_and_the_unsavable_ones_dropped`) |
| Structured output via the provider's JSON-schema mode | 2 (`the_schema_is_one_a_provider_will_accept`), 3 (`output_config.format` / `response_format`), 4 (both proved over HTTP) |
| `ai_usage` table: user, inventory nullable on delete, kind, provider, model, tokens, cost, taste, created_at | 5 |
| EVERY provider call writes a row, failed calls that consumed tokens included | 6 (`a_photo_becomes_a_draft_and_one_ledger_row`, `a_billed_upstream_failure_is_502_and_still_costs_a_row`, `an_unbilled_failure_leaves_no_row`, `a_nameless_draft_is_an_upstream_failure`) |
| The access check runs BEFORE the provider and is race-safe | 7 (`two_calls_cannot_both_spend_the_last_action`, against the lock) |
| Exhausted taste → 403 `ai_allowance_used` | 7 (`a_taste_account_gets_its_actions_and_then_a_403`) |
| Daily cap → 503 `ai_busy` | 7 (`the_daily_cap_is_the_whole_instance_and_is_503_ai_busy`) |
| Unverified under taste → 403 `email_unverified` | 7 (`an_unverified_address_is_refused_under_taste_and_not_under_all`) |
| `TALDRO_AI_UNLIMITED_EMAILS` exempt | 1 (`the_money_settings_are_read_whole`), 7 (`an_unlimited_address_spends_neither_counter`), 8 (`an_unlimited_address_has_no_counter`) |
| Cost in micro-USD, NULL when unpriced | 5 (four arithmetic tests), 7 (`a_priced_instance_writes_the_cost_of_every_call`) |
| `GET /api/v1/server` gains `ai { drafts, ask: false, generic }` | 8 (`without_a_provider_the_server_offers_no_ai`, `with_a_provider_drafts_are_on_and_ask_is_not`) |
| `GET /me/ai` → `{ access, taste_remaining }` | 8 (`me_ai_counts_down_the_taste_allowance`, `an_unlimited_address_has_no_counter`, `me_ai_needs_a_bearer`) |
| In-process fake provider driving the whole path | 3 (`FakeProvider`), 6–8 (every integration test) |
| Tests: config parsing, prompt assembly, draft schema validation, roles, rate limit, disabled/upstream, ledger rows, cost, the taste counter incl. the race, the daily cap, the unlimited list | 1, 2, 5, 6, 7, 8 |
| Fuzz: `draft` held out of the stateful phase; the fake as a compose + CI service | 4 (the compose service), 10 (the holdout and the guard) |
| OpenAPI document + both generated clients + the web schema; `tests/openapi.rs` tables | 8 (regenerated), 9 (the tables and the document prose) |
| Evaluation command: accuracy, mean tokens, mean cost per draft per model | 11 |
| Chart: `config.ai.*`, `ai-api-key` from `existingSecret`, `networkPolicy.aiCidr` on 443, chart-lint, goldens | 12 |
| Rollout: the SOPS key, the staging values, one real draft, the ledger row checked, prod untouched | 14 |

**Deviations from the spec, each deliberate:**

1. **`TALDRO_AI_TIMEOUT` defaults to `25s`, not the spec's `30s`, and a value at or above 30 s is refused.** The API's own `REQUEST_TIMEOUT` is 30 s: at 30 s the outer timeout layer fires first, the handler is dropped, and a hung provider becomes a 408 with no reason and — worse — an unsettled ledger row. The provider deadline has to be strictly inside the request deadline for the spec's own 502 to be reachable at all.
2. **`TALDRO_AI_API_KEY` is required for `anthropic`.** The spec's table marks it optional (for Ollama's sake). A Messages call with no key is a 401 on every draft, found by the first person who takes a photograph; the refusal is at boot instead. Optional stays optional for `openai-compatible`.
3. **`TALDRO_AI_ENDPOINT` is the full URL of the completion endpoint, not a base.** The spec says only "URL". The two providers carry their path differently, and deriving one from a base is how a deployment posts to `/v1/v1/chat/completions` and reads the 404 as "the model is down".
4. **Six properties in means five out, never a rejection** (the owner's open question, decided here). A draft with one property too many still has a good name, a good description and five good properties; rejecting it spends an AI action on an empty form and makes the person type the item from scratch. Which five is decided by key order, because no rule here can know which of six somebody wanted.
5. **`normalise` repairs rather than refuses, with one exception.** Control characters and NUL are stripped, over-long text is cut to the item limits, an unsavable property is dropped, tags are deduplicated and capped. Only a missing name is a failure — a form with nothing to show and nothing to correct is not a draft.
6. **`bad_gateway` is a code of its own** (`502`), added to `ERROR_CODES`. The spec names the status and the reason; every code in this crate maps to exactly one status and the OpenAPI test insists on it, so a bare 502 with no code could not exist here. The reason rides in `details` as the spec asks.
7. **The ledger row is the reservation.** The spec asks for a row per call; this plan inserts it before the call so the same row is also the thing that makes the allowance race-safe, and settles or releases it afterwards. A failure that consumed nothing releases its row rather than leaving a row of zeroes, which would read as a call that was free.
8. **One instance-wide advisory lock (`pg_advisory_xact_lock(2, 0)`), not a per-user one.** The daily cap is a count over the whole instance, so a per-user lock would make the allowance safe and leave the cap racing. The lock is held for three short statements, before anything slow happens.
9. **`ai_usage` cascades on account deletion.** A person who deletes their account takes their ledger rows with them, and could in principle register again for another allowance. The answer to that is the confirmed address `taste` already requires, not a ledger that outlives the person it is about; keeping orphan rows for anti-abuse would be keeping a record of somebody who asked to be forgotten.
10. **The draft probes the image header instead of decoding it.** Item create and update decode and thumbnail, and take permits from the memory budget for it. A draft stores nothing, so there is no thumbnail to make; `decode_base64` + `probe` give the same 400, 413 and 415 without a decoded pixel, which is why `draft` is in the `budgeted` list for its 413 and its 503 but never meets the memory budget.
11. **The prompt carries no user data.** The spec does not say either way. Nothing about the caller, the inventory or its other items reaches the provider, which is what makes the clients' privacy sentence literally true: what leaves this server is one photograph and a constant.
12. **The fake provider is a compose service, not a GitHub Actions `services:` entry.** Actions services start before the checkout and cannot mount a repository file. The fuzz job's stack *is* compose (`compose.test.yml`), so the fake is a CI service there; the Rust tests need no external service at all, because `api/tests/fake_provider.rs` starts its own axum servers — which proves more than a shared container would, since it asserts what actually went over the wire.
13. **`config.ai.apiKeySecret`, beyond the chart values the task names.** Rendering the `ai-api-key` reference whenever a provider is set would put a deployment with a local Ollama into `CreateContainerConfigError` with nothing in the render saying why. The flag defaults to `true`, so the hosted case needs no thought.
14. **`ai_eval` lives at `api/src/bin/ai_eval.rs`, not under `ai/eval/`.** A Rust binary in the API crate is compiled, clippy'd and unit-tested by the existing `api` job and shares the provider code it measures; a directory outside `api/`, `scripts/`, `app/`, `ui/` and `deploy/` matches no CI filter and would be gated by nothing. `ai/eval/README.md` keeps the documentation where the spec asked for it. `deploy/Dockerfile` builds `--bin taldro`, so the deployed image is unchanged.
15. **`asks_per_min` is parsed and never read.** The spec's table has it and `ask` is not in this slice; a deployment that sets it must not be refused, and a variable silently ignored is worse than a field with a comment saying why it is idle.

### Critical Files for Implementation

- /home/schaurian/Sync/code/taldro/api/src/config.rs
- /home/schaurian/Sync/code/taldro/api/src/ai/ledger.rs
- /home/schaurian/Sync/code/taldro/api/src/ai/handlers.rs
- /home/schaurian/Sync/code/taldro/api/src/lib.rs
- /home/schaurian/Sync/code/taldro/deploy/helm/taldro/templates/configmap.yaml