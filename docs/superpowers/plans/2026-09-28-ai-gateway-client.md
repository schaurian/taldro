# The taldro AI gateway, client side — `TALDRO_AI_PROVIDER=taldro` — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Spec plan 11 of issue #186, client half. A self-hosted server in instance mode sets `TALDRO_AI_PROVIDER=taldro` and nothing else: every AI call (draft, ask, find) goes to taldro's gateway at `TALDRO_AI_GATEWAY` (default `https://ai.taldro.com`) with the plan key as the bearer; the gateway's count of the plan's allowance is authoritative, this server's `ai_usage` rows are its mirror; a refusal the gateway makes for the plan's reasons reaches the caller as the plan's own refusal; the ledger keeps exactly the actions the gateway counted and releases the rest; `GET /me/ai` and `GET /me/plan` show the gateway's number, cached for a minute, and this server's own when the gateway cannot say; `GET /server` says `ai.gateway: true` and both clients' privacy paragraph names taldro's AI service. The gateway SERVICE is not built here (Decided question 1); its wire is fixed here and tested against a fake.

**Architecture:** API — `api/src/ai/gateway_wire.rs` is the wire v1, pure serde types and `spender_id`, meant for both ends. `api/src/ai/gateway.rs` is the client: `Gateway` implements `AiProvider` (`POST /v1/complete`) and answers the allowance (`GET /v1/allowance`, 60 s cache per person, negative results cached too), and `map_response` is the one function that turns the wire into `AiError`. `AiError` gains `Declined(Declined)`: the gateway refused for the plan's reasons and counted nothing — released like `Refused`, answered as `plan_allowance_used` / `plan_seats_used` / `plan_expired` / `plan_no_ai` by `ledger::failure_error`, and the three AI handlers settle and answer every failure through one `ledger::fail`. `Completion` gains `meter` (the action id, the spender, the kind) set from the reservation by `Completion::metered`. `config.rs` gains the provider, `TALDRO_AI_GATEWAY`, and the refusals; `AiConfig` gains `counts_plans`, `offers_taste` and `local_limits`, and `ledger::reserve` asks those instead of `access == All`. `AppState` gains `gateway`, built in `assemble` from the AI configuration and the instance key. Web — `privacyCopy(generic, gateway)` in `ui/web/src/ai/copy.ts` is THE wording table; `AiSettings` passes `ai.gateway`. Android — `AiCapability.gateway`, `AiCopy.privacy(generic, gateway)` copying the web's sentence verbatim, `SettingsUiState.aiGateway`. Helm — `config.ai.gateway`.

**Tech Stack:** API — Rust 2024, axum 0.8 + `utoipa-axum`, reqwest 0.12 (rustls), `sha2` 0.10, `time` 0.3 (rfc3339 serde, `macros`), sqlx 0.8 (`#[sqlx::test]`), `cargo-nextest`. Web — TypeScript 5.9 strict, React 19.2, `@mantine/core` 8.3.18, Vitest 3.2.4 + Testing Library + MSW 2.12.4. Android — Kotlin Multiplatform, Compose Multiplatform, the generated ktor client, `:shared:testDebugUnitTest`, Maestro. Helm 3 + `kubeconform` through `mise run chart:lint`.

**Spec:** `docs/superpowers/specs/2026-09-18-plans-and-keys-design.md` — *Configuration* (the `TALDRO_AI_GATEWAY` and `TALDRO_AI_PROVIDER` rows, the chart's `config.ai.gateway`), *Claims (v1)* (`ai.per_seat`, `ai.pooled`, `ai.gateway`, `sub`), *Public keys and rotation* (revocation lives only at the gateway), *The taldro AI gateway*, *What a fork … cannot get around*, *Security notes* (the key is a credential on the gateway; never logged), *Implementation plans* item 11. `docs/superpowers/specs/2026-09-17-ai-first-release-design.md` — the provider switch, `TALDRO_AI_TIMEOUT`, the `502 ai_provider` and `503 ai_disabled` errors, the privacy paragraph. The ledger rules are those of `api/src/ai/ledger.rs`'s module doc (release only what was never accepted). Format and lane rules: `docs/superpowers/plans/2026-09-25-where-does-this-belong.md` and `CLAUDE.md`.

## Coordinator rulings

*(left empty for the coordinator)*

---

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **Contract first.** **PR G1** is the contract and nothing else: the wire module `api/src/ai/gateway_wire.rs` (types only, no caller), `ai.gateway` on `GET /server` answering `false`, the restated `MyAi.access` description, the regenerated `api/openapi.json`, **both** generated clients (`mise run ui:client`, `mise run app:client`), `ui/web/src/api/schema.d.ts`, and the wire section appended to the spec. **PR G2** (API), **PR G3** (web) and **PR G4** (Android) start from G1 on `main`, in parallel; the client lanes build against fixtures with `gateway: true`. No client task regenerates or hand-edits a generated file.
- **In-flight work.** The only open PR at planning time is #415 (release-please); nothing conflicts. On a conflict in `api/openapi.json`, `api/.sqlx/` or a generated client, take `main`'s version and rerun the generator.
- **No migration, no new `sqlx::query!`.** `ai_usage` already carries `plan_subject`, `plan_key_id`, `plan_period_start` and `spender`; the gateway rows use them as they are. The tests use `sqlx::query` / `sqlx::query_scalar` (unchecked), so `api/.sqlx/` does not change; `cargo sqlx prepare --check` stays in the gate to prove it.
- **No new dependency.** `reqwest`, `sha2`, `base64`, `time` and `uuid` are already in `api/Cargo.toml`. No task changes `api/Cargo.toml`, `Cargo.lock`, `ui/web/package.json`, `ui/web/package-lock.json` or `app/gradle/libs.versions.toml`.
- **The plan key never reaches a log line, an error message or a `Debug` output.** `Gateway` is deliberately not `Debug`; the key goes only into `bearer_auth` (reqwest marks that header sensitive). `jti` and `sub` may be logged; the key may not.
- **Nothing is documented to customers yet.** `docs/self-hosting.md`, `selfhost/.env.example`, `selfhost/compose.yml` and `.env.example` are NOT changed: `ai.taldro.com` does not answer until the gateway service ships (Decided question 17). A reviewer who finds one of them in a PR of this plan has found an out-of-scope path.
- **ONE wording table, and it is the web's.** The only user-visible string of this plan is the gateway privacy paragraph, `PRIVACY_GATEWAY` in `ui/web/src/ai/copy.ts` (Decided question 14 is that string). Android's `AiCopy.PRIVACY_GATEWAY` copies it verbatim and `AiCopyTest` pins the literal; Android writes no wording of its own.
- **Nothing heavy runs on the workstation.** Every cargo, npm, Gradle, helm, emulator and script gate runs on the build host: `git push`, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`. Read the `w0-build: <ref> = <sha>` line — it must be the commit you pushed — and the `EXIT=` line. **Never pipe a gate into `tail`, `head`, `grep` or `jq`.** Formatting is `w0-fmt <git-ref> <path>… | git apply`, committed as `style(api): format`, `style(ui): prettier` or `style(app): ktlint format`. Only `git`, `gh`, `scp`, `base64` and editors run locally. A queued `w0-build` is waited for in the **foreground**, in bounded chunks; never background a gate.
- **Three w0 gotchas.** (1) `$…` inside a gate is evaluated on the build host; anything longer than two lines goes into a committed script. (2) An interrupted `w0-build` leaves its transient unit: `ssh w0 'systemctl list-units "taldro-build-*" --no-legend'`, then `ssh w0 'sudo systemctl stop <unit>'`. (3) `_sqlx_test_` databases collide between lanes: **every API command in this plan uses this plan's own database**, created once per lane:

  ```bash
  w0-build <branch> 'createdb -h localhost -U taldro taldro_gateway 2>/dev/null; echo "EXIT=$?"'
  # every cargo command that touches the database:
  w0-build <branch> 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_gateway; echo "EXIT=$?"'
  ```
- **Stage by explicit path.** Never `git add -A`, `git add .` or `git commit -a`. Before every `gh pr merge --squash`, `gh pr diff <n> --name-only` lists only the paths that PR's tasks name. **Merge gate:** `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground, then `gh pr merge --squash <url>`. No auto-merge.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and the assertion it breaks; every **MUST-RUN** one says why nothing else keeps that assertion true. Per PR the lane RUNS the must-run ones — batched into ONE committed script and ONE `w0-build` call — and lists the rest in the PR body as "not run". A substitution whose anchor no longer matches is a failure of the batch (`swap` exits non-zero), never a silent pass.

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | MC1 | The wire's words are the spec's | 1 | G1 | `rename_all = "lowercase"` on `CompleteResponse` | `gateway_wire::tests::the_wire_speaks_the_specs_words` |
  | MC2 | The spender id is domain-separated | 1 | G1 | drop `h.update(b"taldro-spender-v1\0");` | `gateway_wire::tests::the_spender_id_is_a_hash_nobody_can_read_back` |
  | MC3 | `ai.gateway` is on `GET /server` | 2 | G1 | remove the field | `ai_server::without_a_provider_the_server_offers_no_ai` |
  | **MG1** | A provider error behind the gateway is kept and counted | 6 | G2 | a `ProviderError => Refused` arm before the real one in `map_response` | `ai_gateway::a_provider_error_behind_the_gateway_is_kept_and_counted` |
  | **MG2** | A refusal of the plan's is released | 5 | G2 | `AiError::Declined(_) => keep_unknown(...)` in `settle_failure` | `ai_gateway::a_spent_allowance_at_the_gateway_is_a_403_and_costs_nothing` |
  | **MG3** | The plan key never travels over plain http off this machine | 4 | G2 | `"http" if loopback \|\| true` in `gateway_url` | `config::tests::a_gateway_over_plain_http_is_refused_unless_it_is_this_machine` |
  | **MG4** | The gateway meters a person by a hash, never by the account id | 6 | G2 | `spender: meter.spender.to_string()` in `Gateway::body` | `ai_gateway::a_draft_goes_to_the_gateway_with_the_plan_key_and_its_meter` |
  | **MG5** | Gateway AI is attributed to the instance plan | 7 | G2 | `counts_plans` = `self.access == AiAccess::Taste` | `ai_gateway::a_draft_through_the_gateway_is_charged_to_the_instance_plan` |
  | **MG6** | A redirect is never followed | 6 | G2 | `Policy::limited(10)` in `Gateway::new` | `ai_gateway::the_gateway_is_never_followed_through_a_redirect` |
  | MG7 | `allowance_used` is `plan_allowance_used` | 5 | G2 | `Declined::AllowanceUsed` arm → `AppError::AiUpstream` in `failure_error` | `ai_gateway::a_spent_allowance_at_the_gateway_is_a_403_and_costs_nothing` (status) |
  | MG8 | `seats_used` is `plan_seats_used` | 5 | G2 | `Declined::SeatsUsed` arm → `AppError::AiUpstream` | `ai_gateway::a_seat_taken_at_the_gateway_is_the_plans_own_refusal` |
  | MG9 | `expired` / `no_gateway` are the plan's words | 6 | G2 | `Refusal::NoGateway` → `Refused` in `map_response` | `ai_gateway::an_expired_or_ai_less_key_at_the_gateway_says_so` |
  | MG10 | A refused key, a 5xx, a 429 cost nothing | 6 | G2 | a non-2xx refusal → `Upstream { usage: None }` | `ai_gateway::a_key_the_gateway_refuses_is_a_502_and_costs_nothing` |
  | MG11 | A timeout behind the gateway is kept | 6 | G2 | `CompleteResponse::Timeout` → `Refused` | `ai_gateway::a_timeout_behind_the_gateway_is_kept` |
  | MG12 | The gateway, not the mirror, decides what is left | 7 | G2 | `if true {` for `if ai.local_limits() {` | `ai_gateway::the_gateway_and_not_this_servers_mirror_decides_what_is_left` |
  | MG13 | No taste through the gateway | 7 | G2 | `Charge::Free if true =>` | `ai_gateway::before_its_term_the_plan_buys_nothing_and_there_is_no_taste` |
  | MG14 | `/me/ai` shows the gateway's count | 9 | G2 | `Some(_) => local,` in `my_ai` | `ai_gateway_allowance::me_ai_and_me_plan_show_the_gateways_count` |
  | MG15 | An unreachable gateway falls back, never fails | 9 | G2 | `None => return Err(AppError::AiUpstream),` in `my_ai` | `ai_gateway_allowance::an_unreachable_gateway_falls_back_to_this_servers_count` |
  | MG16 | The count is asked once a minute | 9 | G2 | drop the `cache.insert` line in `remote` | `ai_gateway_allowance::the_gateways_count_is_asked_once_a_minute` |
  | MG17 | Each person gets their own count | 9 | G2 | cache keyed by `self.subject` | `ai_gateway_allowance::each_person_gets_their_own_count` |
  | MG18 | `taldro` needs `TALDRO_PLAN_KEY` | 4 | G2 | `let Some(key) = key else { return Ok(()) };` in `check_gateway` | `config::tests::the_taldro_provider_refuses_what_it_would_ignore_and_needs_a_gateway_key` |
  | MG19 | A key without gateway AI refuses the boot | 4 | G2 | `Some(ai) if ai.gateway \|\| true` in `check_gateway` | same test |
  | MG20 | `taldro` refuses a provider key, endpoint, model, taste | 4 | G2 | drop the `for (key, why) in` loop | same test |
  | MG21 | `taldro` is not the generic label | 4 | G2 | `provider != AiProviderKind::Anthropic` default for `generic` | `config::tests::the_taldro_provider_calls_the_gateway_with_the_plan_key` |
  | MG22 | A lapsed plan is refused here, the gateway never dialled | 7 | G2 | none needed — structural (`Charge::Expired` is answered before any call); the test is a regression net | `ai_gateway::a_lapsed_plan_is_refused_here_and_the_gateway_is_never_dialled` |
  | MG23 | Every failure of the three routes answers through `fail` | 5 | G2 | ask's Err arm → `return Err(AppError::AiUpstream)` | `ai_gateway::an_ask_answers_the_gateways_refusal_as_the_plans` |
  | MG24 | A metered call carries its action | 5 | G2 | `metered` returns `self` unchanged | `provider::tests::a_metered_call_carries_its_action_and_its_spender` |
  | MG25 | `ai.gateway` follows the configuration | 9 | G2 | `gateway: false` in `server_info` | `ai_gateway_allowance::the_server_says_its_ai_goes_through_taldro` |
  | MG26 | The render carries no provider key under `taldro` | 10 | G2 | drop `(ne .Values.config.ai.provider "taldro")` | `scripts/chart-lint.sh` (the `deny gateway` line) |
  | **MW1** | Web: the paragraph names taldro's AI service | 12 | G3 | `if (gateway && false) return PRIVACY_GATEWAY` | `copy.test.ts`: `says when photos pass through taldro` |
  | MW2 | Web: the card reads `ai.gateway` | 12 | G3 | `privacyCopy(ai.generic)` in `AiSettings` | `AiSettings.test.tsx`: `names taldro AI on a server whose AI goes through the gateway` |
  | **MA1** | Android: Settings names taldro's AI service | 14 | G4 | `AiCopy.privacy(aiGeneric)` in `aiPrivacy` | `SettingsAiTest.a_server_behind_the_gateway_names_taldro_ai` |
  | MA2 | Android says exactly what the web says | 14 | G4 | change one word of `AiCopy.PRIVACY_GATEWAY` | `AiCopyTest.through_the_gateway_the_paragraph_names_taldro_ai` |

  **Must-run per PR:** G1 — none (it changes no behaviour: the one field answers a constant, and the wire has no caller yet). G2 — MG1, MG2, MG3, MG4, MG5, MG6 (six, one over the usual five: two are money, two are the credential and where it may travel, one is privacy, one is the ledger's attribution). G3 — MW1. G4 — MA1.
- **The emulator runs once per PR**, at the end, for the flows the PR can affect, through `w0-build`. **PR G4** → flow `24` (it opens Settings, where the paragraph is). G1 changes `app/` only in generated code with no behavioural change and runs no flow; G2 and G3 change nothing under `app/`.
- **Builders dispatch no subagents.** Lanes count against the cap of **three build lanes at once**: after G1, G2 + G3 + G4 are exactly the cap.
- **An adversary pass is REQUIRED before the release that carries G2** (money and a credential; the standing rule since the reset × email-change takeover). Task 16 hands the coordinator its scope. It does not block G2's merge — `TALDRO_AI_PROVIDER=taldro` is undocumented and unset everywhere — it blocks the release.

---

## PRs, lanes and the order they merge

```
   ┌──────────────────────────────┐
   │ PR G1  contract              │  1 lane   feat/gateway-contract
   │ Tasks 1–3                    │  wire types, ai.gateway=false, openapi,
   └──────┬───────────────────────┘  both clients, web schema, spec section
          │ merged
    ┌─────┴──────────────┬──────────────────────┐
    ▼                    ▼                      ▼
┌────────────────┐ ┌──────────────────┐ ┌──────────────────┐   3 lanes (the cap)
│ PR G2  API     │ │ PR G3  web       │ │ PR G4  Android   │
│ Tasks 4–11     │ │ Tasks 12–13      │ │ Tasks 14–15      │
│ config, client,│ │ the privacy line │ │ the privacy line │
│ ledger, errors,│ │ (THE table)      │ │ (maps onto it),  │
│ allowance,     │ │                  │ │ emulator flow 24 │
│ chart          │ │                  │ │                  │
└───────┬────────┘ └────────┬─────────┘ └────────┬─────────┘
        └──────────┬────────┴────────────────────┘
                   ▼
   ┌──────────────────────────────┐
   │ Task 16  whole gate on main, │  coordinator's session, no PR
   │ staging check, adversary     │
   │ scope, issue comment         │
   └──────────────────────────────┘
```

| PR | Branch | Needs merged first | Real behaviour on staging needs | Must-run |
|---|---|---|---|---|
| G1 | `feat/gateway-contract` | — | — (`ai.gateway` is `false` everywhere) | — |
| G2 | `feat/gateway-client` | G1 | nothing: staging and prod are account mode and never set `taldro` | MG1–MG6 |
| G3 | `feat/ui-gateway-privacy` | G1 | — (fixtures) | MW1 |
| G4 | `feat/app-gateway-privacy` | G1 | — (fake server) | MA1 |

**Neither client PR waits for G2.** Both read `ai.gateway`, which every real server answers `false` until an operator sets `taldro`; the new sentence is reachable only on such a server.

**Task count:** 16 — Tasks 1–3 (G1), 4–11 (G2), 12–13 (G3), 14–15 (G4), 16 (after all four).

---

## File structure

**Created**

- `api/src/ai/gateway_wire.rs` — `VERSION_HEADER`, `VERSION`, `COMPLETE_PATH`, `ALLOWANCE_PATH`, `ActionKind`, `WirePhoto`, `CompleteRequest`, `WireUsage`, `CompleteResponse`, `Refusal` (+ `status`), `WireSeat`, `AllowanceResponse`, `spender_id` (1).
- `api/src/ai/gateway.rs` — `Gateway` (`new`, `body`, `deadline_ms`, `remote`, `fetch`), `impl AiProvider for Gateway`, `map_response`, `allowance_dto`, `seat_dto`, `overlay_plan`, `ALLOWANCE_TTL`, `ALLOWANCE_TIMEOUT`, `ALLOWANCE_CACHE_CAP`, `DEADLINE_MARGIN` (6, 9).
- `api/tests/common/gateway.rs` — `FakeGateway`, `ok_body`, `allowance_body`, `closed_base`, `gateway_config` (6).
- `api/tests/ai_gateway.rs` — the wire, the ledger, the errors (6, 7, 8).
- `api/tests/ai_gateway_allowance.rs` — the allowance preference and `ai.gateway` (9).
- `scripts/mut-gateway-api.sh` (11), `scripts/mut-ui-gateway.sh` (13), `scripts/mut-app-gateway.sh` (15).

**Changed**

- `api/src/ai/mod.rs` — `pub mod gateway_wire;` (1), `pub mod gateway;` (6).
- `api/src/auth/server_info.rs` — `AiInfo.gateway` (2: `false`; 9: real).
- `api/src/ai/handlers.rs` — `MyAi.access` description (2); the draft's failure through `ledger::fail`, `.metered` (5); `my_ai` counts through `counts_plans` and prefers the gateway (9).
- `api/tests/ai_server.rs`, `api/tests/registration_mode.rs` — `"gateway": false` in the exact `ai` objects (2).
- `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` — regenerated (2).
- `docs/superpowers/specs/2026-09-18-plans-and-keys-design.md` — *The wire, v1* under *The taldro AI gateway* (2).
- `api/src/config.rs` — `AiProviderKind::Taldro`, `DEFAULT_GATEWAY`, `GATEWAY_MODEL`, `AiConfig.gateway`, `counts_plans`, `offers_taste`, `local_limits`, `gateway_url`, `check_gateway`, tests (4).
- `api/src/ai/provider.rs` — `Meter`, `Completion.meter`, `Completion::metered`, `Declined`, `AiError::Declined`, the `Taldro` arm of `build`, tests (4, 5).
- `api/src/ai/ledger.rs` — `Reservation.spender` / `.kind`, `settle_failure`'s `Declined` arm, `failure_error`, `fail` (5); `reserve` / `reserve_on_plan` on a gateway server (7).
- `api/src/ai/draft.rs`, `api/src/ai/find.rs`, `api/src/ai/ask.rs`, `api/src/ai/anthropic.rs`, `api/src/ai/openai.rs`, `api/tests/fake_provider.rs` — `meter: None` in every `Completion` literal; `.metered` and `ledger::fail` in the ask and find handlers (5).
- `api/src/lib.rs` — `AppState.gateway`, built in `assemble` (6).
- `api/tests/common/mod.rs` — `pub mod gateway;` (6).
- `api/src/plan/handlers.rs` — `ai_counted` through `counts_plans`, `get_plan` overlays the gateway's count (9).
- `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/configmap.yaml`, `deploy/helm/taldro/templates/deployment.yaml`, `scripts/chart-lint.sh` (10).
- `ui/web/src/ai/copy.ts`, `ui/web/src/ai/copy.test.ts`, `ui/web/src/ai/AiSettings.tsx`, `ui/web/src/ai/AiSettings.test.tsx` (12).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt` (14).

---

## Conventions for every task

- **The failing test comes first**, with its code, then the command and the failure it must print, then the implementation with its code, then the passing run, then the named mutation, then the commit with explicit paths.
- **Unit tests on the build host:**
  - API: `w0-build <branch> 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run <filter>; echo "EXIT=$?"'` — `<filter>` is `--lib <path>` for a unit test, `--test <name>` for an integration file.
  - Web: `w0-build <branch> 'cd ui/web && npm ci && npm run test -- <path>; echo "EXIT=$?"'`
  - Android units: `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'`
- **Gates**, per platform. API: `mise run api:lint`, `cargo sqlx prepare --check -- --all-targets`, `mise run api:openapi:check`, `cargo nextest run`, `mise run chart:lint`. Web: `cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build`. Android: `mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64`.
- **Commit titles** are conventional: `feat(api)`, `feat(ui)`, `feat(app)`, `feat(chart)`, `test(api)`, `style(…)`, `docs`.
- **Every step is one action.**

---

## Decided questions

### 1. Plan 11 is split: this plan is the client; the gateway service is plan 11b

The spec is explicit twice: *Non-goals* — "The taldro AI gateway's own build. Its shape and its claims are designed here … but it ships as a later plan", and *Rollout* 5 — "The gateway follows as its own slice; `TALDRO_AI_PROVIDER=taldro` ships with it". Item 11 of *Implementation plans* bundles the service, its ledger and revocation list, the provider, `GET /v1/allowance` and the contract test. This plan takes the half that lives in this repository's API and clients — the provider, the error mapping, the ledger when the gateway pays, the allowance preference, `GET /server` — and fixes the wire both halves speak (Decided question 2) in one module, `api/src/ai/gateway_wire.rs`, that the service will import. **Plan 11b** (not written here) builds the service: its namespace in main-ha, its provider key and spend limit, its ledger keyed by `sub` with the same period arithmetic (`plan::allowance`, `plan::period` — pure and reusable), its revocation list by `jti` and `sub`, and the spec's contract test that the gateway and the API compute the same remaining figure from the same key and ledger rows. *If wrong* (the owner wanted both in one plan): 11b is commissioned now; nothing here is wasted, because 11b starts from this wire.

### 2. The wire, v1 (normative; appended to the spec in Task 2)

- Every request: `Authorization: Bearer <the plan key>` and `taldro-gateway-version: 1`. HTTPS only (Decided question 8). Redirects are never followed (Decided question 9).
- `POST {TALDRO_AI_GATEWAY}/v1/complete`, body `{ action_id, spender, kind, system, user, photo: {mime, base64} | null, schema, schema_name, max_tokens, deadline_ms }`. `action_id` is this server's `ai_usage.action_id`: the gateway counts ACTIONS, so a second call of one action is one action. `kind` is `draft` | `ask` | `find`. `schema` is sent as the exact bytes the caller built (key order is part of the contract with the model; `prompt::FIELD_ORDER`). `deadline_ms` is `TALDRO_AI_TIMEOUT` less two seconds, at least one second: the gateway answers `timeout` before this server stops listening.
- **The status is the money line.** A `2xx` means the gateway COUNTED the action and may have been billed: `{"outcome":"ok","text","usage":{"input_tokens","output_tokens"},"model"}`, `{"outcome":"provider_error","usage"|null,"message"}`, or `{"outcome":"timeout"}`. **Any other status** means it counted nothing and was billed nothing, with `{"reason": …}`: `key_invalid` (401); `key_revoked`, `no_gateway`, `not_yet_valid`, `expired` + `expired_at`, `allowance_used` + `resets_at` (nullable), `seats_used` + `seats`, `used` (403); `rate_limited` + `retry_after_seconds` (429); `upstream_refused` (502). This server keeps its row on every 2xx and releases it on everything else — the rule `ledger::settle_failure` already applies to a provider — so both ledgers keep the same actions.
- `GET {TALDRO_AI_GATEWAY}/v1/allowance?spender=<id>`: `{ remaining, granted, rolled_over, pooled, period_start, period_end, resets_at, seat: {held, of, used} | null }` — the fields of `AllowanceDto` and `AiSeatDto`, for that person's bucket (the plan's pool when `pooled`).
- `spender` = `base64url_nopad(SHA-256("taldro-spender-v1" 0x00 ‖ sub ‖ 0x00 ‖ account uuid, hyphenated lowercase))`. Test vector: `sub = cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8`, uuid `0192f0c1-0000-7000-8000-000000000001` → `RgIUERAZ3TztI_jlsEx6T7F8wz03Eu8B4G0utWvrOEs`.
- Evolution: a v1 gateway ignores unknown request fields; a v1 client reads an unknown `outcome` as an unreadable answer (kept, `Upstream { usage: None }`) and an unknown `reason` as a refusal (released, 502). A v2 is a new header value.

*If wrong:* the wire changes before 11b ships, which costs one PR against `gateway_wire.rs` and `map_response`; no customer can be on it before 11b.

### 3. How the gateway's answer reaches the caller and the ledger

| Gateway says | `AiError` | Ledger | Caller gets |
|---|---|---|---|
| 2xx `ok` | — | settled `ok` with the gateway's usage | 200 |
| 2xx `provider_error` | `Upstream { usage }` | kept, `provider_error` (or `unparsed` without usage) | 502 `ai_provider` |
| 2xx `timeout`, or local timeout | `Timeout` | kept, `timeout` | 502 `ai_provider` |
| 2xx unreadable / cut off | `Upstream { usage: None }` | kept, `unparsed` | 502 `ai_provider` |
| `allowance_used` | `Declined(AllowanceUsed)` | released | 403 `plan_allowance_used` + `resets_at` |
| `seats_used` | `Declined(SeatsUsed)` | released | 403 `plan_seats_used` + `seats`, `used` |
| `expired` | `Declined(Expired)` | released | 403 `plan_expired` + `expired_at` |
| `no_gateway`, `not_yet_valid` | `Declined(NoAi)` | released | 403 `plan_no_ai` |
| `key_invalid`, `key_revoked` | `Refused` (logged at `error`) | released | 502 `ai_provider` |
| `rate_limited`, `upstream_refused`, any other non-2xx, a 3xx, unreachable | `Refused` | released | 502 `ai_provider` |

Every reason the caller can get already exists in the contract and in both clients' wording; nothing new is worded.

### 4. On a gateway server this server does not count seats or allowance before dialling

The spec: "The gateway's count is authoritative … a self-hosted server's local ledger is a mirror … and may drift." A mirror that refused an action the gateway would have served would refuse what the customer paid for (it drifts whenever the same key runs on two servers, or a row is kept here that the gateway released). So `reserve_on_plan` skips the Home seat check and the allowance check when `!ai.local_limits()`, and still takes the customer's lock and writes the attributed row. What stays local is what a key says by itself: a lapsed key answers `plan_expired`, a key without gateway AI `plan_no_ai`, both before any call. *Cost:* an exhausted customer's attempts each cost one round trip to be refused, which the gateway answers from its own count without dialling a model. *If wrong:* restore the check with one `if`.

### 5. `TALDRO_AI_ACCESS` with `taldro`: `all` (the default) is accepted, `taste` is refused

Counting derives from the provider, not from `access`: `counts_plans()` is `access == taste || provider == taldro`. Refusing `all` would break every install on the compose default (`TALDRO_AI_ACCESS: ${TALDRO_AI_ACCESS:-all}`) and the chart default (`access: all`) the moment the operator sets the provider. `taste` is refused because it would promise a free tier the gateway does not serve. `GET /me/ai` keeps reporting `access: "all"`, and G1 restates its description; both clients read `allowance` before `access` (`aiCounter` in `ui/web/src/ai/copy.ts`, `AiCopy.counter` on Android), so a gateway server's counter draws with no client change. *If wrong:* a third `access` value is a contract change for both clients.

### 6. Free on a gateway server is `plan_no_ai`, never the taste

A gateway server is always in instance mode (Decided question 7), so `Charge::Free` there means the instance key is not yet valid. The taste would send free actions to a gateway that refuses a not-yet-valid key anyway; the caller is told `plan_no_ai` without a call.

### 7. What `taldro` refuses at boot

`TALDRO_AI_PROVIDER=taldro` without `TALDRO_PLAN_KEY` (Missing); with a key whose `ai` is `null` or `ai.gateway` is false (the gateway would refuse every call — known at boot, so refused at boot, like every other setting); with `TALDRO_AI_API_KEY`, `TALDRO_AI_ENDPOINT` or `TALDRO_AI_MODEL` set (each would be silently ignored); with `TALDRO_AI_ACCESS=taste`. `TALDRO_AI_GENERIC` is honoured and defaults to `false` (the gateway runs a frontier model). The price variables are honoured: they price this server's mirror rows and nothing else. A lapsed or not-yet-valid key still boots, as the spec requires of every instance key.

### 8. `TALDRO_AI_GATEWAY` is https, or plain http to this machine only

The plan key is a credential on the gateway (*Security notes*). A plain-http gateway on a network is a key sent in clear. `http://` is accepted only for `localhost`, `127.0.0.0/8` and `::1` — what the tests' fake gateway is. No query, fragment or userinfo (the paths are appended to it). The trailing slash is trimmed. Parsed whether or not a provider reads it, like every other value. *If wrong* (an operator wants a plain-http gateway on a LAN): a later flag; nobody runs one today.

### 9. Redirects are never followed

A redirect would carry the photograph, and on a same-origin redirect the key, to an address nobody configured. `reqwest::redirect::Policy::none()`: a 3xx is a non-2xx, so released and 502.

### 10. The model on the row and on the draft is `taldro`

`ai_usage.model` is written at reservation, before the call; the gateway chooses the model and reports it in `ok.model`, which this server does not store (the gateway's own ledger does). `AiDraft.model` is `taldro`. *Cost:* this server's mirror does not say which model answered.

### 11. The spender is a hash

The gateway must count a Home seat and a per-person bucket, so it needs a stable per-person id; it does not need to learn an account id (a UUIDv7 that also carries the account's creation time). The hash is domain-separated and salted by `sub`, so the same person on two customers' keys is two ids.

### 12. A key the gateway refuses is a 502, loudly logged

`key_invalid` and `key_revoked` are the operator's to fix, and a new client-visible reason would need wording on both clients for a case that is a phone call to the owner. The API logs `error` with the reason (never the key) and answers 502 `ai_provider` ("No draft this time"). *If wrong:* a `plan_key_revoked` reason is one contract PR plus two copy lines.

### 13. `/me/ai` and `/me/plan` both show the gateway's figure

The spec names `/me/ai`; `/me/plan` shows the same allowance on Settings → Plan, and two different numbers on two screens of one app would be a bug report. Both overlay the gateway's `AllowanceResponse` (and, on a Home plan, `seats.used` from its `seat`). Cached per person for 60 s; a failure is cached for 60 s too, so a gateway that hangs costs one 3 s wait a minute and not one per page view. Fallback is this server's own count, and the fallback is logged at `warn` with a counter `taldro_ai_gateway_allowance_fallbacks_total`.

### 14. `GET /server` gains `ai.gateway`, and the privacy paragraph names taldro's AI service

On a gateway server photographs pass through taldro before they reach Anthropic, and the paragraph that says where photographs go must say so. `ai.gateway` is `#[schema(required = false)]`, so an older server and an older client both work. THE wording (web, `PRIVACY_GATEWAY`):

> Photos and questions are sent to taldro's AI service, which passes them to Anthropic, to draft items and answer questions. Nothing is stored there; taldro counts the actions against your plan. Provider: taldro AI (Anthropic).

It replaces the whole paragraph when `gateway` is true, whatever `generic` says. The "generic model" label keeps following `generic`.

### 15. No captures

The paragraph is a sentence on an existing surface, not a new surface; the standing capture rule is for new surfaces. The component tests pin the sentence.

### 16. An adversary before the release, not before the merge

The feature is unset and undocumented everywhere, so merging G2 exposes nothing; the release that carries it is what needs the pass. Task 16 is its scope.

### 17. No customer documentation until the gateway answers

`ai.taldro.com` does not exist until 11b. Documenting `TALDRO_AI_PROVIDER=taldro` in `docs/self-hosting.md` or `selfhost/.env.example` now would send customers to a 502. 11b's rollout adds those lines and the `selfhost/compose.yml` pass-through. The chart gets `config.ai.gateway` now because the spec's *Configuration* names it and it renders nothing unless set.

### 18. `ai_eval` refuses `taldro`

The evaluation harness measures a model; the gateway is not one, and it has no plan key to pay with. `provider::build` bails on `Taldro`; only `AppState::assemble` builds the gateway, from the instance key.

### 19. A declined action is not a provider failure in the logs or the metric

`taldro_ai_failures_total` counts provider failures; a spent allowance is the plan working as sold. `ledger::fail` logs and counts only non-`Declined` errors.

---

## Task 1: The wire — `gateway_wire.rs`

**Files:**
- Create: `api/src/ai/gateway_wire.rs`
- Modify: `api/src/ai/mod.rs`
- Branch: `feat/gateway-contract` (from `origin/main`)

**Interfaces:**

```rust
// api/src/ai/gateway_wire.rs
pub const VERSION_HEADER: &str = "taldro-gateway-version";
pub const VERSION: &str = "1";
pub const COMPLETE_PATH: &str = "/v1/complete";
pub const ALLOWANCE_PATH: &str = "/v1/allowance";
pub enum ActionKind { Draft, Ask, Find }                                   // serde lowercase
pub struct WirePhoto { pub mime: String, pub base64: String }
pub struct CompleteRequest { pub action_id: Uuid, pub spender: String, pub kind: ActionKind,
    pub system: String, pub user: String, pub photo: Option<WirePhoto>,
    pub schema: Box<RawValue>, pub schema_name: String, pub max_tokens: u32, pub deadline_ms: u32 }
pub struct WireUsage { pub input_tokens: i64, pub output_tokens: i64 }
pub enum CompleteResponse { Ok { text, usage, model }, ProviderError { usage, message }, Timeout } // tag "outcome"
pub enum Refusal { KeyInvalid, KeyRevoked, NoGateway, NotYetValid, Expired { expired_at },
    AllowanceUsed { resets_at }, SeatsUsed { seats, used }, UpstreamRefused,
    RateLimited { retry_after_seconds } }                                  // tag "reason"
impl Refusal { pub fn status(&self) -> u16 }
pub struct WireSeat { pub held: bool, pub of: u32, pub used: u64 }
pub struct AllowanceResponse { pub remaining: Option<u64>, pub granted: Option<u64>,
    pub rolled_over: Option<u64>, pub pooled: bool, pub period_start: OffsetDateTime,
    pub period_end: OffsetDateTime, pub resets_at: Option<OffsetDateTime>, pub seat: Option<WireSeat> }
pub fn spender_id(subject: &str, spender: Uuid) -> String
```

- [ ] **Step 1: Cut the branch and the lane's database**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/gateway-contract -b feat/gateway-contract origin/main
cd .claude/worktrees/gateway-contract && git push -u origin feat/gateway-contract
w0-build feat/gateway-contract 'createdb -h localhost -U taldro taldro_gateway 2>/dev/null; echo "EXIT=$?"'
```

- [ ] **Step 2: The failing test — the module with its tests and no body**

Add to `api/src/ai/mod.rs`, after `pub mod find;`:

```rust
pub mod gateway_wire;
```

Create `api/src/ai/gateway_wire.rs` with the tests first and a `spender_id` that is wrong on purpose:

```rust
//! The wire between a self-hosted taldro API and taldro's AI gateway, version 1 (issue #186;
//! plans design, *The taldro AI gateway*; plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md,
//! decided question 2, which the spec carries as *The wire, v1*).
//!
//! Both ends use these types: the API's `ai::gateway` client, and the gateway service when its
//! own plan lands. One module, so the two can never disagree about a field name.
//!
//! **The one rule both ledgers rest on:** a `2xx` from `POST /v1/complete` means the gateway
//! COUNTED the action (and may have been billed by its provider); any other status means it
//! counted nothing and was billed nothing. The API releases its own row on exactly the second
//! case, so the two ledgers keep and release the same actions.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use time::OffsetDateTime;
use uuid::Uuid;

pub const VERSION_HEADER: &str = "taldro-gateway-version";
pub const VERSION: &str = "1";
pub const COMPLETE_PATH: &str = "/v1/complete";
pub const ALLOWANCE_PATH: &str = "/v1/allowance";

/// Which AI action a call belongs to: the words of `ai_usage.kind`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ActionKind {
    Draft,
    Ask,
    Find,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WirePhoto {
    pub mime: String,
    pub base64: String,
}

/// One provider call of one action.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CompleteRequest {
    /// The caller's `ai_usage.action_id`. The gateway counts ACTIONS: a second call carrying the
    /// same id is the same action.
    pub action_id: Uuid,
    /// [`spender_id`] of the acting account: what a Home seat and a per-person bucket are counted
    /// by, without the gateway learning an account id.
    pub spender: String,
    pub kind: ActionKind,
    pub system: String,
    pub user: String,
    pub photo: Option<WirePhoto>,
    /// The exact bytes the caller built: the key order is part of the contract with the model.
    pub schema: Box<serde_json::value::RawValue>,
    pub schema_name: String,
    pub max_tokens: u32,
    /// The caller's own deadline less its margin: the gateway answers `timeout` before it.
    pub deadline_ms: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct WireUsage {
    pub input_tokens: i64,
    pub output_tokens: i64,
}

/// A `2xx`: the action was counted. How it went.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "outcome", rename_all = "snake_case")]
pub enum CompleteResponse {
    Ok {
        text: String,
        usage: WireUsage,
        model: String,
    },
    /// The provider answered and billed, and what it answered is not an answer.
    ProviderError {
        #[serde(default)]
        usage: Option<WireUsage>,
        message: String,
    },
    /// Sent, and nothing came back inside `deadline_ms`.
    Timeout,
}

/// Anything but a `2xx`: nothing was counted and nothing was billed. Why.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "reason", rename_all = "snake_case")]
pub enum Refusal {
    KeyInvalid,
    KeyRevoked,
    NoGateway,
    NotYetValid,
    Expired {
        #[serde(with = "time::serde::rfc3339")]
        expired_at: OffsetDateTime,
    },
    AllowanceUsed {
        #[serde(default, with = "time::serde::rfc3339::option")]
        resets_at: Option<OffsetDateTime>,
    },
    SeatsUsed {
        seats: u32,
        used: u64,
    },
    UpstreamRefused,
    RateLimited {
        retry_after_seconds: u32,
    },
}

impl Refusal {
    /// The status the gateway answers each refusal with. The client does not branch on it --
    /// every non-2xx is "not counted" -- but the gateway's plan builds its responses from it.
    pub fn status(&self) -> u16 {
        match self {
            Refusal::KeyInvalid => 401,
            Refusal::KeyRevoked
            | Refusal::NoGateway
            | Refusal::NotYetValid
            | Refusal::Expired { .. }
            | Refusal::AllowanceUsed { .. }
            | Refusal::SeatsUsed { .. } => 403,
            Refusal::RateLimited { .. } => 429,
            Refusal::UpstreamRefused => 502,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct WireSeat {
    pub held: bool,
    pub of: u32,
    pub used: u64,
}

/// `GET /v1/allowance?spender=…`: the fields of `AllowanceDto` and `AiSeatDto`, for that
/// person's bucket -- the plan's pool when `pooled`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AllowanceResponse {
    pub remaining: Option<u64>,
    pub granted: Option<u64>,
    pub rolled_over: Option<u64>,
    pub pooled: bool,
    #[serde(with = "time::serde::rfc3339")]
    pub period_start: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub period_end: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub resets_at: Option<OffsetDateTime>,
    #[serde(default)]
    pub seat: Option<WireSeat>,
}

/// The person, as the gateway may know them: stable for one customer and one account, readable
/// by nobody. Domain-separated, and salted by `sub` so the same person under two customers' keys
/// is two ids.
pub fn spender_id(subject: &str, spender: Uuid) -> String {
    let _ = (subject, spender, Sha256::new(), URL_SAFE_NO_PAD.encode(b""));
    String::new()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    use time::macros::datetime;

    /// The spec's test vector, and the two properties it stands for: another customer is another
    /// id, and the account id is not in it.
    /// Mutation (MC2): drop `h.update(b"taldro-spender-v1\0");` -> the vector assertion fails.
    #[test]
    fn the_spender_id_is_a_hash_nobody_can_read_back() {
        let person = Uuid::parse_str("0192f0c1-0000-7000-8000-000000000001").unwrap();
        let id = spender_id("cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8", person);
        assert_eq!(id, "RgIUERAZ3TztI_jlsEx6T7F8wz03Eu8B4G0utWvrOEs");
        assert_eq!(
            spender_id("cus_other", person),
            "9GfwSNsDkci5FumecXu9tq9Jrm4cR2JsRHI5su5dNOg"
        );
        assert!(!id.contains("0192f0c1"));
    }

    /// Every word on the wire, spelled as the spec spells it. The gateway will be written against
    /// the spec's section; a renamed tag here would be a client talking past it.
    /// Mutation (MC1): `rename_all = "lowercase"` on `CompleteResponse` -> `providererror`.
    #[test]
    fn the_wire_speaks_the_specs_words() {
        let at = datetime!(2026-11-14 0:00 UTC);
        let usage = WireUsage { input_tokens: 5, output_tokens: 6 };
        assert_eq!(
            serde_json::to_value(CompleteResponse::Ok {
                text: "{}".into(),
                usage,
                model: "m".into()
            })
            .unwrap(),
            json!({"outcome":"ok","text":"{}","usage":{"input_tokens":5,"output_tokens":6},"model":"m"})
        );
        assert_eq!(
            serde_json::to_value(CompleteResponse::ProviderError {
                usage: None,
                message: "x".into()
            })
            .unwrap(),
            json!({"outcome":"provider_error","usage":null,"message":"x"})
        );
        assert_eq!(
            serde_json::to_value(CompleteResponse::Timeout).unwrap(),
            json!({"outcome":"timeout"})
        );
        for (refusal, body, status) in [
            (Refusal::KeyInvalid, json!({"reason":"key_invalid"}), 401),
            (Refusal::KeyRevoked, json!({"reason":"key_revoked"}), 403),
            (Refusal::NoGateway, json!({"reason":"no_gateway"}), 403),
            (Refusal::NotYetValid, json!({"reason":"not_yet_valid"}), 403),
            (
                Refusal::Expired { expired_at: at },
                json!({"reason":"expired","expired_at":"2026-11-14T00:00:00Z"}),
                403,
            ),
            (
                Refusal::AllowanceUsed { resets_at: Some(at) },
                json!({"reason":"allowance_used","resets_at":"2026-11-14T00:00:00Z"}),
                403,
            ),
            (
                Refusal::SeatsUsed { seats: 2, used: 2 },
                json!({"reason":"seats_used","seats":2,"used":2}),
                403,
            ),
            (Refusal::UpstreamRefused, json!({"reason":"upstream_refused"}), 502),
            (
                Refusal::RateLimited { retry_after_seconds: 3 },
                json!({"reason":"rate_limited","retry_after_seconds":3}),
                429,
            ),
        ] {
            assert_eq!(serde_json::to_value(&refusal).unwrap(), body);
            assert_eq!(serde_json::from_value::<Refusal>(body).unwrap(), refusal);
            assert_eq!(refusal.status(), status);
        }
        assert_eq!(
            serde_json::from_value::<Refusal>(json!({"reason":"allowance_used"})).unwrap(),
            Refusal::AllowanceUsed { resets_at: None },
            "no later grant in this term: resets_at is absent"
        );
    }

    /// The request as the gateway reads it, and an allowance with nothing optional in it.
    /// Mutation: rename `CompleteRequest.deadline_ms` to `deadline` -> the `deadline_ms`
    /// assertion fails.
    #[test]
    fn a_request_and_an_allowance_round_trip() {
        let req = CompleteRequest {
            action_id: Uuid::nil(),
            spender: "s".into(),
            kind: ActionKind::Find,
            system: "sys".into(),
            user: "usr".into(),
            photo: Some(WirePhoto { mime: "image/jpeg".into(), base64: "AQID".into() }),
            schema: serde_json::value::RawValue::from_string(r#"{"b":1,"a":2}"#.into()).unwrap(),
            schema_name: "find".into(),
            max_tokens: 700,
            deadline_ms: 23_000,
        };
        let text = serde_json::to_string(&req).unwrap();
        assert!(text.contains(r#""schema":{"b":1,"a":2}"#), "key order survives: {text}");
        let v: serde_json::Value = serde_json::from_str(&text).unwrap();
        assert_eq!(v["kind"], "find");
        assert_eq!(v["deadline_ms"], 23_000);
        assert_eq!(v["photo"], json!({"mime":"image/jpeg","base64":"AQID"}));
        let a: AllowanceResponse = serde_json::from_value(json!({
            "remaining": null, "granted": null, "rolled_over": null, "pooled": true,
            "period_start": "2026-10-14T00:00:00Z", "period_end": "2026-11-14T00:00:00Z"
        }))
        .unwrap();
        assert_eq!(a.resets_at, None);
        assert_eq!(a.seat, None);
    }
}
```

- [ ] **Step 3: Run it and see it fail**

```bash
git add api/src/ai/mod.rs api/src/ai/gateway_wire.rs && git commit -m "test(api): the gateway wire, v1 -- tests first" && git push
w0-build feat/gateway-contract 'cd api && cargo nextest run --lib ai::gateway_wire; echo "EXIT=$?"'
```

Expected: `the_spender_id_is_a_hash_nobody_can_read_back` FAILS (`left: ""`, `right: "RgIU…"`), the other two pass, `EXIT=100`.

- [ ] **Step 4: Implement `spender_id`**

Replace the body of `spender_id`:

```rust
pub fn spender_id(subject: &str, spender: Uuid) -> String {
    let mut h = Sha256::new();
    h.update(b"taldro-spender-v1\0");
    h.update(subject.as_bytes());
    h.update(b"\0");
    h.update(spender.to_string().as_bytes());
    URL_SAFE_NO_PAD.encode(h.finalize())
}
```

- [ ] **Step 5: Run it and see it pass**

```bash
git add api/src/ai/gateway_wire.rs && git commit -m "feat(api): the gateway wire, v1" && git push
w0-build feat/gateway-contract 'cd api && cargo nextest run --lib ai::gateway_wire; echo "EXIT=$?"'
```

Expected: 3 passed, `EXIT=0`.

- [ ] **Step 6: Mutations (not run in this PR)** — MC1 and MC2, as named on the tests. Listed in the PR body as not run.

---

## Task 2: The contract, published — `ai.gateway`, the `access` wording, openapi, both clients, the spec

**Files:**
- Modify: `api/src/auth/server_info.rs`, `api/src/ai/handlers.rs`, `api/tests/ai_server.rs`, `api/tests/registration_mode.rs`, `docs/superpowers/specs/2026-09-18-plans-and-keys-design.md`
- Regenerate: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`
- Branch: `feat/gateway-contract` (continues Task 1)

**Interfaces:**

```rust
// api/src/auth/server_info.rs
pub struct AiInfo { …, #[schema(required = false)] pub gateway: bool }   // false in this PR
```

- [ ] **Step 1: The failing tests — the exact `ai` objects gain `gateway: false`**

In `api/tests/ai_server.rs`, change the three exact objects (lines 24–25, 52–53, 186–187) so each ends with the new field:

```rust
        json!({ "drafts": false, "find": false, "ask": false,
                "smart_search": false, "generic": false, "gateway": false })
```

```rust
        json!({ "drafts": true, "find": true, "ask": true,
                "smart_search": false, "generic": true, "gateway": false })
```

```rust
        json!({ "drafts": false, "find": false, "ask": false,
                "smart_search": false, "generic": false, "gateway": false })
```

and the doc comment above `without_a_provider_the_server_offers_no_ai` gains one line:

```rust
/// Mutation (MC3): remove `AiInfo.gateway` -> the exact object lacks `gateway` and fails.
```

In `api/tests/registration_mode.rs` line 141, the same object gains `, "gateway": false` after `"generic": false`.

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/tests/ai_server.rs api/tests/registration_mode.rs && git commit -m "test(api): GET /server says whether AI goes through taldro's gateway" && git push
w0-build feat/gateway-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_server --test registration_mode; echo "EXIT=$?"'
```

Expected: the three `ai_server` tests and the one `registration_mode` test that compare the whole `ai` object FAIL (no `gateway` key), `EXIT=100`.

- [ ] **Step 3: The field**

In `api/src/auth/server_info.rs`, `AiInfo` gains, after `generic`:

```rust
    /// Whether this server's AI goes through taldro's own AI service, paid for by its plan key
    /// (`TALDRO_AI_PROVIDER=taldro`). A client names it in the privacy paragraph: photographs and
    /// questions then pass through taldro on their way to the model. Optional in the document, so
    /// a client reads a missing field as `false`.
    #[schema(required = false)]
    pub gateway: bool,
```

and `server_info` sets it, after `generic: …,`:

```rust
            // Nothing configures the gateway yet: the provider arrives with PR G2 of
            // docs/superpowers/plans/2026-09-28-ai-gateway-client.md, which makes this real.
            gateway: false,
```

- [ ] **Step 4: The `access` wording**

In `api/src/ai/handlers.rs`, replace the doc comment of `MyAi.access`:

```rust
    /// `all`: this server pays its own provider and counts nothing. `taste`: an account no plan
    /// covers gets a fixed number of AI actions for its lifetime; a plan's allowance is in
    /// `allowance`.
```

with

```rust
    /// `all`: no taste on this server. AI a plan pays for through taldro's AI service
    /// (`GET /server` `ai.gateway`) is counted in `allowance`; any other AI is the server's own
    /// bill and nothing is counted. `taste`: an account no plan covers gets a fixed number of AI
    /// actions for its lifetime; a plan's allowance is in `allowance`.
```

- [ ] **Step 5: Run them and see them pass**

```bash
git add api/src/auth/server_info.rs api/src/ai/handlers.rs && git commit -m "feat(api): ai.gateway on GET /server, and access restated" && git push
w0-build feat/gateway-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_server --test registration_mode; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 6: Regenerate on the build host and bring the text back**

```bash
w0-build feat/gateway-contract 'mise run api:openapi && mise run ui:client && mise run app:client && git diff > /tmp/gateway-contract.diff; git diff --stat; echo "EXIT=$?"'
scp w0:/tmp/gateway-contract.diff /tmp/gateway-contract.diff && git apply /tmp/gateway-contract.diff && rm /tmp/gateway-contract.diff
```

Expected `EXIT=0`, and a stat naming only `api/openapi.json`, `ui/web/src/api/schema.d.ts` and files under `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/` — among them `models/AiInfo.kt` (a `gateway: kotlin.Boolean? = null`) and `models/MyAi.kt` (the description). **Never edit them by hand.**

- [ ] **Step 7: The wire, in the spec**

In `docs/superpowers/specs/2026-09-18-plans-and-keys-design.md`, after the paragraph that begins `**Where it runs.**` (it ends "for self-hosted customers."), insert:

```markdown
### The wire, v1

Fixed by `docs/superpowers/plans/2026-09-28-ai-gateway-client.md` (decided question 2) so the client can ship
before the service, and implemented on both ends by one module, `api/src/ai/gateway_wire.rs`.

- Every request carries `Authorization: Bearer <the plan key>` and `taldro-gateway-version: 1`. HTTPS only;
  redirects are never followed.
- `POST /v1/complete` — `{ action_id, spender, kind, system, user, photo: {mime, base64} | null, schema,
  schema_name, max_tokens, deadline_ms }`. `action_id` is the self-hosted server's `ai_usage.action_id`: the
  gateway counts ACTIONS. `spender` is `base64url(SHA-256("taldro-spender-v1" 0x00 ‖ sub ‖ 0x00 ‖ account
  uuid))`: stable per person and customer, so the gateway counts a Home seat and a per-person bucket without
  learning an account id. `deadline_ms` is the caller's deadline less two seconds; the gateway answers
  `timeout` before it.
- **The status is the money line.** A `2xx` means the gateway counted the action and may have been billed:
  `{"outcome":"ok","text","usage","model"}`, `{"outcome":"provider_error","usage"|null,"message"}` or
  `{"outcome":"timeout"}`. Anything else means it counted nothing and was billed nothing, with `{"reason":…}`:
  `key_invalid` (401); `key_revoked`, `no_gateway`, `not_yet_valid`, `expired` + `expired_at`,
  `allowance_used` + `resets_at`, `seats_used` + `seats`, `used` (403); `rate_limited` + `retry_after_seconds`
  (429); `upstream_refused` (502). The self-hosted server keeps its row on a 2xx and releases it on anything
  else, so the two ledgers keep the same actions.
- `GET /v1/allowance?spender=…` — `{ remaining, granted, rolled_over, pooled, period_start, period_end,
  resets_at, seat: {held, of, used} | null }`, the numbers `GET /me/ai` reports, for that person's bucket.
- A v1 gateway ignores unknown request fields; a v1 client reads an unknown `outcome` as an unreadable answer
  (kept) and an unknown `reason` as a refusal (released, 502). A v2 is a new header value.
```

- [ ] **Step 8: Commit, and check everything is fresh and both clients compile**

```bash
git add api/openapi.json ui/web/src/api/schema.d.ts app/shared/src/commonMain/kotlin/com/taldro/app/api/generated docs/superpowers/specs/2026-09-18-plans-and-keys-design.md
git commit -m "feat(api): publish the gateway contract -- openapi, both clients, the web schema, the wire in the spec" && git push
w0-build feat/gateway-contract 'mise run api:openapi:check && mise run ui:client:check && mise run app:client:check && cd ui/web && npm ci && npm run typecheck && cd ../../app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileDebugKotlinAndroid; echo "EXIT=$?"'
```

Expected `EXIT=0`. `AiCapability.toCapability()` still compiles: the new generated parameter has a default.

---

## Task 3: PR G1 — the whole gate, the merge

**Files:** none new (G1 has no must-run mutation; see Global Constraints).

- [ ] **Step 1: The whole API gate**

```bash
w0-build feat/gateway-contract 'mise run api:lint && mise run api:openapi:check && cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo sqlx prepare --check -- --all-targets && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run && cd .. && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'
```

Expected `EXIT=0`. The wire's items have no caller yet; they are `pub` in a `pub mod` of the library, so `dead_code` does not apply. If `api:lint` complains anyway, the builder stops and reports it rather than adding an `allow`.

- [ ] **Step 2: Open the PR**

```bash
gh pr create --base main --head feat/gateway-contract \
  --title "feat(api): the gateway contract — the wire v1 and ai.gateway on GET /server" \
  --body "Issue #186, plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md PR G1. The wire types both ends will use (no caller yet), ai.gateway on GET /server answering false, the access description restated, openapi.json and both generated clients, the wire in the spec. Must-run: none (no behaviour changes). Not run: MC1 MC2 MC3. The client lanes (G3, G4) and the API lane (G2) may start.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
```

- [ ] **Step 3: Watch, check the scope, merge**

```bash
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `api/src/ai/gateway_wire.rs`, `api/src/ai/mod.rs`, `api/src/auth/server_info.rs`, `api/src/ai/handlers.rs`, `api/tests/ai_server.rs`, `api/tests/registration_mode.rs`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, `docs/superpowers/specs/2026-09-18-plans-and-keys-design.md`.

```bash
gh pr merge --squash <url>
```

- [ ] **Step 4: Clean up and report**

```bash
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/gateway-contract && git branch -D feat/gateway-contract
```

The final message names the merged sha and says: G2, G3 and G4 may start now.

---

## Task 4: The configuration — `taldro`, `TALDRO_AI_GATEWAY`, and what they refuse

**Files:**
- Modify: `api/src/config.rs`, `api/src/ai/provider.rs`
- Branch: `feat/gateway-client` (from `origin/main` with G1 merged)

**Interfaces:**

```rust
// api/src/config.rs
pub enum AiProviderKind { Anthropic, OpenAiCompatible, Taldro }            // as_str "taldro"
pub const DEFAULT_GATEWAY: &str = "https://ai.taldro.com";
pub const GATEWAY_MODEL: &str = "taldro";
pub struct AiConfig { …, pub gateway: Option<String> }                     // Some(base) exactly for Taldro
impl AiConfig { pub fn counts_plans(&self) -> bool; pub fn offers_taste(&self) -> bool;
                pub fn local_limits(&self) -> bool }
fn gateway_url(raw: Option<String>) -> Result<String, ConfigError>
fn check_gateway(ai: Option<&AiConfig>, key: Option<&crate::plan::state::InstanceKey>) -> Result<(), ConfigError>
```

- [ ] **Step 1: Cut the branch and the lane's database**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/gateway-client -b feat/gateway-client origin/main
cd .claude/worktrees/gateway-client && git push -u origin feat/gateway-client
w0-build feat/gateway-client 'createdb -h localhost -U taldro taldro_gateway 2>/dev/null; echo "EXIT=$?"'
```

- [ ] **Step 2: The failing tests**

Append to the `mod tests` of `api/src/config.rs` (it already has `use super::*;` and `fn lookup`):

```rust
    /// `TALDRO_AI_PROVIDER=taldro` with its plan key, and the rest of the environment as a test
    /// wants it.
    fn taldro_boot(
        trusted: &str,
        key: Option<&str>,
        extra: &[(&str, &str)],
    ) -> Result<Config, ConfigError> {
        let mut pairs: Vec<(&str, &str)> = vec![
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_PLAN_PUBKEYS", trusted),
            ("TALDRO_AI_PROVIDER", "taldro"),
        ];
        if let Some(key) = key {
            pairs.push(("TALDRO_PLAN_KEY", key));
        }
        pairs.extend_from_slice(extra);
        Config::from_lookup(lookup(&pairs))
    }

    /// `taldro` is taldro's own AI, paid with the plan key: its address is `TALDRO_AI_GATEWAY`
    /// (default `https://ai.taldro.com`) with the completion path appended, the model is the
    /// gateway's, it is not the generic label, it counts plans, offers no taste and leaves the
    /// seats and the allowance to the gateway.
    /// Mutation (MG21): default `generic` to `provider != AiProviderKind::Anthropic` again ->
    /// `assert!(!ai.generic)` fails.
    #[test]
    fn the_taldro_provider_calls_the_gateway_with_the_plan_key() {
        use crate::plan::key::Plan;
        use crate::plan::testing::TestSigner;
        let signer = TestSigner::new();
        let trusted = signer.pubkeys_env();
        let key = signer.sign(&signer.claims(Plan::Teams));
        let c = taldro_boot(&trusted, Some(&key), &[]).expect("a key with gateway AI boots");
        let ai = c.ai.expect("a provider");
        assert_eq!(ai.provider, AiProviderKind::Taldro);
        assert_eq!(ai.provider.as_str(), "taldro");
        assert_eq!(ai.gateway.as_deref(), Some(DEFAULT_GATEWAY));
        assert_eq!(ai.endpoint, "https://ai.taldro.com/v1/complete");
        assert_eq!(ai.model, GATEWAY_MODEL);
        assert_eq!(ai.api_key, None);
        assert!(!ai.generic, "the gateway runs a frontier model");
        assert!(ai.counts_plans() && !ai.offers_taste() && !ai.local_limits());
        let custom = taldro_boot(
            &trusted,
            Some(&key),
            &[("TALDRO_AI_GATEWAY", "https://gw.example/base/")],
        )
        .unwrap()
        .ai
        .unwrap();
        assert_eq!(custom.endpoint, "https://gw.example/base/v1/complete");
        // `all` is the compose and chart default, and means nothing different here.
        assert!(taldro_boot(&trusted, Some(&key), &[("TALDRO_AI_ACCESS", "all")]).is_ok());
        // Nothing changes for the other two providers.
        let anthropic = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "sk-ant-test"),
        ]))
        .unwrap()
        .ai
        .unwrap();
        assert_eq!(anthropic.gateway, None);
        assert!(!anthropic.counts_plans() && !anthropic.offers_taste() && anthropic.local_limits());
    }

    /// Everything `taldro` would silently ignore refuses the boot, and so does what it cannot run
    /// without: no plan key, a key that does not include gateway AI, a provider key, an endpoint,
    /// a model, and the taste.
    /// Mutations: (MG18) `let Some(key) = key else { return Ok(()) };` for the `key.ok_or(...)`
    /// line in `check_gateway` -> the first assertion fails; (MG19) `Some(ai) if ai.gateway || true`
    /// -> the no-gateway assertion fails; (MG20) drop the `for (key, why) in` loop -> the loop's
    /// assertions fail.
    #[test]
    fn the_taldro_provider_refuses_what_it_would_ignore_and_needs_a_gateway_key() {
        use crate::plan::key::{Ai, Plan};
        use crate::plan::testing::TestSigner;
        let signer = TestSigner::new();
        let trusted = signer.pubkeys_env();
        let good = signer.sign(&signer.claims(Plan::Teams));
        assert!(matches!(
            taldro_boot(&trusted, None, &[]).expect_err("nothing to pay with"),
            ConfigError::Missing("TALDRO_PLAN_KEY")
        ));
        let mut no_gateway = signer.claims(Plan::Teams);
        no_gateway.ai = no_gateway.ai.map(|a| Ai { gateway: false, ..a });
        let no_gateway = signer.sign(&no_gateway);
        assert!(matches!(
            taldro_boot(&trusted, Some(&no_gateway), &[]).expect_err("a key without gateway AI"),
            ConfigError::Invalid("TALDRO_AI_PROVIDER", _)
        ));
        let mut no_ai = signer.claims(Plan::Enterprise);
        no_ai.ai = None;
        let no_ai = signer.sign(&no_ai);
        assert!(matches!(
            taldro_boot(&trusted, Some(&no_ai), &[]).expect_err("a key with no AI"),
            ConfigError::Invalid("TALDRO_AI_PROVIDER", _)
        ));
        for (k, v) in [
            ("TALDRO_AI_API_KEY", "sk-ant-test"),
            ("TALDRO_AI_ENDPOINT", "https://x.example/v1/messages"),
            ("TALDRO_AI_MODEL", "claude-sonnet-5"),
            ("TALDRO_AI_ACCESS", "taste"),
        ] {
            let err = taldro_boot(&trusted, Some(&good), &[(k, v)]).expect_err(k);
            assert!(matches!(err, ConfigError::Invalid(name, _) if name == k), "{k}: {err}");
        }
        // A lapsed key still boots -- a server must come up after a lapse -- and answers
        // plan_expired per action instead.
        let mut lapsed = signer.claims(Plan::Teams);
        lapsed.nbf -= time::Duration::days(800);
        lapsed.exp = lapsed.nbf + time::Duration::days(365);
        assert!(taldro_boot(&trusted, Some(&signer.sign(&lapsed)), &[]).is_ok());
    }

    /// `TALDRO_AI_GATEWAY` carries the plan key, a credential on the gateway: https, or plain
    /// http to this machine only, and nothing the paths would land after. Parsed whether or not
    /// a provider reads it.
    /// MUST-RUN mutation (MG3): `"http" if loopback || true => Ok(trimmed),` in `gateway_url` ->
    /// `http://ai.example.com` is accepted and the loop's assertion fails. Nothing else looks at
    /// the scheme before the key is sent: `Gateway::new` takes the address as configured.
    #[test]
    fn a_gateway_over_plain_http_is_refused_unless_it_is_this_machine() {
        assert_eq!(gateway_url(None).unwrap(), DEFAULT_GATEWAY);
        assert_eq!(
            gateway_url(Some("https://gw.example/".into())).unwrap(),
            "https://gw.example"
        );
        for ok in [
            "http://127.0.0.1:8099",
            "http://localhost:8099",
            "http://[::1]:8099",
        ] {
            assert_eq!(gateway_url(Some(ok.into())).unwrap(), ok);
        }
        for bad in [
            "http://ai.example.com",
            "http://<build-host>:8080",
            "ftp://ai.example.com",
            "ai.taldro.com",
            "https://user:pw@ai.example.com",
            "https://ai.example.com/?k=1",
            "https://ai.example.com/#x",
        ] {
            assert!(
                matches!(
                    gateway_url(Some(bad.into())),
                    Err(ConfigError::Invalid("TALDRO_AI_GATEWAY", _))
                ),
                "{bad}"
            );
        }
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_GATEWAY", "http://ai.example.com"),
            ]))
            .is_err(),
            "refused with no provider set too"
        );
    }
```

- [ ] **Step 3: Run them and see them fail**

```bash
git add api/src/config.rs && git commit -m "test(api): the taldro provider's configuration -- tests first" && git push
w0-build feat/gateway-client 'cd api && cargo nextest run --lib config::tests; echo "EXIT=$?"'
```

Expected: compile error — `no variant named Taldro`, `cannot find value DEFAULT_GATEWAY`, `cannot find function gateway_url`, `no field gateway`, `no method named counts_plans`. `EXIT=101`.

- [ ] **Step 4: The provider kind and the constants**

In `api/src/config.rs`, `AiProviderKind` gains a variant, and `as_str` its arm:

```rust
pub enum AiProviderKind {
    Anthropic,
    OpenAiCompatible,
    /// taldro's own AI through its gateway at `TALDRO_AI_GATEWAY`, paid for by `TALDRO_PLAN_KEY`
    /// (plans design, *The taldro AI gateway*).
    Taldro,
}
```

```rust
            AiProviderKind::Taldro => "taldro",
```

After `ANTHROPIC_MODEL`:

```rust
/// Where `TALDRO_AI_PROVIDER=taldro` sends its calls when `TALDRO_AI_GATEWAY` is unset.
pub const DEFAULT_GATEWAY: &str = "https://ai.taldro.com";

/// The model `ai_usage` and a draft record for a call through the gateway, which chooses the
/// model itself and keeps its own record of it (plan decided question 10).
pub const GATEWAY_MODEL: &str = "taldro";
```

- [ ] **Step 5: `AiConfig.gateway` and the three questions**

`AiConfig` gains, after `price_output`:

```rust
    /// `TALDRO_AI_GATEWAY`, trimmed and checked, exactly when the provider is `taldro`.
    pub gateway: Option<String>,
```

`AiConfig::for_tests` gains `gateway: None,`. After `impl AiConfig { … for_tests … }`'s closing brace of `for_tests`, inside the same `impl`:

```rust
    /// Whether AI a plan pays for is counted on this server: under `taste`, and through taldro's
    /// gateway -- where the plan key pays and this server's rows are the mirror `GET /me/ai` falls
    /// back to. Everything else is the operator's own bill (`all`) and nothing is counted.
    pub fn counts_plans(&self) -> bool {
        self.access == AiAccess::Taste || self.provider == AiProviderKind::Taldro
    }

    /// Whether an account no plan covers gets the taste. Never through the gateway, which serves
    /// the plan and nothing else.
    pub fn offers_taste(&self) -> bool {
        self.access == AiAccess::Taste && self.provider != AiProviderKind::Taldro
    }

    /// Whether this server enforces a plan's seats and allowance itself before a call. Not through
    /// the gateway: its count is authoritative, and a mirror that drifted would refuse actions the
    /// customer paid for (plan decided question 4).
    pub fn local_limits(&self) -> bool {
        self.provider != AiProviderKind::Taldro
    }
```

- [ ] **Step 6: `gateway_url`**

After `ai_config` (before the `TALDRO_PLAN_*` block comment):

```rust
/// `TALDRO_AI_GATEWAY`: where `TALDRO_AI_PROVIDER=taldro` sends its calls, with the plan key as
/// the bearer. HTTPS, because that key is a credential there; plain http only to this machine,
/// which is what a test's fake gateway is. No query, fragment or credentials: the paths are
/// appended to it.
fn gateway_url(raw: Option<String>) -> Result<String, ConfigError> {
    const KEY: &str = "TALDRO_AI_GATEWAY";
    let Some(raw) = raw else {
        return Ok(DEFAULT_GATEWAY.to_owned());
    };
    let trimmed = raw.trim_end_matches('/').to_owned();
    let url = reqwest::Url::parse(&trimmed)
        .map_err(|e| ConfigError::Invalid(KEY, format!("expected an https URL, got {trimmed}: {e}")))?;
    if url.query().is_some()
        || url.fragment().is_some()
        || !url.username().is_empty()
        || url.password().is_some()
    {
        return Err(ConfigError::Invalid(
            KEY,
            "no query, fragment or credentials: the paths are appended to it".to_owned(),
        ));
    }
    let loopback = match url.host_str() {
        Some("localhost") => true,
        Some(host) => host
            .trim_start_matches('[')
            .trim_end_matches(']')
            .parse::<std::net::IpAddr>()
            .is_ok_and(|ip| ip.is_loopback()),
        None => false,
    };
    match url.scheme() {
        "https" => Ok(trimmed),
        "http" if loopback => Ok(trimmed),
        "http" => Err(ConfigError::Invalid(
            KEY,
            "must be https: the plan key is the credential it carries, and plain http is accepted only for this machine".to_owned(),
        )),
        other => Err(ConfigError::Invalid(
            KEY,
            format!("expected an https URL, got a {other} one"),
        )),
    }
}
```

- [ ] **Step 7: `ai_config` reads it and the provider**

In `ai_config`, after the `generic_set` block and before `let provider = …`:

```rust
    let gateway = gateway_url(non_empty("TALDRO_AI_GATEWAY"))?;
```

The provider match gains an arm and a new refusal text:

```rust
        Some("taldro") => AiProviderKind::Taldro,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_PROVIDER",
                format!("expected anthropic, openai-compatible or taldro, got {other}"),
            ));
        }
```

The `(endpoint, model)` match gains, after the `OpenAiCompatible` arm:

```rust
        AiProviderKind::Taldro => {
            // The plan key is the credential, the gateway is TALDRO_AI_GATEWAY and it chooses the
            // model: each of these would be silently ignored, the trap this configuration refuses
            // everywhere else. The taste is a hosted server's free tier; the gateway serves plans.
            for (key, why) in [
                ("TALDRO_AI_API_KEY", "the plan key is the credential"),
                ("TALDRO_AI_ENDPOINT", "the gateway's address is TALDRO_AI_GATEWAY"),
                ("TALDRO_AI_MODEL", "the gateway chooses the model"),
            ] {
                if non_empty(key).is_some() {
                    return Err(ConfigError::Invalid(
                        key,
                        format!("must not be set with TALDRO_AI_PROVIDER=taldro: {why}"),
                    ));
                }
            }
            if access == AiAccess::Taste {
                return Err(ConfigError::Invalid(
                    "TALDRO_AI_ACCESS",
                    "taste is a hosted server's free tier; with TALDRO_AI_PROVIDER=taldro every account is covered by TALDRO_PLAN_KEY and the gateway serves only the plan".to_owned(),
                ));
            }
            (
                format!("{gateway}{}", crate::ai::gateway_wire::COMPLETE_PATH),
                GATEWAY_MODEL.to_owned(),
            )
        }
```

In the `Ok(Some(AiConfig { … }))` literal, `generic` becomes

```rust
        // A frontier vision model -- Anthropic's, or the gateway's -- is not what the apps label
        // "generic"; an OpenAI-compatible host is, unless the operator says otherwise.
        generic: generic_set.unwrap_or(provider == AiProviderKind::OpenAiCompatible),
```

and the literal gains, last:

```rust
        gateway: (provider == AiProviderKind::Taldro).then_some(gateway),
```

- [ ] **Step 8: `check_gateway`, called at boot**

After `plan_config`:

```rust
/// `TALDRO_AI_PROVIDER=taldro` pays with the instance's plan key: without one there is nothing to
/// pay with, and a key that does not include taldro AI on a self-hosted server (`ai.gateway`)
/// would be refused by the gateway on every call. Both are known at boot, so both refuse it.
fn check_gateway(
    ai: Option<&AiConfig>,
    key: Option<&crate::plan::state::InstanceKey>,
) -> Result<(), ConfigError> {
    if !ai.is_some_and(|ai| ai.provider == AiProviderKind::Taldro) {
        return Ok(());
    }
    let key = key.ok_or(ConfigError::Missing("TALDRO_PLAN_KEY"))?;
    match key.verified().claims.ai {
        Some(ai) if ai.gateway => Ok(()),
        _ => Err(ConfigError::Invalid(
            "TALDRO_AI_PROVIDER",
            "taldro needs a TALDRO_PLAN_KEY that includes taldro AI on a self-hosted server, and this key does not: ask for one, or use anthropic or openai-compatible with your own provider".to_owned(),
        )),
    }
}
```

In `Config::from_lookup`, after `let plans = plan_config(&get)?;`:

```rust
        check_gateway(ai.as_ref(), plans.key.as_ref())?;
```

- [ ] **Step 9: `provider::build` refuses to build it**

In `api/src/ai/provider.rs`, `build`'s match gains:

```rust
        // Built from the instance's plan key, which only `AppState::assemble` holds beside this
        // configuration (plan decided question 18: the evaluation harness has no key to pay with).
        AiProviderKind::Taldro => anyhow::bail!(
            "TALDRO_AI_PROVIDER=taldro is built from TALDRO_PLAN_KEY by the server, not here"
        ),
```

- [ ] **Step 10: Run them and see them pass**

```bash
git add api/src/config.rs api/src/ai/provider.rs && git commit -m "feat(api): TALDRO_AI_PROVIDER=taldro and TALDRO_AI_GATEWAY, and what they refuse" && git push
w0-build feat/gateway-client 'cd api && cargo nextest run --lib config::tests; echo "EXIT=$?"'
```

Expected: every `config::tests` test passes, the three new ones included, `EXIT=0`. `lib.rs` still compiles: `assemble` calls `build`, which now bails for `Taldro` — Task 6 builds the gateway before that arm is reached.

- [ ] **Step 11: Mutations** — MG3 (MUST-RUN, batched in Task 11), MG18, MG19, MG20, MG21 as named on the tests (not run).

---

## Task 5: One way to fail — `Meter`, `Declined`, `failure_error`, `fail`

**Files:**
- Modify: `api/src/ai/provider.rs`, `api/src/ai/ledger.rs`, `api/src/ai/handlers.rs`, `api/src/ai/ask.rs`, `api/src/ai/find.rs`, `api/src/ai/draft.rs`, `api/src/ai/anthropic.rs`, `api/src/ai/openai.rs`, `api/tests/fake_provider.rs`
- Branch: `feat/gateway-client` (continues)

**Interfaces:**

```rust
// api/src/ai/provider.rs
pub struct Meter { pub action_id: Uuid, pub spender: Uuid, pub kind: Kind }
pub struct Completion<'a> { …, pub meter: Option<Meter> }
impl<'a> Completion<'a> { pub fn metered(self, reservation: &Reservation) -> Completion<'a> }
pub enum Declined { NoAi, Expired { expired_at: OffsetDateTime },
    AllowanceUsed { resets_at: Option<OffsetDateTime> }, SeatsUsed { seats: u32, used: u64 } }
pub enum AiError { …, Declined(Declined) }
// api/src/ai/ledger.rs
pub struct Reservation { pub id, pub action_id, pub taste, pub spender: Uuid, pub kind: Kind }
pub fn failure_error(error: &AiError) -> AppError
pub async fn fail(pool: &PgPool, reservation: &Reservation, error: &AiError, ai: &AiConfig,
                  provider: &dyn AiProvider) -> AppError
```

- [ ] **Step 1: The failing tests**

At the end of `api/src/ai/provider.rs`:

```rust
#[cfg(test)]
mod tests {
    use super::*;
    use crate::ai::ledger::{Kind, Reservation};

    /// A call made for an action carries the action, the person and the kind -- what the
    /// gateway counts by. The HTTP providers never read it.
    /// Mutation (MG24): `metered` returns `self` unchanged -> the assertion reads `None`.
    #[test]
    fn a_metered_call_carries_its_action_and_its_spender() {
        let r = Reservation {
            id: uuid::Uuid::now_v7(),
            action_id: uuid::Uuid::now_v7(),
            taste: false,
            spender: uuid::Uuid::now_v7(),
            kind: Kind::Ask,
        };
        let c = Completion {
            system: "s",
            user: "u",
            photo: None,
            schema: crate::ai::prompt::schema(),
            schema_name: "answer",
            max_tokens: 1,
            meter: None,
        }
        .metered(&r);
        assert_eq!(
            c.meter,
            Some(Meter { action_id: r.action_id, spender: r.spender, kind: Kind::Ask })
        );
    }
}
```

Append to `mod tests` of `api/src/ai/ledger.rs`:

```rust
    /// A refusal of the plan's -- the gateway's, before it dialled anything -- is answered as the
    /// plan's own refusal; everything else a provider does wrong is the one 502.
    /// Mutation (MG7): the `Declined::AllowanceUsed` arm -> `AppError::AiUpstream` -> the second
    /// `matches!` fails. (MG8): the same for `SeatsUsed` -> the fourth.
    #[test]
    fn a_declined_action_answers_with_the_plans_own_refusal() {
        use crate::ai::provider::Declined;
        let at = time::macros::datetime!(2026-11-14 0:00 UTC);
        assert!(matches!(
            failure_error(&AiError::Declined(Declined::NoAi)),
            AppError::PlanNoAi
        ));
        assert!(matches!(
            failure_error(&AiError::Declined(Declined::AllowanceUsed { resets_at: Some(at) })),
            AppError::PlanAllowanceUsed { resets_at: Some(r) } if r == at
        ));
        assert!(matches!(
            failure_error(&AiError::Declined(Declined::Expired { expired_at: at })),
            AppError::PlanExpired { expired_at } if expired_at == at
        ));
        assert!(matches!(
            failure_error(&AiError::Declined(Declined::SeatsUsed { seats: 2, used: 2 })),
            AppError::PlanSeatsUsed { seats: 2, used: 2 }
        ));
        for e in [
            AiError::Refused { message: "x".into() },
            AiError::Upstream { message: "x".into(), usage: None },
            AiError::Timeout(std::time::Duration::from_secs(1)),
        ] {
            assert!(matches!(failure_error(&e), AppError::AiUpstream), "{e}");
        }
    }
```

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/src/ai/provider.rs api/src/ai/ledger.rs && git commit -m "test(api): one way to fail, and a metered call -- tests first" && git push
w0-build feat/gateway-client 'cd api && cargo nextest run --lib ai::provider ai::ledger; echo "EXIT=$?"'
```

Expected: compile error — `no field meter`, `no method metered`, `cannot find type Meter`, `Declined`, `failure_error`, `no field spender / kind on Reservation`. `EXIT=101`.

- [ ] **Step 3: `Meter`, `metered`, `Declined`, `AiError::Declined`**

In `api/src/ai/provider.rs`, add below the `use` lines:

```rust
use uuid::Uuid;

use crate::ai::ledger::{Kind, Reservation};
```

Before `pub struct Completion`:

```rust
/// Which action a call belongs to and who spends it, for a provider that meters actions itself --
/// taldro's gateway. The two HTTP providers ignore it. `None` only where there is no action (the
/// evaluation harness); the gateway refuses such a call.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Meter {
    pub action_id: Uuid,
    pub spender: Uuid,
    pub kind: Kind,
}
```

`Completion` gains, last:

```rust
    /// The action this call belongs to, set from its reservation by [`Completion::metered`].
    pub meter: Option<Meter>,
```

After the `Completion` struct:

```rust
impl<'a> Completion<'a> {
    /// This call, as a call of the action `reservation` reserved.
    pub fn metered(mut self, reservation: &Reservation) -> Completion<'a> {
        self.meter = Some(Meter {
            action_id: reservation.action_id,
            spender: reservation.spender,
            kind: reservation.kind,
        });
        self
    }
}
```

Before `pub enum AiError`:

```rust
/// What taldro's gateway refused for the plan's reasons, before it dialled anything. Its own type
/// because each has a refusal of its own on this API's side, which a 502 would hide.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Declined {
    /// The key buys no AI through the gateway, or its term has not started.
    NoAi,
    Expired { expired_at: time::OffsetDateTime },
    AllowanceUsed { resets_at: Option<time::OffsetDateTime> },
    SeatsUsed { seats: u32, used: u64 },
}
```

`AiError` gains, last:

```rust
    /// The gateway refused the action for a reason of the plan's, and neither billed nor counted
    /// it. Released, like [`AiError::Refused`]; answered with the plan's own refusal
    /// ([`crate::ai::ledger::failure_error`]).
    #[error("the gateway declined the action: {0:?}")]
    Declined(Declined),
```

and `usage()`'s `None` arm becomes `AiError::Refused { .. } | AiError::Timeout(_) | AiError::Declined(_) => None,`.

- [ ] **Step 4: `meter: None` in every `Completion` literal**

Add `meter: None,` as the last field of the `Completion { … }` literal in each of: `api/src/ai/draft.rs` (`request`), `api/src/ai/find.rs` (`request`), `api/src/ai/ask.rs` (the `let completion = Completion { … }` in `ask`), `api/src/ai/anthropic.rs` (the test helper `completion`), `api/src/ai/openai.rs` (the test helper at line 233), `api/tests/fake_provider.rs` (the literal at line 138).

- [ ] **Step 5: `Reservation` carries the spender and the kind**

In `api/src/ai/ledger.rs`, `Reservation` gains:

```rust
    /// The acting account, as `ai_usage.spender` records it: what the gateway meters a person by.
    pub spender: Uuid,
    pub kind: Kind,
```

and each of the three `Ok(Reservation { id, action_id: id, taste: … })` in `reserve`, `reserve_on_plan` and `reserve_taste` gains `spender: user_id, kind,`.

- [ ] **Step 6: Released, and answered — `settle_failure`, `failure_error`, `fail`**

The `use crate::ai::provider::{AiError, Usage};` line becomes

```rust
use crate::ai::provider::{AiError, AiProvider, Declined, Usage};
```

In `settle_failure`, the first arm becomes

```rust
        AiError::Refused { .. } | AiError::Declined(_) => release(pool, id).await,
```

and its doc gains one sentence at the end of the second paragraph: "A refusal of the gateway's ([`AiError::Declined`]) is released for the same reason: the wire says it counted and billed nothing."

After `settle_failure`:

```rust
/// What the caller is told about a failed call. A refusal of the plan's -- from taldro's gateway,
/// which counted nothing -- is the plan's own refusal, worded by both clients already; every other
/// failure is the one `502 ai_provider`.
pub fn failure_error(error: &AiError) -> AppError {
    match error {
        AiError::Declined(Declined::NoAi) => AppError::PlanNoAi,
        AiError::Declined(Declined::Expired { expired_at }) => AppError::PlanExpired {
            expired_at: *expired_at,
        },
        AiError::Declined(Declined::AllowanceUsed { resets_at }) => AppError::PlanAllowanceUsed {
            resets_at: *resets_at,
        },
        AiError::Declined(Declined::SeatsUsed { seats, used }) => AppError::PlanSeatsUsed {
            seats: *seats,
            used: *used,
        },
        AiError::Refused { .. } | AiError::Upstream { .. } | AiError::Timeout(_) => {
            AppError::AiUpstream
        }
    }
}

/// A failed call of an action, logged, settled and answered in one place for the three AI routes,
/// so they cannot drift apart about somebody's money or about what they say.
///
/// The message is a third party's prose about a request the caller never made: it goes to the
/// log, where the request id is already a field of the surrounding span, and nowhere near the
/// response. A refusal of the plan's is not a provider failure and is neither logged as one nor
/// counted in `taldro_ai_failures_total` (plan decided question 19).
pub async fn fail(
    pool: &PgPool,
    reservation: &Reservation,
    error: &AiError,
    ai: &AiConfig,
    provider: &dyn AiProvider,
) -> AppError {
    if !matches!(error, AiError::Declined(_)) {
        tracing::warn!(error = %error, provider = provider.name(), model = provider.model(), "the AI provider failed");
        metrics::counter!("taldro_ai_failures_total").increment(1);
    }
    // The one place the release rule lives: released only when nothing was billed, kept and
    // counted whenever it may have been.
    if let Err(e) = settle_failure(pool, reservation.id, error, ai).await {
        return e;
    }
    failure_error(error)
}
```

- [ ] **Step 7: The three handlers meter their call and fail through `fail`**

`api/src/ai/handlers.rs`, `draft`: `provider.complete(draft::request(&photo))` becomes `provider.complete(draft::request(&photo).metered(&reservation))`, and the whole `Err(e) => { … Err(AppError::AiUpstream) }` arm (the `tracing::warn!`, the metric, `settle_failure` and the `Err`) becomes

```rust
        Err(e) => Err(ledger::fail(&state.pool, &reservation, &e, ai, &**provider).await),
```

`api/src/ai/ask.rs`: `provider.complete(completion)` becomes `provider.complete(completion.metered(&reservation))`, and the `Err(e) => { … return Err(AppError::AiUpstream); }` arm becomes

```rust
        Err(e) => {
            return Err(ledger::fail(&state.pool, &reservation, &e, ai, &**provider).await);
        }
```

`api/src/ai/find.rs`: `provider.complete(request(&photo, &user))` becomes `provider.complete(request(&photo, &user).metered(&reservation))`, and its `Err(e) => { … return Err(AppError::AiUpstream); }` arm becomes the same two lines as ask's.

Remove any `use` the compiler then reports unused (in `handlers.rs` none is expected: `AppError` and `metrics` are still used).

- [ ] **Step 8: Run them, and every AI test, and see them pass**

```bash
git add api/src/ai/provider.rs api/src/ai/ledger.rs api/src/ai/handlers.rs api/src/ai/ask.rs api/src/ai/find.rs api/src/ai/draft.rs api/src/ai/anthropic.rs api/src/ai/openai.rs api/tests/fake_provider.rs
git commit -m "feat(api): one way to fail -- a declined action is released and answered as the plan's refusal" && git push
w0-build feat/gateway-client 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --lib ai:: && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_draft --test ai_ask --test ai_access --test find_money --test fake_provider --test plan_allowance; echo "EXIT=$?"'
```

Expected `EXIT=0`: behaviour for the two HTTP providers is unchanged, and every existing money test (`ai_access`, `ai_draft`'s timeout rule, `plan_allowance`'s release rule, `find_money`) still holds.

- [ ] **Step 9: Mutations** — MG2 is MUST-RUN and is proved by Task 8's integration test (batched in Task 11); MG7, MG8, MG24 as named (not run).

---

## Task 6: The gateway client — `Gateway`, `map_response`, the state, the fake gateway

**Files:**
- Create: `api/src/ai/gateway.rs`, `api/tests/common/gateway.rs`, `api/tests/ai_gateway.rs`
- Modify: `api/src/ai/mod.rs`, `api/src/lib.rs`, `api/tests/common/mod.rs`
- Branch: `feat/gateway-client` (continues)

**Interfaces:**

```rust
// api/src/ai/gateway.rs
pub const DEADLINE_MARGIN: Duration = Duration::from_secs(2);
pub struct Gateway { /* http, complete_url, allowance_url, key, subject, timeout, cache */ }  // not Debug
impl Gateway { pub fn new(cfg: &AiConfig, key: &Verified) -> anyhow::Result<Gateway>;
               fn body(&self, req: &Completion<'_>, meter: &Meter) -> CompleteRequest;
               fn deadline_ms(&self) -> u32 }
impl AiProvider for Gateway { name() = "taldro", model() = GATEWAY_MODEL }
pub fn map_response(status: u16, body: &str, timeout: Duration) -> Result<(String, Usage), AiError>
// api/src/lib.rs
pub struct AppState { …, pub gateway: Option<Arc<ai::gateway::Gateway>> }
// api/tests/common/gateway.rs
pub struct FakeGateway { pub base: String, … }
impl FakeGateway { pub async fn start() -> FakeGateway; pub fn answer(&self, status: u16, body: Value);
    pub fn redirect_to(&self, location: &str); pub fn allowance(&self, status: u16, body: Value);
    pub fn completes(&self) -> Vec<(HeaderMap, Value)>;
    pub fn allowances(&self) -> Vec<(HeaderMap, HashMap<String, String>)> }
pub fn ok_body() -> Value; pub fn allowance_body(remaining: u64) -> Value;
pub async fn closed_base() -> String;
pub fn gateway_config(signer: &TestSigner, key: &str, base: &str) -> Config
```

- [ ] **Step 1: The fake gateway**

Create `api/tests/common/gateway.rs`:

```rust
//! A fake taldro AI gateway on 127.0.0.1:0 for the `TALDRO_AI_PROVIDER=taldro` tests: it answers
//! what the test scripts, in the wire of `taldro::ai::gateway_wire`, and keeps what it was sent.
//! The gateway service is a later plan; this fake is the client's half of the contract.

use axum::Json;
use axum::extract::{Query, State};
use axum::http::{HeaderMap, StatusCode, header};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use taldro::config::{AiProviderKind, Config};
use taldro::plan::testing::TestSigner;

type Seen<T> = Arc<Mutex<Vec<T>>>;

#[derive(Clone)]
struct Script {
    complete: Arc<Mutex<(u16, Value)>>,
    redirect: Arc<Mutex<Option<String>>>,
    allowance: Arc<Mutex<(u16, Value)>>,
    completes: Seen<(HeaderMap, Value)>,
    allowances: Seen<(HeaderMap, HashMap<String, String>)>,
}

pub struct FakeGateway {
    pub base: String,
    script: Script,
}

impl FakeGateway {
    pub async fn start() -> FakeGateway {
        let script = Script {
            complete: Arc::new(Mutex::new((200, ok_body()))),
            redirect: Arc::new(Mutex::new(None)),
            allowance: Arc::new(Mutex::new((200, allowance_body(1741)))),
            completes: Arc::default(),
            allowances: Arc::default(),
        };
        let app = axum::Router::new()
            .route("/v1/complete", post(complete))
            .route("/v1/allowance", get(allowance))
            .with_state(script.clone());
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        FakeGateway {
            base: format!("http://{addr}"),
            script,
        }
    }

    /// What `POST /v1/complete` answers from now on.
    pub fn answer(&self, status: u16, body: Value) {
        *self.script.complete.lock().unwrap() = (status, body);
    }

    /// `POST /v1/complete` answers `307` to `location` from now on.
    pub fn redirect_to(&self, location: &str) {
        *self.script.redirect.lock().unwrap() = Some(location.to_owned());
    }

    /// What `GET /v1/allowance` answers from now on.
    pub fn allowance(&self, status: u16, body: Value) {
        *self.script.allowance.lock().unwrap() = (status, body);
    }

    pub fn completes(&self) -> Vec<(HeaderMap, Value)> {
        self.script.completes.lock().unwrap().clone()
    }

    pub fn allowances(&self) -> Vec<(HeaderMap, HashMap<String, String>)> {
        self.script.allowances.lock().unwrap().clone()
    }
}

async fn complete(
    State(s): State<Script>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    s.completes.lock().unwrap().push((headers, body));
    if let Some(location) = s.redirect.lock().unwrap().clone() {
        return (StatusCode::TEMPORARY_REDIRECT, [(header::LOCATION, location)]).into_response();
    }
    let (status, body) = s.complete.lock().unwrap().clone();
    (StatusCode::from_u16(status).unwrap(), Json(body)).into_response()
}

async fn allowance(
    State(s): State<Script>,
    headers: HeaderMap,
    Query(query): Query<HashMap<String, String>>,
) -> Response {
    s.allowances.lock().unwrap().push((headers, query));
    let (status, body) = s.allowance.lock().unwrap().clone();
    (StatusCode::from_u16(status).unwrap(), Json(body)).into_response()
}

/// A counted, successful draft: the fake provider's canned draft and usage.
pub fn ok_body() -> Value {
    json!({ "outcome": "ok", "text": taldro::ai::fake::CANNED_DRAFT,
            "usage": { "input_tokens": 1234, "output_tokens": 87 }, "model": "claude-sonnet-5" })
}

/// A Teams pool (8 x 300) with `remaining` left: a number this server's own count of an empty
/// ledger (2400) can never produce.
pub fn allowance_body(remaining: u64) -> Value {
    json!({ "remaining": remaining, "granted": 2400, "rolled_over": 0, "pooled": true,
            "period_start": "2026-10-14T00:00:00Z", "period_end": "2026-11-14T00:00:00Z",
            "resets_at": "2026-11-14T00:00:00Z", "seat": null })
}

/// An address nothing listens on: bound, read and closed.
pub async fn closed_base() -> String {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    drop(listener);
    format!("http://{addr}")
}

/// Instance mode under `key`, AI through the gateway at `base`: what `config::ai_config` builds
/// from `TALDRO_AI_PROVIDER=taldro` and `TALDRO_AI_GATEWAY=<base>`.
pub fn gateway_config(signer: &TestSigner, key: &str, base: &str) -> Config {
    let mut config = super::plan::instance(Config::for_tests_with_ai(), signer, key);
    let ai = config.ai.as_mut().expect("AI on");
    ai.provider = AiProviderKind::Taldro;
    ai.endpoint = format!("{base}/v1/complete");
    ai.gateway = Some(base.to_owned());
    ai.model = taldro::config::GATEWAY_MODEL.to_owned();
    ai.generic = false;
    // Generous, for the reason `fake_provider::config` gives: the timer is wall time on a loaded
    // runner, and nothing here is about the deadline.
    ai.timeout = Duration::from_secs(120);
    config
}
```

In `api/tests/common/mod.rs`, after `pub mod mailpit;`:

```rust
pub mod gateway;
```

- [ ] **Step 2: The failing tests — `map_response`'s table and the wire as it leaves**

Create `api/src/ai/gateway.rs` with the tests and a stub:

```rust
//! `TALDRO_AI_PROVIDER=taldro`: a self-hosted server buys its AI from taldro's gateway with its
//! plan key as the bearer (plans design, *The taldro AI gateway*; the wire is
//! [`crate::ai::gateway_wire`]; plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md).
//!
//! Two jobs, one client: every provider call of an action (`POST /v1/complete`), and the
//! authoritative allowance `GET /me/ai` and `GET /me/plan` prefer (`GET /v1/allowance`), cached
//! for a minute and replaced by this server's own count whenever the gateway cannot say.

use std::time::Duration;

use crate::ai::gateway_wire::{CompleteResponse, Refusal, WireUsage};
use crate::ai::provider::{AiError, Declined, Usage, for_the_log};

/// The one function that turns the gateway's answer into what the ledger and the caller act on.
/// A 2xx was counted: it is an answer, or a failure that is KEPT. Anything else was not: it is a
/// refusal that is RELEASED -- `Declined` when the plan has words for it, `Refused` otherwise.
pub fn map_response(status: u16, body: &str, timeout: Duration) -> Result<(String, Usage), AiError> {
    let _ = (status, body, timeout);
    Err(AiError::Refused { message: String::new() })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    use time::macros::datetime;

    const T: Duration = Duration::from_secs(25);

    /// The table of plan decided question 3, row by row: a 2xx is counted, anything else is not.
    /// Mutations (MG9): `Ok(Refusal::NoGateway | Refusal::NotYetValid)` -> `Refused` -> the
    /// `no_gateway` row fails; (MG10) any non-2xx -> `Upstream { usage: None }` -> the last loop
    /// fails; (MG11) `Timeout` -> `Refused` -> the timeout row fails.
    #[test]
    fn a_2xx_is_counted_and_anything_else_is_not() {
        let ok = json!({"outcome":"ok","text":"{}","usage":{"input_tokens":5,"output_tokens":6},"model":"m"}).to_string();
        assert_eq!(
            map_response(200, &ok, T).unwrap(),
            ("{}".to_owned(), Usage { input_tokens: 5, output_tokens: 6 })
        );
        let pe = json!({"outcome":"provider_error","usage":{"input_tokens":7,"output_tokens":1},"message":"refusal"}).to_string();
        assert!(matches!(
            map_response(200, &pe, T),
            Err(AiError::Upstream { usage: Some(Usage { input_tokens: 7, output_tokens: 1 }), .. })
        ));
        assert!(matches!(map_response(200, r#"{"outcome":"timeout"}"#, T), Err(AiError::Timeout(t)) if t == T));
        assert!(
            matches!(map_response(200, "", T), Err(AiError::Upstream { usage: None, .. })),
            "a body cut off under a 2xx is unknown, and kept"
        );
        assert!(matches!(
            map_response(200, r#"{"outcome":"a_new_word"}"#, T),
            Err(AiError::Upstream { usage: None, .. })
        ));
        let at = datetime!(2026-11-14 0:00 UTC);
        assert!(matches!(
            map_response(403, r#"{"reason":"allowance_used","resets_at":"2026-11-14T00:00:00Z"}"#, T),
            Err(AiError::Declined(Declined::AllowanceUsed { resets_at: Some(r) })) if r == at
        ));
        assert!(matches!(
            map_response(403, r#"{"reason":"allowance_used"}"#, T),
            Err(AiError::Declined(Declined::AllowanceUsed { resets_at: None }))
        ));
        assert!(matches!(
            map_response(403, r#"{"reason":"seats_used","seats":1,"used":1}"#, T),
            Err(AiError::Declined(Declined::SeatsUsed { seats: 1, used: 1 }))
        ));
        assert!(matches!(
            map_response(403, r#"{"reason":"expired","expired_at":"2026-11-14T00:00:00Z"}"#, T),
            Err(AiError::Declined(Declined::Expired { expired_at })) if expired_at == at
        ));
        assert!(matches!(
            map_response(403, r#"{"reason":"no_gateway"}"#, T),
            Err(AiError::Declined(Declined::NoAi))
        ));
        assert!(matches!(
            map_response(403, r#"{"reason":"not_yet_valid"}"#, T),
            Err(AiError::Declined(Declined::NoAi))
        ));
        for (status, body) in [
            (401, r#"{"reason":"key_invalid"}"#),
            (403, r#"{"reason":"key_revoked"}"#),
            (502, r#"{"reason":"upstream_refused"}"#),
            (429, r#"{"reason":"rate_limited","retry_after_seconds":3}"#),
            (500, "<html>oops</html>"),
            (307, ""),
            (403, r#"{"reason":"something_new"}"#),
            (403, r#"{"outcome":"ok","text":"{}","usage":{"input_tokens":1,"output_tokens":1},"model":"m"}"#),
        ] {
            assert!(
                matches!(map_response(status, body, T), Err(AiError::Refused { .. })),
                "{status} {body}"
            );
        }
    }
}
```

Add to `api/src/ai/mod.rs`, after `pub mod find;`:

```rust
pub mod gateway;
```

Create `api/tests/ai_gateway.rs`:

```rust
//! `TALDRO_AI_PROVIDER=taldro` end to end against a fake gateway (plan
//! docs/superpowers/plans/2026-09-28-ai-gateway-client.md): what goes over the wire, what the
//! ledger keeps, and what the caller is told.

mod common;

use common::gateway::{FakeGateway, gateway_config};
use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::gateway_wire::spender_id;
use taldro::plan::key::{Claims, Plan};
use taldro::plan::testing::TestSigner;
use uuid::Uuid;

fn draft_body() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

fn header<'a>(h: &'a http::HeaderMap, name: &str) -> Option<&'a str> {
    h.get(name).and_then(|v| v.to_str().ok())
}

struct Rig {
    app: App,
    gw: FakeGateway,
    s: Session,
    key: String,
    sub: String,
    jti: String,
}

impl Rig {
    fn draft_path(&self) -> String {
        format!("/inventories/{}/ai/draft", self.s.inventory_id)
    }

    fn pool(&self) -> &PgPool {
        &self.app.state.pool
    }

    async fn rows(&self) -> i64 {
        sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
            .fetch_one(self.pool())
            .await
            .unwrap()
    }
}

async fn rig(pool: PgPool, plan: Plan) -> Rig {
    rig_with(pool, plan, |_| {}).await
}

/// A server in instance mode under a fresh key of `plan` (edited by `edit`), its AI through a
/// fake gateway, and its first account.
async fn rig_with(pool: PgPool, plan: Plan, edit: impl FnOnce(&mut Claims)) -> Rig {
    let signer = TestSigner::new();
    let mut claims = signer.claims(plan);
    edit(&mut claims);
    let key = signer.sign(&claims);
    let gw = FakeGateway::start().await;
    let app = App::with_config(pool, gateway_config(&signer, &key, &gw.base));
    let s = bootstrap(&app).await;
    Rig { app, gw, s, key, sub: claims.sub, jti: claims.jti }
}

/// The draft leaves for the gateway with the plan key as its bearer and nothing else to
/// authenticate it, the wire version, and the action it belongs to: the row this server reserved,
/// the kind, and the person -- as a hash the gateway can count by but not read.
/// MUST-RUN mutation (MG4): `spender: meter.spender.to_string()` in `Gateway::body` -> the
/// `spender` assertion fails. Nothing else writes that field: `body` builds the whole request.
#[sqlx::test]
async fn a_draft_goes_to_the_gateway_with_the_plan_key_and_its_meter(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    let draft = r
        .app
        .post(&r.draft_path(), &r.s.token, draft_body())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(draft["name"], "Cordless drill");
    assert_eq!(draft["model"], "taldro", "the gateway chooses the model and keeps its record");
    let seen = r.gw.completes();
    assert_eq!(seen.len(), 1);
    let (headers, body) = &seen[0];
    let bearer = format!("Bearer {}", r.key);
    assert_eq!(header(headers, "authorization"), Some(bearer.as_str()));
    assert_eq!(header(headers, "taldro-gateway-version"), Some("1"));
    assert_eq!(header(headers, "x-api-key"), None);
    let row: Uuid = sqlx::query_scalar("select id from ai_usage")
        .fetch_one(r.pool())
        .await
        .unwrap();
    assert_eq!(body["action_id"], json!(row.to_string()));
    assert_eq!(body["kind"], "draft");
    assert_eq!(body["spender"], json!(spender_id(&r.sub, r.s.user_id)));
    assert_ne!(body["spender"], json!(r.s.user_id.to_string()));
    assert_eq!(body["photo"]["mime"], "image/png");
    assert_eq!(body["photo"]["base64"], json!(png_base64()));
    assert_eq!(body["schema_name"], "draft");
    assert_eq!(body["deadline_ms"], 118_000, "120 s less the two-second margin");
}
```

- [ ] **Step 3: Run them and see them fail**

```bash
git add api/src/ai/gateway.rs api/src/ai/mod.rs api/tests/common/gateway.rs api/tests/common/mod.rs api/tests/ai_gateway.rs
git commit -m "test(api): the gateway client -- the table and the wire, tests first" && git push
w0-build feat/gateway-client 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --lib ai::gateway --test ai_gateway; echo "EXIT=$?"'
```

Expected: `a_2xx_is_counted_and_anything_else_is_not` FAILS on its first `unwrap` (`Refused`), and `a_draft_goes_to_the_gateway_with_the_plan_key_and_its_meter` FAILS — the state build panics with "TALDRO_AI_PROVIDER=taldro is built from TALDRO_PLAN_KEY by the server, not here" (Task 4's bail). `EXIT=100`.

- [ ] **Step 4: `map_response`**

Replace the stub and the `use` lines of `api/src/ai/gateway.rs` (everything above `#[cfg(test)]`) with:

```rust
//! `TALDRO_AI_PROVIDER=taldro`: a self-hosted server buys its AI from taldro's gateway with its
//! plan key as the bearer (plans design, *The taldro AI gateway*; the wire is
//! [`crate::ai::gateway_wire`]; plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md).
//!
//! Two jobs, one client: every provider call of an action (`POST /v1/complete`), and the
//! authoritative allowance `GET /me/ai` and `GET /me/plan` prefer (`GET /v1/allowance`), cached
//! for a minute and replaced by this server's own count whenever the gateway cannot say.

use std::time::Duration;

use base64::Engine;
use base64::engine::general_purpose::STANDARD;

use crate::ai::gateway_wire::{
    self as wire, ActionKind, CompleteRequest, CompleteResponse, Refusal, WirePhoto, WireUsage,
};
use crate::ai::ledger::Kind;
use crate::ai::provider::{
    AiError, AiProvider, CompleteFuture, Completion, Declined, Meter, Usage, classify_send,
    for_the_log,
};
use crate::config::AiConfig;
use crate::plan::key::Verified;

/// What the gateway is told it has, below this server's own deadline: room for the answer to
/// come back before `TALDRO_AI_TIMEOUT` fires here, so a slow model is the gateway's `timeout`
/// outcome and not a silence.
pub const DEADLINE_MARGIN: Duration = Duration::from_secs(2);

/// taldro's gateway, as this server talks to it. Deliberately not `Debug`: it holds the plan key,
/// which on the gateway is a credential.
pub struct Gateway {
    http: reqwest::Client,
    complete_url: String,
    allowance_url: String,
    key: String,
    subject: String,
    timeout: std::time::Duration,
}

impl Gateway {
    pub fn new(cfg: &AiConfig, key: &Verified) -> anyhow::Result<Gateway> {
        let base = cfg
            .gateway
            .as_deref()
            .ok_or_else(|| anyhow::anyhow!("TALDRO_AI_PROVIDER=taldro without a gateway address"))?;
        let http = reqwest::Client::builder()
            .timeout(cfg.timeout)
            .connect_timeout(Duration::from_secs(5))
            // Never followed: a redirect would carry the photograph -- and on the same origin the
            // plan key, a credential on the gateway -- to an address nobody configured. A 3xx is
            // a non-2xx, and so a call the gateway did not count.
            .redirect(reqwest::redirect::Policy::none())
            .user_agent(concat!("taldro/", env!("CARGO_PKG_VERSION")))
            .build()?;
        Ok(Gateway {
            http,
            complete_url: format!("{base}{}", wire::COMPLETE_PATH),
            allowance_url: format!("{base}{}", wire::ALLOWANCE_PATH),
            key: key.key.clone(),
            subject: key.claims.sub.clone(),
            timeout: cfg.timeout,
        })
    }

    fn deadline_ms(&self) -> u32 {
        let d = self
            .timeout
            .saturating_sub(DEADLINE_MARGIN)
            .max(Duration::from_secs(1));
        u32::try_from(d.as_millis()).unwrap_or(u32::MAX)
    }

    fn body(&self, req: &Completion<'_>, meter: &Meter) -> CompleteRequest {
        CompleteRequest {
            action_id: meter.action_id,
            spender: wire::spender_id(&self.subject, meter.spender),
            kind: match meter.kind {
                Kind::Draft => ActionKind::Draft,
                Kind::Ask => ActionKind::Ask,
                Kind::Find => ActionKind::Find,
            },
            system: req.system.to_owned(),
            user: req.user.to_owned(),
            photo: req.photo.map(|p| WirePhoto {
                mime: p.mime.to_owned(),
                base64: STANDARD.encode(&p.bytes),
            }),
            schema: req.schema.clone(),
            schema_name: req.schema_name.to_owned(),
            max_tokens: req.max_tokens,
            deadline_ms: self.deadline_ms(),
        }
    }
}

impl AiProvider for Gateway {
    fn name(&self) -> &'static str {
        "taldro"
    }

    fn model(&self) -> &str {
        crate::config::GATEWAY_MODEL
    }

    fn complete<'a>(&'a self, req: Completion<'a>) -> CompleteFuture<'a> {
        Box::pin(async move {
            let meter = req.meter.ok_or_else(|| AiError::Refused {
                message: "a call to the taldro AI gateway needs the action it belongs to".to_owned(),
            })?;
            let body = self.body(&req, &meter);
            let response = self
                .http
                .post(&self.complete_url)
                .bearer_auth(&self.key)
                .header(wire::VERSION_HEADER, wire::VERSION)
                .json(&body)
                .send()
                .await
                .map_err(|e| classify_send(&e, self.timeout))?;
            let status = response.status().as_u16();
            // An empty body under a 2xx is a connection dropped mid-answer: counted there, and
            // `map_response` keeps it here as unknown.
            let text = response.text().await.unwrap_or_default();
            map_response(status, &text, self.timeout)
        })
    }
}

fn usage_of(u: WireUsage) -> Usage {
    Usage {
        input_tokens: u.input_tokens,
        output_tokens: u.output_tokens,
    }
}

/// The one function that turns the gateway's answer into what the ledger and the caller act on
/// (plan decided question 3). A 2xx was counted: it is an answer, or a failure that is KEPT.
/// Anything else was not: a refusal that is RELEASED -- `Declined` when the plan has words for it,
/// `Refused` otherwise.
pub fn map_response(status: u16, body: &str, timeout: Duration) -> Result<(String, Usage), AiError> {
    if (200..300).contains(&status) {
        return match serde_json::from_str::<CompleteResponse>(body) {
            Ok(CompleteResponse::Ok { text, usage, .. }) => Ok((text, usage_of(usage))),
            Ok(CompleteResponse::ProviderError { usage, message }) => Err(AiError::Upstream {
                message: format!(
                    "the gateway's provider answered with nothing usable: {}",
                    for_the_log(&message)
                ),
                usage: usage.map(usage_of),
            }),
            Ok(CompleteResponse::Timeout) => Err(AiError::Timeout(timeout)),
            Err(e) => Err(AiError::Upstream {
                message: format!(
                    "the gateway's answer is not a v1 response ({e}): {}",
                    for_the_log(body)
                ),
                usage: None,
            }),
        };
    }
    match serde_json::from_str::<Refusal>(body) {
        Ok(Refusal::NoGateway | Refusal::NotYetValid) => Err(AiError::Declined(Declined::NoAi)),
        Ok(Refusal::Expired { expired_at }) => {
            Err(AiError::Declined(Declined::Expired { expired_at }))
        }
        Ok(Refusal::AllowanceUsed { resets_at }) => {
            Err(AiError::Declined(Declined::AllowanceUsed { resets_at }))
        }
        Ok(Refusal::SeatsUsed { seats, used }) => {
            Err(AiError::Declined(Declined::SeatsUsed { seats, used }))
        }
        Ok(r @ (Refusal::KeyInvalid | Refusal::KeyRevoked)) => {
            // The operator's to fix, and nobody else can: said at error level, by reason, never
            // with the key (plan decided question 12).
            tracing::error!(reason = ?r, "the taldro AI gateway refused this server's TALDRO_PLAN_KEY");
            Err(AiError::Refused {
                message: format!("the taldro AI gateway refused the plan key: {r:?}"),
            })
        }
        Ok(other) => Err(AiError::Refused {
            message: format!("the taldro AI gateway answered {status}: {other:?}"),
        }),
        Err(_) => Err(AiError::Refused {
            message: format!(
                "the taldro AI gateway answered {status}: {}",
                for_the_log(body)
            ),
        }),
    }
}
```

`for_the_log` and `classify_send` are `pub(crate)` in `provider.rs` already.

- [ ] **Step 5: The state builds it from the instance key**

In `api/src/lib.rs`, `AppState` gains, after `ai`:

```rust
    /// taldro's gateway, when `TALDRO_AI_PROVIDER=taldro`: the same client as `ai`, kept typed
    /// for the allowance `GET /me/ai` and `GET /me/plan` prefer.
    pub gateway: Option<Arc<ai::gateway::Gateway>>,
```

`with_parts`'s `AppState { … }` literal gains `gateway: None,`. In `assemble`, replace

```rust
        let ai = match &config.ai {
            Some(cfg) => Some(ai::provider::build(cfg)?),
            None => None,
        };
        Ok(AppState::with_parts(pool, config, mailer, ai, embeddings))
```

with

```rust
        // The gateway pays with the plan key, which only the configuration's instance key holds:
        // one client for the calls and for the allowance, built here and nowhere else.
        let gateway = match (&config.ai, &config.plan_key) {
            (Some(cfg), Some(key)) if cfg.provider == config::AiProviderKind::Taldro => {
                Some(Arc::new(ai::gateway::Gateway::new(cfg, key.verified())?))
            }
            _ => None,
        };
        let ai = match (&config.ai, &gateway) {
            (Some(_), Some(gw)) => Some(Arc::clone(gw) as Arc<dyn ai::provider::AiProvider>),
            (Some(cfg), None) => Some(ai::provider::build(cfg)?),
            (None, _) => None,
        };
        let mut state = AppState::with_parts(pool, config, mailer, ai, embeddings);
        state.gateway = gateway;
        Ok(state)
```

- [ ] **Step 6: Run them and see them pass**

```bash
git add api/src/ai/gateway.rs api/src/lib.rs && git commit -m "feat(api): the taldro AI gateway client -- the wire out, the answer in" && git push
w0-build feat/gateway-client 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --lib ai::gateway --test ai_gateway; echo "EXIT=$?"'
```

Expected `EXIT=0` (2 passed).

- [ ] **Step 7: Mutations** — MG4 is MUST-RUN (batched in Task 11); MG9, MG10, MG11 as named on the table test (not run). MG1 and MG6 are proved by Task 8's integration tests.

---

## Task 7: The ledger when the gateway pays

**Files:**
- Modify: `api/src/ai/ledger.rs`, `api/tests/ai_gateway.rs`
- Branch: `feat/gateway-client` (continues)

**Interfaces:** none new; `reserve` and `reserve_on_plan` change behaviour on a gateway server.

- [ ] **Step 1: The failing tests**

Append to `api/tests/ai_gateway.rs`:

```rust
/// Through the gateway, an action is the instance plan's: attributed to the customer, the key and
/// the period, exactly as a counted plan action on any server is, so the mirror `GET /me/ai`
/// falls back to has something to count.
/// MUST-RUN mutation (MG5): `counts_plans` = `self.access == AiAccess::Taste` -> `reserve` takes
/// the uncounted branch (the gateway config has `access: all`) and `plan_subject` is NULL. Only
/// `reserve_on_plan` writes those three columns.
#[sqlx::test]
async fn a_draft_through_the_gateway_is_charged_to_the_instance_plan(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    r.app
        .post(&r.draft_path(), &r.s.token, draft_body())
        .await
        .expect(StatusCode::OK);
    let (subject, key_id, provider, outcome, input): (Option<String>, Option<String>, String, String, i32) =
        sqlx::query_as(
            "select plan_subject, plan_key_id, provider, outcome, input_tokens from ai_usage",
        )
        .fetch_one(r.pool())
        .await
        .unwrap();
    assert_eq!(subject.as_deref(), Some(r.sub.as_str()));
    assert_eq!(key_id.as_deref(), Some(r.jti.as_str()));
    assert_eq!(provider, "taldro");
    assert_eq!(outcome, "ok");
    assert_eq!(input, 1234, "the gateway's usage, settled as a provider's");
}

/// The gateway's count is authoritative; this server's is a mirror that may drift. A mirror that
/// believes the Home allowance spent must not refuse what the gateway still serves.
/// Mutation (MG12): `if true {` for `if ai.local_limits() {` in `reserve_on_plan` -> the second
/// draft answers 403 plan_allowance_used.
#[sqlx::test]
async fn the_gateway_and_not_this_servers_mirror_decides_what_is_left(pool: PgPool) {
    let r = rig(pool, Plan::Home).await;
    r.app
        .post(&r.draft_path(), &r.s.token, draft_body())
        .await
        .expect(StatusCode::OK);
    // A hundred more actions in this period, as a drifted mirror would hold them: Home grants 100.
    sqlx::query(
        "insert into ai_usage (id, action_id, user_id, spender, inventory_id, kind, provider, model,
                               taste, outcome, plan_subject, plan_key_id, plan_period_start)
         select g.id, g.id, a.user_id, a.spender, a.inventory_id, a.kind, a.provider, a.model,
                false, 'ok', a.plan_subject, a.plan_key_id, a.plan_period_start
           from ai_usage a
          cross join lateral (select gen_random_uuid() as id from generate_series(1, 100)) g",
    )
    .execute(r.pool())
    .await
    .unwrap();
    assert_eq!(r.rows().await, 101);
    r.app
        .post(&r.draft_path(), &r.s.token, draft_body())
        .await
        .expect(StatusCode::OK);
    assert_eq!(r.gw.completes().len(), 2);
}

/// A lapsed key says so by itself: `plan_expired`, answered here, and the gateway never dialled.
/// Mutation (MG22): structural -- `Charge::Expired` is answered before `reserve` returns, and
/// nothing calls a provider without a reservation. The test is a regression net.
#[sqlx::test]
async fn a_lapsed_plan_is_refused_here_and_the_gateway_is_never_dialled(pool: PgPool) {
    let r = rig_with(pool, Plan::Teams, |c| *c = common::plan::lapsed(c.clone())).await;
    let e = r
        .app
        .post(&r.draft_path(), &r.s.token, draft_body())
        .await
        .expect(StatusCode::FORBIDDEN)
        .json();
    assert_eq!(e["error"]["details"]["reason"], "plan_expired");
    assert!(r.gw.completes().is_empty());
    assert_eq!(r.rows().await, 0);
}

/// Before its term the instance key buys nothing, and a gateway server has no taste to fall back
/// to: `plan_no_ai`, and nothing dialled.
/// Mutation (MG13): `Charge::Free if true =>` -> the taste path answers `email_unverified` (the
/// bootstrap account is unconfirmed) and the reason assertion fails.
#[sqlx::test]
async fn before_its_term_the_plan_buys_nothing_and_there_is_no_taste(pool: PgPool) {
    let r = rig_with(pool, Plan::Teams, |c| *c = common::plan::not_yet_valid(c.clone())).await;
    let e = r
        .app
        .post(&r.draft_path(), &r.s.token, draft_body())
        .await
        .expect(StatusCode::FORBIDDEN)
        .json();
    assert_eq!(e["error"]["details"]["reason"], "plan_no_ai");
    assert!(r.gw.completes().is_empty());
    assert_eq!(r.rows().await, 0);
}
```

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/tests/ai_gateway.rs && git commit -m "test(api): the ledger when the gateway pays -- tests first" && git push
w0-build feat/gateway-client 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_gateway; echo "EXIT=$?"'
```

Expected: `a_draft_through_the_gateway_is_charged_to_the_instance_plan` FAILS (`plan_subject` is `None`: `access: all` still short-circuits `reserve`), `a_lapsed_plan_…` and `before_its_term_…` FAIL (200 where 403 was expected: the `all` branch never looks at the plan and dials the gateway). `the_gateway_and_not_this_servers_mirror_…` PASSES already — nothing counts yet — and is guarded from Step 4 on by MG12. `EXIT=100`.

- [ ] **Step 3: `reserve` asks the configuration's questions**

In `api/src/ai/ledger.rs`, `reserve`: `if ai.access == AiAccess::All {` becomes

```rust
    // Nothing to count: the instance pays its own provider. Through taldro's gateway the plan key
    // pays, so a gateway server counts even under `all` (plan decided question 5).
    if !ai.counts_plans() {
```

and the final `match charge { … }` becomes

```rust
    match charge {
        Charge::Expired { expired_at } => Err(AppError::PlanExpired { expired_at }),
        Charge::Plan(plan) => {
            reserve_on_plan(state, id, user_id, inventory_id, kind, &plan, now).await
        }
        // The taste is a hosted server's free tier. Through the gateway there is none: it serves
        // the plan and nothing else (plan decided question 6).
        Charge::Free if ai.offers_taste() => {
            reserve_taste(state, id, user_id, inventory_id, kind).await
        }
        Charge::Free => Err(AppError::PlanNoAi),
    }
```

The module doc's **Who pays** paragraph gains one sentence at its end: "Through taldro's gateway (`TALDRO_AI_PROVIDER=taldro`) the plan pays under `all` too, the gateway enforces the seats and the allowance, and there is no taste."

- [ ] **Step 4: `reserve_on_plan` leaves the limits to the gateway**

`let (_, provider) = state.ai().ok_or(AppError::AiDisabled)?;` becomes `let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;`. After `let plan_ai = claims.ai.ok_or(AppError::PlanNoAi)?;`:

```rust
    // Through the gateway a key that does not buy AI there buys none here. `check_gateway` refuses
    // such a key at boot; this is the same rule where the money is.
    if !ai.local_limits() && !plan_ai.gateway {
        return Err(AppError::PlanNoAi);
    }
```

and the two blocks from `// Home: a seat is taken by spending, …` through the closing brace of `if crate::plan::period::grant(claims).is_some() { … }` are wrapped, unchanged inside, in

```rust
    // Through taldro's gateway the gateway counts the seats and the allowance, authoritatively;
    // this server's rows are a mirror that may drift, and a mirror must never refuse an action the
    // customer paid for (plan decided question 4). Everywhere else this server counts.
    if ai.local_limits() {
        // …the Home seat block and the allowance block, as they are…
    }
```

- [ ] **Step 5: Run them, and the plan money tests, and see them pass**

```bash
git add api/src/ai/ledger.rs && git commit -m "feat(api): through the gateway the plan pays, the gateway counts, and there is no taste" && git push
w0-build feat/gateway-client 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_gateway --test plan_allowance --test plan_seats --test ai_access --test plan_deleted_account --test plan_lock_order; echo "EXIT=$?"'
```

Expected `EXIT=0`: every existing plan and taste rule is unchanged on a server that is not a gateway server.

- [ ] **Step 6: Mutations** — MG5 is MUST-RUN (batched in Task 11); MG12, MG13 as named (not run); MG22 structural.

---

## Task 8: What the caller is told, and what the ledger keeps

**Files:**
- Modify: `api/tests/ai_gateway.rs`
- Branch: `feat/gateway-client` (continues)

**Interfaces:** none new — these tests prove Tasks 5–7 together over the socket.

- [ ] **Step 1: The tests**

Append to `api/tests/ai_gateway.rs`:

```rust
async fn draft_refused(r: &Rig, status: StatusCode) -> Value {
    r.app
        .post(&r.draft_path(), &r.s.token, draft_body())
        .await
        .expect(status)
        .json()
}

/// The gateway counted nothing: the caller gets the plan's own refusal, with the date the
/// clients word "No AI actions left until …" from, and this server's row is gone.
/// MUST-RUN mutation (MG2): `AiError::Declined(_) => keep_unknown(pool, id, Outcome::Unparsed)`
/// in `settle_failure` -> the answer is still 403 (that is `failure_error`'s) but the row stays and
/// `rows() == 0` fails. `release` is the only statement that deletes a reservation.
/// Mutation (MG7): the `Declined::AllowanceUsed` arm of `failure_error` -> `AiUpstream` -> 502.
#[sqlx::test]
async fn a_spent_allowance_at_the_gateway_is_a_403_and_costs_nothing(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    r.gw.answer(403, json!({"reason":"allowance_used","resets_at":"2026-11-14T00:00:00Z"}));
    let e = draft_refused(&r, StatusCode::FORBIDDEN).await;
    assert_eq!(e["error"]["code"], "forbidden");
    assert_eq!(
        e["error"]["details"],
        json!({"reason":"plan_allowance_used","resets_at":"2026-11-14T00:00:00Z"})
    );
    assert_eq!(r.gw.completes().len(), 1);
    assert_eq!(r.rows().await, 0);
}

/// A Home seat taken, counted at the gateway: the plan's own refusal, with the numbers.
/// Mutation (MG8): the `Declined::SeatsUsed` arm of `failure_error` -> `AiUpstream` -> 502.
#[sqlx::test]
async fn a_seat_taken_at_the_gateway_is_the_plans_own_refusal(pool: PgPool) {
    let r = rig(pool, Plan::Home).await;
    r.gw.answer(403, json!({"reason":"seats_used","seats":1,"used":1}));
    let e = draft_refused(&r, StatusCode::FORBIDDEN).await;
    assert_eq!(e["error"]["details"], json!({"reason":"plan_seats_used","seats":1,"used":1}));
    assert_eq!(r.rows().await, 0);
}

/// The gateway's view of the key, when it differs from this server's clock or build: the plan's
/// words, and nothing kept.
/// Mutation (MG9): `Refusal::NoGateway` -> `Refused` in `map_response` -> 502 for the second.
#[sqlx::test]
async fn an_expired_or_ai_less_key_at_the_gateway_says_so(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    r.gw.answer(403, json!({"reason":"expired","expired_at":"2026-10-01T00:00:00Z"}));
    let e = draft_refused(&r, StatusCode::FORBIDDEN).await;
    assert_eq!(
        e["error"]["details"],
        json!({"reason":"plan_expired","expired_at":"2026-10-01T00:00:00Z"})
    );
    r.gw.answer(403, json!({"reason":"no_gateway"}));
    let e = draft_refused(&r, StatusCode::FORBIDDEN).await;
    assert_eq!(e["error"]["details"], json!({"reason":"plan_no_ai"}));
    assert_eq!(r.rows().await, 0);
}

/// A key the gateway will not honour, a gateway that is failing, a gateway that is busy: one 502,
/// and nothing kept, because nothing was counted or billed.
/// Mutation (MG10): any non-2xx -> `Upstream { usage: None }` in `map_response` -> rows stay.
#[sqlx::test]
async fn a_key_the_gateway_refuses_is_a_502_and_costs_nothing(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    for (status, body) in [
        (401, json!({"reason":"key_invalid"})),
        (403, json!({"reason":"key_revoked"})),
        (429, json!({"reason":"rate_limited","retry_after_seconds":3})),
        (502, json!({"reason":"upstream_refused"})),
        (500, json!({"unexpected": true})),
    ] {
        r.gw.answer(status, body.clone());
        let e = draft_refused(&r, StatusCode::BAD_GATEWAY).await;
        assert_eq!(e["error"]["details"]["reason"], "ai_provider", "{status} {body}");
        assert_eq!(r.rows().await, 0, "{status} {body}");
    }
}

/// The gateway counted the action and its provider billed it, and the answer is not a draft: kept
/// here too, under the outcome and with the tokens the gateway reported.
/// MUST-RUN mutation (MG1): a `Ok(CompleteResponse::ProviderError { .. }) => Err(AiError::Refused
/// { message: String::new() }),` arm before the real one in `map_response` -> the caller still
/// gets 502 but the row is released and `rows() == 1` fails. Only `settle_failure`'s keep arms
/// leave a row, and they run only for a non-`Refused` error.
#[sqlx::test]
async fn a_provider_error_behind_the_gateway_is_kept_and_counted(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    r.gw.answer(
        200,
        json!({"outcome":"provider_error","usage":{"input_tokens":1200,"output_tokens":4},
               "message":"stop_reason refusal"}),
    );
    let e = draft_refused(&r, StatusCode::BAD_GATEWAY).await;
    assert_eq!(e["error"]["details"]["reason"], "ai_provider");
    assert_eq!(r.rows().await, 1);
    let (outcome, input): (String, i32) =
        sqlx::query_as("select outcome, input_tokens from ai_usage")
            .fetch_one(r.pool())
            .await
            .unwrap();
    assert_eq!(outcome, "provider_error");
    assert_eq!(input, 1200);
}

/// The gateway's model took too long, and the gateway said so: kept, cost unknown.
/// Mutation (MG11): `CompleteResponse::Timeout` -> `Refused` in `map_response` -> rows == 0.
#[sqlx::test]
async fn a_timeout_behind_the_gateway_is_kept(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    r.gw.answer(200, json!({"outcome":"timeout"}));
    draft_refused(&r, StatusCode::BAD_GATEWAY).await;
    let outcome: String = sqlx::query_scalar("select outcome from ai_usage")
        .fetch_one(r.pool())
        .await
        .unwrap();
    assert_eq!(outcome, "timeout");
}

/// No gateway at the address: never connected, so never counted and never billed.
#[sqlx::test]
async fn an_unreachable_gateway_costs_nothing(pool: PgPool) {
    let signer = TestSigner::new();
    let key = signer.sign(&signer.claims(Plan::Teams));
    let base = common::gateway::closed_base().await;
    let app = App::with_config(pool, gateway_config(&signer, &key, &base));
    let s = bootstrap(&app).await;
    let e = app
        .post(&format!("/inventories/{}/ai/draft", s.inventory_id), &s.token, draft_body())
        .await
        .expect(StatusCode::BAD_GATEWAY)
        .json();
    assert_eq!(e["error"]["details"]["reason"], "ai_provider");
    let rows: i64 = sqlx::query_scalar("select count(*) from ai_usage")
        .fetch_one(&app.state.pool)
        .await
        .unwrap();
    assert_eq!(rows, 0);
}

/// A redirect is never followed: not with the photograph, not with the key.
/// MUST-RUN mutation (MG6): `.redirect(reqwest::redirect::Policy::limited(10))` in `Gateway::new`
/// -> reqwest re-posts the 307 to the second gateway, which answers a draft: the status is 200 and
/// `second.completes()` is not empty. The client builder is the only place redirects are decided.
#[sqlx::test]
async fn the_gateway_is_never_followed_through_a_redirect(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    let second = FakeGateway::start().await;
    r.gw.redirect_to(&format!("{}/v1/complete", second.base));
    let e = draft_refused(&r, StatusCode::BAD_GATEWAY).await;
    assert_eq!(e["error"]["details"]["reason"], "ai_provider");
    assert!(second.completes().is_empty(), "the second address saw nothing");
    assert_eq!(r.rows().await, 0);
}

/// Ask fails through the same function as draft: the plan's refusal, and the call metered as an
/// ask.
/// Mutation (MG23): ask's Err arm -> `return Err(AppError::AiUpstream);` -> 502.
#[sqlx::test]
async fn an_ask_answers_the_gateways_refusal_as_the_plans(pool: PgPool) {
    let r = rig(pool, Plan::Teams).await;
    r.gw.answer(403, json!({"reason":"allowance_used","resets_at":"2026-11-14T00:00:00Z"}));
    let e = r
        .app
        .post(
            &format!("/inventories/{}/ai/ask", r.s.inventory_id),
            &r.s.token,
            json!({ "question": "where is the drill?" }),
        )
        .await
        .expect(StatusCode::FORBIDDEN)
        .json();
    assert_eq!(e["error"]["details"]["reason"], "plan_allowance_used");
    let seen = r.gw.completes();
    assert_eq!(seen.last().unwrap().1["kind"], "ask");
    assert!(seen.last().unwrap().1["photo"].is_null());
    assert_eq!(r.rows().await, 0);
}
```

- [ ] **Step 2: Run them — they pass on the code of Tasks 5–7**

```bash
git add api/tests/ai_gateway.rs && git commit -m "test(api): what the caller is told and what the ledger keeps, through the gateway" && git push
w0-build feat/gateway-client 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_gateway; echo "EXIT=$?"'
```

Expected `EXIT=0` (14 passed). These tests are written after the code because they prove three tasks' code together over a socket; their failing state is the mutation each one names, and Task 11 runs MG1, MG2 and MG6 to show it. **If any of them fails here, stop**: the failure is a bug in Tasks 5–7, fixed there, not in the test.

- [ ] **Step 3: Mutations** — MG1, MG2, MG6 MUST-RUN (Task 11); MG7–MG11, MG23 as named (not run).

---

## Task 9: The gateway's count on `/me/ai` and `/me/plan`, and `ai.gateway` for real

**Files:**
- Create: `api/tests/ai_gateway_allowance.rs`
- Modify: `api/src/ai/gateway.rs`, `api/src/ai/handlers.rs`, `api/src/plan/handlers.rs`, `api/src/auth/server_info.rs`
- Branch: `feat/gateway-client` (continues)

**Interfaces:**

```rust
// api/src/ai/gateway.rs
pub const ALLOWANCE_TTL: Duration;           // 60 s
pub const ALLOWANCE_TIMEOUT: Duration;       // 3 s
pub const ALLOWANCE_CACHE_CAP: usize;        // 10 000
impl Gateway { pub async fn remote(&self, user_id: Uuid) -> Option<AllowanceResponse>;
               async fn fetch(&self, spender: &str) -> anyhow::Result<AllowanceResponse> }
pub fn allowance_dto(r: &AllowanceResponse) -> AllowanceDto
pub fn seat_dto(r: &AllowanceResponse) -> Option<AiSeatDto>
pub fn overlay_plan(ai: &mut PlanAiDto, seats: Option<&mut SeatsDto>, r: &AllowanceResponse)
```

- [ ] **Step 1: The failing tests**

Create `api/tests/ai_gateway_allowance.rs`:

```rust
//! What `GET /me/ai`, `GET /me/plan` and `GET /server` say on a server whose AI goes through
//! taldro's gateway (plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md, decided
//! question 13): the gateway's count, cached a minute per person, and this server's own whenever
//! the gateway cannot say.

mod common;

use common::gateway::{FakeGateway, allowance_body, closed_base, gateway_config};
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::ai::gateway_wire::spender_id;
use taldro::plan::key::Plan;
use taldro::plan::testing::TestSigner;

/// The gateway says 1741 left; this server's own count of an empty ledger says 2400. Both
/// screens show the gateway's, and it was asked for this person with the plan key.
/// Mutation (MG14): `Some(_) => local,` for the `Some(r) => …` arm in `my_ai` -> 2400.
#[sqlx::test]
async fn me_ai_and_me_plan_show_the_gateways_count(pool: PgPool) {
    let signer = TestSigner::new();
    let claims = signer.claims(Plan::Teams);
    let key = signer.sign(&claims);
    let gw = FakeGateway::start().await;
    let app = App::with_config(pool, gateway_config(&signer, &key, &gw.base));
    let s = bootstrap(&app).await;
    let mine = app.get("/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(mine["allowance"]["remaining"], 1741);
    assert_eq!(mine["allowance"]["granted"], 2400);
    assert_eq!(mine["allowance"]["resets_at"], "2026-11-14T00:00:00Z");
    assert_eq!(mine["taste_remaining"], json!(null));
    let plan = app.get("/me/plan", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(plan["ai"]["remaining"], 1741);
    let asked = gw.allowances();
    let (headers, query) = &asked[0];
    let bearer = format!("Bearer {key}");
    assert_eq!(headers.get("authorization").unwrap().to_str().unwrap(), bearer);
    assert_eq!(query["spender"], spender_id(&claims.sub, s.user_id));
}

/// The gateway cannot be reached: the screens still draw, from this server's own count.
/// Mutation (MG15): `None => return Err(AppError::AiUpstream),` for `None => local,` in `my_ai`
/// -> 502.
#[sqlx::test]
async fn an_unreachable_gateway_falls_back_to_this_servers_count(pool: PgPool) {
    let signer = TestSigner::new();
    let key = signer.sign(&signer.claims(Plan::Teams));
    let base = closed_base().await;
    let app = App::with_config(pool, gateway_config(&signer, &key, &base));
    let s = bootstrap(&app).await;
    let mine = app.get("/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(mine["allowance"]["remaining"], 2400);
    let plan = app.get("/me/plan", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(plan["ai"]["remaining"], 2400);
}

/// Asked once a minute per person, not once a page view.
/// Mutation (MG16): drop the `cache.insert(…)` line in `remote` -> two requests.
#[sqlx::test]
async fn the_gateways_count_is_asked_once_a_minute(pool: PgPool) {
    let signer = TestSigner::new();
    let key = signer.sign(&signer.claims(Plan::Teams));
    let gw = FakeGateway::start().await;
    let app = App::with_config(pool, gateway_config(&signer, &key, &gw.base));
    let s = bootstrap(&app).await;
    app.get("/me/ai", &s.token).await.expect(StatusCode::OK);
    app.get("/me/ai", &s.token).await.expect(StatusCode::OK);
    app.get("/me/plan", &s.token).await.expect(StatusCode::OK);
    assert_eq!(gw.allowances().len(), 1);
}

/// Two people on one Home plan each get their own bucket's number: two questions, two spenders.
/// Mutation (MG17): key the cache by `self.subject` -> one request, and the second person reads
/// the first one's count.
#[sqlx::test]
async fn each_person_gets_their_own_count(pool: PgPool) {
    let signer = TestSigner::new();
    let mut claims = signer.claims(Plan::Home);
    claims.seats = 2;
    let key = signer.sign(&claims);
    let gw = FakeGateway::start().await;
    let app = App::with_config(pool.clone(), gateway_config(&signer, &key, &gw.base));
    let owner = bootstrap(&app).await;
    let other = direct_member(&pool, owner.inventory_id, "other@example.com", "editor").await;
    app.get("/me/ai", &owner.token).await.expect(StatusCode::OK);
    app.get("/me/ai", &other.token).await.expect(StatusCode::OK);
    let asked: Vec<String> = gw.allowances().iter().map(|(_, q)| q["spender"].clone()).collect();
    assert_eq!(
        asked,
        vec![spender_id(&claims.sub, owner.user_id), spender_id(&claims.sub, other.user_id)]
    );
}

/// `ai.gateway` follows the configuration, and a gateway server is not the generic label.
/// Mutation (MG25): `gateway: false` in `server_info` -> the first assertion fails.
#[sqlx::test]
async fn the_server_says_its_ai_goes_through_taldro(pool: PgPool) {
    let signer = TestSigner::new();
    let key = signer.sign(&signer.claims(Plan::Teams));
    let gw = FakeGateway::start().await;
    let app = App::with_config(pool, gateway_config(&signer, &key, &gw.base));
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"]["gateway"], true);
    assert_eq!(info["ai"]["generic"], false);
    assert_eq!(info["ai"]["drafts"], true);
    assert_eq!(info["plans"]["mode"], "instance");
}
```

`direct_member` is the existing helper in `api/tests/common/mod.rs` (the placement plan's tests use it); if its signature differs, adapt the call, not the helper.

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/tests/ai_gateway_allowance.rs && git commit -m "test(api): the gateway's count on /me/ai and /me/plan -- tests first" && git push
w0-build feat/gateway-client 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_gateway_allowance; echo "EXIT=$?"'
```

Expected: `me_ai_and_me_plan_…` FAILS (`allowance` is `null`: `counted` still reads `access == Taste`), `an_unreachable_…` FAILS the same way, `the_gateways_count_…` and `each_person_…` FAIL (no request made), `the_server_says_…` FAILS (`gateway` is `false`). `EXIT=100`.

- [ ] **Step 3: `remote`, `fetch` and the overlays**

In `api/src/ai/gateway.rs`, the `use` lines gain:

```rust
use std::collections::HashMap;
use std::sync::Mutex;
use std::time::Instant;

use uuid::Uuid;

use crate::ai::gateway_wire::AllowanceResponse;
use crate::plan::dto::{AiSeatDto, AllowanceDto, PlanAiDto, SeatCount, SeatsDto};
```

After `DEADLINE_MARGIN`:

```rust
/// How long the gateway's count is shown before it is asked again -- and how long a failure to
/// ask is remembered, so a gateway that hangs costs one wait a minute and not one per page view.
pub const ALLOWANCE_TTL: Duration = Duration::from_secs(60);
/// Short: this is a GET that draws a counter, and this server's own count is the answer when it
/// fires.
pub const ALLOWANCE_TIMEOUT: Duration = Duration::from_secs(3);
/// Far above any instance's number of people; the ceiling keeps the map bounded.
pub const ALLOWANCE_CACHE_CAP: usize = 10_000;
```

`Gateway` gains a field `cache: Mutex<HashMap<String, (Instant, Option<AllowanceResponse>)>>,` initialised in `new` as `cache: Mutex::new(HashMap::new()),`, and a second `impl Gateway` block after the first:

```rust
impl Gateway {
    /// The gateway's count for `user_id`'s bucket, or `None` when it cannot say -- and then the
    /// caller shows this server's own. Cached per person for [`ALLOWANCE_TTL`], failures included.
    pub async fn remote(&self, user_id: Uuid) -> Option<AllowanceResponse> {
        let spender = wire::spender_id(&self.subject, user_id);
        let hit = self
            .cache
            .lock()
            .expect("the allowance cache")
            .get(&spender)
            .filter(|(at, _)| at.elapsed() < ALLOWANCE_TTL)
            .map(|(_, cached)| cached.clone());
        if let Some(cached) = hit {
            return cached;
        }
        let fetched = self.fetch(&spender).await;
        if let Err(e) = &fetched {
            tracing::warn!(error = %e, "the taldro AI gateway's allowance is unavailable; showing this server's own count");
            metrics::counter!("taldro_ai_gateway_allowance_fallbacks_total").increment(1);
        }
        let value = fetched.ok();
        let mut cache = self.cache.lock().expect("the allowance cache");
        if cache.len() >= ALLOWANCE_CACHE_CAP {
            cache.clear();
        }
        cache.insert(spender, (Instant::now(), value.clone()));
        value
    }

    async fn fetch(&self, spender: &str) -> anyhow::Result<AllowanceResponse> {
        let response = self
            .http
            .get(&self.allowance_url)
            .query(&[("spender", spender)])
            .bearer_auth(&self.key)
            .header(wire::VERSION_HEADER, wire::VERSION)
            .timeout(ALLOWANCE_TIMEOUT)
            .send()
            .await?;
        let status = response.status();
        if !status.is_success() {
            anyhow::bail!("the gateway answered {status}");
        }
        Ok(response.json::<AllowanceResponse>().await?)
    }
}

/// The gateway's count, as `GET /me/ai` reports an allowance.
pub fn allowance_dto(r: &AllowanceResponse) -> AllowanceDto {
    AllowanceDto {
        remaining: r.remaining,
        granted: r.granted,
        rolled_over: r.rolled_over,
        pooled: r.pooled,
        period_start: r.period_start,
        period_end: r.period_end,
        resets_at: r.resets_at,
    }
}

pub fn seat_dto(r: &AllowanceResponse) -> Option<AiSeatDto> {
    r.seat.map(|s| AiSeatDto {
        held: s.held,
        of: s.of,
        used: s.used,
    })
}

/// The gateway's count over what `GET /me/plan` computed here: the period, the numbers, and on a
/// plan whose seats are the people who use AI, how many do.
pub fn overlay_plan(ai: &mut PlanAiDto, seats: Option<&mut SeatsDto>, r: &AllowanceResponse) {
    ai.period_start = r.period_start;
    ai.period_end = r.period_end;
    ai.resets_at = r.resets_at;
    ai.granted = r.granted;
    ai.rolled_over = r.rolled_over;
    ai.remaining = r.remaining;
    let per_person = seats.as_ref().is_some_and(|s| s.counts == SeatCount::AiUsers);
    if let (Some(seats), Some(seat), true) = (seats, r.seat, per_person) {
        seats.used = seat.used;
    }
}
```

The module's `Gateway` doc sentence "Deliberately not `Debug`" stays true: `Mutex<HashMap<…>>` adds no derive.

- [ ] **Step 4: `my_ai` counts through the configuration and prefers the gateway**

In `api/src/ai/handlers.rs`, `use crate::ai::draft::{self, AiDraft};` gains a sibling `use crate::ai::gateway;`. `counted` becomes

```rust
    let counted = state
        .config
        .ai
        .as_ref()
        .filter(|ai| ai.counts_plans());
```

(and its comment gains "; through taldro's gateway the plan key pays and this server counts its mirror"). The `Charge::Plan(plan)` arm's `let (allowance, seat) = …` becomes

```rust
            let (allowance, seat) = if counted.is_some() {
                let local =
                    charge::allowance_view(&mut conn, &state.plans, &plan, user.id, now).await?;
                let sells_ai = local.0.is_some();
                // Through taldro's gateway its count is the authoritative one (plans design, *The
                // taldro AI gateway*); this server's is the mirror shown when it cannot say.
                match (&state.gateway, sells_ai) {
                    (Some(gw), true) => match gw.remote(user.id).await {
                        Some(r) => (Some(gateway::allowance_dto(&r)), gateway::seat_dto(&r)),
                        None => local,
                    },
                    _ => local,
                }
            } else {
                (None, None)
            };
```

- [ ] **Step 5: `get_plan` overlays it, and `ai_counted` counts through the configuration**

In `api/src/plan/handlers.rs`, `ai_counted`'s body becomes

```rust
    state
        .config
        .ai
        .as_ref()
        .is_some_and(|ai| ai.counts_plans())
```

and its doc gains "; through taldro's gateway the plan pays under `all` too". `get_plan`'s body after `let now = …;` becomes

```rust
    let mut view = view::plan_view(&mut conn, &state.plans, user.id, now, ai_counted(&state)).await?;
    drop(conn);
    // The same number `GET /me/ai` shows: the gateway's, when it can say (plan decided question 13).
    if let (Some(gw), Some(ai)) = (&state.gateway, view.ai.as_mut()) {
        let remote = gw.remote(user.id).await;
        if let Some(r) = remote {
            crate::ai::gateway::overlay_plan(ai, view.seats.as_mut(), &r);
        }
    }
    Ok(Json(view))
```

- [ ] **Step 6: `ai.gateway` for real**

In `api/src/auth/server_info.rs`, the G1 comment and `gateway: false,` become

```rust
            gateway: state.gateway.is_some(),
```

The field's doc is unchanged; only the `server_info` line changes.

- [ ] **Step 7: Run them, the allowance screens' existing tests, and see them pass**

```bash
git add api/src/ai/gateway.rs api/src/ai/handlers.rs api/src/plan/handlers.rs api/src/auth/server_info.rs
git commit -m "feat(api): /me/ai and /me/plan show the gateway's count, and ai.gateway follows the configuration" && git push
w0-build feat/gateway-client 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run --test ai_gateway_allowance --test ai_server --test plans --test plan_allowance --test registration_mode; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 8: Mutations** — MG14, MG15, MG16, MG17, MG25 as named (not run).

---

## Task 10: The chart — `config.ai.gateway`, no provider key under `taldro`, the plan key required

**Files:**
- Modify: `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/configmap.yaml`, `deploy/helm/taldro/templates/deployment.yaml`, `scripts/chart-lint.sh`
- Branch: `feat/gateway-client` (continues)

- [ ] **Step 1: The failing check**

In `scripts/chart-lint.sh`, before the final `echo "chart ok …"`:

```bash
# ---- provider taldro (#186; plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md): the
# plan key is the credential, so the render reads it, names the gateway when one is set, carries
# no provider key -- the API refuses to boot with one -- and refuses to render without the key.
helm template taldro "$CHART" --set postgresql.auth.password=devpw --set existingSecret=taldro-secrets \
  --set config.ai.provider=taldro --set config.planKeySecret=true \
  --set config.ai.gateway=https://ai.example > "$tmp/gateway.yaml"
grep -q '^  TALDRO_AI_GATEWAY: "https://ai.example"$' "$tmp/gateway.yaml" \
  || { echo "chart-lint: provider taldro must render TALDRO_AI_GATEWAY" >&2; exit 1; }
grep -q 'key: plan-key' "$tmp/gateway.yaml" \
  || { echo "chart-lint: provider taldro must read the plan key" >&2; exit 1; }
deny gateway 'name: TALDRO_AI_API_KEY' "a provider key under provider taldro (the API refuses to boot with one)"
if err=$(helm template taldro "$CHART" --set postgresql.auth.password=devpw \
  --set config.ai.provider=taldro 2>&1); then
  echo "chart-lint: provider taldro without the plan key must fail the render" >&2
  exit 1
fi
grep -q 'config.ai.provider taldro pays with the plan key' <<<"$err" \
  || { echo "chart-lint: provider taldro failed for the wrong reason: $err" >&2; exit 1; }
```

- [ ] **Step 2: Run it and see it fail**

```bash
git add scripts/chart-lint.sh && git commit -m "test(chart): provider taldro renders the gateway and the plan key, never a provider key" && git push
w0-build feat/gateway-client 'mise run chart:lint; echo "EXIT=$?"'
```

Expected: `chart-lint: provider taldro must render TALDRO_AI_GATEWAY`, `EXIT=1`.

- [ ] **Step 3: The values**

In `deploy/helm/taldro/values.yaml`, under `config.ai`, `# anthropic | openai-compatible` becomes

```yaml
    # anthropic | openai-compatible | taldro. `taldro` is taldro's own AI, paid for by the plan
    # key: it needs planKeySecret, takes no provider key, endpoint or model, and the render
    # carries no TALDRO_AI_API_KEY for it.
```

and after `provider: ""`:

```yaml
    # Where provider `taldro` sends its calls. Empty means the binary's default,
    # https://ai.taldro.com; https only (plain http is accepted only for this machine).
    gateway: ""
```

- [ ] **Step 4: The templates**

In `deploy/helm/taldro/templates/configmap.yaml`, directly after `{{- if .Values.config.ai.provider }}`:

```yaml
  {{- if and (eq .Values.config.ai.provider "taldro") (not (and .Values.config.planKeySecret .Values.existingSecret)) }}
  {{- fail "config.ai.provider taldro pays with the plan key: set config.planKeySecret and existingSecret (key plan-key)" }}
  {{- end }}
```

and after the `TALDRO_AI_MODEL` block:

```yaml
  {{- with .Values.config.ai.gateway }}
  TALDRO_AI_GATEWAY: {{ . | quote }}
  {{- end }}
```

In `deploy/helm/taldro/templates/deployment.yaml`, the `TALDRO_AI_API_KEY` condition becomes

```yaml
            {{- if and .Values.config.ai.provider (ne .Values.config.ai.provider "taldro") .Values.config.ai.apiKeySecret .Values.existingSecret }}
```

- [ ] **Step 5: Run it and see it pass — the goldens unchanged**

```bash
git add deploy/helm/taldro/values.yaml deploy/helm/taldro/templates/configmap.yaml deploy/helm/taldro/templates/deployment.yaml
git commit -m "feat(chart): config.ai.gateway, and provider taldro pays with the plan key" && git push
w0-build feat/gateway-client 'mise run chart:lint; echo "EXIT=$?"'
```

Expected `EXIT=0` and `chart ok (…)`: every committed golden (`deploy/helm/goldens/*.yaml`) still matches, because nothing renders unless `provider` is `taldro` or `gateway` is set.

- [ ] **Step 6: Mutation** — MG26: drop `(ne .Values.config.ai.provider "taldro")` from the deployment condition → `chart-lint: the gateway render must not contain: a provider key under provider taldro`. Not run.

---

## Task 11: PR G2 — six must-run mutations, the whole gate, the merge, the adversary hand-off

**Files:**
- Create: `scripts/mut-gateway-api.sh`

- [ ] **Step 1: Format first, so the batch's anchors are the text that merges**

```bash
w0-fmt feat/gateway-client api/src/config.rs api/src/ai/gateway.rs api/src/ai/provider.rs api/src/ai/ledger.rs api/src/ai/handlers.rs api/src/ai/ask.rs api/src/ai/find.rs api/src/lib.rs api/src/plan/handlers.rs api/src/auth/server_info.rs api/tests/common/gateway.rs api/tests/ai_gateway.rs api/tests/ai_gateway_allowance.rs | git apply
git diff --stat
```

If the stat is non-empty: `git add` exactly the paths it names, `git commit -m "style(api): format"`, `git push`. If formatting rewrapped a line the script below anchors on, the script's anchor is updated to the formatted text before it is committed.

- [ ] **Step 2: The batch script**

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR G2 -- the taldro AI gateway client (issue #186, plan
# docs/superpowers/plans/2026-09-28-ai-gateway-client.md, task 11).
#
#   w0-build feat/gateway-client 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway; bash scripts/mut-gateway-api.sh; echo "EXIT=$?"'
#
# Edits in place and restores from a copy, so a failed run leaves the tree as it found it.
set -uo pipefail
cd "$(dirname "$0")/.."

GW=api/src/ai/gateway.rs
LEDGER=api/src/ai/ledger.rs
CONFIG=api/src/config.rs
BAK=$(mktemp -d)
restore() { cp "$BAK/gw" "$GW"; cp "$BAK/ledger" "$LEDGER"; cp "$BAK/config" "$CONFIG"; }
trap 'restore; rm -rf "$BAK"' EXIT
cp "$GW" "$BAK/gw"; cp "$LEDGER" "$BAK/ledger"; cp "$CONFIG" "$BAK/config"
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

# $1: --lib or --test <name>; $2: the test's name filter.
run_api() {
  if (cd api && cargo nextest run $1 -E "test($2)" >/dev/null 2>&1); then
    echo "GREEN (BAD)"; fail=1
  else
    echo "RED (good)"
  fi
}

# MG1 -- a provider error behind the gateway is kept. Breaks
# a_provider_error_behind_the_gateway_is_kept_and_counted (rows == 1).
echo -n "MG1 a billed provider error is released: "
if swap "$GW" '            Ok(CompleteResponse::ProviderError { usage, message }) => Err(AiError::Upstream {' '            Ok(CompleteResponse::ProviderError { .. }) => Err(AiError::Refused { message: String::new() }),
            Ok(CompleteResponse::ProviderError { usage, message }) => Err(AiError::Upstream {'; then
  run_api "--test ai_gateway" a_provider_error_behind_the_gateway_is_kept_and_counted
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
restore

# MG2 -- a refusal of the plan's is released. Breaks
# a_spent_allowance_at_the_gateway_is_a_403_and_costs_nothing (rows == 0).
echo -n "MG2 a declined action is kept: "
if swap "$LEDGER" '        AiError::Refused { .. } | AiError::Declined(_) => release(pool, id).await,' '        AiError::Refused { .. } => release(pool, id).await,
        AiError::Declined(_) => keep_unknown(pool, id, Outcome::Unparsed).await,'; then
  run_api "--test ai_gateway" a_spent_allowance_at_the_gateway_is_a_403_and_costs_nothing
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
restore

# MG3 -- no plain http off this machine. Breaks
# a_gateway_over_plain_http_is_refused_unless_it_is_this_machine.
echo -n "MG3 plain http to anywhere: "
if swap "$CONFIG" '        "http" if loopback => Ok(trimmed),' '        "http" if loopback || true => Ok(trimmed),'; then
  run_api --lib a_gateway_over_plain_http_is_refused_unless_it_is_this_machine
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
restore

# MG4 -- the spender is a hash. Breaks
# a_draft_goes_to_the_gateway_with_the_plan_key_and_its_meter.
echo -n "MG4 the account id on the wire: "
if swap "$GW" '            spender: wire::spender_id(&self.subject, meter.spender),' '            spender: meter.spender.to_string(),'; then
  run_api "--test ai_gateway" a_draft_goes_to_the_gateway_with_the_plan_key_and_its_meter
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
restore

# MG5 -- gateway AI is attributed to the plan. Breaks
# a_draft_through_the_gateway_is_charged_to_the_instance_plan.
echo -n "MG5 the gateway uncounted: "
if swap "$CONFIG" '        self.access == AiAccess::Taste || self.provider == AiProviderKind::Taldro' '        self.access == AiAccess::Taste'; then
  run_api "--test ai_gateway" a_draft_through_the_gateway_is_charged_to_the_instance_plan
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
restore

# MG6 -- redirects are never followed. Breaks
# the_gateway_is_never_followed_through_a_redirect.
echo -n "MG6 a redirect followed: "
if swap "$GW" '            .redirect(reqwest::redirect::Policy::none())' '            .redirect(reqwest::redirect::Policy::limited(10))'; then
  run_api "--test ai_gateway" the_gateway_is_never_followed_through_a_redirect
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
restore

exit $fail
```

- [ ] **Step 3: Run the batch**

```bash
chmod +x scripts/mut-gateway-api.sh
git add scripts/mut-gateway-api.sh && git commit -m "test(api): the gateway client's must-run mutations" && git push
w0-build feat/gateway-client 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway; bash scripts/mut-gateway-api.sh; echo "EXIT=$?"'
```

Expected: six lines ending `RED (good)` and `EXIT=0`. A `GREEN (BAD)` is a test that does not guard its rule: fix the test in its task, never the script.

- [ ] **Step 4: The whole API and chart gate**

```bash
w0-build feat/gateway-client 'mise run api:lint && mise run api:openapi:check && cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo sqlx prepare --check -- --all-targets && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_gateway cargo nextest run && cd .. && mise run ui:client:check && mise run app:client:check && mise run chart:lint; echo "EXIT=$?"'
```

Expected `EXIT=0`. `api:openapi:check` passes unchanged: G2 changes no DTO, route or description (the `access` wording and `ai.gateway` landed in G1). `sqlx prepare --check` passes unchanged: no new `query!`.

- [ ] **Step 5: Open the PR**

```bash
gh pr create --base main --head feat/gateway-client \
  --title "feat(api): TALDRO_AI_PROVIDER=taldro — AI through taldro's gateway, paid by the plan key" \
  --body "Issue #186, plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md PR G2. The taldro provider and TALDRO_AI_GATEWAY with their boot refusals; the gateway client (wire v1, no redirects, the key only as bearer); AiError::Declined released and answered as the plan's refusal through one ledger::fail; the ledger when the gateway pays (attributed, no local seat or allowance check, no taste); /me/ai and /me/plan prefer the gateway's count with a 60 s per-person cache and fall back; ai.gateway real; chart config.ai.gateway. Undocumented to customers until the gateway service (plan 11b) answers. Must-run: MG1 MG2 MG3 MG4 MG5 MG6 RED. Not run: MG7–MG21, MG23–MG26; MG22 structural. An adversary pass is required before the release that carries this (plan Task 16).

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
```

- [ ] **Step 6: Watch, check the scope, merge**

```bash
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `api/src/config.rs`, `api/src/ai/gateway.rs`, `api/src/ai/mod.rs`, `api/src/ai/provider.rs`, `api/src/ai/ledger.rs`, `api/src/ai/handlers.rs`, `api/src/ai/ask.rs`, `api/src/ai/find.rs`, `api/src/ai/draft.rs`, `api/src/ai/anthropic.rs`, `api/src/ai/openai.rs`, `api/src/lib.rs`, `api/src/plan/handlers.rs`, `api/src/auth/server_info.rs`, `api/tests/common/gateway.rs`, `api/tests/common/mod.rs`, `api/tests/ai_gateway.rs`, `api/tests/ai_gateway_allowance.rs`, `api/tests/fake_provider.rs`, `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/configmap.yaml`, `deploy/helm/taldro/templates/deployment.yaml`, `scripts/chart-lint.sh`, `scripts/mut-gateway-api.sh`. **Nothing under `docs/`, `selfhost/`, `api/.sqlx/`, `api/migrations/`, `ui/` or `app/`.**

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/gateway-client && git branch -D feat/gateway-client
```

- [ ] **Step 7: Staging, after the deploy**

```bash
curl -s https://staging.api.taldro.com/api/v1/server
```

Expected: the version is the merged sha's build and `"ai":{…,"gateway":false}` — staging is account mode with provider `anthropic`, and nothing about its AI changed. The final message names the merged sha and this line.

---

## Task 12: Web — THE wording table's gateway sentence, and the card reads `ai.gateway`

**Files:**
- Modify: `ui/web/src/ai/copy.ts`, `ui/web/src/ai/copy.test.ts`, `ui/web/src/ai/AiSettings.tsx`, `ui/web/src/ai/AiSettings.test.tsx`
- Branch: `feat/ui-gateway-privacy` (from `origin/main` with G1 merged)

**Interfaces:**

```ts
// ui/web/src/ai/copy.ts
export const PRIVACY_GATEWAY: string
export function privacyCopy(generic: boolean, gateway?: boolean): string
```

- [ ] **Step 1: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/ui-gateway -b feat/ui-gateway-privacy origin/main
cd .claude/worktrees/ui-gateway && git push -u origin feat/ui-gateway-privacy
```

- [ ] **Step 2: The failing tests**

In `ui/web/src/ai/copy.test.ts`, inside `describe('privacyCopy', …)`, after the existing `it`:

```ts
  /**
   * Through taldro's gateway the photograph passes through taldro before it reaches the model,
   * and the paragraph says so whatever `generic` says. This sentence is THE wording table's;
   * Android copies it verbatim.
   * Mutation (MW1, MUST-RUN): `if (gateway && false) return PRIVACY_GATEWAY` -> the first
   * assertion reads the Anthropic sentence. Nothing else returns the gateway sentence.
   */
  it('says when photos pass through taldro', () => {
    expect(privacyCopy(false, true)).toBe(
      "Photos and questions are sent to taldro's AI service, which passes them to Anthropic, to draft items and answer questions. Nothing is stored there; taldro counts the actions against your plan. Provider: taldro AI (Anthropic).",
    )
    expect(privacyCopy(true, true)).toBe(PRIVACY_GATEWAY)
    expect(privacyCopy(false)).toMatch(/Provider: Anthropic\.$/)
  })
```

and its import line gains `PRIVACY_GATEWAY`.

In `ui/web/src/ai/AiSettings.test.tsx`, after `it('names the provider, and labels a generic one', …)`:

```ts
  /**
   * The card reads `ai.gateway` from the server and names taldro's AI service.
   * Mutation (MW2): `privacyCopy(ai.generic)` in AiSettings -> "Provider: Anthropic." instead.
   */
  it('names taldro AI on a server whose AI goes through the gateway', async () => {
    withAi({ gateway: true })
    await renderWithRouter(<AiSettings />)
    expect(await screen.findByText(/Provider: taldro AI \(Anthropic\)\./)).toBeInTheDocument()
    expect(screen.queryByText('generic model')).not.toBeInTheDocument()
  })
```

- [ ] **Step 3: Run them and see them fail**

```bash
git add ui/web/src/ai/copy.test.ts ui/web/src/ai/AiSettings.test.tsx && git commit -m "test(ui): the privacy paragraph names taldro's AI service -- tests first" && git push
w0-build feat/ui-gateway-privacy 'cd ui/web && npm ci && npm run test -- src/ai/copy.test.ts src/ai/AiSettings.test.tsx; echo "EXIT=$?"'
```

Expected: `copy.test.ts` fails to import `PRIVACY_GATEWAY`; `names taldro AI …` fails (no such text). `EXIT=1`.

- [ ] **Step 4: The sentence and the switch**

In `ui/web/src/ai/copy.ts`, replace `privacyCopy` and its doc comment with:

```ts
/**
 * THE wording table's gateway sentence (plan 2026-09-28-ai-gateway-client, decided question 14):
 * on a server whose AI goes through taldro's AI service, photographs pass through taldro on their
 * way to Anthropic, and taldro counts the actions against the plan. Android's
 * `AiCopy.PRIVACY_GATEWAY` copies it verbatim.
 */
export const PRIVACY_GATEWAY =
  "Photos and questions are sent to taldro's AI service, which passes them to Anthropic, to " +
  'draft items and answer questions. Nothing is stored there; taldro counts the actions against ' +
  'your plan. Provider: taldro AI (Anthropic).'

/**
 * The paragraph beside the switch, with the substitutions the design allows: an operator who
 * pointed this server at their own endpoint is not sending photographs to Anthropic, and a server
 * whose AI goes through taldro's gateway sends them through taldro first. The screen must not say
 * otherwise in either case.
 */
export function privacyCopy(generic: boolean, gateway = false): string {
  if (gateway) return PRIVACY_GATEWAY
  const provider = generic ? 'your own endpoint' : 'Anthropic'
  return (
    'Photos and questions are sent to the configured AI provider to draft items and answer ' +
    `questions. Nothing is stored there. Provider: ${provider}.`
  )
}
```

In `ui/web/src/ai/AiSettings.tsx`, `{privacyCopy(ai.generic)}` becomes `{privacyCopy(ai.generic, ai.gateway ?? false)}`.

- [ ] **Step 5: Run them and see them pass**

```bash
git add ui/web/src/ai/copy.ts ui/web/src/ai/AiSettings.tsx && git commit -m "feat(ui): the privacy paragraph names taldro's AI service on a gateway server" && git push
w0-build feat/ui-gateway-privacy 'cd ui/web && npm ci && npm run test -- src/ai/copy.test.ts src/ai/AiSettings.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 6: Mutations** — MW1 MUST-RUN (Task 13); MW2 as named (not run).

---

## Task 13: PR G3 — the batch, the whole gate, the merge

**Files:**
- Create: `scripts/mut-ui-gateway.sh`

- [ ] **Step 1: The batch script**

```bash
#!/usr/bin/env bash
# Batched must-run mutation for PR G3 -- the gateway privacy sentence on the web (issue #186, plan
# docs/superpowers/plans/2026-09-28-ai-gateway-client.md, task 13).
#
#   w0-build feat/ui-gateway-privacy 'bash scripts/mut-ui-gateway.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

COPY=ui/web/src/ai/copy.ts
BAK=$(mktemp -d)
trap 'cp "$BAK/copy" "$COPY"; rm -rf "$BAK"' EXIT
cp "$COPY" "$BAK/copy"
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

(cd ui/web && npm ci >/dev/null 2>&1)

# MW1 -- the paragraph names taldro's AI service. Breaks copy.test.ts 'says when photos pass
# through taldro'.
echo -n "MW1 the gateway sentence never chosen: "
if swap "$COPY" '  if (gateway) return PRIVACY_GATEWAY' '  if (gateway && false) return PRIVACY_GATEWAY'; then
  if (cd ui/web && npx vitest run src/ai/copy.test.ts -t 'says when photos pass through taldro' >/dev/null 2>&1); then
    echo "GREEN (BAD)"; fail=1
  else
    echo "RED (good)"
  fi
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
cp "$BAK/copy" "$COPY"

exit $fail
```

- [ ] **Step 2: Run the batch**

```bash
chmod +x scripts/mut-ui-gateway.sh
git add scripts/mut-ui-gateway.sh && git commit -m "test(ui): the gateway privacy sentence's must-run mutation" && git push
w0-build feat/ui-gateway-privacy 'bash scripts/mut-ui-gateway.sh; echo "EXIT=$?"'
```

Expected `MW1 the gateway sentence never chosen: RED (good)` and `EXIT=0`.

- [ ] **Step 3: Format, then the whole web gate**

```bash
w0-fmt feat/ui-gateway-privacy ui/web/src/ai/copy.ts ui/web/src/ai/copy.test.ts ui/web/src/ai/AiSettings.tsx ui/web/src/ai/AiSettings.test.tsx | git apply
git diff --stat
```

If non-empty: `git add` the named paths, `git commit -m "style(ui): prettier"`, `git push`. Then:

```bash
w0-build feat/ui-gateway-privacy 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/ui-gateway-privacy \
  --title "feat(ui): the privacy paragraph names taldro's AI service on a gateway server" \
  --body "Issue #186, plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md PR G3. PRIVACY_GATEWAY is THE wording table's sentence; AiSettings reads ai.gateway. Must-run: MW1 RED. Not run: MW2. No captures (a sentence on an existing surface, plan decided question 15).

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `ui/web/src/ai/copy.ts`, `ui/web/src/ai/copy.test.ts`, `ui/web/src/ai/AiSettings.tsx`, `ui/web/src/ai/AiSettings.test.tsx`, `scripts/mut-ui-gateway.sh`.

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/ui-gateway && git branch -D feat/ui-gateway-privacy
```

---

## Task 14: Android — the web's sentence, `AiCapability.gateway`, Settings reads it

**Files:**
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt`
- Branch: `feat/app-gateway-privacy` (from `origin/main` with G1 merged)

**Interfaces:**

```kotlin
// AiCapability.kt
data class AiCapability(…, val find: Boolean = false, val gateway: Boolean = false)
// AiCopy.kt
const val PRIVACY_GATEWAY: String
fun privacy(generic: Boolean, gateway: Boolean = false): String
// SettingsViewModel.kt — SettingsUiState
val aiGateway: Boolean = false
val aiPrivacy: String get() = AiCopy.privacy(aiGeneric, aiGateway)
// FakeTaldroServer.kt
fun setServer(…, gateway: Boolean = serverGateway)
```

- [ ] **Step 1: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/app-gateway -b feat/app-gateway-privacy origin/main
cd .claude/worktrees/app-gateway && git push -u origin feat/app-gateway-privacy
```

- [ ] **Step 2: The fake server says `ai.gateway`**

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt`: after `private var serverGeneric = false` add `private var serverGateway = false`; `setServer` gains a last parameter `gateway: Boolean = serverGateway,` and the body `serverGateway = gateway`; `serverJson()`'s `putJsonObject("ai") { … }` gains, after `put("generic", serverGeneric)`:

```kotlin
                // `ai.gateway` (#186): optional in the document, so the generated `AiInfo` reads a
                // missing field as null; the fake says it so a test can turn it on.
                put("gateway", serverGateway)
```

- [ ] **Step 3: The failing tests**

In `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`, after `the_privacy_paragraph_names_the_provider_it_actually_is`:

```kotlin
    /**
     * Through taldro's gateway the paragraph is the web's gateway sentence (`PRIVACY_GATEWAY` in
     * ui/web/src/ai/copy.ts, THE wording table), character for character, whatever `generic` says.
     * Mutation (MA2): change one word of `AiCopy.PRIVACY_GATEWAY` -> the first assertion fails.
     */
    @Test
    fun through_the_gateway_the_paragraph_names_taldro_ai() {
        assertEquals(
            "Photos and questions are sent to taldro's AI service, which passes them to Anthropic, to draft " +
                "items and answer questions. Nothing is stored there; taldro counts the actions against your " +
                "plan. Provider: taldro AI (Anthropic).",
            AiCopy.privacy(generic = false, gateway = true),
        )
        assertEquals(AiCopy.PRIVACY_GATEWAY, AiCopy.privacy(generic = true, gateway = true))
    }
```

In `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt`, the private helper `settings(g, drafts, generic)` gains a parameter `gateway: Boolean = false,` and passes it: `g.server.setServer(drafts = drafts, generic = generic, gateway = gateway)`. After `a_server_with_ai_shows_the_switch_the_counter_and_the_paragraph`:

```kotlin
    /**
     * A server whose AI goes through taldro's gateway says so in the paragraph.
     * Mutation (MA1, MUST-RUN): `val aiPrivacy: String get() = AiCopy.privacy(aiGeneric)` -> the paragraph is
     * the Anthropic one and `endsWith` fails. Nothing else composes the Settings paragraph.
     */
    @Test
    fun a_server_behind_the_gateway_names_taldro_ai() =
        runTest {
            val sh = TestGraph(scheduler = testScheduler)
            sh.server.respond("GET", "/me/ai", 200, myAi(null))
            val vm = settings(sh, drafts = true, gateway = true)
            val state = vm.state.value
            assertTrue(state.aiGateway)
            assertTrue(state.aiPrivacy.endsWith("Provider: taldro AI (Anthropic)."), state.aiPrivacy)
            sh.close()
        }
```

- [ ] **Step 4: Run them and see them fail**

```bash
git add app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt
git commit -m "test(app): the privacy paragraph names taldro's AI service -- tests first" && git push
w0-build feat/app-gateway-privacy 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "*AiCopyTest*" --tests "*SettingsAiTest*"; echo "EXIT=$?"'
```

Expected: compile error — `No parameter with name 'gateway'`, `Unresolved reference: PRIVACY_GATEWAY`, `Unresolved reference: aiGateway`. `EXIT=1`.

- [ ] **Step 5: The capability**

In `AiCapability.kt`, after `val find: Boolean = false,`:

```kotlin
    /**
     * `ai.gateway` (#186): this server's AI goes through taldro's own AI service, paid for by its plan key, so
     * photographs pass through taldro on their way to the model. The privacy paragraph names it. False wherever
     * the field is missing -- [NONE] and an older server.
     */
    val gateway: Boolean = false,
```

`NONE` is unchanged (the default covers it). `toCapability()` becomes

```kotlin
fun AiInfo.toCapability(): AiCapability =
    AiCapability(
        drafts = drafts,
        ask = ask,
        generic = generic,
        smartSearch = smartSearch,
        find = find,
        gateway = gateway ?: false,
    )
```

- [ ] **Step 6: The sentence, mapped onto the web's**

In `AiCopy.kt`, replace `fun privacy(generic: Boolean): String = …` with:

```kotlin
    /**
     * The web's `PRIVACY_GATEWAY` (ui/web/src/ai/copy.ts), verbatim: that file is the wording table, and this
     * app writes no words of its own for it (plan 2026-09-28-ai-gateway-client, decided question 14).
     */
    const val PRIVACY_GATEWAY: String =
        "Photos and questions are sent to taldro's AI service, which passes them to Anthropic, to draft " +
            "items and answer questions. Nothing is stored there; taldro counts the actions against your " +
            "plan. Provider: taldro AI (Anthropic)."

    fun privacy(
        generic: Boolean,
        gateway: Boolean = false,
    ): String =
        if (gateway) {
            PRIVACY_GATEWAY
        } else {
            "Photos and questions are sent to the configured AI provider to draft items and answer questions. " +
                "Nothing is stored there. Provider: ${if (generic) "your own endpoint" else "Anthropic"}."
        }
```

- [ ] **Step 7: Settings reads it**

In `SettingsViewModel.kt`, `SettingsUiState` gains `val aiGateway: Boolean = false,` after `val aiGeneric: Boolean = false,`; `val aiPrivacy: String get() = AiCopy.privacy(aiGeneric)` becomes `val aiPrivacy: String get() = AiCopy.privacy(aiGeneric, aiGateway)`; and the collector's `it.copy(…)` gains `aiGateway = capability.gateway,` after `aiGeneric = capability.generic,`.

- [ ] **Step 8: Run them and see them pass**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt
git commit -m "feat(app): the privacy paragraph names taldro's AI service on a gateway server" && git push
w0-build feat/app-gateway-privacy 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "*AiCopyTest*" --tests "*SettingsAiTest*" --tests "*AiCapability*"; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 9: Mutations** — MA1 MUST-RUN (Task 15); MA2 as named (not run).

---

## Task 15: PR G4 — the batch, the one emulator run, the whole gate, the merge

**Files:**
- Create: `scripts/mut-app-gateway.sh`

- [ ] **Step 1: The batch script**

```bash
#!/usr/bin/env bash
# Batched must-run mutation for PR G4 -- the gateway privacy sentence on Android (issue #186, plan
# docs/superpowers/plans/2026-09-28-ai-gateway-client.md, task 15).
#
#   w0-build feat/app-gateway-privacy 'bash scripts/mut-app-gateway.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

VM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt
BAK=$(mktemp -d)
trap 'cp "$BAK/vm" "$VM"; rm -rf "$BAK"' EXIT
cp "$VM" "$BAK/vm"
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

# MA1 -- Settings names taldro's AI service. Breaks
# SettingsAiTest.a_server_behind_the_gateway_names_taldro_ai.
echo -n "MA1 the paragraph ignores the gateway: "
if swap "$VM" 'val aiPrivacy: String get() = AiCopy.privacy(aiGeneric, aiGateway)' 'val aiPrivacy: String get() = AiCopy.privacy(aiGeneric)'; then
  if (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "*SettingsAiTest.a_server_behind_the_gateway_names_taldro_ai" >/dev/null 2>&1); then
    echo "GREEN (BAD)"; fail=1
  else
    echo "RED (good)"
  fi
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
cp "$BAK/vm" "$VM"

exit $fail
```

- [ ] **Step 2: Run the batch**

```bash
chmod +x scripts/mut-app-gateway.sh
git add scripts/mut-app-gateway.sh && git commit -m "test(app): the gateway privacy sentence's must-run mutation" && git push
w0-build feat/app-gateway-privacy 'bash scripts/mut-app-gateway.sh; echo "EXIT=$?"'
```

Expected `MA1 the paragraph ignores the gateway: RED (good)` and `EXIT=0`.

- [ ] **Step 3: Format, then the whole Android gate**

```bash
w0-fmt feat/app-gateway-privacy app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt | git apply
git diff --stat
```

If non-empty: `git add` the named paths, `git commit -m "style(app): ktlint format"`, `git push`. Then:

```bash
w0-build feat/app-gateway-privacy 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: The one emulator run** — flow 24 opens Settings, where the paragraph is; it proves the app still reads the server document with the new optional field and draws Settings.

```bash
w0-build feat/app-gateway-privacy 'app/e2e/run.sh --flows 24; echo "EXIT=$?"'
```

Expected `EXIT=0`. If `.env.e2e` on the build host carries no credentials for flow 24, the runner says so in one line and skips it — then the PR body says "24 not run", and the coordinator decides.

- [ ] **Step 5: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/app-gateway-privacy \
  --title "feat(app): the privacy paragraph names taldro's AI service on a gateway server" \
  --body "Issue #186, plan docs/superpowers/plans/2026-09-28-ai-gateway-client.md PR G4. AiCapability.gateway, AiCopy.PRIVACY_GATEWAY copied verbatim from the web's table, Settings reads it. Must-run: MA1 RED. Not run: MA2. Emulator: flow 24.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/{AiCapability.kt,AiCopy.kt}`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt`, `scripts/mut-app-gateway.sh`. **Nothing under `api/generated/`.**

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/app-gateway && git branch -D feat/app-gateway-privacy
```

---

## Task 16: After all four — the whole gate on `main`, the adversary scope, the issue, the checklist

**Files:** none. The coordinator's session; no PR.

- [ ] **Step 1: The whole gate on `main`**

```bash
cd ~/Sync/code/taldro && git fetch origin main
w0-build origin/main 'mise run check; echo "EXIT=$?"'
```

Expected `EXIT=0` on the sha that carries G1–G4.

- [ ] **Step 2: Staging**

```bash
curl -s https://staging.api.taldro.com/api/v1/server
```

Expected: `"gateway":false` and every other `ai` flag as before. Staging is account mode with provider `anthropic`; this plan changes nothing it serves.

- [ ] **Step 3: Dispatch the adversary (before the release that carries G2)** with this scope:

  > Falsify PR G2 of docs/superpowers/plans/2026-09-28-ai-gateway-client.md on `main`. Money and a credential. (1) **The key:** find any path by which `TALDRO_PLAN_KEY` reaches a log line, an error body, a `Debug` output, a metric label, a URL, or a host other than `TALDRO_AI_GATEWAY` — a redirect, a same-origin 3xx, a reqwest error's Display, `ConfigError`'s message, `InstanceKey`'s Debug, the allowance GET. (2) **The ledger:** find a gateway response that makes this server release a row the gateway counted (a 2xx) or keep a row it did not (a non-2xx) — bodies that are cut off, huge, of the wrong content type, a 2xx carrying a `reason`, a 204. (3) **The limits:** find a way for a caller on a gateway server to get an action without a reservation, or to skip `plan_expired` / `plan_no_ai` locally when the key says so. (4) **Privacy:** show that `spender` can be linked to an account id by the gateway, or that one person's `/me/ai` shows another's bucket through the cache. (5) **Config:** find an address `gateway_url` accepts that sends the key in clear off this machine (IPv6 forms, `0.0.0.0`, `127.1`, DNS names that resolve to loopback, uppercase schemes). Run MG1–MG6 plus one mutation of your own. Report findings against HEAD only.

- [ ] **Step 4: The issue**

```bash
gh issue comment 186 --body "Plan 11 (client half) is on main: TALDRO_AI_PROVIDER=taldro, TALDRO_AI_GATEWAY, the wire v1 (api/src/ai/gateway_wire.rs, and in the plans spec as *The wire, v1*), ai.gateway on GET /server, the privacy sentence on both clients. Undocumented to customers until plan 11b — the gateway service at ai.taldro.com: its namespace, provider key and spend limit, ledger by sub, revocation list, GET /v1/allowance, and the contract test that it and the API compute the same remaining figure — is written and shipped. Plan: docs/superpowers/plans/2026-09-28-ai-gateway-client.md."
```

- [ ] **Step 5: The PR checklist** — one line per PR, ticked only with the evidence beside it:
  - G1: merged sha; `mise run api:openapi:check`, `ui:client:check`, `app:client:check` green; the spec section present.
  - G2: merged sha; MG1–MG6 RED on that branch's last sha; `mise run chart:lint` green; staging `/server` shows `gateway:false`; nothing under `docs/`, `selfhost/`, `api/.sqlx/` or `api/migrations/`.
  - G3: merged sha; MW1 RED.
  - G4: merged sha; MA1 RED; flow 24 green or "not run" with the coordinator's ruling.
  - Adversary: dispatched, findings answered, before the release.

---

## Spec coverage

| Spec item | Where |
|---|---|
| `TALDRO_AI_GATEWAY`, default `https://ai.taldro.com` | Task 4 (`gateway_url`, `DEFAULT_GATEWAY`), Decided question 8 |
| `TALDRO_AI_PROVIDER` gains `taldro`, requires `TALDRO_PLAN_KEY` | Task 4 (`check_gateway`), Decided question 7 |
| Chart `config.ai.gateway` | Task 10 |
| The plan key as the bearer; nothing else configured | Tasks 4, 6 (`bearer_auth`, the refusals of `TALDRO_AI_API_KEY` / `ENDPOINT` / `MODEL`) |
| `ai.gateway`, `ai.pooled`, `ai.per_seat`, `sub` serve the gateway | Task 4 (`ai.gateway` at boot), Task 6 (`sub` salts the spender), Decided question 2 |
| Revocation lives only at the gateway | Decided questions 2, 12 (`key_revoked` → 502, logged) |
| The gateway's count is authoritative, the local ledger a mirror | Task 7 (`local_limits`), Decided question 4 |
| `GET /v1/allowance`; `/me/ai` prefers it, 60 s cache, fallback | Task 9, Decided question 13 |
| The key is a credential on the gateway; never logged | Global Constraints, Tasks 4 (https), 6 (no redirects, not `Debug`), Task 16 adversary |
| The gateway service, its ledger, its revocation list, its deployment, the contract test | **Plan 11b** — Decided question 1 |
| `plan_allowance_used`, `plan_seats_used`, `plan_expired` on AI routes | Tasks 5, 8 (`failure_error`, through the gateway) |
| AI spec: `502 ai_provider`, the release rule, `TALDRO_AI_TIMEOUT` under the request timeout | Tasks 5, 6 (`deadline_ms`), 8 |
| AI spec: the privacy paragraph names the provider | Tasks 2, 12, 14, Decided question 14 |
