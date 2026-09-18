# AI slice 2, API: ask taldro and the smart search under it — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the taldro API its second AI feature — `POST /inventories/{inv}/ai/ask`, a question in and an answer with the items it rests on out — and the smart search it is built on: text embeddings computed in the API process on the CPU from a multilingual model baked into the image, stored in Postgres with pgvector, kept current on every item write, filled in by a resumable bounded backfill, and merged with the existing word match into one retrieval that two doors use (`GET /inventories/{inv}/search` and the prompt assembly behind `ask`). Threads live server-side per user and inventory so a follow-up works on both clients and a person can delete them. One question is ONE AI action against the same ledger and the same taste counter a draft spends, however many provider calls it takes. With `TALDRO_EMBEDDINGS=off` ask still answers, from word matches alone, and a test proves it. Nothing of another inventory ever reaches a prompt, and a test proves that too.

**Architecture:** Slice 1's `api/src/ai/` grows four modules and loses one method. `embed/` is the new subtree: `embed/mod.rs` holds the `Embedder` trait (`dim`, `embed_passages`, `embed_query`) and `passage_text`, the one function that decides what text an item *is*; `embed/bert.rs` is the real one — `candle` running `intfloat/multilingual-e5-small` on the CPU, loaded once at boot from a directory baked into the container image, every forward pass on `spawn_blocking` because it is CPU-bound exactly as image decoding is; `embed/fake.rs` is the deterministic hashing embedder the tests hand to `AppState`, with a synonym table so a test can make "Bohrmaschine" and "cordless drill" collide on purpose; `embed/store.rs` owns `item_embeddings` — the upsert, the queue that item writes push into, the background worker that drains it in batches, and the resumable backfill under one advisory lock. `retrieve.rs` is the retrieval both doors share: a word list (the existing `ilike`), a meaning list (pgvector `<=>` nearest neighbours), merged by reciprocal rank fusion, then hydrated into `Candidate`s with each item's path in one recursive query rather than one per item. `ask.rs` holds the ask prompt, the answer schema, `normalise_answer` — which is where a hallucinated item id is dropped — and the thread store. `AppState` carries `Option<Arc<Embeddings>>`, `None` being `TALDRO_EMBEDDINGS=off`, exactly as `ai` is `None` for no provider, and a second `UserLimiter` for asks. The provider trait collapses from `draft(system, user, photo)` to one `complete(Completion)` returning the raw JSON text and the usage, so a question and a photograph are the same call with a different schema and no photo; `draft.rs` keeps its own thin wrapper. The ledger gains `action_id`: the reservation row is the action (`id = action_id`), every further provider call of the same action is a row beside it, and both counters count reservation rows — so "one question is one action" is arithmetic, not a convention.

**Tech Stack:** Rust 2024 (toolchain 1.94.1, `rust-version = "1.88"`), axum 0.8, sqlx 0.8 (Postgres, offline query data in `api/.sqlx/`), utoipa 5 + utoipa-axum 0.2, serde, serde_json, time, tokio, metrics 0.24, reqwest 0.12. New crates: `candle-core`, `candle-nn`, `candle-transformers` (Apache-2.0/MIT, pure Rust, no C++ runtime, no vendored binary) and `tokenizers` (Apache-2.0); `sha2` 0.10 is added to `api/Cargo.toml` but adds no package, because sqlx-postgres already puts it in `api/Cargo.lock`. Postgres 18 with **pgvector 0.8.6**: `pgvector/pgvector:pg18-trixie@sha256:78bf48b801e792f99e3ac62b5036fd3876e9be48afda16c1e331af1c75ceb2ff` for compose, `compose.test.yml` and the CI `api` service; `ghcr.io/cloudnative-pg/postgresql:18.6-system-trixie` already ships the same pgvector 0.8.6, so staging and prod need a CNPG `Database` resource and no new image. Model: `intfloat/multilingual-e5-small`, repository commit `614241f622f53c4eeff9890bdc4f31cfecc418b3`, files `model.safetensors` (470 641 600 bytes) and `tokenizer.json` (17 082 730 bytes). Schemathesis 4.26.1 via `scripts/fuzz.sh`; Helm 3, kubeconform; GitLab `schauer.to/k8s` for the cluster.

**Spec:** docs/superpowers/specs/2026-09-17-ai-first-release-design.md, sections *Goals*, *Configuration*, *Smart search (the foundation of "ask")*, *Ask taldro*, *Privacy copy*, *Testing*, *Rollout*. Money rules: docs/strategy/2026-09-18-pricing-and-licence.md, *The money rules for AI*. Foundation: docs/superpowers/plans/2026-09-18-ai-slice1-api.md and the code it produced under `api/src/ai/`.

## Coordinator rulings

*(left empty for the coordinator)*

---

## Global Constraints

- **Contract first.** Task 4 opens PR 1 and it is the contract alone: the DTOs, the six new routes answering `501 not_implemented`, the regenerated `api/openapi.json`, both generated clients, `ui/web/src/api/schema.d.ts`, and the tables in `api/tests/openapi.rs`. The Android and web plans for this slice are written and built against that merged document, in parallel with Tasks 5–18.
- **Server settings are environment variables only.** One new variable, and `TALDRO_AI_ASKS_PER_MIN` stops being idle:

  | Variable | Values | Default | Meaning |
  |---|---|---|---|
  | `TALDRO_EMBEDDINGS` | `on`, `off` | `on` | Whether this server computes and uses text embeddings. `off` leaves ask and search working on word matches alone. |
  | `TALDRO_EMBEDDINGS_DIR` | path | `/usr/share/taldro/models/multilingual-e5-small` | Where the baked model lives. A path, so a developer can point at `api/models/...` and a test at a fixture. |
  | `TALDRO_AI_ASKS_PER_MIN` | int ≥ 1 | `10` | Per user, in memory, per replica; `429 rate_limited`. Parsed since slice 1; **read** from this slice on. |
  | `TALDRO_AI_THREAD_RETENTION_DAYS` | int ≥ 0 | `30` | Threads untouched for this long are swept by the hourly job. `0` keeps them for ever. |

  `TALDRO_EMBEDDINGS` and `TALDRO_EMBEDDINGS_DIR` are **top-level `Config` fields, not part of `AiConfig`**: embeddings need no provider, cost nothing and leave the server, so `GET /inventories/{inv}/search` works on an instance with `TALDRO_AI_PROVIDER` unset. A malformed value refuses to start, like every other value.
- **AI is invisible when no provider is configured.** `TALDRO_AI_PROVIDER` unset still means: `GET /api/v1/server` answers `"ai": {"drafts": false, "ask": false, "generic": false, "smart_search": <TALDRO_EMBEDDINGS>}`, `POST /inventories/{inv}/ai/ask` answers `503 unavailable` with `details.reason = "ai_disabled"`, the thread routes answer the same, and not one row is ever written to `ai_usage`, `ai_threads` or `ai_messages`. `GET /inventories/{inv}/search` is NOT an AI route and answers normally.
- **`ai.ask` is true only when ask really works**: `state.ai.is_some()`. It does not depend on `TALDRO_EMBEDDINGS`, because ask with embeddings off is ask working — a narrower retrieval, the same endpoint, the same answers to "where is the drill". `ai.smart_search` is `config.embeddings`, and is what makes a client draw the "by meaning" section at all.
- **One question is ONE AI action.** `ledger::reserve` writes the action's first row with `action_id = id`; every further provider call of the same action is written by `ledger::attach` with the same `action_id` and `id <> action_id`. The lifetime taste allowance and the instance daily cap both count **reservation rows** (`where taste and id = action_id`), so they count actions. Every provider call still has its own row with its own tokens and its own cost, which is what the price list is built from. An ask spends exactly one action against the same counter a draft spends, and `GET /me/ai` counts down by one for either.
- **Nothing of another inventory ever reaches a prompt.** Retrieval is scoped twice over: `Member<Viewer>` decides the inventory, and every retrieval statement filters `item_embeddings.inventory_id = $1` *and* joins `items` for `inventory_id = $1 and deleted_at is null`. A trashed item is never a candidate; a purged item's embedding row goes with it by `on delete cascade`.
- **Text in, text out.** The API never sees audio and never produces any: voice is on-device speech-to-text and on-device speech synthesis in the clients. No endpoint of this plan accepts or returns anything but text and ids.
- **No actions from the chat.** The prompt refuses "move it to the shelf" plainly and in the question's language; the answer schema has no field that could carry an instruction, and there is no code path from an answer to a write.
- **Answers cite their items by id.** The provider is constrained to `{"answer": string, "item_ids": [uuid]}`; `normalise_answer` drops any id that was not among the candidates handed to it, so an id a client turns into a chip is always an id the caller may read.
- **Threads are the person's words and nothing else.** `ai_messages.body` holds the question as typed and the answer as returned, plus the cited ids. The assembled prompt, the candidate list, the item descriptions and the system turn are never stored. `ai_threads`/`ai_messages` cascade on both `users.id` and `inventories.id`: deleting the account or the inventory takes the threads with them, unlike `ai_usage`, which is a cost record and survives with a null `user_id`.
- **pgvector is a hard requirement of the schema from migration `0007` on.** `TALDRO_EMBEDDINGS=off` switches off computing and using vectors, not the column that holds them. A Postgres without pgvector fails `0007` with a plain Postgres error at boot, and README/CLAUDE.md say so. Staging and prod get it from a CNPG `Database` resource (Task 1); local, `compose.test.yml` and CI get it from `pgvector/pgvector:pg18-trixie`, pinned by digest, never bitnami, never `latest`.
- **`#[sqlx::test]` creates a database per test**, and migration `0007` runs in each: `create extension if not exists vector` succeeds there because the compose and CI Postgres run as `POSTGRES_USER=taldro`, which the official entrypoint makes a superuser. On CNPG the app role is not a superuser, so the extension must already be installed when the API migrates — that is what Task 1 does, and why Task 1 must be merged and verified **before Task 7's PR merges to `main`**.
- **Errors reuse slice 1's answers and reasons.** No new error code survives this plan: `ai_disabled`, `ai_provider`, `ai_allowance_used`, `ai_busy`, `email_unverified`, `rate_limited`, plus the ordinary `not_found`, `validation_failed` and `payload_too_large`. `AppError::NotImplemented` → `501 not_implemented` exists only between PR 1 and PR 5 and is deleted by Task 15.
- **The embedding model is baked into the image at build time.** The API pod has no general egress; nothing is fetched at runtime. The two files are downloaded in their own Dockerfile stage from a pinned repository commit and verified against `api/models/SHA256SUMS`. **Image-size cost: +467 MB**, in one layer whose content — and therefore whose digest — changes only when the model changes, so it is pulled once per node however many `sha-*` tags follow. `TALDRO_EMBEDDINGS=off` never loads it, so a self-hoster who does not want the memory pays only the disk.
- **Nothing heavy runs on the workstation.** Every `cargo`, `gradle` and `npm` gate runs on the build host: push the ref, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'` and read the `EXIT=` line. Formatting is `w0-fmt <git-ref> <path>… | git apply`. Only `git`, `glab`, `helm`, `kubeconform`, `docker compose` and editors run locally.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Never copy a tree back from the build host — only the named generated files (`api/openapi.json`, `api/.sqlx/`, `ui/web/src/api/schema.d.ts`, the Kotlin client directory). Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only the paths the task names.
- **Mutations.** Every rule ships with a test that fails when the rule is removed, and each task names the mutation and quotes the assertion it must break. Per PR the lane RUNS the ones marked **MUST-RUN**, batched into one script and one build-host call, and lists the rest in the PR body as "not run". The five must-run mutations of this plan, one per rule whose failure would cost money, data or privacy:

  | # | Rule | Task | Mutation | Test it must break |
  |---|---|---|---|---|
  | M1 | Retrieval is scoped to the inventory | 11 | delete `and e.inventory_id = $1` from `retrieve::meaning` | `a_member_of_one_inventory_cannot_pull_an_item_of_another_into_an_answer` |
  | M2 | One action, however many rows | 9 | count rows not actions: drop `and id = action_id` from both counters in `ledger::reserve` | `two_provider_calls_are_one_action_against_the_allowance` |
  | M3 | An ask spends a taste action | 14 | skip `ledger::reserve` in `ask` and dial the provider directly | `an_ask_spends_one_taste_action_like_a_draft` |
  | M4 | Embeddings off still answers | 11 | make `retrieve::hits` return `Ok(vec![])` when the embedder is `None` | `with_embeddings_off_ask_still_answers_from_word_matches` |
  | M5 | A thread stores words, not prompts | 14 | store the assembled user turn in `ai_messages.body` instead of the question | `a_thread_stores_the_question_and_the_answer_and_not_the_prompt` |

- **The emulator does not run in this plan.** It is an API slice; the Android and web plans own their flows.
- `cargo sqlx prepare` after any `sqlx::query!` change, and commit `api/.sqlx/`. Integration tests use the runtime query API (`sqlx::query(...).bind(...)`), never the macros. `mise run api:openapi`, then `mise run ui:client` and `mise run app:client`, after any handler or DTO change; commit all three artefacts.
- Migrations are additive. `0004` stays reserved for the parked localisation migration; the highest existing is `0006_ai_usage.sql`, so this slice's migration is `0007_ai_search.sql`.
- PRs against `main` with conventional titles, squash merge, the merge gate `gh pr checks <url> --watch --fail-fast` in the foreground. **Six taldro PRs and two GitLab merge requests**, each leaving `main` green and deployable.
- **PR #235 (`feat(chart): AI settings, the ai-api-key secret key and the provider egress`) is a prerequisite of Task 16.** It is slice 1's chart task and was still open when this plan was written; Task 16 adds to the `config.ai` block it creates. If it has not merged by then, Task 16 waits for it rather than creating a second block.
- Never commit a secret. This plan adds none: pgvector needs no credential and the embedding model is public.

---

## Decided questions

Every one of these was an open question when the plan was written and is closed by it. Do not reopen them in a task; raise them with the coordinator if the code says otherwise.

1. **Which embedding crate and which model.** `candle` (`candle-core`, `candle-nn`, `candle-transformers::models::bert::BertModel`) with `tokenizers`, running `intfloat/multilingual-e5-small` — 12 layers, hidden 384, 384-dimensional output, trained on 100 languages and the standard small multilingual retriever for German-and-English text. **Why candle over ONNX Runtime** (`ort`, or `fastembed` on top of it), which would have been 118 MB instead of 467 MB with its int8 graph: `ort` fetches a prebuilt `libonnxruntime` from a third-party CDN at build time and has to be present on the build host and in CI for `cargo nextest` to *link* the test binaries at all — a recurring cost on every CI run and a supply-chain surface in a crate that deliberately speaks two provider APIs with `reqwest` and no SDK. candle is pure Rust, adds no system library, no runtime download and nothing to copy into the distroless image, and a 12-layer 384-hidden forward pass over a 32-token item on one core is single-digit milliseconds. The price is memory, which is paid below.
2. **The memory the model costs, and who pays it.** The weights are f32 and land on the heap: resident set about **600 MB** once the model has been loaded, against about 60 MB today. The chart default stays `limits.memory: 256Mi` so `deploy/helm/goldens/*.yaml` stay byte-identical and a self-hoster with `TALDRO_EMBEDDINGS=off` is unaffected; the environments that switch embeddings on raise `resources.limits.memory` to `1Gi` and `limits.cpu` to `1000m` in their own ArgoCD values (Task 18). A pod that loads the model inside 256Mi is OOM-killed at boot, which is loud and unambiguous — there is no silent degradation here by design.
3. **Text embeddings only; no image embeddings in this slice.** The spec allows a CLIP-class image vector. It is not built: a second model would roughly double the image and the resident set for a retrieval gain a home inventory does not need, because the thing in the photograph already has a name and a description in its own row. `item_embeddings.image_vec vector(512)` is created nullable and stays null, so the day it lands is a backfill and not a migration.
4. **`TALDRO_EMBEDDINGS` is top-level configuration, not part of `AiConfig`.** Embeddings need no provider, no key and no network; smart search is a local feature of an instance that may have no AI at all. Putting the flag inside `AiConfig` would have made `GET /search` answer `503 ai_disabled` on a server that is perfectly able to search by meaning.
5. **`GET /api/v1/server`'s `ai` object gains a fourth boolean, `smart_search`.** The spec fixes three. A client has to know whether to draw the "by meaning" heading beneath the word matches at all, and the alternative — inferring it from an empty result — cannot tell "no meaning hits" from "this server computes none". Additive, so slice 1's clients keep reading what they read.
6. **pgvector is required from `0007` on, even with `TALDRO_EMBEDDINGS=off`.** The alternative considered and rejected was a `float4[]` column with a sequential cosine scan in SQL, which would have needed no extension at all and is fast enough at the Free plan's 2 000 items. It was rejected because the coordinator's brief fixes pgvector, because 20 000 items on Teams wants an index, and because two storage shapes for one thing is how a schema rots.
7. **How one action maps to several rows.** The reservation row *is* the action: `action_id = id`. Further calls are rows with the same `action_id` and a different `id`. Both counters read `where taste and id = action_id`, which needs no `distinct`, is exactly indexable by a partial index, and cannot be confused by an action whose rows straddle midnight UTC. `ledger::attach` exists and is tested from the first day even though **this release makes exactly one provider call per ask** — the accounting is the part that must be right before a second call is ever added, not after.
8. **Retrieval is three blocks, not a question classifier.** The spec names five kinds of question, two of which ("what did I add recently", "what is at the top level") are not searches. Rather than classify, every ask hands the model the hybrid top 20 for the question, the 10 most recently updated items and up to 20 root items with their child counts, deduplicated and capped at 40 items. That is about 2 000 input tokens, which is the figure the price list's estimate was built on.
9. **The word list and the meaning list are merged by reciprocal rank fusion, k = 60.** `ilike` produces no score at all and cosine similarity produces one on a scale that has nothing to do with it, so any weighted sum would be a calibration nobody could defend. RRF needs only the two orderings. An item on both lists is labelled `word`, because that is the stronger statement to a person reading the result.
10. **Ask needs `Viewer`, not `Editor`.** Asking where something is, is reading. Draft needs `Editor` because it exists to create an item.
11. **Threads are per user AND per inventory, and another member cannot read one.** A thread names its owner; `GET /ai/threads/{id}` for someone else's thread is `404`, not `403`, like every other invisible resource in this API. Retention is `TALDRO_AI_THREAD_RETENTION_DAYS` (default 30) measured on `updated_at` and swept by the existing hourly job; `DELETE /ai/threads/{id}` removes one, `DELETE /ai/threads` removes every thread the caller has in that inventory, and deleting the account or the inventory cascades.
12. **A trashed item keeps its embedding row and is never retrieved.** Its row is not recomputed on trash or on restore — the text did not change — and the `deleted_at is null` join is what keeps it out of an answer. A purged item's row goes by `on delete cascade`. This is the cheapest correct answer and it makes restore instantaneous.
13. **The evaluation command does NOT gain an `ask` mode.** `api/src/bin/ai_eval.rs` boots a provider from the environment and measures the draft prompt against a directory of photographs with no database at all. Ask needs a populated inventory, a bearer token and a running server, which is a different program. Instead, Task 18 runs a fixed list of five questions — one per question kind the spec names — against staging and records the answers and the ledger rows in the PR body. That is the measurement; a second binary was not worth what it would have cost.
14. **`AskItem.path` is `Vec<PathEntry>`, not a rendered string.** The spec writes "path (root › box › …)". `ItemDetail.path` is already `Vec<PathEntry>` and both clients already render it; a second, string-shaped path would be a second thing to localise and a second thing to get wrong.
15. **A vector is bound as a text literal and cast (`$2::text::vector`), rather than through the `pgvector` crate.** It keeps the dependency list as it is, it works identically for the insert and for the `<=>` ordering, and no statement in this plan ever *selects* a `vector` column, so `cargo sqlx prepare` never meets an OID it does not know. The cost is about 4 KB of text per row on the wire during a backfill, which at 20 000 items is 80 MB spread over minutes.

---

## File structure

Every path is relative to the repository root.

**Created**

- `api/migrations/0007_ai_search.sql` — pgvector, `item_embeddings`, `ai_threads`, `ai_messages`, `ai_usage.action_id` (Task 6).
- `api/src/ai/embed/mod.rs` — `Embedder`, `DIM`, `passage_text`, `query_text`, `text_hash`, `vector_literal`.
- `api/src/ai/embed/bert.rs` — `BertEmbedder`: candle, the baked model, `spawn_blocking`.
- `api/src/ai/embed/fake.rs` — `FakeEmbedder`: deterministic hashed vectors with a synonym table.
- `api/src/ai/embed/store.rs` — `Embeddings`: the upsert, the queue, the worker, the backfill.
- `api/src/ai/retrieve.rs` — `Hit`, `Match`, `Candidate`, `hits`, `hydrate`, `RRF_K`, `TOP_K`.
- `api/src/ai/ask.rs` — `SYSTEM`, `user_turn`, `schema`, `RawAnswer`, `normalise_answer`, the thread store.
- `api/src/ai/threads.rs` — the thread and message rows and their four handlers.
- `api/src/search.rs` — `SearchHit`, `SearchResults`, `search` (the non-AI door on the same retrieval).
- `api/models/SHA256SUMS` — the two model files' digests; the only thing about the model in git.
- `scripts/fetch-embedding-model.sh` — downloads the two files into `api/models/` and verifies them.
- `api/tests/ai_ask.rs` — the endpoint: roles, disabled, the ledger action, scoping, the prompt, the thread.
- `api/tests/ai_threads.rs` — list, read, delete one, delete all, another member's thread, retention.
- `api/tests/ai_search.rs` — word hits, meaning hits, the merge, embeddings off, scoping, trashed items.
- `api/tests/ai_embeddings.rs` — the store: create/update/delete/restore/purge, the backfill, resumability.
- `api/tests/embed_model.rs` — `#[ignore]`: the real model, run where `api/models/` exists.

**Modified**

- `api/Cargo.toml` — `candle-core`, `candle-nn`, `candle-transformers`, `tokenizers`, `sha2`.
- `api/src/lib.rs` — `AppState.embeddings`, `AppState.ai_ask_limiter`, `AppState::with_parts`, `api_routes`.
- `api/src/config.rs` — `Config.embeddings`, `Config.embeddings_dir`, `Config.ai_thread_retention_days`; `for_tests` and `for_tests_with_ai`.
- `api/src/error.rs` — `AppError::NotImplemented` (added in Task 2, deleted in Task 15).
- `api/src/auth/server_info.rs` — `AiInfo.smart_search`, and `ask` stops being a literal.
- `api/src/ai/mod.rs` — `pub mod ask; pub mod embed; pub mod retrieve; pub mod threads;` and the new routes.
- `api/src/ai/provider.rs` — `Completion`, `CompleteFuture`, `AiProvider::complete`; `DraftFuture` goes.
- `api/src/ai/anthropic.rs`, `api/src/ai/openai.rs` — one `complete`, a `Vec` of content parts, an optional photo.
- `api/src/ai/fake.rs` — `complete`, `last_prompt`, `set_answer`, and the ask outcomes.
- `api/src/ai/draft.rs` — `draft_from(provider, photo)`, the wrapper the handler now calls.
- `api/src/ai/ledger.rs` — `Reservation.action_id`, `attach`, the two counters, `taste_remaining`.
- `api/src/ai/handlers.rs` — `draft` uses `draft_from`; `ask` joins it.
- `api/src/items/handlers.rs`, `api/src/items/trash.rs` — the five `state.embeddings` hooks.
- `api/src/items/mod.rs` — `search` on the inventory router.
- `api/src/tasks.rs` — the thread retention sweep in the hourly loop.
- `api/src/main.rs` — the backfill spawn.
- `api/tests/common/mod.rs` — `App.embeddings`, `App::with_ai_and_embeddings`, `App::embedder()`, `App::settle_embeddings()`.
- `api/tests/openapi.rs` — the paths list, `ERROR_CODES`, `RETURNS`, `budgeted`.
- `api/tests/registration_mode.rs` — the `/server` body assertion gains `smart_search`.
- `compose.yml`, `compose.test.yml`, `.github/workflows/ci.yml`, `.github/workflows/mutants-nightly.yml` — the pgvector image.
- `deploy/helm/taldro/values.yaml`, `templates/configmap.yaml`, `deploy/helm/goldens/bundled.yaml` — the bundled Postgres image and `config.embeddings`.
- `deploy/Dockerfile` — the model stage and the runtime copy.
- `.env.example`, `.gitignore`, `.mise.toml`, `CLAUDE.md`, `README.md` — the model, the new variables, the pgvector requirement.
- `scripts/schemathesis.toml`, `scripts/fuzz.sh` — the new operations.
- `api/.sqlx/*`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` — regenerated.
- In `~/Sync/code/k8s` (Tasks 1 and 18, merge requests, never `kubectl` writes): `clusters/main-ha/apps/taldro-staging/database.yaml`, `clusters/main-ha/apps/taldro-prod/database.yaml`, `clusters/main-ha/apps/kustomization.yaml`, `clusters/main-ha/apps/taldro-staging/application.yaml`.

## Conventions for every task

- **Six taldro PRs, two GitLab merge requests, eighteen tasks.** Each task names its branch and whether it opens the PR. Tasks sharing a branch are sequential commits on it; the last task of each group opens the PR, waits for `gh pr checks <url> --watch --fail-fast` and merges with `gh pr merge --squash`. Start each group with `git switch main && git pull && git switch -c <branch>`.
- **TDD exactly as written:** the failing test first, run it and see it fail for the stated reason, implement, run again, then the mutation, then the commit. Test code here is complete; adjust only what does not compile.
- **Every cargo command runs on the build host.** The shape is always `git push -u origin <branch>` (or `git push`), then `w0-build <branch> 'cd api && cargo nextest run --test ai_ask; echo "EXIT=$?"'`, and the expected output is quoted per step. Nothing in this plan runs `cargo` locally.
- **Gate steps**, in this order and only the ones a task needs: `cargo fmt`, `cargo clippy --all-targets -- -D warnings`, `cargo sqlx prepare` (commit `api/.sqlx/`), `mise run api:openapi && mise run ui:client && mise run app:client` (commit the three artefacts), then the tests — all on the build host.
- **Mutation lines:** apply the named change, run the named test on the build host, see red, revert. The five marked **MUST-RUN** are run in one batched build-host call per PR.
- Doc comments in this crate explain *why*. Keep that voice.

---

## Task 1: pgvector on both CloudNativePG clusters (GitLab merge request)

**Repository:** `~/Sync/code/k8s` (GitLab, `schauer.to/k8s`, project id 75507131). **Through a merge request, never `kubectl apply`.**
**Files:** `clusters/main-ha/apps/taldro-staging/database.yaml`, `clusters/main-ha/apps/taldro-prod/database.yaml`, `clusters/main-ha/apps/kustomization.yaml`
**Branch:** `taldro-pgvector`

**This task is done first and its merge request is merged and verified BEFORE Task 7's PR reaches `main`.** Migration `0007` runs `create extension if not exists vector` as the app role `taldro`, which CNPG does not make a superuser; if the extension is not already installed the statement is `ERROR: permission denied to create extension "vector"`, the API refuses to boot, and staging crash-loops on the next merge. With the extension installed the same statement is `NOTICE: extension "vector" already exists, skipping` and exit 0 — which is exactly what makes one migration correct in both worlds.

**What was established before this plan was written, so that nothing here is guesswork:**
- `ghcr.io/cloudnative-pg/postgresql:18.6-system-trixie`, the image both clusters already run, **ships pgvector 0.8.6** (`postgresql-18-pgvector 0.8.6-1.pgdg13+1`, `/usr/share/postgresql/18/extension/vector.control`, `/usr/lib/postgresql/18/lib/vector.so`). No new image, no `ImageVolume` extension, no custom build.
- `vector` is **not a trusted extension**: `CREATE EXTENSION` needs a superuser. CNPG's instance manager runs declarative extensions over the local unix socket as `postgres`, which `enableSuperuserAccess: false` does not affect — it only removes the *password* for that role.
- The running operator is `1.30.0-dev132` from `cloudnative-pg-testing`, deliberately (see `clusters/main-ha/apps/cnpg/application.yaml`), and its `Database` CRD carries the `extensions` list. The `Database` reconciler detects an existing database and ALTERs it rather than failing, so adopting the database `bootstrap.initdb` created is safe and, since `owner` already matches, a no-op.
- `spec.postgresql.parameters` on both clusters is `max_connections: "100"` only. pgvector needs no `shared_preload_libraries`, so no cluster restart is involved.

**Interfaces:** Produces two `postgresql.cnpg.io/v1` `Database` resources whose `status.applied` is `true` and after which `\dx` in database `taldro` lists `vector | 0.8.6`.

- [ ] **Step 1: The branch**

```bash
cd ~/Sync/code/k8s
git switch main && git pull && git switch -c taldro-pgvector
```

- [ ] **Step 2: The staging Database resource**

Create `clusters/main-ha/apps/taldro-staging/database.yaml`:

```yaml
# pgvector for taldro's smart search (AI design 2026-09-17, "Smart search").
#
# The database itself already exists: `bootstrap.initdb` in postgresql-cluster.yaml created
# `taldro` owned by `taldro`. This resource ADOPTS it -- the reconciler detects an existing
# database and ALTERs it instead of failing -- and exists for one reason: the `extensions` list.
#
# `vector` is not a trusted extension, so `CREATE EXTENSION` needs a superuser, and the role the
# API connects as is not one. CNPG's instance manager runs this over the local unix socket as
# `postgres`, which is why `enableSuperuserAccess: false` on the Cluster is not in the way: that
# flag removes the superuser PASSWORD, not the operator's own socket connection.
#
# Ordering matters. This must reconcile before the API runs migration 0007, which says
# `create extension if not exists vector` -- a no-op once this has applied, and a hard
# `permission denied` before it.
apiVersion: postgresql.cnpg.io/v1
kind: Database
metadata:
  name: taldro-staging-db
  namespace: taldro-staging
spec:
  # Immutable. Must match spec.bootstrap.initdb.database of the Cluster.
  name: taldro
  # Must match spec.bootstrap.initdb.owner. Already correct, so the ALTER is a no-op.
  owner: taldro
  cluster:
    name: taldro-staging-postgresql
  ensure: present
  # Explicit, although it is the default: `delete` would DROP the database when this resource is
  # removed, and a resource that can drop a database must never rely on a default staying put.
  databaseReclaimPolicy: retain
  extensions:
    # pgvector 0.8.6, already present in ghcr.io/cloudnative-pg/postgresql:18.6-system-trixie.
    # Installed extensions are not upgraded automatically when the operand image moves; an
    # `ALTER EXTENSION vector UPDATE` would be a deliberate, separate change.
    - name: vector
      ensure: present
```

- [ ] **Step 3: The prod Database resource**

Create `clusters/main-ha/apps/taldro-prod/database.yaml`: the same file with `metadata.name: taldro-prod-db`, `metadata.namespace: taldro-prod`, `cluster.name: taldro-prod-postgresql`. Prod gets it now, with staging, deliberately: the extension is inert until an API that uses it is released, and a prod database that is missing it on release day is a release that cannot roll forward.

- [ ] **Step 4: The kustomization**

`clusters/main-ha/apps/kustomization.yaml` lists every taldro file explicitly (the root app-of-apps runs `prune: false`, so nothing is adopted implicitly). Add the two new paths beside their neighbours:

```yaml
  - taldro-staging/database.yaml
  - taldro-prod/database.yaml
```

Verify the render before pushing:

```bash
kustomize build clusters/main-ha/apps | grep -c 'kind: Database'          # 2
kustomize build clusters/main-ha/apps | kubeconform -strict -ignore-missing-schemas -summary
```
Expected: `2`, and kubeconform reporting 0 invalid.

- [ ] **Step 5: The merge request**

```bash
git add clusters/main-ha/apps/taldro-staging/database.yaml \
        clusters/main-ha/apps/taldro-prod/database.yaml \
        clusters/main-ha/apps/kustomization.yaml
git commit -m "taldro: declare the vector extension on both CloudNativePG databases"
git push -u origin taldro-pgvector
glab mr create --title "taldro: pgvector on both databases" --fill --remove-source-branch
```

`~/Sync/code/k8s/CLAUDE.md` says never to push without being told to; this task is the telling. Wait for the pipeline (`validate:manifests` and the SOPS guard), then merge through GitLab.

- [ ] **Step 6: Watch it apply, staging first**

All read-only, all with `--context admin@k8s`:

```bash
kubectl --context admin@k8s -n taldro-staging get database taldro-staging-db \
  -o jsonpath='{.status.applied}{" "}{.status.message}{"\n"}'
kubectl --context admin@k8s -n taldro-staging exec taldro-staging-postgresql-1 -- \
  psql -U postgres -d taldro -c '\dx vector'
```
Expected: `true` and an empty message; then a row `vector | 0.8.6 | public | vector data type ...`.

Then the same two commands for prod (`taldro-prod-db`, namespace `taldro-prod`, pod `taldro-prod-postgresql-1`).

If `status.applied` is `false`, read `status.message` — the one failure worth naming is a `spec.name` that does not match `bootstrap.initdb.database`, which the reconciler reports rather than guessing. The escape hatch, if the resource misbehaves on first apply, is a single `kubectl --context admin@k8s -n taldro-staging exec taldro-staging-postgresql-1 -- psql -U postgres -d taldro -c 'CREATE EXTENSION vector'`; that is a manual step outside GitOps, so it is the fallback and not the plan, and the `Database` resource stays in the repository either way.

- [ ] **Step 7: Record the flavour trap**

Add one line to the comment block in each `postgresql-cluster.yaml`, in the same merge request, above `imageName`:

```yaml
  # Flavour matters from 2026-09-18 on: taldro's smart search needs pgvector, which the `standard`
  # and (deprecated) `system` images carry and the `minimal` ones do not. Renovate bumps the patch
  # version only, so this is a trap for a hand edit, not for the bot.
```

Then `git add` those two files, amend or add a commit, and push. This is the only change to the Cluster manifests and it changes no rendered value.

---

## Task 2: Configuration, and the 501 the contract answers with

**Files:**
- Modify: `api/src/config.rs` (the `Config` struct, `from_lookup`, `for_tests`, `mod tests`), `api/src/error.rs` (`AppError`, `status`, `code`, the `ErrorDetail.code` doc)
- Branch: `feat/ai-ask-contract` (shared with Tasks 3–4; the PR opens at the end of Task 4)

**Interfaces:**
- Produces `config::Config.embeddings: bool`, `config::Config.embeddings_dir: std::path::PathBuf`, `config::Config.ai_thread_retention_days: u32`.
- Produces `AppError::NotImplemented` → `501 not_implemented`, with no `details`.

- [ ] **Step 1: The failing tests**

Append to `api/src/config.rs`'s `mod tests`:

```rust
    /// Embeddings are a local feature and are ON by default: a server that has items can search
    /// them by meaning whether or not anybody configured a provider. The switch is top level and
    /// not part of the AI block for exactly that reason -- see the plan's decided question 4.
    /// Mutation: read `TALDRO_EMBEDDINGS` inside `ai_config` -> the third assertion fails,
    /// because a config with no provider has no AI block to read it from.
    #[test]
    fn embeddings_are_on_by_default_and_are_not_part_of_the_ai_block() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(c.embeddings, "on unless the operator says otherwise");
        assert_eq!(
            c.embeddings_dir,
            std::path::PathBuf::from("/usr/share/taldro/models/multilingual-e5-small")
        );
        assert!(c.ai.is_none(), "and none of this needed a provider");

        let off = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_EMBEDDINGS", "off"),
        ]))
        .unwrap();
        assert!(!off.embeddings);

        let moved = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_EMBEDDINGS_DIR", "/srv/model"),
        ]))
        .unwrap();
        assert_eq!(moved.embeddings_dir, std::path::PathBuf::from("/srv/model"));

        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_EMBEDDINGS", "yes"),
            ]))
            .is_err(),
            "`on` or `off`, and nothing that looks like either"
        );
    }

    /// Threads are the person's words kept on this server, so how long they are kept is the
    /// operator's to set, and `0` means for ever -- the same shape `TALDRO_TRASH_RETENTION_DAYS`
    /// already has, so an operator learns the convention once.
    /// Mutation: default to `0` -> the first assertion reads 0 and fails.
    #[test]
    fn thread_retention_is_thirty_days_and_zero_means_for_ever() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(c.ai_thread_retention_days, 30);
        let forever = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_THREAD_RETENTION_DAYS", "0"),
        ]))
        .unwrap();
        assert_eq!(forever.ai_thread_retention_days, 0);
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_THREAD_RETENTION_DAYS", "a month"),
            ]))
            .is_err()
        );
    }
```

Append to `api/src/error.rs`'s `mod tests`, inside `statuses_and_codes_follow_the_spec`'s table or as its own test:

```rust
    /// A route that exists in the document and not yet in the code says so with a status of its
    /// own. It is temporary by construction: Task 15 deletes this variant, and the OpenAPI test's
    /// ERROR_CODES row goes with it, so a 501 cannot outlive the contract it was written for.
    /// Mutation: map `NotImplemented` to 500 -> the status assertion fails.
    #[test]
    fn a_route_that_is_only_a_contract_answers_501() {
        assert_eq!(
            AppError::NotImplemented.status(),
            StatusCode::NOT_IMPLEMENTED
        );
        assert_eq!(AppError::NotImplemented.code(), "not_implemented");
        assert!(
            AppError::NotImplemented.details().is_none(),
            "there is no reason to give: the handler is not written yet"
        );
    }
```

- [ ] **Step 2: See them fail**

Run: `git push -u origin feat/ai-ask-contract` then
`w0-build feat/ai-ask-contract 'cd api && cargo nextest run --lib config:: error::; echo "EXIT=$?"'`
Expected: compilation errors — `no field embeddings on type Config`, `no variant NotImplemented found for enum AppError`. `EXIT=` non-zero.

- [ ] **Step 3: The configuration**

In `api/src/config.rs`, add to `struct Config` after `trash_retention_days`:

```rust
    /// Whether this server computes and uses text embeddings. `false` leaves ask and search
    /// working on word matches alone -- a narrower retrieval, not a missing feature.
    ///
    /// Top level rather than inside [`AiConfig`], deliberately: embeddings need no provider, no
    /// key and no network, so `GET /inventories/{inv}/search` searches by meaning on a server
    /// that has no AI configured at all.
    pub embeddings: bool,
    /// Where the embedding model's `model.safetensors` and `tokenizer.json` live. A path rather
    /// than a baked-in constant so a developer can point at `api/models/...` and the image can
    /// put it where a read-only root filesystem allows.
    pub embeddings_dir: std::path::PathBuf,
    /// Threads untouched for this many days are swept by the hourly job. `0` keeps them for ever,
    /// the same convention `trash_retention_days` uses.
    pub ai_thread_retention_days: u32,
```

In `from_lookup`, beside the other reads (the helpers `flag`/`positive` already exist in this module; use the same shape the trash retention uses):

```rust
    let embeddings = match get("TALDRO_EMBEDDINGS").as_deref().map(str::trim) {
        None | Some("on") => true,
        Some("off") => false,
        Some(other) => {
            return Err(ConfigError::Invalid {
                key: "TALDRO_EMBEDDINGS",
                message: format!("expected `on` or `off`, got `{other}`"),
            });
        }
    };
    let embeddings_dir = get("TALDRO_EMBEDDINGS_DIR")
        .map(std::path::PathBuf::from)
        .unwrap_or_else(|| {
            std::path::PathBuf::from("/usr/share/taldro/models/multilingual-e5-small")
        });
    let ai_thread_retention_days = non_negative("TALDRO_AI_THREAD_RETENTION_DAYS", 30)?;
```

`non_negative` is the helper `TALDRO_TRASH_RETENTION_DAYS` already uses (`0` allowed); if it is named differently in the file, use that name. Set the three fields in the `Config { .. }` literal, in `for_tests` (`embeddings: true`, `embeddings_dir: std::path::PathBuf::from("api/models/multilingual-e5-small")`, `ai_thread_retention_days: 30`) and wherever `for_tests` is spread.

- [ ] **Step 4: The error**

In `api/src/error.rs`, add to `AppError`:

```rust
    /// A route the document promises and the code does not answer yet. It exists between the
    /// contract PR of this slice and the PR that implements each route, and `AppError::` is
    /// deleted by the last of them -- a 501 that outlives its contract is a lie in the document.
    NotImplemented,
```

`status`: add `NotImplemented => StatusCode::NOT_IMPLEMENTED,`. `code`: add `NotImplemented => "not_implemented",`. Leave `details` alone — the fallthrough already returns `None`. Extend the `ErrorDetail.code` prose with `not_implemented` in the same sentence that lists the others.

- [ ] **Step 5: See them pass**

Run: `git push` then
`w0-build feat/ai-ask-contract 'cd api && cargo nextest run --lib config:: error::; echo "EXIT=$?"'`
Expected: `embeddings_are_on_by_default_and_are_not_part_of_the_ai_block`, `thread_retention_is_thirty_days_and_zero_means_for_ever` and `a_route_that_is_only_a_contract_answers_501` green. `EXIT=0`.

- [ ] **Step 6: The mutation**

Change the `TALDRO_EMBEDDINGS` default arm from `None | Some("on") => true` to `None => false, Some("on") => true`.
Run: `w0-build feat/ai-ask-contract 'cd api && cargo nextest run --lib config::tests::embeddings_are_on; echo "EXIT=$?"'`
Expected: red on `assert!(c.embeddings, "on unless the operator says otherwise")`. Revert.

- [ ] **Step 7: Commit**

```bash
git add api/src/config.rs api/src/error.rs
git commit -m "feat(api): the embeddings switch, thread retention and a 501 for contract routes"
```

---

## Task 3: The DTOs and the six routes, answering 501

**Files:**
- Create: `api/src/search.rs`, `api/src/ai/ask.rs` (DTOs only in this task), `api/src/ai/threads.rs` (DTOs and handlers only)
- Modify: `api/src/ai/mod.rs`, `api/src/items/mod.rs`, `api/src/lib.rs`, `api/src/auth/server_info.rs`
- Branch: `feat/ai-ask-contract`

**Interfaces:**
- Produces `search::SearchMatch { Word, Meaning }`, serialised `"word"` / `"meaning"`, `utoipa::ToSchema`.
- Produces `search::SearchHit { item: ItemDto, path: Vec<PathEntry>, score: f32, matched: SearchMatch }`.
- Produces `search::SearchResults { hits: Vec<SearchHit> }` and `search::SearchQuery { q: String, limit: Option<i64> }`.
- Produces `ai::ask::AskRequest { thread_id: Option<Uuid>, question: String }`.
- Produces `ai::ask::AskItem { id: Uuid, name: String, path: Vec<PathEntry> }`.
- Produces `ai::ask::AskAnswer { thread_id: Uuid, answer: String, items: Vec<AskItem> }`.
- Produces `ai::threads::ThreadSummary { id: Uuid, title: String, message_count: i64, created_at, updated_at }`.
- Produces `ai::threads::ThreadMessage { id: Uuid, role: String, body: String, item_ids: Vec<Uuid>, created_at }`.
- Produces `ai::threads::Thread { id, title, created_at, updated_at, messages: Vec<ThreadMessage> }` and `ai::threads::Threads { threads: Vec<ThreadSummary> }`.
- Produces `auth::server_info::AiInfo.smart_search: bool`.
- Produces six operations: `search`, `ask`, `list_threads`, `get_thread`, `delete_thread`, `delete_threads`.

- [ ] **Step 1: The failing test**

Create `api/tests/ai_ask.rs` with the contract test only — the rest of the file is written in Task 14:

```rust
mod common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;

/// Between the contract and the implementation every new route answers 501 and nothing else --
/// not 404, which would tell a client lane the path is wrong, and not 200 with an empty body,
/// which would let a client ship against an answer the server never made.
/// Mutation: let one of the six answer 404 -> that row of this test fails.
#[sqlx::test]
async fn the_new_routes_are_a_contract_and_answer_501(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let tid = uuid::Uuid::now_v7();
    for (method, path, body) in [
        ("GET", format!("/api/v1/inventories/{inv}/search?q=drill"), None),
        ("POST", format!("/api/v1/inventories/{inv}/ai/ask"), Some(serde_json::json!({"question": "where is the drill?"}))),
        ("GET", format!("/api/v1/inventories/{inv}/ai/threads"), None),
        ("DELETE", format!("/api/v1/inventories/{inv}/ai/threads"), None),
        ("GET", format!("/api/v1/inventories/{inv}/ai/threads/{tid}"), None),
        ("DELETE", format!("/api/v1/inventories/{inv}/ai/threads/{tid}"), None),
    ] {
        let res = app
            .req(method, &path, Some(&s.token), body.map(|b| b.to_string()))
            .await;
        assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "{method} {path}");
        assert_eq!(res.json()["error"]["code"], "not_implemented", "{method} {path}");
    }
}

/// Every one of the six still needs a bearer, because a contract that is open is a contract that
/// has to be closed later without anyone noticing it was ever open.
/// Mutation: hang `search` on the public router -> the first row fails.
#[sqlx::test]
async fn the_new_routes_need_a_bearer(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for (method, path) in [
        ("GET", format!("/api/v1/inventories/{inv}/search?q=x")),
        ("POST", format!("/api/v1/inventories/{inv}/ai/ask")),
        ("GET", format!("/api/v1/inventories/{inv}/ai/threads")),
    ] {
        let res = app.req(method, &path, None, Some("{}".to_owned())).await;
        assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{method} {path}");
    }
}
```

Adjust `App::req`'s body argument to whatever its signature takes in `api/tests/common/mod.rs` (it takes `Option<String>`); `bootstrap` already returns a session with an inventory.

- [ ] **Step 2: See it fail**

Run: `git push` then `w0-build feat/ai-ask-contract 'cd api && cargo nextest run --test ai_ask; echo "EXIT=$?"'`
Expected: both tests red with `404 Not Found` — there are no such routes. `EXIT=` non-zero.

- [ ] **Step 3: The search DTOs and handler**

Create `api/src/search.rs`:

```rust
//! Searching an inventory, by word and by meaning.
//!
//! The door a person uses; `ai::retrieve` is the machinery behind it and behind the prompt that
//! "ask taldro" assembles. One retrieval, two doors, so a hit a person sees and a hit the model
//! is told about can never disagree.

use axum::Json;
use axum::extract::State;
use serde::Serialize;

use crate::AppState;
use crate::error::{AppError, AppQuery, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::{ItemDto, PathEntry};

/// How this item was found. `word` when the term occurs in its name, description or a tag;
/// `meaning` when only the embedding brought it. An item found both ways is `word`, because that
/// is the stronger statement to the person reading the list.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum SearchMatch {
    Word,
    Meaning,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct SearchHit {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last -- the same shape `GET /items/{id}` returns.
    pub path: Vec<PathEntry>,
    /// Ranking only. Comparable within one answer and meaningless between two, because it is a
    /// reciprocal-rank score over two lists and not a similarity.
    pub score: f32,
    pub matched: SearchMatch,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct SearchResults {
    pub hits: Vec<SearchHit>,
}

#[derive(Debug, serde::Deserialize, utoipa::IntoParams)]
pub struct SearchQuery {
    /// What to look for. Trimmed; empty is `422`.
    pub q: String,
    /// At most 50, 20 by default.
    pub limit: Option<i64>,
}

/// Search an inventory by word and, when this server computes embeddings, by meaning.
///
/// Not an AI route: no provider is dialled, nothing leaves this server and nothing is billed.
/// `GET /server`'s `ai.smart_search` says whether the `meaning` half exists here.
#[utoipa::path(get, path = "/inventories/{inv}/search", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), SearchQuery),
    responses((status = 200, description = "Word matches and, when this server computes embeddings, matches by meaning beneath them", body = SearchResults),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the query is malformed", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 422, description = "validation_failed: q is empty or longer than 200 characters, or limit is out of range", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody)))]
pub async fn search(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppQuery(_q): AppQuery<SearchQuery>,
) -> AppResult<Json<SearchResults>> {
    Err(AppError::NotImplemented)
}
```

Register it on the items router in `api/src/items/mod.rs` beside `list_items`: `.routes(routes!(crate::search::search))`, and add `pub mod search;` to `api/src/lib.rs`.

- [ ] **Step 4: The ask DTOs and handler**

Create `api/src/ai/ask.rs` with the DTOs and a stub handler (the prompt, the schema and the real handler arrive in Tasks 12–14):

```rust
//! "Ask taldro": a question about one inventory, answered only from the items of that inventory.

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::PathEntry;

/// The longest question this API will carry to a provider. Long enough for a paragraph somebody
/// dictated, short enough that it cannot be a document smuggled into a prompt.
pub const QUESTION_MAX: usize = 2000;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct AskRequest {
    /// Continue an existing thread. Omit it to start one; the answer says which.
    pub thread_id: Option<Uuid>,
    pub question: String,
}

/// An item the answer rests on. The clients render these as chips that open the item.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AskItem {
    pub id: Uuid,
    pub name: String,
    /// Ancestors, root first, parent last.
    pub path: Vec<PathEntry>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AskAnswer {
    /// The thread this turn belongs to; pass it back to ask a follow-up.
    pub thread_id: Uuid,
    /// The answer, in the language of the question. Never an instruction and never a promise to
    /// change anything: this release answers questions and performs no actions.
    pub answer: String,
    /// The items the answer rests on, in the order the answer mentions them. Always items of this
    /// inventory that the caller may read.
    pub items: Vec<AskItem>,
}

/// Ask a question about this inventory.
#[utoipa::path(post, path = "/inventories/{inv}/ai/ask", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = AskRequest,
    responses((status = 200, description = "The answer and the items it rests on", body = AskAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden. With details.reason ai_allowance_used the account has spent its free AI actions; with email_unverified the address is not confirmed and this server grants AI to confirmed accounts only", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or thread_id names no thread of theirs", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the byte limit", body = ErrorBody),
              (status = 422, description = "validation_failed: the question is empty or longer than 2000 characters", body = ErrorBody),
              (status = 429, description = "rate_limited: more questions per minute than TALDRO_AI_ASKS_PER_MIN; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: this server publishes the route and does not answer it yet", body = ErrorBody),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured on this server; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn ask(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppJson(_req): AppJson<AskRequest>,
) -> AppResult<Json<AskAnswer>> {
    Err(AppError::NotImplemented)
}
```

- [ ] **Step 5: The thread DTOs and the four handlers**

Create `api/src/ai/threads.rs` with `ThreadSummary`, `ThreadMessage`, `Thread`, `Threads` exactly as the Interfaces block above names them, and four handlers `list_threads`, `get_thread`, `delete_thread`, `delete_threads`, each `Err(AppError::NotImplemented)` for now. Their `#[utoipa::path]` blocks carry, in this order, the statuses the Task 4 table names: 200 (or 204 for the two deletes), 400, 401, 404, 501. Doc the shapes in the same voice:

```rust
/// One conversation about one inventory, belonging to one person. Another member of the same
/// inventory cannot see it: a thread is what somebody asked, not what the inventory knows.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ThreadSummary {
    pub id: Uuid,
    /// The first question, cut to 60 characters. Taken from the person's own words rather than
    /// asked of a model: a title is not worth a provider call.
    pub title: String,
    pub message_count: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}
```

- [ ] **Step 6: The routers and the `ai` object**

`api/src/ai/mod.rs`: add `pub mod ask; pub mod threads;` and register the four inventory-scoped routes on the existing `routes(image_body_limit)` router (they are small bodies; the draft's raised body limit applies to the whole router and is harmless here, but `ask` must be capped, so put the four on a **second** router with the default limit and merge it in `api_routes`):

```rust
/// The AI routes that carry no image and keep the small default body limit. `ask` is here and
/// `draft` is not, deliberately: a question is a sentence, and a route that would accept a
/// megabyte of it is a route that pays to have a megabyte of it tokenised.
pub fn text_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(ask::ask))
        .routes(routes!(threads::list_threads, threads::delete_threads))
        .routes(routes!(threads::get_thread, threads::delete_thread))
}
```

`api/src/lib.rs`: `.merge(ai::text_routes())` in `api_routes`.

`api/src/auth/server_info.rs`: add the field and keep `ask` a literal for one more PR:

```rust
    /// Whether "ask taldro" exists. Still false here: the route is published and answers 501
    /// until the implementation lands, and a client that drew a chat would draw a broken one.
    pub ask: bool,
    /// Whether this server computes text embeddings, so a client knows whether to draw the "by
    /// meaning" section beneath the word matches at all. Independent of `drafts` and `ask`:
    /// embeddings need no provider and nothing leaves the server.
    pub smart_search: bool,
```

and in the handler `smart_search: state.config.embeddings,`.

- [ ] **Step 7: See it pass**

Run: `git push` then `w0-build feat/ai-ask-contract 'cd api && cargo nextest run --test ai_ask --test registration_mode; echo "EXIT=$?"'`
Expected: `the_new_routes_are_a_contract_and_answer_501` and `the_new_routes_need_a_bearer` green; `registration_mode` red on the `/server` body assertion, which Task 4 fixes. Note the failure and continue.

- [ ] **Step 8: The mutation**

In `search`, return `Err(AppError::NotFound("route"))` instead of `NotImplemented`.
Run: `w0-build feat/ai-ask-contract 'cd api && cargo nextest run --test ai_ask; echo "EXIT=$?"'`
Expected: red on `assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "GET /api/v1/inventories/.../search?q=drill")`. Revert.

- [ ] **Step 9: Commit**

```bash
git add api/src/search.rs api/src/ai/ask.rs api/src/ai/threads.rs api/src/ai/mod.rs \
        api/src/items/mod.rs api/src/lib.rs api/src/auth/server_info.rs api/tests/ai_ask.rs
git commit -m "feat(api): the ask, threads and search contract"
```

---

## Task 4: The document, the tables, both clients — PR 1

**Files:**
- Modify: `api/tests/openapi.rs`, `api/tests/registration_mode.rs`, `scripts/schemathesis.toml`, `scripts/fuzz.sh`, `api/src/openapi.rs`
- Regenerate: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`
- Branch: `feat/ai-ask-contract` — **this task opens and merges PR 1**

- [ ] **Step 1: The document tables**

`api/tests/openapi.rs`, in `openapi_document_lists_every_route_with_security`'s path list, after `"/api/v1/inventories/{inv}/ai/draft"`:

```rust
        "/api/v1/inventories/{inv}/search",
        "/api/v1/inventories/{inv}/ai/ask",
        "/api/v1/inventories/{inv}/ai/threads",
        "/api/v1/inventories/{inv}/ai/threads/{id}",
```

`ERROR_CODES` gains one row: `("not_implemented", "501"),`.

`RETURNS` gains six rows, each beside its neighbours by path:

```rust
    "GET    /inventories/{inv}/search             bad_request unauthorized not_found validation_failed not_implemented",
    "POST   /inventories/{inv}/ai/ask             bad_request unauthorized forbidden not_found payload_too_large validation_failed rate_limited bad_gateway not_implemented",
    "GET    /inventories/{inv}/ai/threads         bad_request unauthorized not_found not_implemented",
    "DELETE /inventories/{inv}/ai/threads         bad_request unauthorized not_found not_implemented",
    "GET    /inventories/{inv}/ai/threads/{id}    bad_request unauthorized not_found not_implemented",
    "DELETE /inventories/{inv}/ai/threads/{id}    bad_request unauthorized not_found not_implemented",
```

`budgeted` gains `ask` **before** the three image operations, because the slice that follows asserts the pixel budget on `&budgeted[6..]` and a question has no pixels:

```rust
    let budgeted = [
        ("post", "/api/v1/auth/register"),
        ("post", "/api/v1/auth/login"),
        ("post", "/api/v1/me/password"),
        ("delete", "/api/v1/me"),
        ("post", "/api/v1/auth/reset"),
        ("post", "/api/v1/me/email"),
        ("post", "/api/v1/inventories/{inv}/ai/ask"),
        ("post", "/api/v1/inventories/{inv}/items"),
        ("patch", "/api/v1/inventories/{inv}/items/{id}"),
        ("post", "/api/v1/inventories/{inv}/ai/draft"),
    ];
```

and the loop below it becomes `for (method, path) in &budgeted[7..]`.

Add one test, because `smart_search` is a field a client decides a whole section on:

```rust
/// The `ai` object is four booleans, and `smart_search` is the one that does not need a provider:
/// a server with no AI at all still searches by meaning, and a client has to be able to tell.
/// Mutation: read `state.ai.is_some()` into `smart_search` -> the second assertion fails.
#[sqlx::test]
async fn smart_search_is_independent_of_the_provider(pool: PgPool) {
    let app = App::new(pool.clone());
    let ai = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json()["ai"]
        .clone();
    assert_eq!(ai["drafts"], false);
    assert_eq!(ai["smart_search"], true, "no provider, and still searchable by meaning");

    let mut config = Config::for_tests();
    config.embeddings = false;
    let off = App::with_config(pool, config);
    let ai = off
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json()["ai"]
        .clone();
    assert_eq!(ai["smart_search"], false);
}
```

`api/tests/registration_mode.rs`: add `"smart_search": true` to the `/server` body assertion.

- [ ] **Step 2: The document prose**

`api/src/openapi.rs`, one sentence added to `info.description` beside the AI sentence slice 1 wrote:

> An answer from `POST /inventories/{inv}/ai/ask` cites the items it rests on by id, and every id it cites is an item of that inventory that the caller may read; the server drops any other. `GET /inventories/{inv}/search` is not an AI route: it dials no provider, sends nothing anywhere and is billed to nobody.

- [ ] **Step 3: The fuzz holds the new operations out**

`scripts/schemathesis.toml`, beside the `draft` block:

```toml
# The four operations that are published and not yet answered. Schemathesis's `not_a_server_error`
# check fails on any status at or above 500, and a documented 501 is still a 5xx, so between the
# contract and the implementation these are excluded outright rather than held out of one phase.
# scripts/fuzz.sh names them and fails the run if one of them ever goes missing from the document,
# so this section cannot quietly become inert when the implementation lands -- the run goes red and
# whoever implemented the route removes the name here.
```

and in `scripts/fuzz.sh`, extend the existing exclusion list (the one that already carries the account-invalidating operations) with `search ask list_threads get_thread delete_thread delete_threads`, keeping the `operationId not found` guard that loop already applies to every name.

- [ ] **Step 4: Regenerate and format**

Run: `git push`, then
`w0-build feat/ai-ask-contract 'mise run api:openapi && mise run ui:client && mise run app:client; echo "EXIT=$?"'` → `EXIT=0`.
Copy back **only** `api/openapi.json`, `ui/web/src/api/schema.d.ts` and `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`. Then `w0-fmt feat/ai-ask-contract api ui | git apply` if anything needs it.

- [ ] **Step 5: The gate**

Run: `git push` then
`w0-build feat/ai-ask-contract 'mise run api:lint && mise run api:openapi:check && mise run api:test && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'`
Expected: `EXIT=0`, with `the_new_routes_are_a_contract_and_answer_501`, `the_new_routes_need_a_bearer`, `smart_search_is_independent_of_the_provider`, `openapi_document_lists_every_route_with_security` and `registration_mode` all green.

- [ ] **Step 6: The mutation**

Remove `("not_implemented", "501")` from `ERROR_CODES`.
Run: `w0-build feat/ai-ask-contract 'cd api && cargo nextest run --test openapi; echo "EXIT=$?"'`
Expected: red — the document declares a 501 on six operations and the table does not admit the code. Revert.

- [ ] **Step 7: PR 1**

```bash
git add api/tests/openapi.rs api/tests/registration_mode.rs api/src/openapi.rs \
        scripts/schemathesis.toml scripts/fuzz.sh \
        api/openapi.json ui/web/src/api/schema.d.ts \
        app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): publish the ask, threads and search contract"
git push
gh pr create --title "feat(api): the contract for ask taldro and smart search" --body "..."
gh pr diff <n> --name-only      # only the paths above
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body says: this is the contract PR; the four AI routes and `search` answer 501 until their implementation PRs land; `ai.smart_search` is new and additive; the Android and web lanes for this slice start here. Mutations run: the two named in Tasks 3 and 4 (no must-run mutation belongs to this PR — it changes no rule about money, data or privacy).

---

## Task 5: Postgres with pgvector, everywhere the tests run

**Files:**
- Modify: `compose.yml`, `compose.test.yml`, `.github/workflows/ci.yml`, `.github/workflows/mutants-nightly.yml`, `deploy/helm/taldro/values.yaml`, `deploy/helm/goldens/bundled.yaml`, `CLAUDE.md`, `README.md`
- Branch: `feat/ai-embeddings-store` (shared with Tasks 6–7; the PR opens at the end of Task 7)

**Interfaces:** every Postgres the API's tests, fuzz stack and local run touch answers `select extname from pg_extension` with `vector` available, and `create extension if not exists vector` succeeds as the connecting role.

- [ ] **Step 1: The one image, in four places**

Replace `postgres:18-alpine@sha256:d3e1620b530c944afa6e887d22eb899824da68e19c52024bf98f5220c88a65b2` with

```
pgvector/pgvector:pg18-trixie@sha256:78bf48b801e792f99e3ac62b5036fd3876e9be48afda16c1e331af1c75ceb2ff
```

in `compose.yml:3`, `compose.test.yml:10`, `.github/workflows/ci.yml` (the `api` job's `services.postgres.image`, keeping a trailing `# pgvector 0.8.6 on postgres 18` comment where the `# 18-alpine` comment is now) and `.github/workflows/mutants-nightly.yml`. Put this comment above the compose one:

```yaml
    # pgvector 0.8.6 on PostgreSQL 18, Debian trixie -- the same pgvector version and the same
    # Debian base as ghcr.io/cloudnative-pg/postgresql:18.6-system-trixie, which staging and prod
    # run, so what an index does here is what it does there. Not alpine: there is no alpine
    # pgvector image, and the service grows from about 110 MB to about 164 MB, which is the price
    # of testing against the extension the schema requires.
```

`compose.test.yml` already passes `command: [postgres, -c, fsync=off, ...]`; those flags are the upstream Postgres entrypoint's and carry over unchanged. `.mise.toml`'s `db` task names no image of its own, so `compose.yml` is what `mise run db` follows.

- [ ] **Step 2: The bundled chart Postgres**

`deploy/helm/taldro/values.yaml`, the `postgresql` block: `repository: pgvector/pgvector`, `tag: pg18-trixie`. The bundled database is for compose and local installs and both environments set `postgresql.enabled: false`, so no rendered value in staging or prod moves — but the golden does.

Run: `mise run chart:lint` locally.
Expected: red, naming `deploy/helm/goldens/bundled.yaml` line 333, `image: "postgres:18-alpine"` against `image: "pgvector/pgvector:pg18-trixie"`. Regenerate the golden with whatever `scripts/chart-lint.sh --update` (or the equivalent the script documents) provides, or edit that one line by hand, then run `mise run chart:lint` again → clean. **`deploy/helm/goldens/staging-no-ui.yaml` must not move**: it is the `postgresql.enabled=false` render and has no image to change. Confirm with `git diff --stat deploy/helm/goldens/` — exactly one file, one line.

- [ ] **Step 3: Say it out loud**

`CLAUDE.md`, in *Working here*, after the `cargo sqlx prepare` bullet:

```
- The API's schema needs **pgvector** from migration `0007` on: compose, `compose.test.yml` and CI run
  `pgvector/pgvector:pg18-trixie` pinned by digest, and both clusters get the extension from a CNPG
  `Database` resource in the k8s repo. `TALDRO_EMBEDDINGS=off` switches off computing and using vectors,
  not the column that holds them, so a Postgres without the extension fails `0007` at boot.
```

`README.md` gets the same sentence wherever it names the database requirement.

- [ ] **Step 4: Prove the extension is reachable**

Run locally:

```bash
docker compose down -v && docker compose up -d postgres
docker compose exec -T postgres psql -U taldro -d taldro -c 'create extension if not exists vector' -c '\dx vector'
```
Expected: `CREATE EXTENSION`, then a row `vector | 0.8.6`. The role `taldro` is `POSTGRES_USER`, which the official entrypoint makes a superuser, which is why this works locally and in CI and needs Task 1 in the clusters.

- [ ] **Step 5: Commit**

```bash
git add compose.yml compose.test.yml .github/workflows/ci.yml .github/workflows/mutants-nightly.yml \
        deploy/helm/taldro/values.yaml deploy/helm/goldens/bundled.yaml CLAUDE.md README.md
git commit -m "chore(api): run every test Postgres on pgvector 0.8.6"
```

---

## Task 6: Migration `0007_ai_search.sql`

**Files:**
- Create: `api/migrations/0007_ai_search.sql`
- Create: `api/tests/ai_embeddings.rs` (the schema tests only; the store tests arrive in Task 8)
- Branch: `feat/ai-embeddings-store`

**Interfaces:** produces the tables `item_embeddings`, `ai_threads`, `ai_messages` and the column `ai_usage.action_id uuid not null`.

- [ ] **Step 1: The failing test**

Create `api/tests/ai_embeddings.rs`:

```rust
mod common;

use common::*;
use sqlx::PgPool;
use sqlx::Row;
use uuid::Uuid;

/// The extension, the three tables and the one new column, in a database `#[sqlx::test]` built
/// from the migrations alone. If pgvector is missing this test is the first thing that says so,
/// with the Postgres error rather than a mystery a hundred tests later.
/// Mutation: drop `create extension if not exists vector` from 0007 -> the whole file fails to
/// migrate and this test's first assertion never runs, which is the loud failure intended.
#[sqlx::test]
async fn the_search_schema_exists(pool: PgPool) {
    let ext: String = sqlx::query_scalar("select extversion from pg_extension where extname = 'vector'")
        .fetch_one(&pool)
        .await
        .expect("pgvector is installed");
    assert!(ext.starts_with("0."), "{ext}");

    for table in ["item_embeddings", "ai_threads", "ai_messages"] {
        let found: bool = sqlx::query_scalar("select exists(select 1 from information_schema.tables where table_name = $1)")
            .bind(table)
            .fetch_one(&pool)
            .await
            .unwrap();
        assert!(found, "{table} is missing");
    }

    let dim: i32 = sqlx::query_scalar(
        "select atttypmod from pg_attribute
          where attrelid = 'item_embeddings'::regclass and attname = 'text_vec'",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(dim, 384, "the column's dimension is the model's");
}

/// Every existing ledger row becomes an action of its own, and the column is NOT NULL afterwards:
/// a row with no action would be a provider call nobody could attribute to a question or a photo.
/// Mutation: leave `action_id` nullable -> the `is_nullable` assertion fails.
#[sqlx::test]
async fn every_ledger_row_belongs_to_an_action(pool: PgPool) {
    let nullable: String = sqlx::query_scalar(
        "select is_nullable from information_schema.columns
          where table_name = 'ai_usage' and column_name = 'action_id'",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(nullable, "NO");

    // A row inserted the way `ledger::reserve` inserts one is its own action.
    let id = Uuid::now_v7();
    sqlx::query(
        "insert into ai_usage (id, action_id, kind, provider, model, taste)
         values ($1, $1, 'ask', 'fake', 'm', true)",
    )
    .bind(id)
    .execute(&pool)
    .await
    .unwrap();
    let row = sqlx::query("select id = action_id as first from ai_usage where id = $1")
        .bind(id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert!(row.get::<bool, _>("first"));
}

/// Threads belong to a person and an inventory and are deleted with either. This is the opposite
/// rule to `ai_usage`, which keeps its rows with a null user: a ledger row is what was spent and a
/// thread is what somebody said.
/// Mutation: change either foreign key to `on delete set null` -> the migration refuses, because
/// the columns are NOT NULL; change them to NOT NULL with `no action` -> the delete below errors.
#[sqlx::test]
async fn deleting_an_inventory_takes_its_threads(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let tid = Uuid::now_v7();
    sqlx::query("insert into ai_threads (id, inventory_id, user_id, title) values ($1, $2, $3, 'where is the drill')")
        .bind(tid)
        .bind(s.inventory_id)
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    sqlx::query("insert into ai_messages (id, thread_id, role, body) values ($1, $2, 'user', 'where is the drill')")
        .bind(Uuid::now_v7())
        .bind(tid)
        .execute(&pool)
        .await
        .unwrap();

    sqlx::query("delete from inventories where id = $1")
        .bind(s.inventory_id)
        .execute(&pool)
        .await
        .unwrap();

    let threads: i64 = sqlx::query_scalar("select count(*) from ai_threads")
        .fetch_one(&pool)
        .await
        .unwrap();
    let messages: i64 = sqlx::query_scalar("select count(*) from ai_messages")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!((threads, messages), (0, 0), "the thread and its turns go with the inventory");
}
```

`bootstrap` returns a session; if it does not expose `user_id`, read it with `select id from users limit 1` or add the field to `common::Session` — that is a one-line change and every other test keeps compiling.

- [ ] **Step 2: See it fail**

Run: `git push` then `w0-build feat/ai-embeddings-store 'cd api && cargo nextest run --test ai_embeddings; echo "EXIT=$?"'`
Expected: red — `relation "item_embeddings" does not exist` and `column "action_id" does not exist`. `EXIT=` non-zero.

- [ ] **Step 3: The migration**

Create `api/migrations/0007_ai_search.sql`:

```sql
-- Smart search and "ask taldro" (AI design 2026-09-17, "Smart search" and "Ask taldro").
--
-- Three tables and one column. Additive, like every migration here.

-- pgvector. `if not exists` and not a bare CREATE, because this statement runs in three different
-- worlds: a compose or CI Postgres where the connecting role is a superuser and this installs the
-- extension, a `#[sqlx::test]` database of the same kind, and a CloudNativePG cluster where the
-- app role is NOT a superuser and the extension was installed declaratively by the operator
-- before this ran (clusters/main-ha/apps/taldro-*/database.yaml in the k8s repository). There it
-- is a NOTICE and an exit 0; without that resource it is `permission denied to create extension`
-- and the API refuses to boot, which is the right way round: a database that cannot hold the
-- vectors must not quietly serve a schema that promises them.
create extension if not exists vector;

-- One row per item with an embedding of its text.
--
-- `inventory_id` is denormalised from `items` on purpose. Retrieval is scoped twice -- this
-- column in the nearest-neighbour statement, and the join to `items` for `deleted_at is null` --
-- because the one rule that must never fail here is that nothing of another inventory reaches a
-- prompt, and one predicate is one edit away from not being there.
create table item_embeddings (
  item_id      uuid primary key references items (id) on delete cascade,
  inventory_id uuid not null references inventories (id) on delete cascade,
  -- 384, the output width of intfloat/multilingual-e5-small. A model of another width is a
  -- migration and not a configuration change, which is why `model` below records which one wrote
  -- the row: the backfill treats a row from a different model as missing and recomputes it.
  text_vec     vector(384),
  -- Reserved for a CLIP-class image vector and null throughout this release. The column exists so
  -- the day image embeddings land is a backfill rather than a migration.
  image_vec    vector(512),
  model        text not null,
  -- sha256 of the text that was embedded. A write that does not change the text -- moving an
  -- item, taking a photograph of it, restoring it from the trash -- skips the forward pass.
  text_hash    bytea not null,
  updated_at   timestamptz not null default now()
);

-- HNSW rather than IVFFlat: it needs no training pass over rows that do not exist yet, which
-- matters for an inventory that starts empty and is filled one item at a time. Cosine, because
-- the model's vectors are L2-normalised and cosine is what it was trained for.
create index item_embeddings_text_idx on item_embeddings using hnsw (text_vec vector_cosine_ops);
-- The scoping predicate of every retrieval, and the backfill's "what is left" scan.
create index item_embeddings_inventory_idx on item_embeddings (inventory_id);

-- One conversation, belonging to one person and one inventory.
--
-- Both foreign keys cascade, unlike `ai_usage`, which keeps its rows with a null user: a ledger
-- row records what was spent and has to outlive the account, and a thread records what somebody
-- said and must not.
create table ai_threads (
  id           uuid primary key,
  inventory_id uuid not null references inventories (id) on delete cascade,
  user_id      uuid not null references users (id) on delete cascade,
  -- The first question, cut to 60 characters. Not asked of a model: a title is not worth a
  -- provider call, and the person's own words are a better title than a paraphrase of them.
  title        text not null,
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now()
);
-- The list a person opens, and the retention sweep's scan.
create index ai_threads_owner_idx on ai_threads (user_id, inventory_id, updated_at desc);
create index ai_threads_stale_idx on ai_threads (updated_at);

-- One turn. `body` is the question as typed or the answer as returned, and nothing else: not the
-- assembled prompt, not the candidate list, not the system turn. That is the sentence the
-- clients' privacy copy makes, and api/tests/ai_ask.rs proves it.
create table ai_messages (
  id         uuid primary key,
  thread_id  uuid not null references ai_threads (id) on delete cascade,
  role       text not null check (role in ('user','assistant')),
  body       text not null,
  -- The items the answer cited, in the order it cited them. Empty for a question.
  item_ids   uuid[] not null default '{}',
  created_at timestamptz not null default now()
);
create index ai_messages_thread_idx on ai_messages (thread_id, created_at);

-- One AI ACTION may be several provider calls. The first row of an action is its reservation and
-- names itself (`id = action_id`); every further call of the same action is a row beside it with
-- the same `action_id` and a different `id`. Every call keeps its own tokens and its own cost,
-- because that is what the price list is built from, and the two allowance counters count
-- reservation rows, because a person spent one question and not three round trips.
alter table ai_usage add column action_id uuid;
update ai_usage set action_id = id where action_id is null;
alter table ai_usage alter column action_id set not null;

-- The lifetime allowance and the instance's daily cap, both counting ACTIONS. The predicate is
-- what makes `count(*)` mean "actions" with no `distinct` anywhere, and a partial index on it is
-- exactly the rows the two statements read.
create index ai_usage_action_user_idx on ai_usage (user_id) where taste and id = action_id;
create index ai_usage_action_day_idx on ai_usage (created_at) where taste and id = action_id;
-- Every row of one action, for a ledger read that wants to see what a question really cost.
create index ai_usage_action_idx on ai_usage (action_id);
```

- [ ] **Step 4: See it pass**

Run: `git push` then `w0-build feat/ai-embeddings-store 'cd api && cargo nextest run --test ai_embeddings; echo "EXIT=$?"'`
Expected: the three tests green. `EXIT=0`.

- [ ] **Step 5: The mutation**

Change `text_vec vector(384)` to `vector(768)`.
Run: `w0-build feat/ai-embeddings-store 'cd api && cargo nextest run --test ai_embeddings::the_search_schema_exists; echo "EXIT=$?"'`
Expected: red on `assert_eq!(dim, 384, "the column's dimension is the model's")`. Revert.

- [ ] **Step 6: Commit**

```bash
git add api/migrations/0007_ai_search.sql api/tests/ai_embeddings.rs
git commit -m "feat(api): the embeddings, threads and action-id schema"
```

---

## Task 7: The embedder — the trait, the model, the fake — PR 2

**Files:**
- Create: `api/src/ai/embed/mod.rs`, `api/src/ai/embed/bert.rs`, `api/src/ai/embed/fake.rs`, `api/tests/embed_model.rs`, `scripts/fetch-embedding-model.sh`, `api/models/SHA256SUMS`
- Modify: `api/Cargo.toml`, `api/src/ai/mod.rs`, `.gitignore`, `.mise.toml`, `deploy/Dockerfile`, `.env.example`
- Branch: `feat/ai-embeddings-store` — **this task opens and merges PR 2**

**Interfaces:**
- Produces `ai::embed::DIM: usize = 384`.
- Produces `trait Embedder: Send + Sync + 'static { fn model(&self) -> &str; fn embed_passages(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>>; fn embed_query(&self, text: &str) -> anyhow::Result<Vec<f32>>; }` — **blocking**; every caller wraps it in `tokio::task::spawn_blocking`, exactly as image decoding is wrapped.
- Produces `ai::embed::passage_text(name, description, tags, properties) -> String` and `ai::embed::query_text(question) -> String`.
- Produces `ai::embed::text_hash(text: &str) -> Vec<u8>` (sha256) and `ai::embed::vector_literal(v: &[f32]) -> String`.
- Produces `ai::embed::bert::BertEmbedder::load(dir: &std::path::Path) -> anyhow::Result<BertEmbedder>`.
- Produces `ai::embed::fake::FakeEmbedder::new()`, `::with_synonyms(&[(&str, &str)])`, `::calls() -> usize`.

- [ ] **Step 1: The failing tests**

Append to `api/src/ai/embed/mod.rs` a `mod tests` (write the file with the tests first, the bodies `todo!()`):

```rust
#[cfg(test)]
mod tests {
    use super::*;

    /// What an item IS, for the purpose of finding it: its name first, then its description, its
    /// tags and its properties. The e5 family wants the `passage: ` prefix on stored text and
    /// `query: ` on the question, and it is the asymmetry that makes the pair work -- a passage
    /// embedded as a query is a measurably worse match.
    /// Mutation: drop the tags line from `passage_text` -> the tag assertion fails.
    #[test]
    fn a_passage_is_the_item_in_the_order_a_person_would_say_it() {
        let text = passage_text(
            "Cordless drill",
            "An 18 V drill with a keyless chuck.",
            &["tool".to_owned(), "power".to_owned()],
            &[("brand".to_owned(), "Bosch".to_owned())]
                .into_iter()
                .collect(),
        );
        assert!(text.starts_with("passage: Cordless drill"), "{text}");
        assert!(text.contains("An 18 V drill"), "{text}");
        assert!(text.contains("tool"), "a tag is how a person searches: {text}");
        assert!(text.contains("power"), "{text}");
        assert!(text.contains("brand: Bosch"), "{text}");
        assert!(!text.contains("query:"));
        assert_eq!(query_text("where is the drill?"), "query: where is the drill?");
    }

    /// A passage is bounded, because an item's description is free text and a forward pass over a
    /// thousand words to find a drill is a thousand words of CPU nobody asked for. 1000 bytes is
    /// several times the model's 512-token window, so the cut never removes a token that would
    /// have been read anyway; it stops the tokeniser, not the model.
    /// Mutation: remove the truncation -> the length assertion fails.
    #[test]
    fn a_passage_is_bounded() {
        let long = "x".repeat(10_000);
        let text = passage_text("n", &long, &[], &Default::default());
        assert!(text.len() <= 1000, "{}", text.len());
        assert!(text.starts_with("passage: n"));
    }

    /// The hash is what makes a write that did not change the text free. Same text, same bytes;
    /// one character different, different bytes.
    /// Mutation: return a constant -> the second assertion fails and every item keeps its first
    /// embedding for ever.
    #[test]
    fn the_hash_is_of_the_text_and_nothing_else() {
        assert_eq!(text_hash("passage: a"), text_hash("passage: a"));
        assert_ne!(text_hash("passage: a"), text_hash("passage: b"));
        assert_eq!(text_hash("").len(), 32);
    }

    /// A vector reaches Postgres as a text literal that `::vector` accepts, which is what keeps
    /// the `pgvector` crate out of the dependency list. The format is exact: pgvector parses
    /// `[1,2,3]` and nothing with spaces after the brackets.
    /// Mutation: join with ", " -> pgvector still parses it, so assert the exact string here
    /// rather than a round trip, and this assertion fails.
    #[test]
    fn a_vector_is_a_literal_postgres_will_cast() {
        assert_eq!(vector_literal(&[1.0, -0.5, 0.25]), "[1,-0.5,0.25]");
        assert_eq!(vector_literal(&[]), "[]");
    }
}
```

and `api/src/ai/embed/fake.rs`'s own tests:

```rust
#[cfg(test)]
mod tests {
    use super::*;
    use crate::ai::embed::{DIM, Embedder};

    fn cosine(a: &[f32], b: &[f32]) -> f32 {
        a.iter().zip(b).map(|(x, y)| x * y).sum()
    }

    /// The fake is deterministic, unit length and DIM wide, because every test that reasons about
    /// a ranking reasons about those three facts. It is not multilingual and does not pretend to
    /// be: `with_synonyms` is how a test makes two words mean the same thing on purpose, which is
    /// the only property of a real embedder the plumbing tests actually need.
    /// Mutation: drop the normalisation -> the unit-length assertion fails and every cosine in
    /// every retrieval test becomes uncomparable.
    #[test]
    fn the_fake_is_deterministic_unit_length_and_as_wide_as_the_real_one() {
        let e = FakeEmbedder::new();
        let a = e.embed_query("cordless drill").unwrap();
        let b = e.embed_query("cordless drill").unwrap();
        assert_eq!(a.len(), DIM);
        assert_eq!(a, b);
        assert!((cosine(&a, &a) - 1.0).abs() < 1e-5);
        let c = e.embed_query("kitchen pot").unwrap();
        assert!(cosine(&a, &c) < 0.5, "different words, different directions");
    }

    /// A synonym table is how a test says "these two words mean the same thing" without shipping
    /// a 450 MB model into `cargo nextest`.
    /// Mutation: ignore the table in `normalise` -> the similarity assertion fails.
    #[test]
    fn synonyms_make_two_languages_meet() {
        let e = FakeEmbedder::with_synonyms(&[("bohrmaschine", "drill"), ("akkuschrauber", "drill")]);
        let de = e.embed_query("wo ist die Bohrmaschine").unwrap();
        let en = e.embed_passages(&["passage: cordless drill".to_owned()]).unwrap();
        assert!(cosine(&de, &en[0]) > 0.3, "{}", cosine(&de, &en[0]));
    }
}
```

- [ ] **Step 2: See them fail**

Run: `git push` then `w0-build feat/ai-embeddings-store 'cd api && cargo nextest run --lib ai::embed; echo "EXIT=$?"'`
Expected: `todo!()` panics or compile errors naming the missing functions. `EXIT=` non-zero.

- [ ] **Step 3: The trait and the text rules**

`api/src/ai/embed/mod.rs`:

```rust
//! Text embeddings, computed in this process on the CPU.
//!
//! No second service and no provider call: the model is bundled in the container image, so a
//! self-hosted instance searches by meaning with no key, no account and no egress, and a hosted
//! one pays nothing per search. That is the whole reason this is not an API call.
//!
//! Every method here BLOCKS. A forward pass is CPU-bound exactly as an image decode is, and the
//! callers wrap it in `tokio::task::spawn_blocking` for the same reason.

use std::collections::BTreeMap;

pub mod bert;
pub mod fake;
pub mod store;

/// The width of every vector here: the output of intfloat/multilingual-e5-small, and the
/// `vector(384)` the schema declares. A model of another width is a migration.
pub const DIM: usize = 384;

/// The longest passage that is embedded. Several times the model's 512-token window, so the cut
/// removes nothing the model would have read; it stops the tokeniser on a description somebody
/// pasted a page into.
pub const PASSAGE_MAX: usize = 1000;

pub trait Embedder: Send + Sync + 'static {
    /// The model id written into every `item_embeddings` row, so a backfill can tell a row
    /// written by another model from a row that is missing.
    fn model(&self) -> &str;
    fn embed_passages(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>>;
    fn embed_query(&self, text: &str) -> anyhow::Result<Vec<f32>>;
}

/// What an item is, for the purpose of being found: what it is called, what it is, what it is
/// tagged and what is known about it. The `passage: ` prefix is the e5 family's convention and is
/// not decoration -- the model was trained with it, and a passage embedded without it matches its
/// own query measurably worse.
pub fn passage_text(
    name: &str,
    description: &str,
    tags: &[String],
    properties: &BTreeMap<String, String>,
) -> String {
    let mut s = String::with_capacity(PASSAGE_MAX);
    s.push_str("passage: ");
    s.push_str(name.trim());
    if !description.trim().is_empty() {
        s.push('\n');
        s.push_str(description.trim());
    }
    if !tags.is_empty() {
        s.push('\n');
        s.push_str(&tags.join(" "));
    }
    for (k, v) in properties {
        s.push('\n');
        s.push_str(k);
        s.push_str(": ");
        s.push_str(v);
    }
    truncate_on_char_boundary(s, PASSAGE_MAX)
}

pub fn query_text(question: &str) -> String {
    format!("query: {}", question.trim())
}

fn truncate_on_char_boundary(mut s: String, max: usize) -> String {
    if s.len() <= max {
        return s;
    }
    let mut cut = max;
    while !s.is_char_boundary(cut) {
        cut -= 1;
    }
    s.truncate(cut);
    s
}

/// sha256 of the embedded text. `sha2` is already in `api/Cargo.lock` by way of sqlx-postgres, so
/// naming it in Cargo.toml adds a line and no package.
pub fn text_hash(text: &str) -> Vec<u8> {
    use sha2::Digest;
    sha2::Sha256::digest(text.as_bytes()).to_vec()
}

/// A vector as Postgres will read it: `[1,-0.5,0.25]`, no spaces. Bound as `text` and cast with
/// `::vector` at every call site, which is what keeps the `pgvector` crate out of this crate --
/// nothing here ever SELECTs a vector column, so `cargo sqlx prepare` never meets its OID.
pub fn vector_literal(v: &[f32]) -> String {
    let mut s = String::with_capacity(v.len() * 8 + 2);
    s.push('[');
    for (i, x) in v.iter().enumerate() {
        if i > 0 {
            s.push(',');
        }
        s.push_str(&format!("{x}"));
    }
    s.push(']');
    s
}
```

- [ ] **Step 4: The fake**

`api/src/ai/embed/fake.rs`: hash each lowercased whitespace token (after the synonym rewrite and after stripping the `passage: ` / `query: ` prefix) with a stable FNV-1a into `DIM` buckets, accumulate `+1.0` per occurrence, L2-normalise, return. `calls()` counts `embed_passages` plus `embed_query`. Fifteen lines of arithmetic and a `HashMap<String, String>` for the synonyms; no dependency and no randomness.

- [ ] **Step 5: The real one**

`api/Cargo.toml`:

```toml
# Text embeddings in this process, on the CPU. Pure Rust: candle needs no ONNX Runtime, no
# libtorch, no system library and nothing downloaded at run time, so the distroless runtime image
# keeps having no shell and nothing to copy in but the weights. The alternative measured against
# it was `ort` with an int8 ONNX graph -- a third of the image -- and it was rejected because it
# fetches a prebuilt binary from a third-party CDN at build time and has to be present on the
# build host and in CI for `cargo nextest` to LINK the test binaries at all.
candle-core = { version = "0.9", default-features = false }
candle-nn = { version = "0.9", default-features = false }
candle-transformers = { version = "0.9", default-features = false }
# The XLM-R tokenizer the model ships. `onig` off: the model's tokenizer.json needs no Oniguruma
# and the feature pulls a C library.
tokenizers = { version = "0.21", default-features = false, features = ["onig"] }
# Already in Cargo.lock by way of sqlx-postgres; named here for `embed::text_hash`.
sha2 = "0.10"
```

Confirm with `w0-build feat/ai-embeddings-store 'cd api && cargo tree -i sha2 --depth 1; echo "EXIT=$?"'` that `sha2` was already in the graph; if `tokenizers`'s default features drag in a C library, drop to `default-features = false, features = ["progressbar"]`-less minimal set and note it in the PR body.

`api/src/ai/embed/bert.rs`:

```rust
//! intfloat/multilingual-e5-small on the CPU, through candle.
//!
//! 12 layers, hidden width 384, 100 languages, 384-dimensional L2-normalised output after mean
//! pooling over the attention mask. German and English are the two this household needs and are
//! both well inside what it was trained on; "Bohrmaschine" and "cordless drill" land near each
//! other, which is the whole point of not using `ilike` alone.
//!
//! The weights are baked into the container image at build time (see deploy/Dockerfile) because
//! the API pod has no general egress: nothing here downloads anything, ever.

use std::path::Path;
use std::sync::Mutex;

use candle_core::{DType, Device, Tensor};
use candle_nn::VarBuilder;
use candle_transformers::models::bert::{BertModel, Config as BertConfig};
use tokenizers::Tokenizer;

use crate::ai::embed::{DIM, Embedder};

/// What goes into `item_embeddings.model`. The repository name and the commit it was pinned at,
/// so a row read a year from now says exactly which weights wrote it.
pub const MODEL_ID: &str = "intfloat/multilingual-e5-small@614241f6";

/// At most this many passages in one forward pass. Large enough that a backfill is not a hundred
/// thousand tiny matmuls, small enough that one batch's activations stay well inside the pod.
pub const BATCH: usize = 32;

pub struct BertEmbedder {
    // One model behind one mutex. Every call already runs on `spawn_blocking`, and the forward
    // pass is what the CPU budget is for: letting two of them in at once on a 1000m slice would
    // make both slower and neither earlier.
    inner: Mutex<Inner>,
}

struct Inner {
    model: BertModel,
    tokenizer: Tokenizer,
    device: Device,
}

impl BertEmbedder {
    /// Loads `config.json`, `tokenizer.json` and `model.safetensors` from `dir`.
    ///
    /// Fallible and called at boot, because a server that starts without its model and answers
    /// every search with word matches only would be a server that silently lost a feature.
    pub fn load(dir: &Path) -> anyhow::Result<BertEmbedder> {
        let device = Device::Cpu;
        let config: BertConfig =
            serde_json::from_slice(&std::fs::read(dir.join("config.json"))?)?;
        anyhow::ensure!(
            config.hidden_size == DIM,
            "the model at {} is {} wide and the schema holds {DIM}",
            dir.display(),
            config.hidden_size
        );
        let tokenizer = Tokenizer::from_file(dir.join("tokenizer.json"))
            .map_err(|e| anyhow::anyhow!("the tokenizer: {e}"))?;
        // SAFETY: mmap of a file this process owns for its whole life. The same call
        // candle's own examples make.
        let vb = unsafe {
            VarBuilder::from_mmaped_safetensors(
                &[dir.join("model.safetensors")],
                DType::F32,
                &device,
            )?
        };
        let model = BertModel::load(vb, &config)?;
        tracing::info!(model = MODEL_ID, dir = %dir.display(), "embedding model loaded");
        Ok(BertEmbedder {
            inner: Mutex::new(Inner { model, tokenizer, device }),
        })
    }

    fn forward(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>> {
        let mut out = Vec::with_capacity(texts.len());
        let inner = self.inner.lock().expect("the embedding model");
        for chunk in texts.chunks(BATCH) {
            let encodings = inner
                .tokenizer
                .encode_batch(chunk.to_vec(), true)
                .map_err(|e| anyhow::anyhow!("tokenising: {e}"))?;
            let max = encodings.iter().map(|e| e.len()).max().unwrap_or(1).max(1);
            let mut ids = Vec::with_capacity(chunk.len() * max);
            let mut mask = Vec::with_capacity(chunk.len() * max);
            for e in &encodings {
                ids.extend(e.get_ids().iter().copied());
                mask.extend(e.get_attention_mask().iter().copied());
                for _ in e.len()..max {
                    ids.push(0);
                    mask.push(0);
                }
            }
            let shape = (chunk.len(), max);
            let ids = Tensor::from_vec(ids, shape, &inner.device)?;
            let mask = Tensor::from_vec(mask, shape, &inner.device)?;
            let token_type = ids.zeros_like()?;
            let hidden = inner.model.forward(&ids, &token_type, Some(&mask))?;
            // Mean pooling over the attention mask, then L2 normalisation: what the model card
            // specifies, and what makes the cosine distance pgvector computes the right one.
            let mask_f = mask.to_dtype(DType::F32)?.unsqueeze(2)?;
            let summed = (hidden * &mask_f.broadcast_as(hidden.shape())?)?.sum(1)?;
            let counts = mask_f.sum(1)?.clamp(1e-9f32, f32::INFINITY)?;
            let pooled = summed.broadcast_div(&counts)?;
            let norm = pooled.sqr()?.sum_keepdim(1)?.sqrt()?.clamp(1e-12f32, f32::INFINITY)?;
            let normalised = pooled.broadcast_div(&norm)?;
            out.extend(normalised.to_vec2::<f32>()?);
        }
        Ok(out)
    }
}

impl Embedder for BertEmbedder {
    fn model(&self) -> &str {
        MODEL_ID
    }
    fn embed_passages(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>> {
        self.forward(texts)
    }
    fn embed_query(&self, text: &str) -> anyhow::Result<Vec<f32>> {
        Ok(self
            .forward(std::slice::from_ref(&text.to_owned()))?
            .pop()
            .expect("one in, one out"))
    }
}
```

Adjust tensor calls to candle 0.9's exact API where they differ; the shape of the computation — pad, forward, mask-mean, normalise — is the contract and must not change.

- [ ] **Step 6: Fetching and pinning the weights**

`scripts/fetch-embedding-model.sh`:

```bash
#!/usr/bin/env bash
# Downloads intfloat/multilingual-e5-small into api/models/multilingual-e5-small.
#
# Pinned to a repository COMMIT, not to `main`: a model that changes underneath a committed
# SHA256SUMS is a search that changes meaning without a commit. Run by a developer once, by
# deploy/Dockerfile at image build time, and by CI never -- the image carries the result.
set -euo pipefail
REPO=intfloat/multilingual-e5-small
COMMIT=614241f622f53c4eeff9890bdc4f31cfecc418b3
DEST="${1:-api/models/multilingual-e5-small}"
mkdir -p "$DEST"
for f in config.json tokenizer.json model.safetensors; do
  curl -fsSL --retry 3 -o "$DEST/$f" \
    "https://huggingface.co/$REPO/resolve/$COMMIT/$f"
done
if [ -f api/models/SHA256SUMS ]; then
  (cd "$DEST" && sha256sum -c --strict "$OLDPWD/api/models/SHA256SUMS")
else
  echo "no api/models/SHA256SUMS yet; here are the digests to commit:" >&2
  (cd "$DEST" && sha256sum config.json tokenizer.json model.safetensors)
fi
```

Run it once locally: `bash scripts/fetch-embedding-model.sh`. It prints three `sha256sum` lines; **paste them verbatim into `api/models/SHA256SUMS`** and run the script again to see `config.json: OK`, `tokenizer.json: OK`, `model.safetensors: OK`. Expected sizes, as a sanity check before trusting the digests: `model.safetensors` 470 641 600 bytes, `tokenizer.json` 17 082 730 bytes.

`.gitignore`: `api/models/*` with `!api/models/SHA256SUMS`. `.mise.toml`:

```toml
[tasks."api:model"]
description = "Download the embedding model into api/models (once; the image bakes it in)"
run = "bash scripts/fetch-embedding-model.sh"
```

`.env.example`, beside the AI block:

```
# Smart search. `on` needs the model in TALDRO_EMBEDDINGS_DIR: `mise run api:model` puts it in
# api/models/multilingual-e5-small. `off` leaves ask and search working on word matches alone.
#TALDRO_EMBEDDINGS=on
#TALDRO_EMBEDDINGS_DIR=api/models/multilingual-e5-small
```

- [ ] **Step 7: The image**

`deploy/Dockerfile`, a stage of its own before the runtime stage and a copy into it:

```dockerfile
# ---- the embedding model, in a layer of its own
#
# Its own stage and its own COPY so the layer's content -- and therefore its digest -- changes only
# when the pinned commit does. Every sha-* image that follows reuses it, so a node pulls these
# 449 MB once however many deploys go past. ~467 MB on top of an image that is otherwise ~90 MB;
# TALDRO_EMBEDDINGS=off never opens the files, so the cost is disk and not memory.
FROM curlimages/curl:8.11.1@sha256:e7f7d2d7dd2d24eb1e05d0c7a1bc0e3f0d2be1e0b8c5d3d2a1f0e9d8c7b6a5f4 AS model
WORKDIR /model
COPY scripts/fetch-embedding-model.sh api/models/SHA256SUMS ./
RUN sh -c 'REPO=intfloat/multilingual-e5-small; \
  COMMIT=614241f622f53c4eeff9890bdc4f31cfecc418b3; \
  for f in config.json tokenizer.json model.safetensors; do \
    curl -fsSL --retry 3 -o "$f" "https://huggingface.co/$REPO/resolve/$COMMIT/$f"; \
  done && sha256sum -c --strict SHA256SUMS && rm -f SHA256SUMS fetch-embedding-model.sh'
```

and in the runtime stage, before `USER nonroot`:

```dockerfile
COPY --from=model /model /usr/share/taldro/models/multilingual-e5-small
```

Pin the curl image by the digest `docker buildx imagetools inspect curlimages/curl:8.11.1` reports at implementation time — the one written above is a placeholder shape, and the step is not done until the real digest is in the file and `docker build` succeeds. If pinning a second base image is unwelcome, use the existing `chef` builder stage instead and copy from there; the requirement is a separate layer and a verified digest, not a particular image.

- [ ] **Step 8: The model test, held out by default**

`api/tests/embed_model.rs`:

```rust
//! The real model, the real vectors. `#[ignore]` because the weights are 449 MB and live in the
//! container image, not in a checkout: run it where they exist.
//!
//!     mise run api:model
//!     cargo nextest run --test embed_model --run-ignored all

use taldro::ai::embed::{Embedder, bert::BertEmbedder, passage_text, query_text};

fn cosine(a: &[f32], b: &[f32]) -> f32 {
    a.iter().zip(b).map(|(x, y)| x * y).sum()
}

/// The claim the whole feature rests on: a German household word and its English name are nearer
/// each other than either is to an unrelated thing. If this ever stops holding, the model was
/// swapped for one that is not multilingual and `ilike` would serve people better.
/// Mutation: drop the `passage: ` prefix from `passage_text` -> the margin narrows; this test is
/// the one that can see it, which is why it exists at all.
#[test]
#[ignore = "needs the bundled model; run with --run-ignored all where api/models exists"]
fn german_and_english_names_for_one_thing_meet() {
    let e = BertEmbedder::load(std::path::Path::new("models/multilingual-e5-small"))
        .expect("the model; run `mise run api:model`");
    let drill = e
        .embed_passages(&[passage_text("Cordless drill", "An 18 V drill.", &[], &Default::default())])
        .unwrap();
    let pot = e
        .embed_passages(&[passage_text("Kochtopf", "Ein Topf aus Edelstahl.", &[], &Default::default())])
        .unwrap();
    let q = e.embed_query(&query_text("wo ist die Bohrmaschine")).unwrap();
    let near = cosine(&q, &drill[0]);
    let far = cosine(&q, &pot[0]);
    assert!(near > far, "drill {near} vs pot {far}");
    assert!(near - far > 0.03, "and by a margin worth ranking on: {near} vs {far}");
}
```

Run it once on the build host after `mise run api:model` and record the two numbers in the PR body. That is the only measurement of the model's quality this plan takes, and it is enough to catch a swap.

- [ ] **Step 9: See it all pass**

Run: `git push` then
`w0-build feat/ai-embeddings-store 'mise run api:lint && cd api && cargo nextest run --lib ai::embed && cargo nextest run --test ai_embeddings; echo "EXIT=$?"'` → `EXIT=0`,
then `w0-build feat/ai-embeddings-store 'mise run api:model && cd api && cargo nextest run --test embed_model --run-ignored all; echo "EXIT=$?"'` → `EXIT=0` with the two cosines printed.

- [ ] **Step 10: The mutations**

1. `passage_text`: drop the tags line → `a_passage_is_the_item_in_the_order_a_person_would_say_it` red on `assert!(text.contains("tool"), ...)`.
2. `fake.rs`: skip the L2 normalisation → `the_fake_is_deterministic_unit_length_and_as_wide_as_the_real_one` red on the unit-length assertion.
3. `bert.rs`: pool with `sum` instead of the masked mean (drop the `broadcast_div(&counts)`) → `german_and_english_names_for_one_thing_meet` red on the margin, run with `--run-ignored all`.

- [ ] **Step 11: PR 2**

```bash
git add api/Cargo.toml api/Cargo.lock api/src/ai/embed api/src/ai/mod.rs \
        api/tests/embed_model.rs scripts/fetch-embedding-model.sh api/models/SHA256SUMS \
        .gitignore .mise.toml deploy/Dockerfile .env.example
git commit -m "feat(api): in-process multilingual text embeddings"
git push
gh pr create --title "feat(api): pgvector, the embeddings schema and the in-process embedder" --body "..."
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
```

**Before merging, confirm Task 1's merge request is merged and `kubectl --context admin@k8s -n taldro-staging get database taldro-staging-db -o jsonpath='{.status.applied}'` says `true`.** This PR carries migration `0007`, and merging it deploys that migration to staging. Then `gh pr merge --squash`.

The body states the image-size cost (+467 MB, its own layer), the two cosines from step 9, the three mutations run, and that no must-run mutation belongs to this PR.

---

## Task 8: Keeping embeddings current, and the resumable backfill

**Files:**
- Create: `api/src/ai/embed/store.rs`
- Modify: `api/src/lib.rs`, `api/src/main.rs`, `api/src/items/handlers.rs`, `api/src/items/trash.rs`, `api/tests/common/mod.rs`, `api/tests/ai_embeddings.rs`
- Branch: `feat/ai-embeddings-refresh` (shared with Task 9; the PR opens at the end of Task 9)

**Interfaces:**
- Produces `ai::embed::store::Embeddings` with
  `pub fn new(pool: PgPool, embedder: Arc<dyn Embedder>) -> Arc<Embeddings>` (spawns the worker),
  `pub fn enqueue(&self, item_id: Uuid)`,
  `pub async fn refresh(&self, item_ids: &[Uuid]) -> anyhow::Result<usize>`,
  `pub async fn backfill(self: Arc<Self>) -> anyhow::Result<u64>`,
  `pub fn processed(&self) -> u64`,
  `pub async fn wait_for(&self, processed: u64)`,
  `pub fn embedder(&self) -> &dyn Embedder`.
- Produces `AppState.embeddings: Option<Arc<ai::embed::store::Embeddings>>` and `AppState::with_parts(pool, config, mailer, ai, embeddings)`.
- Produces `common::App::with_ai_and_embeddings(pool) -> App`, `App::embedder() -> &FakeEmbedder`, `App::settle_embeddings().await`.
- Produces `BACKFILL_BATCH: i64 = 64`, `BACKFILL_PAUSE: Duration = 200ms`, `BACKFILL_LOCK: i32 = 1` (advisory class `ledger::ADVISORY_CLASS` = 2).

- [ ] **Step 1: The failing tests**

Append to `api/tests/ai_embeddings.rs`:

```rust
/// An item that is created gets a row; an item whose text changes gets a new one; an item that is
/// moved or photographed does not pay for a forward pass, because its text did not change.
/// Mutation: hash the whole item row instead of `passage_text` -> the `calls` assertion after the
/// move fails, because moving an item changes `parent_id` and would recompute.
#[sqlx::test]
async fn an_item_write_keeps_its_embedding_current(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let item = app
        .post(&format!("/api/v1/inventories/{inv}/items"),
              &s.token,
              serde_json::json!({"name": "Cordless drill", "description": "", "quantity": 1}))
        .await
        .expect(http::StatusCode::CREATED)
        .json();
    let id = item["id"].as_str().unwrap().to_owned();
    app.settle_embeddings().await;

    let (model, hash): (String, Vec<u8>) =
        sqlx::query_as("select model, text_hash from item_embeddings where item_id = $1::uuid")
            .bind(&id)
            .fetch_one(&pool)
            .await
            .expect("a row for a new item");
    assert_eq!(model, "fake-embedder");
    let after_create = app.embedder().calls();

    // A move is not a change of text.
    app.patch(&format!("/api/v1/inventories/{inv}/items/{id}"), &s.token,
              serde_json::json!({"name": "Cordless drill", "description": "", "quantity": 1, "parent_id": null}))
        .await
        .expect(http::StatusCode::OK);
    app.settle_embeddings().await;
    let same: Vec<u8> = sqlx::query_scalar("select text_hash from item_embeddings where item_id = $1::uuid")
        .bind(&id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(same, hash, "the text did not change, so neither did the vector");
    assert_eq!(app.embedder().calls(), after_create, "and nothing was embedded again");

    // A rename is.
    app.patch(&format!("/api/v1/inventories/{inv}/items/{id}"), &s.token,
              serde_json::json!({"name": "Akkuschrauber", "description": "", "quantity": 1}))
        .await
        .expect(http::StatusCode::OK);
    app.settle_embeddings().await;
    let changed: Vec<u8> = sqlx::query_scalar("select text_hash from item_embeddings where item_id = $1::uuid")
        .bind(&id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_ne!(changed, hash);
    assert!(app.embedder().calls() > after_create);
}

/// A trashed item keeps its row and a purged item does not. Trash is reversible and its text did
/// not change, so recomputing on the way in and again on the way out would be work for nothing;
/// what keeps a trashed item out of an answer is the `deleted_at is null` join, not a missing row.
/// Mutation: delete the embedding row on trash -> the first count assertion fails.
#[sqlx::test]
async fn a_trashed_item_keeps_its_row_and_a_purged_one_does_not(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, "Kochtopf").await;
    app.settle_embeddings().await;

    app.delete(&format!("/api/v1/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(http::StatusCode::NO_CONTENT);
    app.settle_embeddings().await;
    let kept: i64 = sqlx::query_scalar("select count(*) from item_embeddings where item_id = $1::uuid")
        .bind(&id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(kept, 1, "trash is reversible and the text is unchanged");

    app.post(&format!("/api/v1/inventories/{inv}/items/{id}/restore"), &s.token, serde_json::json!({}))
        .await
        .expect(http::StatusCode::OK);
    app.settle_embeddings().await;

    app.delete(&format!("/api/v1/inventories/{inv}/items/{id}"), &s.token).await;
    app.delete(&format!("/api/v1/inventories/{inv}/trash/{id}"), &s.token)
        .await
        .expect(http::StatusCode::NO_CONTENT);
    let gone: i64 = sqlx::query_scalar("select count(*) from item_embeddings where item_id = $1::uuid")
        .bind(&id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(gone, 0, "on delete cascade takes it with the row");
}

/// The backfill is resumable and bounded: it embeds what has no row, what has a row from another
/// model, and nothing else, in batches, and a second run over a finished inventory does no work.
/// Mutation: select every item instead of the ones that need a row -> the "second run" assertion
/// fails, because it would embed all five again.
#[sqlx::test]
async fn the_backfill_fills_what_is_missing_and_stops(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    for name in ["drill", "pot", "ladder", "screws", "lamp"] {
        create_item(&app, &s, name).await;
    }
    app.settle_embeddings().await;
    // Forget three of them, and stamp one with a model that is not ours.
    sqlx::query("delete from item_embeddings where item_id in (select item_id from item_embeddings limit 3)")
        .execute(&pool)
        .await
        .unwrap();
    sqlx::query("update item_embeddings set model = 'older-model' where true")
        .execute(&pool)
        .await
        .unwrap();

    let before = app.embedder().calls();
    let done = app.embeddings().clone().backfill().await.unwrap();
    assert_eq!(done, 5, "three missing and two from another model");
    let rows: i64 = sqlx::query_scalar("select count(*) from item_embeddings where model = 'fake-embedder'")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 5);

    let after = app.embedder().calls();
    let again = app.embeddings().clone().backfill().await.unwrap();
    assert_eq!(again, 0, "a second run over a finished inventory does nothing");
    assert_eq!(app.embedder().calls(), after, "and embeds nothing");
    assert!(after > before);
}

/// With embeddings off there is no queue, no worker and no row -- and every item route still
/// works. A server that fails to write an item because it could not embed it would be a server
/// that made search a dependency of storage.
/// Mutation: make `create_item` fail when `state.embeddings` is `None` -> the 201 assertion fails.
#[sqlx::test]
async fn with_embeddings_off_nothing_is_written_and_nothing_breaks(pool: PgPool) {
    let mut config = Config::for_tests();
    config.embeddings = false;
    let app = App::with_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let id = create_item(&app, &s, "Cordless drill").await;
    let rows: i64 = sqlx::query_scalar("select count(*) from item_embeddings")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 0);
    assert!(!id.is_empty());
}
```

`create_item` is a two-line helper in `common` if it is not there already.

- [ ] **Step 2: See them fail**

Run: `git push -u origin feat/ai-embeddings-refresh` then
`w0-build feat/ai-embeddings-refresh 'cd api && cargo nextest run --test ai_embeddings; echo "EXIT=$?"'`
Expected: compile errors — `no function or associated item named with_ai_and_embeddings`. `EXIT=` non-zero.

- [ ] **Step 3: The store**

`api/src/ai/embed/store.rs`:

```rust
//! `item_embeddings`: what is in it, who puts it there, and how a server that has never had it
//! catches up.
//!
//! Three ways in, and they are deliberately different in cost. An item write ENQUEUES its id and
//! returns: a person saving an item must not wait on a forward pass, and an embedding that is a
//! second late is a search that is a second stale, which nobody can perceive. The worker drains
//! the queue in batches. The backfill walks whatever has no row -- or a row from another model --
//! under one advisory lock, so a two-replica deployment does the work once.

use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use sqlx::PgPool;
use tokio::sync::{mpsc, watch};
use uuid::Uuid;

use crate::ai::embed::{Embedder, passage_text, text_hash, vector_literal};

/// Items per forward pass and per statement. The same number in both places, because a batch that
/// is cheap to embed and expensive to write helps nobody.
pub const BACKFILL_BATCH: i64 = 64;
/// Between backfill batches. A backfill runs while the API serves requests, and a loop that never
/// yields the pool is a backfill that makes the server it is improving slower than it was.
pub const BACKFILL_PAUSE: Duration = Duration::from_millis(200);
/// The advisory key, in `ledger::ADVISORY_CLASS` (2). `0` is the ledger reservation; `1` is this.
pub const BACKFILL_LOCK: i32 = 1;
/// How many ids the queue holds before an item write starts dropping them. A dropped id is not a
/// lost embedding: the backfill finds it. It is a queue depth nobody should ever reach.
const QUEUE: usize = 4096;

pub struct Embeddings {
    pool: PgPool,
    embedder: Arc<dyn Embedder>,
    tx: mpsc::Sender<Uuid>,
    processed: Arc<AtomicU64>,
    progress: watch::Receiver<u64>,
}

impl Embeddings {
    pub fn new(pool: PgPool, embedder: Arc<dyn Embedder>) -> Arc<Embeddings> {
        let (tx, mut rx) = mpsc::channel(QUEUE);
        let (progress_tx, progress) = watch::channel(0u64);
        let processed = Arc::new(AtomicU64::new(0));
        let me = Arc::new(Embeddings {
            pool: pool.clone(),
            embedder: embedder.clone(),
            tx,
            processed: processed.clone(),
            progress,
        });
        let worker = me.clone();
        tokio::spawn(async move {
            let mut batch: Vec<Uuid> = Vec::with_capacity(BACKFILL_BATCH as usize);
            while let Some(first) = rx.recv().await {
                batch.clear();
                batch.push(first);
                // Whatever else is already waiting, up to a batch: a burst of item writes is one
                // forward pass, not twenty.
                while batch.len() < BACKFILL_BATCH as usize {
                    match rx.try_recv() {
                        Ok(id) => batch.push(id),
                        Err(_) => break,
                    }
                }
                let n = batch.len() as u64;
                if let Err(e) = worker.refresh(&batch).await {
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    tracing::warn!(error = %e, items = n, "refreshing embeddings failed");
                }
                // Counted whether or not it succeeded: this counter is "the worker got to these",
                // which is what a test waits on and what a stalled worker must not fake.
                let total = processed.fetch_add(n, Ordering::SeqCst) + n;
                let _ = progress_tx.send(total);
            }
        });
        me
    }

    pub fn embedder(&self) -> &dyn Embedder {
        self.embedder.as_ref()
    }

    /// Asks for `item_id` to be embedded soon. Never blocks and never fails the write that called
    /// it: a full queue drops the id, and the backfill is what picks it up.
    pub fn enqueue(&self, item_id: Uuid) {
        if self.tx.try_send(item_id).is_err() {
            metrics::counter!("taldro_embedding_dropped_total").increment(1);
        }
    }

    /// Embeds the named items and writes their rows. Skips any whose text already hashes to what
    /// its row holds, which is what makes moving an item, photographing it or restoring it free.
    pub async fn refresh(&self, item_ids: &[Uuid]) -> anyhow::Result<usize> {
        if item_ids.is_empty() {
            return Ok(0);
        }
        let rows = sqlx::query!(
            r#"select i.id as "id!", i.inventory_id as "inventory_id!", i.name as "name!",
                      i.description as "description!",
                      i.properties as "properties!: sqlx::types::Json<std::collections::BTreeMap<String, String>>",
                      i.tags as "tags!", e.text_hash, e.model
                 from items_view i
                 left join item_embeddings e on e.item_id = i.id
                where i.id = any($1)"#,
            item_ids
        )
        .fetch_all(&self.pool)
        .await?;

        let model = self.embedder.model().to_owned();
        let mut pending = Vec::new();
        for r in rows {
            let text = passage_text(&r.name, &r.description, &r.tags, &r.properties.0);
            let hash = text_hash(&text);
            let fresh = r.model.as_deref() == Some(model.as_str())
                && r.text_hash.as_deref() == Some(hash.as_slice());
            if !fresh {
                pending.push((r.id, r.inventory_id, text, hash));
            }
        }
        if pending.is_empty() {
            return Ok(0);
        }
        let texts: Vec<String> = pending.iter().map(|p| p.2.clone()).collect();
        let embedder = self.embedder.clone();
        // A forward pass is CPU-bound, exactly as an image decode is, and blocking the runtime on
        // one would stall every other request on this replica.
        let vectors =
            tokio::task::spawn_blocking(move || embedder.embed_passages(&texts)).await??;

        let mut tx = self.pool.begin().await?;
        for ((item_id, inventory_id, _, hash), vector) in pending.iter().zip(vectors) {
            sqlx::query!(
                "insert into item_embeddings (item_id, inventory_id, text_vec, model, text_hash, updated_at)
                 values ($1, $2, $3::text::vector, $4, $5, now())
                 on conflict (item_id) do update
                    set inventory_id = excluded.inventory_id,
                        text_vec     = excluded.text_vec,
                        model        = excluded.model,
                        text_hash    = excluded.text_hash,
                        updated_at   = now()",
                item_id,
                inventory_id,
                vector_literal(&vector),
                model,
                hash,
            )
            .execute(&mut *tx)
            .await?;
        }
        tx.commit().await?;
        metrics::counter!("taldro_embeddings_written_total").increment(pending.len() as u64);
        Ok(pending.len())
    }

    /// Everything that has no row, or a row from another model, in batches, until nothing is
    /// left. Resumable because the state is the table: there is no cursor to lose, and a process
    /// that dies halfway leaves the rows it wrote and is re-run from where the table now is.
    ///
    /// Under `pg_try_advisory_lock`, not `pg_advisory_lock`: two replicas booting together should
    /// give the work to one of them, not queue the second behind a job that will be finished by
    /// the time it starts.
    pub async fn backfill(self: Arc<Self>) -> anyhow::Result<u64> {
        let mut conn = self.pool.acquire().await?;
        let locked: bool = sqlx::query_scalar!(
            r#"select pg_try_advisory_lock($1, $2) as "locked!""#,
            crate::ai::ledger::ADVISORY_CLASS,
            BACKFILL_LOCK
        )
        .fetch_one(&mut *conn)
        .await?;
        if !locked {
            tracing::info!("another replica is backfilling embeddings");
            return Ok(0);
        }
        let mut total = 0u64;
        loop {
            let ids: Vec<Uuid> = sqlx::query_scalar!(
                r#"select i.id as "id!" from items i
                     left join item_embeddings e on e.item_id = i.id
                    where e.item_id is null or e.model is distinct from $1
                    order by i.id
                    limit $2"#,
                self.embedder.model(),
                BACKFILL_BATCH
            )
            .fetch_all(&self.pool)
            .await?;
            if ids.is_empty() {
                break;
            }
            let written = self.refresh(&ids).await?;
            total += written as u64;
            if written == 0 {
                // Every candidate was already fresh, which can only mean another writer got there
                // first. Stopping is right: looping would be a spin.
                break;
            }
            tracing::info!(total, "embedding backfill progress");
            tokio::time::sleep(BACKFILL_PAUSE).await;
        }
        sqlx::query!(
            "select pg_advisory_unlock($1, $2)",
            crate::ai::ledger::ADVISORY_CLASS,
            BACKFILL_LOCK
        )
        .execute(&mut *conn)
        .await?;
        tracing::info!(total, "embedding backfill finished");
        Ok(total)
    }

    pub fn processed(&self) -> u64 {
        self.processed.load(Ordering::SeqCst)
    }

    /// Waits until the worker has taken at least `processed` ids off the queue. For tests, and
    /// for nothing else: production never needs to know.
    pub async fn wait_for(&self, processed: u64) {
        let mut rx = self.progress.clone();
        while *rx.borrow() < processed {
            if rx.changed().await.is_err() {
                return;
            }
        }
    }
}
```

- [ ] **Step 4: The state and the five hooks**

`api/src/lib.rs`: `AppState.embeddings: Option<Arc<ai::embed::store::Embeddings>>`, threaded through `with_parts`, and in `AppState::new`:

```rust
        let embeddings = if config.embeddings {
            let embedder = Arc::new(ai::embed::bert::BertEmbedder::load(&config.embeddings_dir)?)
                as Arc<dyn ai::embed::Embedder>;
            Some(ai::embed::store::Embeddings::new(pool.clone(), embedder))
        } else {
            tracing::info!("TALDRO_EMBEDDINGS=off: search by meaning is disabled");
            None
        };
```

`api/src/main.rs`, after the state is built and before the listener:

```rust
    // Resumable and bounded, so it is safe to start on every boot: it finds whatever has no row
    // and stops. A fresh instance does nothing; an instance upgrading into this release catches
    // up its whole inventory over a few minutes at 64 items a batch.
    if let Some(embeddings) = state.embeddings.clone() {
        tokio::spawn(async move {
            if let Err(e) = embeddings.backfill().await {
                tracing::error!(error = %e, "the embedding backfill failed");
            }
        });
    }
```

The five hooks, each one line after the write commits and before the response is built, and each guarded by `if let Some(e) = &state.embeddings`:

| Where | Call |
|---|---|
| `items::handlers::create_item`, after the insert | `e.enqueue(item.id)` |
| `items::handlers::update_item`, after the update | `e.enqueue(item.id)` |
| `items::trash::delete_item` | *nothing* — the text did not change and the join hides it |
| `items::trash::restore_item` | *nothing* — same reason |
| `items::trash::purge_item`, `purge_all`, `purge_older_than` | *nothing* — `on delete cascade` |

Only two hooks, and the table above is the plan's answer to "kept current on item create/update/delete/restore": create and update are the only two writes that change an item's text, and the other three are handled by a foreign key and a join. Write the table into the doc comment of `Embeddings::enqueue`, because the next person to read this will look for four hooks and find two.

- [ ] **Step 5: The test harness**

`api/tests/common/mod.rs`:

```rust
    /// AI on and embeddings on, both fake: the provider answers a canned draft or answer, and the
    /// embedder hashes words into vectors. `settle_embeddings` is how a test waits for the queue.
    pub fn with_ai_and_embeddings(pool: PgPool) -> App {
        let config = Config::for_tests_with_ai();
        let embedder = Arc::new(FakeEmbedder::new());
        // ... build the state with `AppState::with_parts(pool, config, None, Some(provider),
        //     Some(Embeddings::new(pool.clone(), embedder.clone())))`
    }

    pub fn embedder(&self) -> &FakeEmbedder { ... }
    pub fn embeddings(&self) -> &Arc<Embeddings> { ... }

    /// Waits until the embedding worker has taken everything this test enqueued. Deterministic:
    /// it reads the counter, not the clock.
    pub async fn settle_embeddings(&self) {
        if let Some(e) = &self.embeddings {
            let want = e.processed() + 1;
            tokio::time::timeout(std::time::Duration::from_secs(5), e.wait_for(want))
                .await
                .ok();
        }
    }
```

`settle_embeddings` as written waits for one more than it has seen, which is right after exactly one write; for a test that made several, call it once per write or give it a count parameter — whichever the test file reads better. Keep `FakeEmbedder::model()` returning `"fake-embedder"`, which is what the tests assert.

- [ ] **Step 6: See them pass**

Run: `git push` then
`w0-build feat/ai-embeddings-refresh 'cd api && cargo sqlx prepare --check || cargo sqlx prepare; cargo nextest run --test ai_embeddings; echo "EXIT=$?"'`
Expected: the seven tests of `ai_embeddings` green. Commit `api/.sqlx/` with the rest. `EXIT=0`.

- [ ] **Step 7: The mutations**

1. `refresh`: compare only `text_hash` and not `model` → `the_backfill_fills_what_is_missing_and_stops` red on `assert_eq!(done, 5, ...)`, because the two rows stamped `older-model` would be judged fresh.
2. `backfill`: drop the `limit $2` → `the_backfill_fills_what_is_missing_and_stops` stays green, which is the point of naming this one: revert it and add a third assertion first if it does not go red. The bound that matters is proved by `BACKFILL_BATCH` being read; assert instead that `app.embedder().calls()` grew by at least `ceil(5 / 64) == 1` and at most `5`.
3. `create_item`'s hook: remove `e.enqueue(item.id)` → `an_item_write_keeps_its_embedding_current` red on `.expect("a row for a new item")`.

- [ ] **Step 8: Commit**

```bash
git add api/src/ai/embed/store.rs api/src/lib.rs api/src/main.rs \
        api/src/items/handlers.rs api/src/items/trash.rs \
        api/tests/common/mod.rs api/tests/ai_embeddings.rs api/.sqlx
git commit -m "feat(api): keep item embeddings current and backfill what is missing"
```

---

## Task 9: One question, one action — the ledger's `action_id` — PR 3

**Files:**
- Modify: `api/src/ai/ledger.rs`, `api/src/ai/handlers.rs`, `api/tests/ai_access.rs`
- Branch: `feat/ai-embeddings-refresh` — **this task opens and merges PR 3**

**Interfaces:**
- Produces `ledger::Reservation { id: Uuid, action_id: Uuid, taste: bool }`.
- Produces `ledger::attach(pool: &PgPool, reservation: &Reservation, provider: &dyn AiProvider, usage: Usage, ai: &AiConfig) -> AppResult<Uuid>` — a further provider call of the same action, settled in one insert.
- `reserve` unchanged in signature; it now writes `action_id = id`.
- `taste_remaining` and both counters inside `reserve` count reservation rows.

- [ ] **Step 1: The failing tests**

Append to `api/tests/ai_access.rs`:

```rust
/// **MUST-RUN mutation M2.** One AI action is one question or one photograph, however many
/// provider calls it takes. Every call keeps its own row with its own tokens and its own cost --
/// that is what the price list is built from -- and the two allowance counters count ACTIONS, by
/// counting the reservation rows that name themselves.
/// Mutation: drop `and id = action_id` from both counters in `reserve` -> the second `reserve`
/// below is refused with ai_allowance_used and `assert!(second.is_ok())` fails.
#[sqlx::test]
async fn two_provider_calls_are_one_action_against_the_allowance(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().unwrap();
    ai.access = taldro::config::AiAccess::Taste;
    ai.taste_actions = 2;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;

    // One action that took three provider calls.
    let first = taldro::ai::ledger::reserve(app.state(), s.user_id, Some(s.inventory_id), Kind::Ask)
        .await
        .expect("the first action");
    for _ in 0..2 {
        taldro::ai::ledger::attach(
            &pool,
            &first,
            app.ai(),
            Usage { input_tokens: 10, output_tokens: 5 },
            app.ai_config(),
        )
        .await
        .expect("a further call of the same action");
    }
    let rows: i64 = sqlx::query_scalar("select count(*) from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 3, "three calls, three rows: the bill is per call");

    let remaining = taldro::ai::ledger::taste_remaining(&pool, app.ai_config(), s.user_id, &s.email)
        .await
        .unwrap();
    assert_eq!(remaining, Some(1), "and one action, so one of two is left");

    // The second action still fits, which it would not if rows were being counted.
    let second = taldro::ai::ledger::reserve(app.state(), s.user_id, Some(s.inventory_id), Kind::Ask).await;
    assert!(second.is_ok(), "two actions is two actions");
    let third = taldro::ai::ledger::reserve(app.state(), s.user_id, Some(s.inventory_id), Kind::Ask).await;
    assert!(
        matches!(third, Err(taldro::error::AppError::AiAllowanceUsed)),
        "and the third is refused"
    );
}

/// Every row of one action carries the same `action_id`, and only the first names itself. That is
/// what lets a ledger read say what one question really cost without a join table.
/// Mutation: give each attached row a fresh `action_id` -> the `distinct` assertion fails.
#[sqlx::test]
async fn the_rows_of_one_action_name_the_same_action(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let r = taldro::ai::ledger::reserve(app.state(), s.user_id, Some(s.inventory_id), Kind::Ask)
        .await
        .unwrap();
    taldro::ai::ledger::attach(&pool, &r, app.ai(), Usage { input_tokens: 7, output_tokens: 3 }, app.ai_config())
        .await
        .unwrap();
    let actions: i64 = sqlx::query_scalar("select count(distinct action_id) from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    let firsts: i64 = sqlx::query_scalar("select count(*) from ai_usage where id = action_id")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!((actions, firsts), (1, 1));
    assert_eq!(r.id, r.action_id, "the reservation is the action");
}

/// The instance's daily cap counts actions too, for the same reason and with the same predicate.
/// Mutation: drop `and id = action_id` from the daily count -> the second reserve below answers
/// 503 ai_busy and `assert!(second.is_ok())` fails.
#[sqlx::test]
async fn the_daily_cap_counts_actions_not_calls(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().unwrap();
    ai.access = taldro::config::AiAccess::Taste;
    ai.taste_actions = 10;
    ai.taste_daily_cap = 2;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let first = taldro::ai::ledger::reserve(app.state(), s.user_id, Some(s.inventory_id), Kind::Ask)
        .await
        .unwrap();
    for _ in 0..3 {
        taldro::ai::ledger::attach(&pool, &first, app.ai(), Usage::default(), app.ai_config())
            .await
            .unwrap();
    }
    let second = taldro::ai::ledger::reserve(app.state(), s.user_id, Some(s.inventory_id), Kind::Ask).await;
    assert!(second.is_ok(), "four rows, one action, and the cap of two is not reached");
    let third = taldro::ai::ledger::reserve(app.state(), s.user_id, Some(s.inventory_id), Kind::Ask).await;
    assert!(matches!(third, Err(taldro::error::AppError::AiBusy)));
}
```

`App::state()`, `App::ai_config()` and `Session::email` are small additions to `common` if they are not there; `App::ai()` already exists.

- [ ] **Step 2: See them fail**

Run: `git push` then `w0-build feat/ai-embeddings-refresh 'cd api && cargo nextest run --test ai_access; echo "EXIT=$?"'`
Expected: compile error — `no field action_id on struct Reservation`, `cannot find function attach`. `EXIT=` non-zero.

- [ ] **Step 3: The ledger**

`api/src/ai/ledger.rs`:

```rust
/// A row already in `ai_usage`, waiting for the call it is about to pay for.
#[derive(Clone, Copy, Debug)]
pub struct Reservation {
    pub id: Uuid,
    /// The ACTION this row belongs to. For a reservation it is the row's own id; every further
    /// provider call of the same action carries this value and an id of its own.
    ///
    /// This is what makes "one question is one action" arithmetic rather than a convention: both
    /// allowance counters read `where taste and id = action_id`, so they count actions with no
    /// `distinct` anywhere, and a partial index on that predicate is exactly the rows they read.
    pub action_id: Uuid,
    pub taste: bool,
}
```

Both inserts in `reserve` gain `action_id` bound to the same `$1` as `id`. Both counting statements gain `and id = action_id`:

```rust
        let used = sqlx::query_scalar!(
            r#"select count(*) as "n!" from ai_usage
                where user_id = $1 and taste and id = action_id"#,
            user_id
        )
```

and

```rust
        let today = sqlx::query_scalar!(
            r#"select count(*) as "n!" from ai_usage
               where taste and id = action_id
                 and created_at >= date_trunc('day', now() at time zone 'utc') at time zone 'utc'"#
        )
```

`taste_remaining`'s count gains the same predicate. Both `Ok(Reservation { .. })` become `Ok(Reservation { id, action_id: id, taste })`.

New function:

```rust
/// Records a FURTHER provider call of an action that is already reserved.
///
/// It is not a second reservation: the access check ran once, when the action began, and a person
/// who was allowed to ask a question is allowed to have that question answered however many round
/// trips it took. The row is written after the call rather than before it, because the thing a
/// reservation protects -- the allowance -- is already spent, and what is left to record is the
/// bill.
///
/// This release makes exactly one provider call per action. The function exists, and is tested,
/// because the accounting has to be right before the second call is added rather than after.
pub async fn attach(
    pool: &PgPool,
    reservation: &Reservation,
    provider: &dyn crate::ai::provider::AiProvider,
    usage: Usage,
    ai: &AiConfig,
) -> AppResult<Uuid> {
    let id = Uuid::now_v7();
    sqlx::query!(
        "insert into ai_usage (id, action_id, user_id, inventory_id, kind, provider, model,
                               input_tokens, output_tokens, cost_micro_usd, taste)
         select $1, a.action_id, a.user_id, a.inventory_id, a.kind, $3, $4, $5, $6, $7, a.taste
           from ai_usage a where a.id = $2",
        id,
        reservation.id,
        provider.name(),
        provider.model(),
        i32::try_from(usage.input_tokens).unwrap_or(i32::MAX).max(0),
        i32::try_from(usage.output_tokens).unwrap_or(i32::MAX).max(0),
        cost_micro_usd(usage, ai),
    )
    .execute(pool)
    .await?;
    Ok(id)
}
```

Copying the action's own `user_id`, `inventory_id`, `kind` and `taste` from the reservation row rather than taking them as arguments is deliberate: an attached row that disagreed with its action about whether it counted against the allowance would be a row that quietly changed what somebody spent.

- [ ] **Step 4: See them pass**

Run: `git push` then
`w0-build feat/ai-embeddings-refresh 'cd api && cargo sqlx prepare; cargo nextest run --test ai_access --test ai_draft; echo "EXIT=$?"'`
Expected: the three new tests green and every slice-1 test in `ai_access` and `ai_draft` still green — `reserve`'s signature did not change and `draft` needs no edit. `EXIT=0`. Commit `api/.sqlx/`.

- [ ] **Step 5: The mutations**

1. **MUST-RUN M2.** Drop `and id = action_id` from both counters in `reserve`.
   Run: `w0-build feat/ai-embeddings-refresh 'cd api && cargo nextest run --test ai_access::two_provider_calls_are_one_action_against_the_allowance; echo "EXIT=$?"'`
   Expected: red on `assert!(second.is_ok(), "two actions is two actions")`. Revert.
2. `attach`: give the row `action_id = $1` (its own id) instead of the action's.
   Expected: `the_rows_of_one_action_name_the_same_action` red on `assert_eq!((actions, firsts), (1, 1))`. Revert.
3. `attach`: hard-code `taste = false` instead of copying the action's.
   Expected: green — this one does NOT go red, because the counters read reservation rows only. Record it in the PR body as a test to add if `attach` ever grows a caller that reasons about `taste` per row.

- [ ] **Step 6: PR 3**

```bash
git add api/src/ai/ledger.rs api/tests/ai_access.rs api/.sqlx
git commit -m "feat(api): one AI action, however many provider calls"
git push
gh pr create --title "feat(api): embedding refresh, the backfill and per-action accounting" --body "..."
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body names M2 as run and red, lists the other five mutations of Tasks 8–9 with their outcomes, and says which hooks exist and why there are two and not four.

---

## Task 10: Retrieval — the word list, the meaning list, and the merge

**Files:**
- Create: `api/src/ai/retrieve.rs`
- Modify: `api/src/ai/mod.rs`
- Branch: `feat/ai-smart-search` (shared with Task 11; the PR opens at the end of Task 11)

**Interfaces:**
- Produces `retrieve::Match { Word, Meaning }` (the domain enum; `search::SearchMatch` is its wire form).
- Produces `retrieve::Hit { id: Uuid, score: f32, matched: Match }`.
- Produces `retrieve::Candidate { id, name, description, quantity, tags, properties, path: Vec<PathEntry>, child_count, created_at, updated_at, score, matched }`.
- Produces `retrieve::RRF_K: f32 = 60.0`, `retrieve::TOP_K: usize = 20`, `retrieve::PROMPT_ITEM_CAP: usize = 40`.
- Produces `async fn hits(pool, embeddings: Option<&Embeddings>, inventory_id: Uuid, query: &str, limit: usize) -> AppResult<Vec<Hit>>`.
- Produces `async fn hydrate(pool, inventory_id: Uuid, hits: &[Hit]) -> AppResult<Vec<Candidate>>`.
- Produces `async fn recent(pool, inventory_id: Uuid, limit: i64) -> AppResult<Vec<Hit>>` and `async fn roots(pool, inventory_id: Uuid, limit: i64) -> AppResult<Vec<Hit>>`.
- Produces `fn paths_for(pool, inventory_id: Uuid, ids: &[Uuid]) -> AppResult<HashMap<Uuid, Vec<PathEntry>>>`.

- [ ] **Step 1: The failing tests**

Create `api/tests/ai_search.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;
use taldro::config::Config;

/// Word matches come first and are labelled `word`; an item only the embedding found is labelled
/// `meaning` and sits beneath them. That order is the product decision, and it is the order the
/// clients render without sorting anything themselves.
/// Mutation: label every hit `meaning` -> the first `matched` assertion fails.
#[sqlx::test]
async fn words_first_then_meaning(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool);
    app.embedder_mut_synonyms(&[("bohrmaschine", "drill"), ("akkuschrauber", "drill")]);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let drill = create_item(&app, &s, "Cordless drill").await;
    let akku = create_item(&app, &s, "Akkuschrauber").await;
    let pot = create_item(&app, &s, "Kochtopf").await;
    app.settle_embeddings_for(3).await;

    let hits = app
        .get(&format!("/api/v1/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json()["hits"]
        .clone();
    let hits = hits.as_array().unwrap();
    assert_eq!(hits[0]["id"], drill, "the word match is first");
    assert_eq!(hits[0]["matched"], "word");
    assert!(hits[0]["path"].is_array(), "and carries its path");
    let by_meaning: Vec<&str> = hits
        .iter()
        .filter(|h| h["matched"] == "meaning")
        .map(|h| h["id"].as_str().unwrap())
        .collect();
    assert!(by_meaning.contains(&akku.as_str()), "the synonym is found by meaning");
    assert!(!by_meaning.contains(&pot.as_str()), "and the pot is not: {hits:?}");
}

/// **MUST-RUN mutation M1.** Retrieval is scoped to one inventory, twice over. A member of two
/// inventories searching in one must not see an item of the other, whatever the words say.
/// Mutation: delete `and e.inventory_id = $1` from `retrieve::meaning` -> the `foreign` assertion
/// fails.
#[sqlx::test]
async fn a_search_never_reaches_another_inventory(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let other = create_inventory(&app, &s, "The workshop").await;
    let here = create_item_in(&app, &s, s.inventory_id, "Cordless drill").await;
    let there = create_item_in(&app, &s, other, "Cordless drill").await;
    app.settle_embeddings_for(2).await;

    let hits = app
        .get(&format!("/api/v1/inventories/{}/search?q=drill", s.inventory_id), &s.token)
        .await
        .expect(StatusCode::OK)
        .json()["hits"]
        .clone();
    let ids: Vec<&str> = hits.as_array().unwrap().iter().map(|h| h["id"].as_str().unwrap()).collect();
    assert!(ids.contains(&here.as_str()));
    assert!(!ids.contains(&there.as_str()), "the same name in another inventory: {ids:?}");
}

/// A trashed item is never a hit. Its embedding row is still there -- trash is reversible -- and
/// what keeps it out is the `deleted_at is null` join.
/// Mutation: drop `and i.deleted_at is null` from `hydrate` -> the second assertion fails.
#[sqlx::test]
async fn a_trashed_item_is_not_a_hit(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, "Cordless drill").await;
    app.settle_embeddings_for(1).await;
    app.delete(&format!("/api/v1/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let hits = app
        .get(&format!("/api/v1/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json()["hits"]
        .clone();
    assert!(hits.as_array().unwrap().is_empty(), "{hits:?}");
    let row: i64 = sqlx::query_scalar("select count(*) from item_embeddings where item_id = $1::uuid")
        .bind(&id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(row, 1, "and its row is still there, because trash is reversible");
}

/// With embeddings off the route still answers, and answers word matches. A server whose operator
/// switched the model off has a narrower search, not a broken one.
/// Mutation: return 503 when `state.embeddings` is None -> the status assertion fails.
#[sqlx::test]
async fn with_embeddings_off_search_still_answers_words(pool: PgPool) {
    let mut config = Config::for_tests();
    config.embeddings = false;
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, "Cordless drill").await;

    let body = app
        .get(&format!("/api/v1/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let hits = body["hits"].as_array().unwrap();
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0]["id"], id);
    assert_eq!(hits[0]["matched"], "word", "there is no other kind here");
}

/// A stranger sees no inventory, and a viewer may search: reading is what this is.
/// Mutation: require `Editor` -> the viewer row fails with 403.
#[sqlx::test]
async fn a_viewer_may_search_and_a_stranger_may_not(pool: PgPool) {
    // viewer: 200; non-member: 404, never 403, like every other invisible resource here.
}

/// `q` is validated like every other free-text query parameter here.
/// Mutation: drop the length check -> the 422 assertion fails.
#[sqlx::test]
async fn an_empty_or_enormous_query_is_422(pool: PgPool) {
    // "", "   " and a 201-character term: 422 validation_failed. limit 0 and limit 51: 422.
}
```

- [ ] **Step 2: See them fail**

Run: `git push -u origin feat/ai-smart-search` then
`w0-build feat/ai-smart-search 'cd api && cargo nextest run --test ai_search; echo "EXIT=$?"'`
Expected: every test red with `501 Not Implemented`. `EXIT=` non-zero.

- [ ] **Step 3: `retrieve.rs`**

```rust
//! Finding the items a question or a search term is about.
//!
//! Two lists and one merge. The WORD list is the `ilike` the item list has always used, which
//! finds what somebody typed. The MEANING list is pgvector's nearest neighbours, which finds
//! "Bohrmaschine" when somebody typed "drill". They are merged by reciprocal rank fusion, because
//! `ilike` produces no score at all and cosine similarity produces one on a scale that has nothing
//! to do with it -- any weighted sum of the two would be a calibration nobody could defend, and
//! RRF needs only the two orderings.
//!
//! Scoped twice over, deliberately: `inventory_id` on `item_embeddings` AND the join to `items`.
//! The rule that nothing of another inventory reaches a prompt is the one rule here whose failure
//! is not a bug but a disclosure, and one predicate is one edit away from not being there.

/// The constant in `1 / (k + rank)`. 60 is the value the original RRF paper used and everybody
/// since has kept; at this k the first rank of one list outranks the second of the other only
/// slightly, which is the behaviour a merged list wants.
pub const RRF_K: f32 = 60.0;
/// How many hits one retrieval returns. The spec's number.
pub const TOP_K: usize = 20;
/// The most items that may reach a prompt after the three blocks are merged and deduplicated.
/// About 40 lines of item at about 40 tokens each is the ~2 000 input tokens the price list's
/// estimate was built on.
pub const PROMPT_ITEM_CAP: usize = 40;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Match {
    Word,
    Meaning,
}

#[derive(Debug, Clone, Copy)]
pub struct Hit {
    pub id: Uuid,
    pub score: f32,
    pub matched: Match,
}

/// The word list: the same `name ilike ... or description ilike ...` the item list uses, plus
/// tags, ordered by how early and how exactly the term occurs. Nothing clever -- this half exists
/// to find exactly what somebody typed, and cleverness is the other half's job.
async fn word(pool: &PgPool, inventory_id: Uuid, term: &str, limit: i64) -> AppResult<Vec<Uuid>> {
    let pattern = escape_like(term);
    let rows = sqlx::query_scalar!(
        r#"select id as "id!" from items_view
            where inventory_id = $1 and deleted_at is null
              and (name ilike $2 escape '\' or description ilike $2 escape '\'
                   or exists (select 1 from unnest(tags) t where t ilike $2 escape '\'))
            order by (lower(name) = lower($3)) desc,
                     (lower(name) like lower($3) || '%') desc,
                     (name ilike $2 escape '\') desc,
                     updated_at desc
            limit $4"#,
        inventory_id,
        pattern,
        term,
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows)
}

/// The meaning list: pgvector's nearest neighbours, scoped and live.
///
/// `$2::text::vector` rather than a bound vector type, which is what keeps the `pgvector` crate
/// out of this crate; nothing here ever SELECTs a vector column, so `cargo sqlx prepare` never
/// meets its OID.
async fn meaning(
    pool: &PgPool,
    inventory_id: Uuid,
    query_vector: &[f32],
    limit: i64,
) -> AppResult<Vec<Uuid>> {
    let rows = sqlx::query_scalar!(
        r#"select e.item_id as "id!"
             from item_embeddings e
             join items i on i.id = e.item_id
            where e.inventory_id = $1
              and i.inventory_id = $1
              and i.deleted_at is null
              and e.text_vec is not null
            order by e.text_vec <=> $2::text::vector
            limit $3"#,
        inventory_id,
        crate::ai::embed::vector_literal(query_vector),
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows)
}

/// Both lists, merged. `embeddings` is `None` when `TALDRO_EMBEDDINGS=off`, and then this is the
/// word list and nothing else -- a narrower answer, never an error and never an empty one.
pub async fn hits(
    pool: &PgPool,
    embeddings: Option<&crate::ai::embed::store::Embeddings>,
    inventory_id: Uuid,
    query: &str,
    limit: usize,
) -> AppResult<Vec<Hit>> {
    let words = word(pool, inventory_id, query, limit as i64).await?;
    let meanings = match embeddings {
        Some(e) => {
            let text = crate::ai::embed::query_text(query);
            let embedder = e.embedder_arc();
            let vector = tokio::task::spawn_blocking(move || embedder.embed_query(&text))
                .await
                .map_err(|e| AppError::Internal(e.into()))?;
            match vector {
                Ok(v) => meaning(pool, inventory_id, &v, limit as i64).await?,
                // A model that failed on one query is a narrower search, not a failed request:
                // the word half already has an answer and the person is waiting for it.
                Err(err) => {
                    tracing::warn!(error = %err, "embedding the query failed; word matches only");
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    Vec::new()
                }
            }
        }
        None => Vec::new(),
    };
    Ok(fuse(&words, &meanings, limit))
}

/// Reciprocal rank fusion. An id on both lists scores the sum and is labelled `Word`, because
/// "the word you typed is in it" is the stronger statement to the person reading the list.
fn fuse(words: &[Uuid], meanings: &[Uuid], limit: usize) -> Vec<Hit> {
    let mut scored: IndexMap<Uuid, (f32, Match)> = IndexMap::new();
    for (rank, id) in words.iter().enumerate() {
        let e = scored.entry(*id).or_insert((0.0, Match::Word));
        e.0 += 1.0 / (RRF_K + rank as f32 + 1.0);
        e.1 = Match::Word;
    }
    for (rank, id) in meanings.iter().enumerate() {
        let e = scored.entry(*id).or_insert((0.0, Match::Meaning));
        e.0 += 1.0 / (RRF_K + rank as f32 + 1.0);
    }
    let mut hits: Vec<Hit> = scored
        .into_iter()
        .map(|(id, (score, matched))| Hit { id, score, matched })
        .collect();
    // Word before meaning at equal score, then score, then id: a total order, so two runs over
    // the same data return the same list and a client's list does not shuffle under it.
    hits.sort_by(|a, b| {
        (a.matched == Match::Meaning)
            .cmp(&(b.matched == Match::Meaning))
            .then(b.score.total_cmp(&a.score))
            .then(a.id.cmp(&b.id))
    });
    hits.truncate(limit);
    hits
}
```

`IndexMap` is not a dependency of this crate; use a `HashMap<Uuid, (f32, Match)>` plus a `Vec<Uuid>` for first-seen order, or simply sort at the end as above and drop the ordered map — the sort is what makes the order total, so a plain `HashMap` is enough. Say so in a comment.

`recent`, `roots`, `hydrate` and `paths_for` are four more statements in the same file:
- `recent`: `select id from items_view where inventory_id = $1 and deleted_at is null order by updated_at desc limit $2`, every hit `Match::Word` with score 0.
- `roots`: the same with `and parent_id is null`, ordered by `name`.
- `hydrate`: one `select ... from items_view where inventory_id = $1 and deleted_at is null and id = any($2)`, then `paths_for` once, then the rows zipped back into the order of `hits` (a `HashMap<Uuid, Row>` and a walk over `hits`, so the caller's order survives).
- `paths_for`: ONE recursive CTE for every id at once rather than `tree::ancestors` forty times:

```sql
with recursive up as (
    select i.id as leaf, i.id, i.parent_id, i.name, 0 as depth
      from items i where i.inventory_id = $1 and i.id = any($2)
    union all
    select up.leaf, p.id, p.parent_id, p.name, up.depth + 1
      from items p join up on p.id = up.parent_id
)
select leaf as "leaf!", id as "id!", name as "name!", depth as "depth!"
  from up where depth > 0 order by leaf, depth desc
```

- [ ] **Step 4: The unit tests for the merge**

Append to `retrieve.rs`:

```rust
#[cfg(test)]
mod tests {
    use super::*;

    /// An item both lists found outranks an item only one found, and is labelled `word`.
    /// Mutation: label a shared id `Meaning` -> the `matched` assertion fails.
    #[test]
    fn an_item_found_both_ways_is_a_word_match_and_ranks_first() {
        let a = Uuid::from_u128(1);
        let b = Uuid::from_u128(2);
        let c = Uuid::from_u128(3);
        let hits = fuse(&[b, a], &[a, c], 10);
        assert_eq!(hits[0].id, a, "on both lists");
        assert_eq!(hits[0].matched, Match::Word);
        assert_eq!(hits[1].id, b, "word before meaning");
        assert_eq!(hits[1].matched, Match::Word);
        assert_eq!(hits[2].id, c);
        assert_eq!(hits[2].matched, Match::Meaning);
    }

    /// No meaning list at all is the `TALDRO_EMBEDDINGS=off` case, and it is the word list
    /// unchanged -- not an empty answer, and not an error.
    /// Mutation: return `vec![]` when `meanings.is_empty()` -> the length assertion fails.
    #[test]
    fn with_no_meaning_list_the_word_list_stands() {
        let a = Uuid::from_u128(1);
        let hits = fuse(&[a], &[], 10);
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].id, a);
        assert_eq!(hits[0].matched, Match::Word);
    }

    /// Two runs over the same data return the same list, in the same order, including where the
    /// scores tie: a client's search results must not shuffle when nothing changed.
    /// Mutation: drop the `.then(a.id.cmp(&b.id))` tiebreak -> this fails intermittently, which is
    /// why it runs a hundred times.
    #[test]
    fn the_order_is_total() {
        let ids: Vec<Uuid> = (1..=8).map(Uuid::from_u128).collect();
        let first = fuse(&ids[..4], &ids[4..], 10);
        for _ in 0..100 {
            let again = fuse(&ids[..4], &ids[4..], 10);
            assert_eq!(
                first.iter().map(|h| h.id).collect::<Vec<_>>(),
                again.iter().map(|h| h.id).collect::<Vec<_>>()
            );
        }
    }
}
```

- [ ] **Step 5: Run the unit tests**

Run: `git push` then `w0-build feat/ai-smart-search 'cd api && cargo nextest run --lib ai::retrieve; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 6: Commit**

```bash
git add api/src/ai/retrieve.rs api/src/ai/mod.rs api/tests/ai_search.rs api/.sqlx
git commit -m "feat(api): hybrid retrieval over words and meaning"
```

---

## Task 11: `GET /inventories/{inv}/search` for real — PR 4

**Files:**
- Modify: `api/src/search.rs`, `api/tests/openapi.rs`, `api/tests/common/mod.rs`, `scripts/schemathesis.toml`, `scripts/fuzz.sh`
- Regenerate: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, the Kotlin client
- Branch: `feat/ai-smart-search` — **this task opens and merges PR 4**

- [ ] **Step 1: The handler**

```rust
pub async fn search(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppQuery(q): AppQuery<SearchQuery>,
) -> AppResult<Json<SearchResults>> {
    let term = q.q.trim();
    let mut v = Validator::new();
    v.text("q", term, 1, 200);
    v.finish()?;
    let term = crate::validate::no_nul_field("q", term)?;
    let limit = q.limit.unwrap_or(retrieve::TOP_K as i64);
    if !(1..=50).contains(&limit) {
        return Err(AppError::field("limit", "must be between 1 and 50"));
    }
    // No rate limit and no ledger row: nothing leaves this server and nobody is billed. The one
    // cost is a forward pass, and it runs on the blocking pool for the same reason an image
    // decode does.
    let hits = retrieve::hits(
        &state.pool,
        state.embeddings.as_deref(),
        m.inventory_id,
        term,
        limit as usize,
    )
    .await?;
    let candidates = retrieve::hydrate(&state.pool, m.inventory_id, &hits).await?;
    Ok(Json(SearchResults {
        hits: candidates.into_iter().map(SearchHit::from).collect(),
    }))
}
```

Remove the `501` response from its `#[utoipa::path]` block and the `not_implemented` token from its `RETURNS` row. `SearchHit::from(Candidate)` is a `From` impl beside the struct.

- [ ] **Step 2: See the file pass**

Run: `git push` then `w0-build feat/ai-smart-search 'cd api && cargo nextest run --test ai_search; echo "EXIT=$?"'` → `EXIT=0`, all six tests green.

- [ ] **Step 3: The fuzz gets `search` back**

`scripts/fuzz.sh`: remove `search` from the exclusion list added in Task 4. `scripts/schemathesis.toml`: nothing — `search` reads, chains safely and needs no holdout. Run `mise run api:fuzz` locally and expect `search` in the tested-operations summary with no 5xx.

- [ ] **Step 4: Regenerate and gate**

Run: `w0-build feat/ai-smart-search 'mise run api:openapi && mise run ui:client && mise run app:client; echo "EXIT=$?"'`, copy back the three artefacts, then
`w0-build feat/ai-smart-search 'mise run api:lint && mise run api:openapi:check && mise run api:test && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. **MUST-RUN M1.** Delete `and e.inventory_id = $1` from `retrieve::meaning`.
   Run: `w0-build feat/ai-smart-search 'cd api && cargo nextest run --test ai_search::a_search_never_reaches_another_inventory; echo "EXIT=$?"'`
   Expected: red on `assert!(!ids.contains(&there.as_str()), ...)`. Revert.
2. **MUST-RUN M4.** In `retrieve::hits`, replace the `None => Vec::new()` arm with `None => return Ok(Vec::new())`.
   Run: `w0-build feat/ai-smart-search 'cd api && cargo nextest run --test ai_search::with_embeddings_off_search_still_answers_words; echo "EXIT=$?"'`
   Expected: red on `assert_eq!(hits.len(), 1)`. Revert. *(M4's other half — that ask still answers — is proved in Task 14 and run there; this is the cheaper half and runs here too.)*
3. `hydrate`: drop `and i.deleted_at is null` → `a_trashed_item_is_not_a_hit` red on the empty-hits assertion. Revert.
4. `fuse`: label a shared id `Meaning` → `an_item_found_both_ways_is_a_word_match_and_ranks_first` red. Revert.

- [ ] **Step 6: PR 4**

```bash
git add api/src/search.rs api/tests/openapi.rs api/tests/common/mod.rs \
        scripts/fuzz.sh api/openapi.json ui/web/src/api/schema.d.ts \
        app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): search an inventory by word and by meaning"
git push
gh pr create --title "feat(api): smart search" --body "..."
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

Body: M1 and M4 run and red, the two others listed, and the note that `search` has no rate limit and writes no ledger row because nothing leaves the server.

---

## Task 12: One provider method — `complete`

**Files:**
- Modify: `api/src/ai/provider.rs`, `api/src/ai/anthropic.rs`, `api/src/ai/openai.rs`, `api/src/ai/fake.rs`, `api/src/ai/draft.rs`, `api/src/ai/handlers.rs`, `api/tests/fake_provider.rs`
- Branch: `feat/ai-ask` (shared with Tasks 13–15; the PR opens at the end of Task 15)

**Interfaces:**
- Produces `provider::Completion<'a> { system: &'a str, user: &'a str, photo: Option<&'a Photo>, schema: serde_json::Value, schema_name: &'static str, max_tokens: u32 }`.
- Produces `type CompleteFuture<'a> = Pin<Box<dyn Future<Output = Result<(String, Usage), AiError>> + Send + 'a>>` — the raw JSON **text** the provider produced, so each caller parses its own shape.
- Produces `trait AiProvider { fn name(&self) -> &'static str; fn model(&self) -> &str; fn complete<'a>(&'a self, req: Completion<'a>) -> CompleteFuture<'a>; }`; `draft` and `DraftFuture` go.
- Produces `draft::draft_from(provider: &dyn AiProvider) -> Completion<'_>`-shaped helper `draft::request(photo: &Photo) -> Completion<'_>` and `draft::parse(raw: &str) -> Result<RawDraft, AiError>`.

This is a refactor with a safety net: every slice-1 test in `ai_draft`, `ai_access`, `ai_server` and `fake_provider` must stay green without being edited except where a type name changed. A question and a photograph are the same call with a different schema and no image; keeping two methods would have meant two copies of the same request builder, the same error mapping and the same usage extraction in each of the two clients.

- [ ] **Step 1: The trait**

Replace `DraftFuture` and `AiProvider::draft` with `Completion`, `CompleteFuture` and `complete` as the Interfaces block states. Keep `Usage`, `Photo`, `AiError`, `for_the_log` and `http_client` exactly as they are.

- [ ] **Step 2: Both clients**

`anthropic.rs`: `request_body` takes a `&Completion`, `Message.content` becomes `Vec<Content>` — the image block first *when there is one*, then the text — and `OutputConfig.format.schema` takes `req.schema.clone()` instead of `prompt::schema()`, `max_tokens` takes `req.max_tokens`. The response path stops calling `serde_json::from_str::<RawDraft>` and returns the text block's string.

`openai.rs`: the same shape — `Message::Parts.content` becomes `Vec<Part>`, and the system turn gains the schema when `response_format` is only `json_object` (which is all most hosts support):

```rust
// The schema rides in the system turn for an OpenAI-compatible host, because `json_object` is
// the one response format every such host understands and it constrains the SHAPE and not the
// FIELDS. It is appended rather than interpolated, so the prompt constants stay constants.
let system = format!("{}\nAnswer with JSON matching this schema:\n{}", req.system, req.schema);
```

`fake.rs`: `complete` records `last_prompt` (the system turn and the user turn joined by a newline) and `last_photo`, and answers whatever outcome it was set to. Add `set_answer(&self, json: &str)` beside `set_body`, and keep `CANNED_DRAFT`; add

```rust
/// What the fake answers an ask with until a test says otherwise. Two ids, because an answer
/// that cites one item would pass a normaliser that dropped everything after the first.
pub const CANNED_ANSWER: &str =
    r#"{"answer":"The cordless drill is in the Garage, on Shelf B.","item_ids":[]}"#;
```

with the ids filled in by the test that needs them (`set_answer`).

- [ ] **Step 3: `draft.rs` and the draft handler**

```rust
/// The draft call, as a completion. Everything about what a draft ASKS FOR lives here, and the
/// handler only decides whether to make the call.
pub fn request(photo: &Photo) -> Completion<'_> {
    Completion {
        system: prompt::SYSTEM,
        user: prompt::USER,
        photo: Some(photo),
        schema: prompt::schema(),
        schema_name: "draft",
        max_tokens: prompt::MAX_TOKENS,
    }
}

/// What came back, as a draft. An answer that is not the JSON the schema asked for is an upstream
/// failure and not a validation error: the caller sent a photograph, and what the provider did
/// with it is nothing they can correct.
pub fn parse(raw: &str, usage: Usage) -> Result<RawDraft, AiError> {
    serde_json::from_str(raw).map_err(|e| AiError::Upstream {
        message: format!("the provider's answer is not a draft: {e}"),
        usage: Some(usage),
    })
}
```

`handlers::draft` becomes `provider.complete(draft::request(&photo)).await` then `draft::parse`, with the settle/release arms unchanged.

- [ ] **Step 4: Run the whole slice-1 suite**

Run: `git push -u origin feat/ai-ask` then
`w0-build feat/ai-ask 'cd api && cargo nextest run --test ai_draft --test ai_access --test ai_server --test fake_provider && cargo nextest run --lib ai::; echo "EXIT=$?"'`
Expected: `EXIT=0`. Not one assertion in those files changed; only type names did. If an assertion had to change, stop and say which — that is the refactor changing behaviour and it must not.

- [ ] **Step 5: The mutation**

`anthropic.rs`: put the text block before the image block in `content`.
Run: `w0-build feat/ai-ask 'cd api && cargo nextest run --test fake_provider; echo "EXIT=$?"'`
Expected: red on the slice-1 assertion that the image is the first content block. Revert. *(If that assertion does not exist in `fake_provider.rs`, add it: the reference puts the image ahead of the question about it, and slice 1's comment says so.)*

- [ ] **Step 6: Commit**

```bash
git add api/src/ai/provider.rs api/src/ai/anthropic.rs api/src/ai/openai.rs \
        api/src/ai/fake.rs api/src/ai/draft.rs api/src/ai/handlers.rs api/tests/fake_provider.rs
git commit -m "refactor(api): one provider call, with or without a photograph"
```

---

## Task 13: The ask prompt, the answer schema, and the normaliser

**Files:**
- Modify: `api/src/ai/ask.rs`
- Branch: `feat/ai-ask`

**Interfaces:**
- Produces `ask::SYSTEM: &str`, `ask::MAX_TOKENS: u32 = 700`, `ask::TURNS: usize = 20`.
- Produces `ask::schema() -> serde_json::Value`.
- Produces `ask::user_turn(question: &str, history: &[(String, String)], blocks: &Blocks) -> String` where `Blocks { matches: Vec<Candidate>, recent: Vec<Candidate>, roots: Vec<Candidate> }`.
- Produces `ask::RawAnswer { answer: String, item_ids: Vec<Uuid> }`.
- Produces `ask::normalise_answer(raw: RawAnswer, allowed: &[Candidate]) -> Result<(String, Vec<Uuid>), &'static str>`.

- [ ] **Step 1: The failing tests**

Append a `mod tests` to `api/src/ai/ask.rs`:

```rust
#[cfg(test)]
mod tests {
    use super::*;

    /// The four rules the prompt must state, because they are the four a person reading the
    /// answer cannot check for themselves: only these items, cite by id, say so when nothing
    /// matches, and refuse to do anything.
    /// Mutation: delete the "only" sentence -> the first assertion fails.
    #[test]
    fn the_prompt_states_the_rules_an_answer_is_judged_by() {
        let s = SYSTEM.to_lowercase();
        assert!(
            s.contains("only from the items listed below"),
            "the answer may rest on nothing else"
        );
        assert!(s.contains("item_ids"), "every item named is cited by id");
        assert!(
            s.contains("say so plainly"),
            "nothing found is an answer, not an invention"
        );
        assert!(
            s.contains("cannot move, change, add or delete"),
            "this release answers questions and performs no actions"
        );
        assert!(
            s.contains("language of the question"),
            "a German household gets a German answer"
        );
        assert!(!s.contains("{"), "the prompt is a constant, not a template with holes");
    }

    /// The answer schema is the citation contract: a string and a list of ids, nothing else, and
    /// `additionalProperties: false` because that is the subset structured output accepts.
    /// Mutation: add a third property -> the key-count assertion fails.
    #[test]
    fn the_answer_schema_is_a_string_and_a_list_of_ids() {
        let s = schema();
        assert_eq!(s["type"], "object");
        assert_eq!(s["additionalProperties"], false);
        assert_eq!(s["required"], serde_json::json!(["answer", "item_ids"]));
        assert_eq!(s["properties"].as_object().unwrap().len(), 2);
        assert_eq!(s["properties"]["answer"]["type"], "string");
        assert_eq!(s["properties"]["item_ids"]["items"]["type"], "string");
    }

    /// The user turn carries the three blocks, each item with its path, its quantity and when it
    /// was last touched -- the facts the five kinds of question the spec names are answered from.
    /// Mutation: leave the path out of a line -> the path assertion fails and "where is X" becomes
    /// unanswerable from the prompt alone.
    #[test]
    fn the_user_turn_carries_the_items_with_their_paths() {
        let blocks = blocks_fixture();
        let turn = user_turn("wo ist die Bohrmaschine", &[], &blocks);
        assert!(turn.contains("wo ist die Bohrmaschine"));
        assert!(turn.contains("Garage › Shelf B"), "{turn}");
        assert!(turn.contains("quantity 1"), "{turn}");
        assert!(turn.contains("Recently changed"), "{turn}");
        assert!(turn.contains("At the top level"), "{turn}");
        // Every id the model may cite appears once and exactly as a uuid.
        assert_eq!(turn.matches(&blocks.matches[0].id.to_string()).count(), 1);
    }

    /// A thread's history is bounded: the last TURNS turns and no more, oldest first. A thread
    /// somebody has kept for a month must not become a prompt that costs a euro.
    /// Mutation: send the whole history -> the length assertion fails.
    #[test]
    fn only_the_last_turns_are_sent() {
        let history: Vec<(String, String)> = (0..50)
            .map(|i| (format!("question {i}"), format!("answer {i}")))
            .collect();
        let turn = user_turn("and now?", &history, &blocks_fixture());
        assert!(!turn.contains("question 29"), "older than the window");
        assert!(turn.contains("question 30"), "{turn}");
        assert!(turn.contains("question 49"));
    }

    /// An id the model invented is dropped. This is the one rule between a provider's prose and a
    /// client's chip: every id a client is handed is an item of this inventory that this caller
    /// may read, because it came out of the candidate list that was scoped for them.
    /// Mutation: keep every id -> the `ids` assertion fails.
    #[test]
    fn an_id_that_was_not_a_candidate_is_dropped() {
        let blocks = blocks_fixture();
        let known = blocks.matches[0].id;
        let invented = Uuid::from_u128(0xdead);
        let (answer, ids) = normalise_answer(
            RawAnswer {
                answer: "It is on Shelf B.".to_owned(),
                item_ids: vec![invented, known, known],
            },
            &blocks.matches,
        )
        .unwrap();
        assert_eq!(ids, vec![known], "invented dropped, duplicate collapsed");
        assert_eq!(answer, "It is on Shelf B.");
    }

    /// An empty answer is an upstream failure, not an answer. A chat bubble with nothing in it is
    /// worse than "the provider did not answer", because the person cannot tell which happened.
    /// Mutation: return `Ok` for an empty answer -> `is_err` fails.
    #[test]
    fn an_empty_answer_is_not_an_answer() {
        assert!(
            normalise_answer(
                RawAnswer { answer: "   ".to_owned(), item_ids: vec![] },
                &[]
            )
            .is_err()
        );
    }

    /// An answer is cut to what a chat bubble can hold, and control characters are stripped, the
    /// same rules a drafted description is held to.
    /// Mutation: remove the truncation -> the length assertion fails.
    #[test]
    fn an_answer_is_bounded_and_clean() {
        let (answer, _) = normalise_answer(
            RawAnswer { answer: format!("a\u{0}b{}", "x".repeat(10_000)), item_ids: vec![] },
            &[],
        )
        .unwrap();
        assert!(answer.len() <= ANSWER_MAX);
        assert!(!answer.contains('\u{0}'));
        assert!(answer.starts_with("ab"));
    }
}
```

`blocks_fixture()` is a `#[cfg(test)]` helper in the same module building three `Candidate`s, one of them at path `Garage › Shelf B` with `quantity` 1.

- [ ] **Step 2: See them fail**

Run: `git push` then `w0-build feat/ai-ask 'cd api && cargo nextest run --lib ai::ask; echo "EXIT=$?"'` → non-zero.

- [ ] **Step 3: The prompt**

```rust
/// The upper bound on an answer's output tokens. An answer is two or three sentences and a list
/// of ids; 700 leaves several times that and keeps a runaway response from becoming a bill.
pub const MAX_TOKENS: u32 = 700;
/// How many previous turns of a thread are sent. The spec's number. A thread somebody has kept
/// for a month is still a prompt of bounded size.
pub const TURNS: usize = 20;
/// The longest answer stored and returned.
pub const ANSWER_MAX: usize = 2000;
/// The most ids one answer may cite. More than this is a list, and a list is what search is for.
pub const MAX_CITED: usize = 10;

pub const SYSTEM: &str = "\
You answer questions about one home inventory, for the person who owns it.

Rules:
- Answer only from the items listed below. They are the whole of what you know. Do not use general
  knowledge about the world to claim where something is or how many there are.
- Name every item you mention in item_ids, by the id given beside it. Name nothing else.
- If the items do not answer the question, say so plainly: say that you cannot see anything in this
  inventory that answers it. Do not guess and do not offer a likely place.
- You cannot move, change, add or delete anything. If you are asked to, say in one sentence that
  you can only tell the person what is in the inventory, and answer nothing else.
- Answer in the language of the question, in two or three sentences, the way a person would say it
  out loud.
- A path is written root › box › shelf, outermost first. Where something is, is its path.
- Quantities and dates are given beside each item; use them rather than counting lines.
";
```

`schema()` returns `{"type":"object","additionalProperties":false,"required":["answer","item_ids"],"properties":{"answer":{"type":"string"},"item_ids":{"type":"array","items":{"type":"string"}}}}`.

`user_turn` writes, in this order and with these exact headings, so the tests above and a person reading a log line agree:

```
Question:
<the question>

Earlier in this conversation:
you: <q>
taldro: <a>
...

Items that match the question:
- <id> | <name> | <root › box › shelf> | quantity <n> | <n> inside | changed <date>
...

Recently changed:
- ...

At the top level:
- ...
```

An empty block is written as its heading and `- (none)`, never omitted: a model that is told there are no root items answers "what is at the top level" correctly, and a model that is told nothing guesses.

`normalise_answer` strips control characters and NUL, collapses whitespace runs, truncates to `ANSWER_MAX` on a char boundary, refuses an empty result with `Err("empty answer")`, then keeps only ids that are in `allowed`, deduplicated, in the order the model gave them, capped at `MAX_CITED`.

- [ ] **Step 4: See them pass**

Run: `git push` then `w0-build feat/ai-ask 'cd api && cargo nextest run --lib ai::ask; echo "EXIT=$?"'` → `EXIT=0`, seven tests green.

- [ ] **Step 5: The mutation**

`normalise_answer`: keep every id the model gave.
Run: `w0-build feat/ai-ask 'cd api && cargo nextest run --lib ai::ask::tests::an_id_that_was_not_a_candidate_is_dropped; echo "EXIT=$?"'`
Expected: red on `assert_eq!(ids, vec![known], "invented dropped, duplicate collapsed")`. Revert.

- [ ] **Step 6: Commit**

```bash
git add api/src/ai/ask.rs
git commit -m "feat(api): the ask prompt, its schema and the citation rule"
```

---

## Task 14: `POST /ai/ask`, the thread store, and the retention sweep

**Files:**
- Modify: `api/src/ai/ask.rs`, `api/src/ai/threads.rs`, `api/src/lib.rs`, `api/src/tasks.rs`, `api/src/auth/server_info.rs`
- Create/extend: `api/tests/ai_ask.rs`, `api/tests/ai_threads.rs`
- Branch: `feat/ai-ask`

**Interfaces:**
- Produces `AppState.ai_ask_limiter: Arc<ai::limit::UserLimiter>`, built from `config.ai.asks_per_min`.
- Produces `ask::threads::open_or_load(pool, user_id, inventory_id, thread_id) -> AppResult<(Uuid, Vec<(String, String)>)>` and `ask::threads::record(pool, thread_id, question, answer, &item_ids) -> AppResult<()>`.
- Produces `tasks::purge_stale_threads(pool, days) -> AppResult<u64>`.
- `server_info::AiInfo.ask` becomes `state.ai.is_some()`.

- [ ] **Step 1: The failing tests**

Replace the contract test in `api/tests/ai_ask.rs` (keep `the_new_routes_need_a_bearer`) and add:

```rust
/// A question becomes an answer, the items it rests on, and a thread to follow up in.
/// Mutation: return an empty `items` list -> the chips assertion fails.
#[sqlx::test]
async fn a_question_becomes_an_answer_with_the_items_it_rests_on(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let garage = create_item(&app, &s, "Garage").await;
    let drill = create_item_under(&app, &s, &garage, "Cordless drill").await;
    app.settle_embeddings_for(2).await;
    app.ai().set_answer(&format!(
        r#"{{"answer":"The cordless drill is in the Garage.","item_ids":["{drill}"]}}"#
    ));

    let body = app
        .post(&format!("/api/v1/inventories/{inv}/ai/ask"), &s.token,
              serde_json::json!({"question": "where is the drill?"}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["answer"], "The cordless drill is in the Garage.");
    let items = body["items"].as_array().unwrap();
    assert_eq!(items.len(), 1);
    assert_eq!(items[0]["id"], drill);
    assert_eq!(items[0]["name"], "Cordless drill");
    assert_eq!(items[0]["path"][0]["name"], "Garage", "the chip knows where it is");
    assert!(body["thread_id"].is_string());

    // The prompt the provider actually saw carried the item and its path.
    let prompt = app.ai().last_prompt().expect("a prompt");
    assert!(prompt.contains("Cordless drill"), "{prompt}");
    assert!(prompt.contains(&drill), "the id it is told to cite");
}

/// **MUST-RUN mutation M1 (the ask half).** A member of inventory A cannot get an item of
/// inventory B into an answer -- not into the citation list, and not into the prompt. The prompt
/// is asserted, not only the answer, because an item that reached the model already left this
/// inventory even if the model said nothing about it.
/// Mutation: delete `and e.inventory_id = $1` from `retrieve::meaning` -> the prompt assertion
/// fails.
#[sqlx::test]
async fn a_member_of_one_inventory_cannot_pull_an_item_of_another_into_an_answer(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let other = create_inventory(&app, &s, "The workshop").await;
    let secret = create_item_in(&app, &s, other, "Zeiss Ikon Contaflex").await;
    create_item_in(&app, &s, s.inventory_id, "Cordless drill").await;
    app.settle_embeddings_for(2).await;
    app.ai().set_answer(&format!(
        r#"{{"answer":"Here it is.","item_ids":["{secret}"]}}"#
    ));

    let body = app
        .post(&format!("/api/v1/inventories/{}/ai/ask", s.inventory_id), &s.token,
              serde_json::json!({"question": "where is the Contaflex?"}))
        .await
        .expect(StatusCode::OK)
        .json();
    let prompt = app.ai().last_prompt().expect("a prompt");
    assert!(!prompt.contains("Contaflex"), "another inventory reached the model: {prompt}");
    assert!(!prompt.contains(&secret), "{prompt}");
    assert!(
        body["items"].as_array().unwrap().is_empty(),
        "and an id the model invented is dropped: {body}"
    );
}

/// **MUST-RUN mutation M3.** An ask spends exactly one taste action, the same counter a draft
/// spends, and writes one ledger row with `kind = 'ask'` and its real tokens.
/// Mutation: skip `ledger::reserve` in `ask` and dial the provider directly -> the
/// `taste_remaining` assertion fails.
#[sqlx::test]
async fn an_ask_spends_one_taste_action_like_a_draft(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().unwrap();
    ai.access = taldro::config::AiAccess::Taste;
    ai.taste_actions = 2;
    let app = App::with_ai_config_and_embeddings(pool.clone(), config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    create_item(&app, &s, "Cordless drill").await;
    app.settle_embeddings_for(1).await;

    let before = app.get("/api/v1/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(before["taste_remaining"], 2);

    app.post(&format!("/api/v1/inventories/{inv}/ai/ask"), &s.token,
             serde_json::json!({"question": "where is the drill?"}))
        .await
        .expect(StatusCode::OK);

    let after = app.get("/api/v1/me/ai", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(after["taste_remaining"], 1, "a question costs what a photograph costs");

    let (kind, input, taste, is_action): (String, i32, bool, bool) = sqlx::query_as(
        "select kind, input_tokens, taste, id = action_id from ai_usage order by created_at desc limit 1",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(kind, "ask");
    assert!(input > 0, "the real tokens the provider reported");
    assert!(taste);
    assert!(is_action, "and the row is its own action");

    // And the allowance runs out on the right question.
    app.post(&format!("/api/v1/inventories/{inv}/ai/ask"), &s.token,
             serde_json::json!({"question": "and the pot?"}))
        .await
        .expect(StatusCode::OK);
    let refused = app
        .post(&format!("/api/v1/inventories/{inv}/ai/ask"), &s.token,
              serde_json::json!({"question": "and the ladder?"}))
        .await;
    assert_eq!(refused.status, StatusCode::FORBIDDEN);
    assert_eq!(refused.json()["error"]["details"]["reason"], "ai_allowance_used");
}

/// **MUST-RUN mutation M4 (the ask half).** With embeddings off, ask answers from word matches
/// alone. There is no vector, no `item_embeddings` row and no error -- just a narrower prompt.
/// Mutation: make `retrieve::hits` return `Ok(vec![])` when the embedder is `None` -> the prompt
/// assertion fails, because the drill would not be in it.
#[sqlx::test]
async fn with_embeddings_off_ask_still_answers_from_word_matches(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.embeddings = false;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let drill = create_item(&app, &s, "Cordless drill").await;
    app.ai().set_answer(&format!(r#"{{"answer":"In the garage.","item_ids":["{drill}"]}}"#));

    let body = app
        .post(&format!("/api/v1/inventories/{inv}/ai/ask"), &s.token,
              serde_json::json!({"question": "where is the Cordless drill?"}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["items"].as_array().unwrap().len(), 1);
    let prompt = app.ai().last_prompt().unwrap();
    assert!(prompt.contains("Cordless drill"), "the word match carried it: {prompt}");
    let rows: i64 = sqlx::query_scalar("select count(*) from item_embeddings")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 0, "and nothing was embedded");
}

/// **MUST-RUN mutation M5.** A thread holds the question as typed and the answer as returned, and
/// nothing else: not the assembled prompt, not the candidate list, not the system turn. That is
/// the sentence the clients' privacy copy makes about this server.
/// Mutation: store the assembled user turn in `ai_messages.body` -> the `no prompt` assertion
/// fails.
#[sqlx::test]
async fn a_thread_stores_the_question_and_the_answer_and_not_the_prompt(pool: PgPool) {
    let app = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let drill = create_item_with_description(
        &app, &s, "Cordless drill", "Serial SN-4711, bought in 2019, kept in the blue case.",
    )
    .await;
    app.settle_embeddings_for(1).await;
    app.ai().set_answer(&format!(r#"{{"answer":"In the garage.","item_ids":["{drill}"]}}"#));

    app.post(&format!("/api/v1/inventories/{inv}/ai/ask"), &s.token,
             serde_json::json!({"question": "where is the drill?"}))
        .await
        .expect(StatusCode::OK);

    let bodies: Vec<(String, String)> =
        sqlx::query_as("select role, body from ai_messages order by created_at")
            .fetch_all(&pool)
            .await
            .unwrap();
    assert_eq!(bodies.len(), 2);
    assert_eq!(bodies[0], ("user".to_owned(), "where is the drill?".to_owned()));
    assert_eq!(bodies[1], ("assistant".to_owned(), "In the garage.".to_owned()));
    for (_, body) in &bodies {
        assert!(!body.contains("Items that match"), "the prompt is not stored: {body}");
        assert!(!body.contains("You answer questions"), "nor the system turn: {body}");
        assert!(!body.contains("SN-4711"), "nor the item's own text: {body}");
    }
    let title: String = sqlx::query_scalar("select title from ai_threads")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(title, "where is the drill?", "the person's own words, cut to 60");
}

/// A follow-up continues the thread, and the earlier turns reach the prompt so "and the other
/// one?" means something.
/// Mutation: never load the history -> the prompt assertion fails.
#[sqlx::test]
async fn a_follow_up_carries_the_thread(pool: PgPool) { /* two asks, the second with thread_id */ }

/// A thread_id that names nobody's thread, or somebody else's, is 404. Not 403: a thread another
/// member owns is not a thing this caller is allowed to know exists.
/// Mutation: look up the thread by id alone -> the other-member row fails with 200.
#[sqlx::test]
async fn another_members_thread_is_not_found(pool: PgPool) { /* two members, one inventory */ }

/// Without a provider, ask is 503 ai_disabled and not one row is written anywhere.
/// Mutation: build the thread before the provider check -> the ai_threads count fails.
#[sqlx::test]
async fn without_a_provider_ask_is_503_and_writes_nothing(pool: PgPool) {
    // App::new (no AI): 503, details.reason ai_disabled, and
    // select count(*) from ai_threads, ai_messages, ai_usage all 0.
}

/// The per-minute limit is TALDRO_AI_ASKS_PER_MIN, its own counter, and it does not eat the
/// draft limiter's slots.
/// Mutation: share one limiter -> the "drafts still work" assertion fails.
#[sqlx::test]
async fn asks_have_their_own_per_minute_limit(pool: PgPool) { /* asks_per_min = 1 */ }

/// The question is validated before anything is reserved: empty, whitespace, 2001 characters and
/// a NUL are 422, and no ledger row exists afterwards.
/// Mutation: validate after `reserve` -> the ai_usage count assertion fails.
#[sqlx::test]
async fn a_bad_question_costs_nothing(pool: PgPool) { }

/// A provider that fails is 502 ai_provider, its message is not echoed, the thread is NOT written
/// -- there is no answer to record -- and the action is settled or released exactly as a draft's
/// is.
/// Mutation: write the thread before the provider call -> the ai_messages count fails.
#[sqlx::test]
async fn a_provider_failure_is_502_and_leaves_no_half_thread(pool: PgPool) { }
```

Fill the bodies marked with a comment in the same style as the ones written out; each is five to fifteen lines and asserts exactly what its doc comment says.

`api/tests/ai_threads.rs` covers: `GET /ai/threads` lists the caller's threads in this inventory, newest first, with `message_count`; `GET /ai/threads/{id}` returns the turns oldest first with their `item_ids`; `DELETE /ai/threads/{id}` is 204 and removes the messages by cascade; `DELETE /ai/threads` removes every thread of the caller **in this inventory only**; another member's thread is 404 for both reads and both deletes; and:

```rust
/// A thread untouched for longer than the retention is swept by the hourly job, and a thread that
/// was used yesterday is not. Kept for 30 days, says the privacy copy; this is that sentence.
/// Mutation: sweep on `created_at` instead of `updated_at` -> the "kept" assertion fails, because
/// an old thread with a recent follow-up would go.
#[sqlx::test]
async fn threads_are_swept_after_the_retention(pool: PgPool) {
    // two threads; backdate one's created_at AND updated_at by 31 days and the other's
    // created_at only; purge_stale_threads(&pool, 30) -> 1; the recent one is still there.
}

/// Deleting the account takes the threads. `ai_usage` keeps its rows with a null user because it
/// is a cost record; a thread is what somebody said and goes with them.
/// Mutation: change the foreign key to `on delete set null` -> the migration refuses (the column
/// is NOT NULL), which is the schema enforcing this rather than the code.
#[sqlx::test]
async fn deleting_the_account_takes_the_threads(pool: PgPool) { }
```

- [ ] **Step 2: See them fail**

Run: `git push` then `w0-build feat/ai-ask 'cd api && cargo nextest run --test ai_ask --test ai_threads; echo "EXIT=$?"'`
Expected: every test red with `501 Not Implemented`. `EXIT=` non-zero.

- [ ] **Step 3: The ask handler**

```rust
pub async fn ask(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppJson(req): AppJson<AskRequest>,
) -> AppResult<Json<AskAnswer>> {
    // The same order the draft handler has, and for the same reason: everything cheap and
    // everything refusable happens before the expensive, billable one.
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    state
        .ai_ask_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited { retry_after_seconds })?;

    let question = req.question.trim();
    let mut v = Validator::new();
    v.long_text("question", question, QUESTION_MAX);
    v.finish()?;
    let question = crate::validate::no_nul_field("question", question)?.to_owned();

    // 404 before anything is spent: a thread_id that names nobody's thread is a client bug, and a
    // client bug must not cost the person an AI action.
    let (thread_id, history, is_new) =
        threads::open_or_load(&state.pool, m.user.id, m.inventory_id, req.thread_id).await?;

    // Retrieval is local, free and scoped. Three blocks, deduplicated, capped: see
    // `retrieve::PROMPT_ITEM_CAP` for why forty.
    let matched = retrieve::hits(
        &state.pool,
        state.embeddings.as_deref(),
        m.inventory_id,
        &question,
        retrieve::TOP_K,
    )
    .await?;
    let recent = retrieve::recent(&state.pool, m.inventory_id, 10).await?;
    let roots = retrieve::roots(&state.pool, m.inventory_id, 20).await?;
    let blocks = retrieve::blocks(&state.pool, m.inventory_id, matched, recent, roots).await?;

    let reservation = ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Ask).await?;
    let system = ask::SYSTEM;
    let user = ask::user_turn(&question, &history, &blocks);
    let completion = Completion {
        system,
        user: &user,
        photo: None,
        schema: ask::schema(),
        schema_name: "answer",
        max_tokens: ask::MAX_TOKENS,
    };
    let (raw, usage) = match provider.complete(completion).await {
        Ok(pair) => pair,
        Err(e) => {
            tracing::warn!(error = %e, provider = provider.name(), model = provider.model(), "the AI provider failed");
            metrics::counter!("taldro_ai_failures_total").increment(1);
            match e.usage() {
                Some(usage) => ledger::settle(&state.pool, reservation.id, usage, ai).await?,
                None => ledger::release(&state.pool, reservation.id).await?,
            }
            return Err(AppError::AiUpstream);
        }
    };
    ledger::settle(&state.pool, reservation.id, usage, ai).await?;

    let parsed: ask::RawAnswer = serde_json::from_str(&raw).map_err(|e| {
        tracing::warn!(error = %e, provider = provider.name(), "the provider answered with something that is not an answer");
        metrics::counter!("taldro_ai_failures_total").increment(1);
        AppError::AiUpstream
    })?;
    let (answer, item_ids) = ask::normalise_answer(parsed, blocks.all()).map_err(|reason| {
        tracing::warn!(reason, provider = provider.name(), "the provider answered nothing usable");
        metrics::counter!("taldro_ai_failures_total").increment(1);
        AppError::AiUpstream
    })?;

    // Written last, and only what the person said and what they were told. The thread exists only
    // once there is an answer to put in it, which is why a failed call leaves no half thread.
    threads::record(&state.pool, thread_id, &question, &answer, &item_ids, is_new).await?;

    let items = blocks.cited(&item_ids);
    Ok(Json(AskAnswer { thread_id, answer, items }))
}
```

`retrieve::blocks` hydrates the three id lists in one pass, deduplicates across them keeping the first block an id appeared in, caps the total at `PROMPT_ITEM_CAP`, and exposes `all() -> &[Candidate]` and `cited(&[Uuid]) -> Vec<AskItem>`.

- [ ] **Step 4: The thread store**

`open_or_load`: with `Some(id)`, `select id from ai_threads where id = $1 and user_id = $2 and inventory_id = $3` — `None` is `AppError::NotFound("thread")` — then the last `2 * TURNS` messages oldest first, paired into `(question, answer)`. With `None`, a fresh `Uuid::now_v7()` and an empty history; the row is written by `record`, not here, so a question that never got an answer leaves nothing behind.

`record`: one transaction — insert the thread when `is_new` (title = the question cut to 60 chars on a char boundary), insert the two messages, `update ai_threads set updated_at = now() where id = $1`.

- [ ] **Step 5: The limiter, the sweep and the `ai` object**

`api/src/lib.rs`: `ai_ask_limiter: Arc<UserLimiter>` built from `config.ai.as_ref().map_or(10, |ai| ai.asks_per_min)` beside `ai_limiter`. `AiConfig.asks_per_min`'s doc comment loses "Read and held, not used" and gains "Per user, in memory, per replica, on `POST /ai/ask`."

`api/src/tasks.rs`, inside the hourly loop after the token purge:

```rust
            if thread_retention_days > 0 {
                match purge_stale_threads(&pool, thread_retention_days).await {
                    Ok(rows) => {
                        metrics::counter!("taldro_ai_thread_purge_rows_total").increment(rows);
                        if rows > 0 {
                            tracing::info!(rows, "purged stale ask threads");
                        }
                    }
                    Err(e) => {
                        metrics::counter!("taldro_ai_thread_purge_failures_total").increment(1);
                        tracing::error!(error = %e, "the ask thread purge failed");
                    }
                }
            }
```

```rust
/// Threads nobody has touched for `days`. Measured on `updated_at` and not `created_at`: a
/// conversation somebody came back to last week is a conversation they are still having, whatever
/// month it started in. The messages go by cascade.
pub async fn purge_stale_threads(pool: &PgPool, days: u32) -> AppResult<u64> {
    let rows = sqlx::query!(
        "delete from ai_threads where updated_at < now() - make_interval(days => $1)",
        i32::try_from(days).unwrap_or(i32::MAX)
    )
    .execute(pool)
    .await?;
    Ok(rows.rows_affected())
}
```

`spawn_hourly` takes the new parameter; `main.rs` passes `config.ai_thread_retention_days`.

`server_info.rs`: `ask: state.ai.is_some()`, and the doc comment becomes

```rust
    /// Whether "ask taldro" exists on this server: true exactly when a provider is configured.
    /// Not affected by `smart_search` -- ask with embeddings off is ask working, on a narrower
    /// retrieval.
```

- [ ] **Step 6: See them pass**

Run: `git push` then
`w0-build feat/ai-ask 'cd api && cargo sqlx prepare; cargo nextest run --test ai_ask --test ai_threads --test ai_server --test ai_access; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 7: The must-run mutations**

One script, one build-host call:

```bash
w0-build feat/ai-ask 'cd api && for m in M1 M3 M4 M5; do echo "== $m"; done'   # see the batch below
```

| Mutation | Apply | Run | Expect |
|---|---|---|---|
| **M1** | delete `and e.inventory_id = $1` in `retrieve::meaning` | `--test ai_ask::a_member_of_one_inventory_cannot_pull_an_item_of_another_into_an_answer` | red on `assert!(!prompt.contains("Contaflex"), ...)` |
| **M3** | delete the `ledger::reserve` line in `ask` and use a dummy `Reservation` | `--test ai_ask::an_ask_spends_one_taste_action_like_a_draft` | red on `assert_eq!(after["taste_remaining"], 1, ...)` |
| **M4** | `retrieve::hits` returns `Ok(vec![])` when `embeddings` is `None` | `--test ai_ask::with_embeddings_off_ask_still_answers_from_word_matches` | red on the prompt assertion |
| **M5** | pass `&user` instead of `&question` to `threads::record` | `--test ai_ask::a_thread_stores_the_question_and_the_answer_and_not_the_prompt` | red on `assert!(!body.contains("Items that match"), ...)` |

Apply, run, record red, revert, next. M2 was run in PR 3 and is listed in this PR's body as already proved.

- [ ] **Step 8: Commit**

```bash
git add api/src/ai/ask.rs api/src/ai/threads.rs api/src/ai/retrieve.rs api/src/lib.rs \
        api/src/tasks.rs api/src/main.rs api/src/config.rs api/src/auth/server_info.rs \
        api/tests/ai_ask.rs api/tests/ai_threads.rs api/.sqlx
git commit -m "feat(api): ask taldro, its threads and their retention"
```

---

## Task 15: The document, the fuzz, the clients — PR 5

**Files:**
- Modify: `api/src/error.rs`, `api/src/ai/ask.rs`, `api/src/ai/threads.rs`, `api/tests/openapi.rs`, `api/tests/registration_mode.rs`, `scripts/schemathesis.toml`, `scripts/fuzz.sh`
- Regenerate: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, the Kotlin client
- Branch: `feat/ai-ask` — **this task opens and merges PR 5**

- [ ] **Step 1: Delete the 501**

Remove the `(status = 501, ...)` response from the five remaining `#[utoipa::path]` blocks (`ask` and the four thread operations), delete `AppError::NotImplemented` and its two match arms, remove `not_implemented` from `ERROR_CODES`, from the six `RETURNS` rows and from the `ErrorDetail.code` prose. `api/tests/ai_ask.rs`'s contract test is already gone; `the_new_routes_need_a_bearer` stays.

Run: `w0-build feat/ai-ask 'cd api && cargo nextest run --test openapi; echo "EXIT=$?"'`
Expected: `EXIT=0`. A 501 left in one path block would fail `ERROR_CODES`, and a `not_implemented` left in `ERROR_CODES` would fail the "every code appears on an operation" assertion — the two halves catch each other.

- [ ] **Step 2: `ask` on the `/server` object**

`api/tests/ai_server.rs`: change the slice-1 assertion `assert_eq!(ai["ask"], false)` to the pair this slice makes true:

```rust
/// `ask` is true exactly when a provider is configured, and it does not depend on embeddings:
/// ask with `TALDRO_EMBEDDINGS=off` is ask working, on a narrower retrieval.
/// Mutation: `ask: state.config.embeddings` -> the second assertion fails.
#[sqlx::test]
async fn ask_follows_the_provider_and_not_the_model(pool: PgPool) {
    let on = App::with_ai(pool.clone());
    let ai = on.req("GET", "/api/v1/server", None, None).await.expect(StatusCode::OK).json()["ai"].clone();
    assert_eq!(ai["ask"], true);

    let mut config = Config::for_tests_with_ai();
    config.embeddings = false;
    let narrow = App::with_ai_config(pool.clone(), config);
    let ai = narrow.req("GET", "/api/v1/server", None, None).await.expect(StatusCode::OK).json()["ai"].clone();
    assert_eq!(ai["ask"], true, "a provider and no model is still ask");
    assert_eq!(ai["smart_search"], false);

    let off = App::new(pool);
    let ai = off.req("GET", "/api/v1/server", None, None).await.expect(StatusCode::OK).json()["ai"].clone();
    assert_eq!(ai["ask"], false);
}
```

- [ ] **Step 3: The fuzz**

`scripts/fuzz.sh`: remove `list_threads get_thread delete_thread delete_threads` from the outright exclusions added in Task 4; leave `ask` out of them and move it to the stateful-phase holdout instead. `scripts/schemathesis.toml`, beside the `draft` block:

```toml
# The second operation that calls a provider, held out of the stateful phase for the reason
# `draft` is: the state machine is inferred from the path structure, and a chain that asks, asks
# again and asks again spends an allowance, hits a per-minute limit or (on a real provider) spends
# money. compose.test.yml raises TALDRO_AI_ASKS_PER_MIN and sets TALDRO_AI_ACCESS=all, so the
# other phases still reach the 200 and exercise the whole path against scripts/fake-ai/server.py.
[[operations]]
include-operation-id = "ask"
phases.stateful.enabled = false

# Deleting every thread of an inventory is terminal for the resources the reads above depend on.
[[operations]]
include-operation-id = "delete_threads"
phases.stateful.enabled = false
```

and add `ask` to the loop in `scripts/fuzz.sh` that fails the run when a held-out operationId goes missing from the document (`for op in restore_item draft ask forgot resend_verification change_email`).

`compose.test.yml`: add `TALDRO_AI_ASKS_PER_MIN` to the API service's environment beside `TALDRO_AI_DRAFTS_PER_MIN`, with the same raised value; and `scripts/fake-ai/server.py` must answer an ask-shaped request. It already returns whatever JSON it is configured with; give it a second canned body keyed on whether the request carries an image, and return `{"answer":"...","item_ids":[]}` when it does not. Ten lines, and the fuzz reaches the 200 without them.

Run: `mise run api:fuzz` locally.
Expected: exit 0, `ask`, `search`, `list_threads`, `get_thread`, `delete_thread`, `delete_threads` all in the tested-operations summary, no 5xx, `numbering invariants: 0 violations`.

- [ ] **Step 4: Regenerate and gate**

`w0-build feat/ai-ask 'mise run api:openapi && mise run ui:client && mise run app:client; echo "EXIT=$?"'`, copy back the three artefacts, then
`w0-build feat/ai-ask 'mise run api:lint && mise run api:openapi:check && mise run api:test && mise run ui:client:check && mise run app:client:check && mise run ui:check && mise run app:check; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutation**

`server_info.rs`: `ask: state.config.embeddings`.
Run: `w0-build feat/ai-ask 'cd api && cargo nextest run --test ai_server::ask_follows_the_provider_and_not_the_model; echo "EXIT=$?"'`
Expected: red on `assert_eq!(ai["ask"], true, "a provider and no model is still ask")`. Revert.

- [ ] **Step 6: PR 5**

```bash
git add api/src/error.rs api/src/ai/ask.rs api/src/ai/threads.rs \
        api/tests/openapi.rs api/tests/ai_server.rs api/tests/registration_mode.rs \
        scripts/schemathesis.toml scripts/fuzz.sh scripts/fake-ai/server.py compose.test.yml \
        api/openapi.json ui/web/src/api/schema.d.ts \
        app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): publish ask and the thread routes"
git push
gh pr create --title "feat(api): ask taldro" --body "..."
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

Body: M1, M3, M4 and M5 run and red, with the assertion each broke; the other mutations of Tasks 12–15 listed as run or not run; `ai.ask` now true when a provider is configured, so both client lanes can turn their chat on.

---

## Task 16: Chart values for embeddings and threads — PR 6

**Files:**
- Modify: `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/configmap.yaml`, `deploy/helm/examples/staging.yaml`, `deploy/helm/goldens/staging-no-ui.yaml`, `scripts/chart-lint.sh`
- Branch: `feat/chart-ai-embeddings` — **this task opens and merges PR 6**

**Prerequisite:** PR #235 (`feat(chart): AI settings, the ai-api-key secret key and the provider egress`) must be merged. This task adds to the `config.ai` block that PR creates; if it is still open, wait for it rather than creating a second block.

- [ ] **Step 1: The values**

`deploy/helm/taldro/values.yaml`, in the `config:` block beside `ai:`:

```yaml
config:
  # ...
  # Smart search: in-process text embeddings over pgvector. Local, free and private -- no
  # provider, no key, nothing leaves the pod -- so this is NOT part of `ai` above and works on an
  # instance that has no AI configured at all.
  #
  # OFF BY DEFAULT IN THIS CHART, and on in the environments that want it. The model is 449 MB of
  # weights on the heap once loaded, which does not fit the 256Mi limit below; an environment that
  # sets `embeddings: true` also raises `resources.limits.memory` to 1Gi and `limits.cpu` to
  # 1000m. Defaulting it on would turn every existing install into a CrashLoopBackOff on upgrade,
  # which is exactly the kind of surprise a chart default must never be.
  embeddings: false
  # How long a saved "ask taldro" conversation is kept after its last turn. 0 keeps them for ever.
  aiThreadRetentionDays: 30
```

`templates/configmap.yaml`:

```yaml
  TALDRO_EMBEDDINGS: {{ .Values.config.embeddings | ternary "on" "off" | quote }}
  TALDRO_AI_THREAD_RETENTION_DAYS: {{ .Values.config.aiThreadRetentionDays | quote }}
```

No `TALDRO_EMBEDDINGS_DIR`: the image bakes the model at the default path, and an operator who moves it can set the variable through the chart's existing `extraEnv`.

- [ ] **Step 2: The goldens**

`TALDRO_EMBEDDINGS: "off"` and `TALDRO_AI_THREAD_RETENTION_DAYS: "30"` are two new ConfigMap keys, so both goldens move by exactly two lines each. Run `mise run chart:lint`, read the diff, confirm it is those two keys and nothing else, regenerate the goldens, run it again → clean.

**The `ui.enabled=false` render must still be byte-identical to the committed golden** apart from those two lines; `scripts/chart-lint.sh` is what proves it, and a third line in the diff means something else moved and the step is not done.

- [ ] **Step 3: The guard**

`scripts/chart-lint.sh` already asserts the AI keys PR #235 added. Add the same shape of assertion:

```bash
# Embeddings must be OFF in the default render. A chart that defaulted them on would put every
# existing install into an OOM loop on upgrade, because the model does not fit the default memory
# limit -- see values.yaml. This line is the guard, and Task 16's mutation is deleting it.
grep -q 'TALDRO_EMBEDDINGS: "off"' "$RENDER" || fail "the default render must have embeddings off"
```

- [ ] **Step 4: The example**

`deploy/helm/examples/staging.yaml` gains, with the comment:

```yaml
config:
  embeddings: true
  aiThreadRetentionDays: 30
resources:
  requests:
    cpu: 100m
    memory: 128Mi
  limits:
    # The embedding model is 449 MB of f32 weights on the heap once loaded, and the pod is about
    # 600 MB resident with it. 1Gi is that with room to breathe; 256Mi is an OOM kill at boot.
    cpu: 1000m
    memory: 1Gi
```

- [ ] **Step 5: Lint and the mutation**

Run: `mise run chart:lint && mise run --skip-tools workflows:lint` locally → clean.
Mutation: set `embeddings: true` in `values.yaml`.
Run: `mise run chart:lint`
Expected: red, `the default render must have embeddings off`. Revert.

- [ ] **Step 6: PR 6**

```bash
git add deploy/helm/taldro/values.yaml deploy/helm/taldro/templates/configmap.yaml \
        deploy/helm/examples/staging.yaml deploy/helm/goldens/staging-no-ui.yaml \
        deploy/helm/goldens/bundled.yaml scripts/chart-lint.sh
git commit -m "feat(chart): the embeddings switch and the thread retention"
git push
gh pr create --title "feat(chart): smart search settings" --body "..."
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

---

## Task 17: The whole gate, and the PR checklist

**Files:** none new; this task runs everything and fixes what it finds.
- Branch: `chore/ai-slice-2-gate` (only if something needs fixing; otherwise no PR)

- [ ] **Step 1: The API gate**

Run: `git switch main && git pull && git push` (a no-op push to make the ref current on the build host), then
`w0-build main 'mise run api:lint && mise run api:openapi:check && mise run api:test; echo "EXIT=$?"'`
Expected: fmt, clippy, `cargo deny` (which now sees `candle-*` and `tokenizers`; if it refuses a licence, the finding goes in the PR body and the crate is replaced or the exception is recorded in `deny.toml` with a reason) and `cargo sqlx prepare --check` clean; the document fresh and redocly-clean; every test green, `ai_ask`, `ai_threads`, `ai_search`, `ai_embeddings`, `ai_access`, `ai_draft`, `ai_server` and `fake_provider` among them. `EXIT=0`.

- [ ] **Step 2: The model test**

Run: `w0-build main 'mise run api:model && cd api && cargo nextest run --test embed_model --run-ignored all; echo "EXIT=$?"'`
Expected: `EXIT=0`, with the two cosines from `german_and_english_names_for_one_thing_meet` printed. Record them; they are the only number this plan has about the model's quality and the thing to compare against if it is ever swapped.

- [ ] **Step 3: The image**

Run locally: `docker build -f deploy/Dockerfile -t taldro-api:embed-check . && docker image inspect taldro-api:embed-check --format '{{.Size}}'`
Expected: a build that succeeds with the model layer verified against `api/models/SHA256SUMS`, and a size of roughly 560 MB. Write the number into the PR body of whichever PR carried the Dockerfile — the claim "+467 MB" in this plan is a prediction until this step measures it.

- [ ] **Step 4: The fuzz**

Run locally: `mise run api:fuzz`
Expected: exit 0, `numbering invariants: 0 violations`, `search`, `ask`, `list_threads`, `get_thread`, `delete_thread` and `delete_threads` in the tested-operations summary, no 5xx.

- [ ] **Step 5: The rest**

Run: `mise run chart:lint && mise run --skip-tools workflows:lint` locally, and
`w0-build main 'mise run app:client:check && mise run ui:client:check && mise run ui:check && mise run app:check; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 6: The mutation pass**

The five marked **MUST-RUN** were each run in their own PR; this step re-runs all five against `main` in one batched build-host call, because a later PR can make an earlier test pass for the wrong reason:

```bash
w0-build main 'cd api && bash ../scripts/mutation-batch.sh; echo "EXIT=$?"'
```

with a throwaway script that, for each of M1–M5, applies the patch, runs the named test, records `RED` or `GREEN`, and reverts. Every one must record `RED`. Then work through the remaining "Mutation:" lines of Tasks 2–16, applying, running, reverting, and record any that stayed green — that is a test to fix before the release, not after.

- [ ] **Step 7: Staging** — Task 18.

**PR checklist** (every PR of this plan):
- Conventional title with scope; the body says what the PR does, the command run and its `EXIT=` line, which mutations were run and which were not, and what is left out.
- `api/.sqlx/` committed if any `sqlx::query!` changed; `api/openapi.json`, `ui/web/src/api/schema.d.ts` and the Kotlin client committed if any handler or DTO changed.
- No secret in the diff: `git diff --cached | grep -i -E 'sk-ant|api[_-]?key|password|secret'` — the only allowed matches are the key NAMES (`ai-api-key`, `smtp-password`), the field names, `TALDRO_AI_API_KEY`, and the test constants `correct horse` and `sk-ant-test`. This plan adds no secret of its own.
- No model weights in the diff: `git diff --cached --name-only | grep '^api/models/' ` must show `api/models/SHA256SUMS` and nothing else.
- `gh pr diff <n> --name-only` shows only the task's paths; then `gh pr checks <url> --watch --fail-fast` green; then `gh pr merge --squash`.

---

## Task 18: Rollout — the staging values, five real questions, the ledger rows

**Repository:** `~/Sync/code/k8s` for the merge request; `staging.api.taldro.com` for the smoke. **Prod is not touched: the coordinator rolls it out with the release.**
**Files:** `clusters/main-ha/apps/taldro-staging/application.yaml`
**Branch:** `taldro-staging-embeddings`

- [ ] **Step 1: The staging values**

`clusters/main-ha/apps/taldro-staging/application.yaml`, inside `spec.source.helm.values`, in the `config:` block beside the `ai:` block slice 1 added:

```yaml
        config:
          # ...
          # Smart search on (AI slice 2, 2026-09-18). Local and free: the model is baked into the
          # image and nothing leaves the pod. It costs memory, which is why the limits below move
          # with it -- 449 MB of f32 weights on the heap, about 600 MB resident.
          embeddings: true
          aiThreadRetentionDays: 30
        resources:
          requests:
            cpu: 100m
            memory: 128Mi
          limits:
            cpu: 1000m
            memory: 1Gi
```

Nothing else changes. The `Database` resource from Task 1 is already in place, so migration `0007` is a NOTICE.

- [ ] **Step 2: The merge request**

```bash
cd ~/Sync/code/k8s
git switch main && git pull && git switch -c taldro-staging-embeddings
# edit
git add clusters/main-ha/apps/taldro-staging/application.yaml
git commit -m "taldro-staging: switch smart search on and give the pod room for the model"
git push -u origin taldro-staging-embeddings
glab mr create --title "taldro-staging: smart search on" --fill --remove-source-branch
```

Wait for the pipeline, merge through GitLab. Do not `kubectl apply` anything.

- [ ] **Step 3: Watch it land**

```bash
kubectl --context admin@k8s -n taldro-staging get deploy taldro-staging -o jsonpath='{.status.readyReplicas}{"\n"}'
kubectl --context admin@k8s -n taldro-staging get cm taldro-staging \
  -o jsonpath='{.data.TALDRO_EMBEDDINGS}{" "}{.data.TALDRO_AI_THREAD_RETENTION_DAYS}{"\n"}'
kubectl --context admin@k8s -n taldro-staging logs deploy/taldro-staging | grep -i 'embedding model loaded\|backfill'
curl -sS https://staging.api.taldro.com/api/v1/server | python3 -m json.tool
```
Expected: one ready replica; `on 30`; a log line `embedding model loaded` with the model id and the directory, followed within a minute or two by `embedding backfill finished` with a total; and `"ai": {"drafts": true, "ask": true, "generic": false, "smart_search": true}`.

If the pod is `OOMKilled`, the resources block did not land — check it in the rendered Deployment, not in the values. If the first log line is `permission denied to create extension "vector"`, Task 1's `Database` resource is not applied, and that is a rollback of this merge request and a return to Task 1.

- [ ] **Step 4: Search, before anything is asked**

```bash
API=https://staging.api.taldro.com/api/v1
# The staging owner account, Bitwarden item "taldro staging seed owner" -- not a throwaway:
# staging is invite-only with mail on, and coordinator ruling 2 of slice 1 put this address on
# config.ai.unlimitedEmails so smoke runs never exhaust anyone's taste.
TOKEN=...   # from `POST /auth/login` with that account
INV=$(curl -sf "$API/inventories" -H "authorization: Bearer $TOKEN" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["id"])')
curl -sS "$API/inventories/$INV/search?q=drill" -H "authorization: Bearer $TOKEN" | python3 -m json.tool
```
Read the answer: word matches first with `"matched": "word"`, then anything the model found with `"matched": "meaning"`, each with its `path`. **This is the step that proves the backfill worked**: if every hit is `word`, either the inventory has nothing a synonym would find, or the backfill wrote no rows — check with the SQL in step 6 before concluding either.

- [ ] **Step 5: Five real questions**

One per question kind the spec names, against the staging inventory, recorded verbatim in the merge request body. This is the evaluation of ask that decided question 13 says replaces an `ai_eval` mode:

```bash
ask() { curl -sS -X POST "$API/inventories/$INV/ai/ask" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d "{\"question\": \"$1\"}" | python3 -m json.tool; }
ask "wo ist die Bohrmaschine?"          # where is X, in German
ask "what is in the garage?"            # what is in Y
ask "how many light bulbs do we have?"  # how many X
ask "what did I add recently?"          # recent
ask "what is at the top level?"         # roots
ask "move the drill to the shelf"       # and the refusal
```

Judge each: the answer names the right things, every `items[].id` is an item that really is in this inventory, the German question gets a German answer, "what did I add recently" names items that really are recent, and the last one is a plain sentence saying taldro can only tell the person what is there. A wrong answer that cites real items is a prompt to improve and a follow-up issue; an answer citing an item of another inventory is a **stop**, a rollback of the staging values and a return to M1.

Then a follow-up in the same thread, to prove the history reaches the prompt:

```bash
TID=$(curl -sS -X POST "$API/inventories/$INV/ai/ask" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d '{"question":"where is the drill?"}' \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["thread_id"])')
curl -sS -X POST "$API/inventories/$INV/ai/ask" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d "{\"thread_id\":\"$TID\",\"question\":\"and how many are there?\"}" \
  | python3 -m json.tool
curl -sS "$API/inventories/$INV/ai/threads" -H "authorization: Bearer $TOKEN" | python3 -m json.tool
curl -sS -X DELETE "$API/inventories/$INV/ai/threads/$TID" -H "authorization: Bearer $TOKEN" -o /dev/null -w '%{http_code}\n'
```
Expected: the follow-up answers about the drill without being told which drill; the list shows the thread with its title and `message_count` 4; the delete answers `204`.

- [ ] **Step 6: The ledger rows and the embeddings**

```bash
kubectl --context admin@k8s -n taldro-staging exec taldro-staging-postgresql-1 -- \
  psql -U postgres -d taldro -c \
  "select kind, provider, model, input_tokens, output_tokens, cost_micro_usd, taste,
          id = action_id as is_action, created_at
     from ai_usage order by created_at desc limit 10;"
kubectl --context admin@k8s -n taldro-staging exec taldro-staging-postgresql-1 -- \
  psql -U postgres -d taldro -c \
  "select count(*) as actions from ai_usage where kind = 'ask' and id = action_id;"
kubectl --context admin@k8s -n taldro-staging exec taldro-staging-postgresql-1 -- \
  psql -U postgres -d taldro -c \
  "select model, count(*), min(updated_at), max(updated_at) from item_embeddings group by model;"
kubectl --context admin@k8s -n taldro-staging exec taldro-staging-postgresql-1 -- \
  psql -U postgres -d taldro -c \
  "select count(*) as threads, (select count(*) from ai_messages) as messages from ai_threads;"
```
Expected: one `ask` row per question, every one with `is_action` true and both token counts non-zero; `actions` equal to the number of questions asked; one `item_embeddings` group, model `intfloat/multilingual-e5-small@614241f6`, its count equal to the number of live items in staging; and, after the delete in step 5, one fewer thread than questions asked with its messages gone with it.

**Check the cost by hand:** `cost_micro_usd` must equal `input_tokens * 2 + output_tokens * 10` at Sonnet 5's configured prices. Write the mean input and output tokens per question into the merge request body and into `ai/eval/README.md`'s notes: the pricing document estimates 3 000 input and 200 output tokens for a question, and **this is the first real measurement of that number.** If it is far above 3 000, `retrieve::PROMPT_ITEM_CAP` is the dial and a follow-up issue is where it is turned.

- [ ] **Step 7: Read the privacy claim back**

```bash
kubectl --context admin@k8s -n taldro-staging exec taldro-staging-postgresql-1 -- \
  psql -U postgres -d taldro -c "select role, left(body, 120) from ai_messages order by created_at limit 10;"
```
Expected: alternating `user` and `assistant` rows whose text is the questions as typed and the answers as returned — no `Items that match the question:`, no `You answer questions about one home inventory`, no item descriptions. That is the sentence the clients' privacy copy makes, read out of the database it is about. If anything else is there, it is M5 failing in production and a rollback.

- [ ] **Step 8: Stop**

**Prod is not touched in this slice:** no prod values change, no prod Secret gains a key, the prod chart render is the same bytes it was, and the only prod change of this whole plan is Task 1's `Database` resource, which installs an extension nothing yet uses. The coordinator rolls prod out with the release, and the only thing to do then is the same `embeddings: true` and `resources` block on `taldro-prod`.

---

## Self-review

| Spec requirement (2026-09-17: *Goals*, *Configuration*, *Smart search*, *Ask taldro*, *Privacy copy*, *Testing*, *Rollout*) | Task |
|---|---|
| `TALDRO_EMBEDDINGS` on/off, needs pgvector | 2 (`embeddings_are_on_by_default_and_are_not_part_of_the_ai_block`), 5, 6 |
| `TALDRO_AI_ASKS_PER_MIN` read at last, `429 rate_limited` | 14 (`asks_have_their_own_per_minute_limit`) |
| `GET /api/v1/server` gains a truthful `ai.ask` | 15 (`ask_follows_the_provider_and_not_the_model`) |
| Text embeddings in the API process, on CPU, small open model bundled at build time | 7 (decided question 1; `embed_model.rs`; the Dockerfile stage) |
| Image embeddings "likewise" | **deliberately not built** — decided question 3; `image_vec` reserved |
| pgvector, verified on the CNPG image | 1 (pgvector 0.8.6 is already in `18.6-system-trixie`; the `Database` resource installs it) |
| `item_embeddings(item_id, text_vec, image_vec, model, updated_at)` | 6 (plus `inventory_id` and `text_hash`, both justified in the migration) |
| Refreshed on item create/update/photo change | 8 (`an_item_write_keeps_its_embedding_current`; a photograph does not change the text, which is why it is free) |
| A one-off backfill on upgrade | 8 (`the_backfill_fills_what_is_missing_and_stops`), resumable and bounded, one advisory lock |
| Retrieval = vector nearest neighbours plus the word match, merged, top 20, with paths | 10 (`fuse`, `hydrate`, `paths_for`; `words_first_then_meaning`) |
| The search boxes gain "by meaning" beneath the word matches | 11 (`GET /inventories/{inv}/search`, `matched` word/meaning, and `ai.smart_search` so a client can draw the heading) |
| `POST /ai/ask { thread_id?, question }` → `{ thread_id, answer, items: [{id,name,path}] }` | 3 (the contract), 14 (`a_question_becomes_an_answer_with_the_items_it_rests_on`) |
| Candidates with paths, quantities and dates; answers only from those items; names them by id; says so when nothing matches | 13 (the four prompt assertions, `normalise_answer`) |
| Threads server-side, per user and inventory, last 20 turns, kept 30 days; `GET/DELETE` | 14 (`a_follow_up_carries_the_thread`, `only_the_last_turns_are_sent`, `threads_are_swept_after_the_retention`), `ai_threads.rs` |
| The five kinds of question; anything else an honest refusal | 13 (the three prompt blocks answer all five without a classifier), 18 step 5 (all five asked against staging) |
| Voice in and out is the client's; the API sees text | Global constraint; no endpoint here takes or returns audio |
| No actions from the chat | 13 (`cannot move, change, add or delete` asserted in the prompt), 18 step 5 (the refusal read back) |
| Errors reuse slice 1's | 14 (`without_a_provider_ask_is_503_and_writes_nothing`, `a_provider_failure_is_502_and_leaves_no_half_thread`), 15 (no new code survives) |
| Privacy copy is literally true of this server | 14 (**M5** `a_thread_stores_the_question_and_the_answer_and_not_the_prompt`), 18 step 7 |
| Nothing of another inventory reaches a prompt | 10, 11 (**M1** `a_search_never_reaches_another_inventory`), 14 (**M1** `a_member_of_one_inventory_cannot_pull_an_item_of_another_into_an_answer`) |
| One question is one AI action, on the same ledger and counter | 9 (**M2** `two_provider_calls_are_one_action_against_the_allowance`), 14 (**M3** `an_ask_spends_one_taste_action_like_a_draft`) |
| `TALDRO_EMBEDDINGS=off` leaves ask working | 11, 14 (**M4** both halves) |
| Tests: retrieval merging, prompt assembly, schema validation, rate limits, disabled/upstream, embeddings with known vectors, migration tests | 6, 7, 8, 9, 10, 11, 13, 14 |
| Fuzz: `ask` held out of the stateful phase; the fake provider serves it | 15 |
| Eval: an `ask` mode | **deliberately not built** — decided question 13; Task 18 step 5 is the measurement |
| Rollout: pgvector, chart values, one real question against staging, the ledger rows checked | 1, 16, 18 |

**Deviations from the spec, each deliberate:**

1. **`TALDRO_EMBEDDINGS` is top-level configuration, not part of the AI block.** The spec's table lists it beside the `TALDRO_AI_*` variables. Embeddings need no provider, no key and no network, so putting the flag inside `AiConfig` would have made smart search answer `503 ai_disabled` on a server perfectly able to do it.
2. **`GET /api/v1/server`'s `ai` object has four booleans, not three.** A client has to know whether to draw the "by meaning" heading at all, and inferring it from an empty result cannot tell "nothing matched" from "this server computes nothing". Additive, so slice 1's clients are unaffected.
3. **No image embeddings.** A CLIP-class model would roughly double the image and the resident set for a gain a home inventory does not need: the thing in the photograph already has a name in its own row. `image_vec` is reserved so the day it lands is a backfill, not a migration.
4. **Smart search is its own route, not a flag on `GET /items`.** `GET /items` pages by cursor over a total order by id; a ranked, merged, scored list has no such order and no cursor, and bolting one onto the other would have given both a paging contract neither could keep. `GET /inventories/{inv}/search` returns one ranked page of at most 50 and says so.
5. **`AskItem.path` is `Vec<PathEntry>`, not the rendered `root › box › …` string.** `ItemDetail.path` already has that shape and both clients already render it; a second string-shaped path would be a second thing to localise. The **prompt** does use the rendered form, because that is what the model reads.
6. **Retrieval sends three blocks rather than classifying the question.** "What did I add recently" and "what is at the top level" are not searches; a classifier would be a second thing to get wrong and a second thing to test. Three labelled blocks, deduplicated and capped at 40 items, answer all five kinds and cost the ~2 000 input tokens the price list already assumed.
7. **The word and meaning lists are merged by reciprocal rank fusion, not by a weighted score.** `ilike` produces no score and cosine produces one on an unrelated scale; any weighting would be a calibration nobody could defend.
8. **The reservation row is the action, and further rows are attached to it.** The spec says nothing about multi-call actions; the money rules say one question is one action. `id = action_id` makes the two counters count actions with no `distinct`, no join and an exact partial index. `attach` has no caller in this release and is tested anyway, because the accounting must be right before the second call is added.
9. **Two embedding hooks, not four.** Create and update are the only writes that change an item's text; trash and restore change nothing the embedding is about, and purge is `on delete cascade`. A trashed item keeps its row and is excluded by the `deleted_at is null` join, which makes restore free.
10. **pgvector is a hard requirement of the schema even with embeddings off.** A `float4[]` column with a sequential cosine scan would have avoided the extension entirely and been fast enough at 2 000 items; it was rejected because the brief fixes pgvector, 20 000 items on Teams wants an index, and two storage shapes for one thing is how a schema rots.
11. **The provider trait collapsed to one method.** A question and a photograph are the same call with a different schema and no image; two methods would have meant two copies of the request builder, the error mapping and the usage extraction in each of the two clients. The refactor is proved by every slice-1 test passing unedited.
12. **candle and f32 weights, not ONNX Runtime and an int8 graph** — 467 MB instead of 135 MB, and about 600 MB resident instead of about 200 MB. Bought with: no C++ runtime, no binary fetched from a third-party CDN at build time, and nothing that has to exist on the build host or in CI for `cargo nextest` to link. The chart default stays `embeddings: false` so nobody pays the memory who did not ask for it.
13. **The chart defaults embeddings OFF, although the spec's default is `on`.** `TALDRO_EMBEDDINGS`'s own default in the API is `on`, as the spec says; the **chart's** value is `false`, because a Helm upgrade that turned it on would put every existing install into an OOM loop against the chart's own 256Mi limit. The environments that want it set it, with the resources to match.
14. **The evaluation command gains no `ask` mode.** It boots a provider and measures the draft prompt against local photographs with no database; ask needs a populated inventory, a token and a server. Task 18 step 5 runs the five questions against staging and records the answers and the token counts, which is the measurement the numbers were wanted for.
15. **`AppError::NotImplemented` exists for the length of this plan and no longer.** Contract first needs a status for a published route that is not answered yet, and 501 is the honest one; PR 5 deletes the variant, the six documented responses and the `ERROR_CODES` row together, and the OpenAPI test's two halves make it impossible to delete half of it.

### Critical Files for Implementation

- /home/schaurian/Sync/code/taldro/api/src/ai/ledger.rs
- /home/schaurian/Sync/code/taldro/api/src/ai/provider.rs
- /home/schaurian/Sync/code/taldro/api/src/config.rs
- /home/schaurian/Sync/code/taldro/api/src/items/handlers.rs
- /home/schaurian/Sync/code/taldro/api/migrations/0006_ai_usage.sql
- /home/schaurian/Sync/code/taldro/api/tests/openapi.rs
- /home/schaurian/Sync/code/k8s/clusters/main-ha/apps/taldro-staging/postgresql-cluster.yaml
