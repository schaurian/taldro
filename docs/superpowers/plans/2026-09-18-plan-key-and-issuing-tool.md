# The plan key and the issuing tool — Implementation Plan

> **Superseded 2026-12-22: no paid plans; open source, self-hosted only.** The plan surfaces this describes were
> removed (migration `0027_drop_paid_plans`). Kept as history.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give taldro the two halves of its plan mechanism that touch no route, no DTO, no document and no migration: `api/src/plan/key.rs`, the pure module that turns a `taldro-plan-v1.<payload>.<sig>` string into verified claims and a status, and `api/src/bin/plan_key.rs`, the owner's command line that generates a signing pair, issues a key with a ready-to-send mail body, inspects one without the private key, and records every issue in a ledger that lives outside this repository. When both are merged, a customer's key can be minted and read; nothing yet enforces anything, and `main` is unchanged for every deployment.

**Architecture:** One new module tree `api/src/plan/`, owned by this lane. `key.rs` is pure and synchronous: it takes a string and a `Verifier` (a list of `kid` → 32 Ed25519 bytes) and returns `Verified { claims, key }` or a typed `KeyError`; the clock is a parameter of `status(&Claims, now)` and is never read inside the module; there is no `std::env` call, no I/O, no database and no `unwrap` on anything an attacker controls. The compiled-in public keys are one `const BUILTIN: &str` written in the exact `kid:base64url,kid:base64url` syntax `TALDRO_PLAN_PUBKEYS` uses, parsed by the same `parse_pubkeys`, so there is one syntax, one parser, and one paste format for `keygen` to print. `period.rs` derives period boundaries and per-period grants from the claims — the tool cannot print its period table without them, and putting them beside the key is what stops the server (plan 7, Allowances) and the tool from drifting. `api/src/bin/plan_key.rs` is a clap binary auto-discovered from `src/bin/` exactly as `ai_eval` is, so it needs no `[[bin]]` entry and `deploy/Dockerfile`'s `cargo build --bin taldro` keeps it out of the image by construction. Its logic lives in pure functions (`build_claims`, `issue`, `render_claims`, `render_periods`, `render_mail`, `append_ledger`, `guard_outside_repository`, `mint_ulid`) with the `main` around them a thin shell, which is how the unit tests reach every rule without spawning a process.

**Tech Stack:** Rust 2024 (toolchain 1.94, `rust-version = "1.88"`), `ring` 0.17.14 for Ed25519 (`signature::ED25519` + `UnparsedPublicKey` to verify, `Ed25519KeyPair` over PKCS#8 to sign, `rand::SystemRandom` to generate) — **already in `api/Cargo.lock` through `rustls`, so it adds no package**; `base64` 0.22 (`URL_SAFE_NO_PAD`), `serde`/`serde_json`, `time` 0.3.55 with `serde-well-known` and `macros`, `thiserror` 2, `clap` 4 with `derive`, `uuid` 1 with `v7`. No new dependency beyond the one `ring` line. Gates on the build host through `w0-build`; formatting through `w0-fmt`.

**Spec:** `docs/superpowers/specs/2026-09-18-plans-and-keys-design.md`, sections *The plan key* (Format, Claims, Verification, Public keys and rotation, The private key), *The issuing tool*, *Expiry and grace*, *Security notes*, *Testing*, and *Implementation plans* items **1** and **8**. Money and wording: `docs/strategy/2026-09-18-pricing-and-licence.md`, *Plans* and *How it is enforced*. Working rules: `CLAUDE.md`, *How lanes work*.

## Coordinator rulings

Written into the plan by the coordinator before execution. Where one of these contradicts a task
below, the ruling wins and the task is executed as amended.

1. **Nothing is compiled on the workstation, not even once.** The owner's "no heavy compute on the
   workstation" rule has no exception, and a bare `cargo run` there builds the whole API crate.
   Task 12's local `cargo run --bin plan_key -- keygen` is therefore replaced by: build the binary
   on the BUILD HOST in release mode
   (`w0-build <ref> 'cd api && mise exec -- cargo build --release --bin plan_key; echo "EXIT=$?"'`),
   copy **only that binary** to the workstation
   (`scp w0:<worktree>/api/target/release/plan_key <scratch dir outside the repository>/`; both
   machines run Debian 13 -- confirm with `plan_key --help`), and run `keygen` LOCALLY with that
   copied binary. The private key is generated on the workstation, piped straight into `bw`, and
   never exists on the build host, in the repository, in a log or in a transcript. The local binary
   and any temporary file are deleted afterwards. Global Constraints' "exactly one written-down
   exception" is amended accordingly: there is no local cargo invocation in this plan.
2. **Bitwarden.** `bw` is unlocked on the workstation. Items are created with `organizationId`
   `<org-id>` and `collectionIds`
   `["<collection-id>"]` in the JSON payload via `bw create item` -- never a
   personal item. They are named so a person finds them: "taldro plan signing key 2026a" and
   "taldro plan signing key 2026b", with the public key and the `kid` in the notes. Afterwards the
   item's NAME and `organizationId` are read back (never the secret), and the round trip is proved
   the safe way: one key is issued with the private key read back from Bitwarden inside a single
   shell pipeline, and verified on the build host against the committed public key.
3. **This lane runs beside the other API lanes** (AI slice 1 finishing, AI slice 2, the auth fixes,
   self-hosting's `healthcheck` in `api/src/main.rs`). Its only shared files are `api/Cargo.toml`
   (one `ring` line), `api/Cargo.lock` (one edge) and one `pub mod plan;` line in `api/src/lib.rs`.
   Rebase before every PR, and for `Cargo.lock` take `main`'s version and re-resolve rather than
   hand-merge a conflict. This lane adds no route, no DTO, no migration and no `sqlx::query!`; if
   it ever finds itself regenerating `api/openapi.json` or `.sqlx/`, it has left its scope and
   stops.

## Global Constraints

- **This lane changes no route, no DTO, no OpenAPI document, no generated client and no migration.** It runs beside the API lanes that do. `api/openapi.json`, `api/.sqlx/`, `ui/web/src/api/schema.d.ts` and the Kotlin client are not regenerated and not committed here; if `scripts/check-openapi-fresh.sh` ever shows a diff in this lane, something has gone wrong — stop rather than commit it.
- **The four shared files this lane still touches, and the whole of what it does to them.** Keep every one of these to the single line named, and `git pull --rebase origin main` immediately before pushing each PR, because the AI and import lanes are editing the same files' other regions:
  - `api/Cargo.toml` — **one dependency line** (`ring = "0.17"`) with its comment, in alphabetical position between `rand` and `serde`.
  - `api/Cargo.lock` — regenerated, and the **only** change must be `"ring"` appearing in the `taldro` package's dependency list. No package is added or moved. Verify with `git diff api/Cargo.lock` before staging: if any other entry changes, stop.
  - `api/src/lib.rs` — **one line**, `pub mod plan;`, in alphabetical position between `pub mod metrics;` and `pub mod openapi;`.
  - `api/src/plan/mod.rs` — this lane's own file; PR 2 adds one `pub mod period;` line to it.
- **`deny.toml` is not touched**, and Task 5 proves it: `ring` is already in the dependency graph through `rustls` (and `rustls-webpki`, `quinn-proto`), its licence is already allowed by the list, and a direct dependency edge adds nothing for `cargo deny` to rule on. `cargo deny --config ../deny.toml check` is a gate in Task 5 anyway; if it ever fails on `ring`, add the exception in that PR and say so in its body.
- **`deploy/Dockerfile` is not touched.** It builds `cargo build --release --locked --bin taldro`, so a second binary under `api/src/bin/` is never compiled into the image — which is exactly how `ai_eval` is kept out today. `default-run = "taldro"` in `api/Cargo.toml` already keeps every bare `cargo run` in the scripts unambiguous, and stays as it is.
- **The key module is pure.** No `std::env`, no `SystemTime::now()`, no file, no socket, no pool inside `api/src/plan/key.rs` or `period.rs`. `status` takes `now: OffsetDateTime`. The environment variable `TALDRO_PLAN_PUBKEYS` is *parsed* here (`parse_pubkeys(raw)`) and *read* in plan 3, which wires it into `Config`; this lane does not touch `api/src/config.rs`.
- **Verification is total.** Every input is a `Result`, never a panic: no `unwrap`, no `expect`, no slicing by index, no `as` narrowing on anything that came out of the string. Task 4's sweep proves it over every one-byte change and every truncation of a good key.
- **The numbers are claims, never constants.** The only figures this lane writes into code are the issuing tool's per-plan *defaults* (Home 1 seat / 2 000 items / 100 actions, not pooled; Teams 20 000 items / 300 actions, pooled; Enterprise 0 / 0 / no AI unless sold) and the `grace_days` default of 14. There is no plan table in `key.rs`, no price anywhere, and no Free item limit in this lane — the Free fallback of 2 000 items belongs to plan 5 and is not written here.
- **The production private key never touches this repository, this CI or the build host.** It is generated on the workstation in Task 12, printed once, stored in Bitwarden with the `bw` CLI into the Lobster organisation's "AI Access" collection, and never echoed again. The tool refuses a `--signing-key-file` or a `--ledger` path that sits inside a git working tree, and that refusal is a must-run mutation.
- **Nothing heavy runs on the workstation, with exactly one written-down exception.** Every gate is `w0-build <git-ref> '<command>; echo "EXIT=$?"'` and the `EXIT=` line is read, never piped into `tail` (a pipe exits 0 even when the build died). Formatting is `w0-fmt <git-ref> <path>… | git apply`. The exception is Task 12 step 2: `cargo run --bin plan_key -- keygen` runs **locally**, because the signing key may not exist on the build host, and it is the only local cargo invocation in this plan.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Before every `gh pr merge --squash`, `gh pr diff <n> --name-only` must list only the paths that PR's tasks name.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutations and quotes the assertion each one must break. Five are marked **MUST RUN**; they are batched into one script and one build-host call per PR. The rest are listed in the PR body as "not run".
- PRs against `main` with conventional titles, squash merge, and the merge gate `gh pr checks <url> --watch --fail-fast` in the **foreground**. Three PRs, each leaving `main` green and every deployment unchanged.
- Doc comments in this crate explain *why*, and each test carries the mutation it defends against, in the voice `api/src/bin/ai_eval.rs` and `api/src/ai/limit.rs` already use. Keep it.

## Decided questions

These were open when the plan was written. They are decided here; the executor does not reopen them.

1. **`ring` adds no dependency, and it is verified as a gate.** `api/Cargo.lock` carries `ring 0.17.14` today, pulled by `rustls` (line 2496), `rustls-webpki` (2519) and `quinn-proto` (2124); `untrusted`, its only runtime dependency, is there too. The spec's claim holds. Task 5 runs `cargo tree -i ring` on the build host and the PR body quotes the reverse-dependency tree. **If that command ever shows `ring` reaching the graph only through this crate, stop and report** — the choice would then be a real dependency decision, and the fallback (`ed25519-dalek`, one new package plus `curve25519-dalek`) needs a `deny.toml` look and the owner's word.
2. **This lane does not touch `api/src/config.rs`.** `TALDRO_PLAN_PUBKEYS` is parsed by `plan::key::parse_pubkeys`, a pure function with its own error type whose `Display` plan 3 wraps in `ConfigError::Invalid("TALDRO_PLAN_PUBKEYS", e.to_string())`. `config.rs` is the single most contended file in the repository right now (AI slice 2, import); a lane that only needs a parser must not queue behind it.
3. **The built-in list ships empty and is filled in PR 3.** `const BUILTIN: &str = "";` in PR 1, with the comment saying why, a test that it parses and that every `kid` is unique and every key 32 bytes, and no key trusted by any binary until the owner's own `keygen` in Task 12. Nothing consumes the list before plan 3, so an empty list is inert; a committed test key would not be.
4. **The committed test vectors carry public material only.** `api/tests/fixtures/plan-key-v1-vectors.json` holds a TEST-ONLY `kid` (`test0000`), its 32-byte public key and a table of key strings with the answer each must produce. The private half is generated by an `#[ignore]`d regeneration test, used for one run, printed to stdout and **discarded** — it is never written to disk and never committed. This satisfies the spec's "no fixture key is committed" (no *signing* key is) while giving the format a regression net: a refactor that changes what a byte on the wire means breaks the vector test, which a test that mints its own pair every run cannot do.
5. **`verify` strips every whitespace character in the input before anything else.** The spec asks for trimming at redemption because mail clients wrap lines; wrapping puts whitespace *inside* the string, so trimming the ends is not enough. The alphabet is base64url plus two dots and the prefix, none of which is whitespace, so stripping cannot destroy a valid key. `Verified.key` is the stripped form, which is what plan 4 stores in `plan_claims.key`.
6. **An unknown `kid` reports `plan_key_signature` to the API.** `KeyError::UnknownKid` stays a distinct variant (the tool's message must be specific), but `reason()` maps it to `plan_key_signature`, because the spec's error table has no third code and "we do not trust the key that signed this" is what both failures mean to a customer. No new reason enters the API surface from this lane.
7. **`api/src/plan/period.rs` exists, in PR 2, although the spec lists period arithmetic under plan 7.** `issue` and `inspect` must print "the period table with each period's grant", which is that arithmetic. Writing it in the binary would give the server and the tool two copies of the rule the spec's own argument for one package forbids. Plan 7 builds its rollover and oldest-first consumption **on** this module and writes no second copy of `add_months`, `periods` or `grant`.
8. **Monthly periods clamp to the last day of the month.** A term starting on the 31st has periods starting on the 28th, 29th or 30th where the month is short, and on the 31st where it is not. The alternative — rolling into the next month — makes a period start before the previous one ends. Tested with `nbf = 2026-01-31`.
9. **`issue` gains `--terms <n>` (default 1) and `--no-ai`, beyond the spec's flag list.** `--terms` is how many billing periods were paid for, so `exp = start + n × period`; with `--period year` anything but 1 is refused, because "a yearly plan is exactly one period" is the rule the whole grant arithmetic rests on. `--no-ai` sells a Home or Teams plan without taldro AI (`ai: null`), which the spec's claim list allows and its flag list has no way to express. Both default to the spec's behaviour, so every command line in the spec works verbatim.
10. **`--seats` is required for Teams**, defaults to 1 for Home and to 0 (unlimited) for Enterprise. A Teams key is sold by the seat; there is no sane default to guess, and a silent 1 would be an invoice mismatch.
11. **`issue` verifies its own output before it prints or records it**, against the built-in list under the `--kid` it signed with. A key that this build would not accept is never mailed, and a signing key that does not match the released public key is caught at the owner's desk rather than at the customer's.
12. **The ledger line is `{"issued_at", "key", "claims"}`** — the whole claim set as signed, plus the key string, because the key is not a secret (spec, *Security notes*) and being able to re-send one without reissuing it is the point of keeping a ledger by hand. Default path `$XDG_DATA_HOME/taldro/plan-keys.jsonl`, else `~/.local/share/taldro/plan-keys.jsonl` (a relative `XDG_DATA_HOME` is ignored, as the XDG spec requires); directory `0700`, file `0600`; the append happens **before** anything is printed, so a key that could not be recorded is never mailed. *Amended after #186:* this default was `$XDG_CONFIG_HOME` / `~/.config`, and the owner keeps `~/.config` in git, so the repository guard refused the tool's own default on the one machine it runs on. The ledger is data the tool writes, not configuration, so it moved to the data directory; the guard is unchanged and still applies to the default and to `--ledger` alike. The code listings in Task 10 below show the original default.
13. **The in-memory verification cache by `jti` is not built here.** It belongs to whoever holds state (plan 3, `AppState`). This module is a pure function; caching a pure function is the caller's business.
14. **`Plan` derives `Ord` as `Home < Teams < Enterprise`**, which is the spec's plan rank for the strongest-plan tiebreak in plan 3. It costs one derive here and saves a second ordering there.

## File structure

Every path is relative to the repository root.

**Created**

- `api/src/plan/mod.rs` — `pub mod key;` (PR 1), `pub mod period;` (PR 2).
- `api/src/plan/key.rs` — the format, the claims, `Verifier`, `parse_pubkeys`, `verify`, `status`, `KeyError` (PR 1).
- `api/tests/fixtures/plan-key-v1-vectors.json` — the committed TEST-ONLY vectors (PR 1).
- `api/src/plan/period.rs` — `PeriodSpan`, `add_months`, `periods`, `grant` (PR 2).
- `api/src/bin/plan_key.rs` — `keygen`, `issue`, `inspect`, the ledger, the repository guard (PR 2).

**Modified**

- `api/Cargo.toml` — one `ring` line (PR 1).
- `api/Cargo.lock` — the `taldro` package's dependency list gains `"ring"` (PR 1).
- `api/src/lib.rs` — one `pub mod plan;` line (PR 1).
- `api/src/plan/key.rs` — `const BUILTIN` gains the two production keys (PR 3).

**Not modified, deliberately:** `deploy/Dockerfile`, `deny.toml`, `api/src/config.rs`, `api/src/error.rs`, `api/openapi.json`, `api/.sqlx/`, `.mise.toml`, the charts, both clients.

## Conventions for every task

- **Three PRs, thirteen tasks.** PR 1 is Tasks 1–5 on `feat/plan-key-module`; PR 2 is Tasks 6–11 on `feat/plan-key-issuing-tool`; PR 3 is Task 12 on `feat/plan-key-production-pubkeys`. Task 13 is the closing gate and checklist. Tasks sharing a branch are sequential commits on it. Start each group with `git switch main && git pull && git switch -c <branch>`.
- **TDD exactly as written:** the failing test first, run it and see it fail for the stated reason, implement, run again, then the mutations, then the commit. Test code here is complete; adjust only what does not compile.
- **Every cargo command runs on the build host**, in the shape
  `git push -u origin <branch>` (or `git push`), then
  `w0-build <branch> 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`,
  and the expected `EXIT=` line is quoted per step. `cargo test` (not nextest) is used only where a step needs `-- --ignored`.
- **Gate steps**, in this order: `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, the tests, and in Task 5 also `cargo deny --config ../deny.toml check` and `cargo tree -i ring`. Formatting fixes come back as `w0-fmt <branch> api/src/plan/key.rs | git apply`.
- **Mutation lines:** apply the named change, run the named test on the build host, see red, revert. Batch a PR's must-run mutations into one script and one `w0-build` call.

---

## Task 1: The module, the claims and the status

**Files:**
- Create: `api/src/plan/mod.rs`, `api/src/plan/key.rs`
- Modify: `api/src/lib.rs` (one line), `api/Cargo.toml` (one line), `api/Cargo.lock` (regenerated)
- Branch: `feat/plan-key-module` (shared with Tasks 2–5; the PR opens at the end of Task 5)

**Interfaces:**
- Produces `plan::key::Plan { Home, Teams, Enterprise }` — `Serialize`/`Deserialize` as `"home"`/`"teams"`/`"enterprise"`, `Ord` in that order, `fn as_str(self) -> &'static str`.
- Produces `plan::key::Period { Month, Year }` — `"month"`/`"year"`, `fn as_str(self) -> &'static str`.
- Produces `plan::key::Ai { per_seat: u32, pooled: bool, gateway: bool }`.
- Produces `plan::key::Claims { v: u8, iss: String, kid: String, jti: String, sub: String, name: String, plan: Plan, seats: u32, items: u32, ai: Option<Ai>, period: Period, nbf: OffsetDateTime, exp: OffsetDateTime, grace_days: u16, prev: Option<String> }`.
- Produces `plan::key::Status { NotYetValid, Active, Grace, Lapsed }` with `fn as_str(self) -> &'static str` → `"not_yet_valid"`, `"active"`, `"grace"`, `"lapsed"`.
- Produces `plan::key::status(claims: &Claims, now: OffsetDateTime) -> Status` and `plan::key::grace_until(claims: &Claims) -> OffsetDateTime`.
- Produces `plan::key::KeyError { UnknownVersion, Malformed(&'static str), Claims(String), UnknownKid(String), Signature }` with `fn reason(&self) -> &'static str`.
- Produces the constants `plan::key::PREFIX = "taldro-plan-v1."` and the private `VERSION = 1`, `MAX_KEY_BYTES = 4096`, `MAX_GRACE_DAYS = 90`.

- [ ] **Step 1: The dependency and the module wiring**

`api/Cargo.toml`, between the `rand` and `serde` lines:

```toml
# Ed25519 for the plan key: `signature::ED25519` verifies in the API, `Ed25519KeyPair` signs in the
# `plan_key` tool, `rand::SystemRandom` generates the pair. Already in Cargo.lock as rustls's crypto
# provider -- `cargo tree -i ring` shows rustls, rustls-webpki and quinn-proto reaching it -- so this
# adds no package, no audit surface and nothing for `cargo deny` to rule on. The alternative, a JWT
# library, would have brought an `alg` field and the whole confusion family with it; the version
# prefix is the algorithm here and it is compared as a literal.
ring = "0.17"
```

`api/src/lib.rs`, between `pub mod metrics;` and `pub mod openapi;`:

```rust
pub mod plan;
```

`api/src/plan/mod.rs`:

```rust
//! Plans: the signed plan key a customer is sold, and the arithmetic derived from its claims.
//!
//! Nothing here reads the clock, the environment, a socket or the database. The API's plan
//! resolution (`TALDRO_PLAN_KEY`, `plan_claims`, the per-inventory cache) sits above this module
//! and is not part of it; the `plan_key` binary sits beside it and shares it by construction, so
//! the tool that issues a key and the server that reads one can never disagree about what it means.

pub mod key;
```

- [ ] **Step 2: The failing tests**

`api/src/plan/key.rs`, the test module (the file's head comes in step 3; write the tests first and watch them fail to compile, which is this step's failure):

```rust
#[cfg(test)]
mod tests {
    use super::*;
    use time::macros::datetime;

    /// The Teams key from the spec's claim example, as a value.
    pub(super) fn claims() -> Claims {
        Claims {
            v: 1,
            iss: "taldro".to_owned(),
            kid: "test0000".to_owned(),
            jti: "01K6M3F0RS5T7V9XZB2D4G6H8J".to_owned(),
            sub: "cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8".to_owned(),
            name: "Acme GmbH".to_owned(),
            plan: Plan::Teams,
            seats: 8,
            items: 20_000,
            ai: Some(Ai { per_seat: 300, pooled: true, gateway: true }),
            period: Period::Year,
            nbf: datetime!(2026-10-01 0:00 UTC),
            exp: datetime!(2027-10-01 0:00 UTC),
            grace_days: 14,
            prev: None,
        }
    }

    /// The payload is plain JSON a customer can read with `base64 -d` and no tool, so its field
    /// names are the spec's and nothing is renamed, abbreviated or skipped -- `ai: null` and
    /// `prev: null` are written out, because a customer reading the payload should see that the
    /// key sells no AI rather than wonder whether the field went missing.
    /// Mutation: add `#[serde(skip_serializing_if = "Option::is_none")]` to `ai` -> the
    /// `"ai":null` assertion fails.
    #[test]
    fn the_payload_is_the_specs_json_with_every_field_written_out() {
        let json = serde_json::to_string(&claims()).expect("claims serialise");
        assert!(json.starts_with(r#"{"v":1,"iss":"taldro","kid":"test0000","#), "{json}");
        assert!(json.contains(r#""plan":"teams","seats":8,"items":20000"#), "{json}");
        assert!(json.contains(r#""ai":{"per_seat":300,"pooled":true,"gateway":true}"#), "{json}");
        assert!(json.contains(r#""period":"year""#), "{json}");
        assert!(json.contains(r#""nbf":"2026-10-01T00:00:00Z""#), "{json}");
        assert!(json.contains(r#""grace_days":14,"prev":null}"#), "{json}");

        let mut sold_without_ai = claims();
        sold_without_ai.ai = None;
        let json = serde_json::to_string(&sold_without_ai).expect("claims serialise");
        assert!(json.contains(r#""ai":null"#), "{json}");

        let back: Claims = serde_json::from_str(&serde_json::to_string(&claims()).unwrap())
            .expect("a payload we wrote reads back");
        assert_eq!(back, claims());
    }

    /// A v1 key that gains a field a future release adds keeps working on today's binary; a v1
    /// key missing one, or carrying one of the wrong type, is an error and never a default.
    /// Mutation: add `#[serde(deny_unknown_fields)]` to `Claims` -> the first assertion fails.
    #[test]
    fn unknown_fields_are_ignored_and_missing_or_mistyped_ones_are_not() {
        let full = serde_json::to_value(claims()).unwrap();
        let mut extra = full.clone();
        extra["region"] = serde_json::json!("eu");
        extra["ai"]["burst"] = serde_json::json!(10);
        let back: Claims = serde_json::from_value(extra).expect("a v2 field is ignored, not fatal");
        assert_eq!(back, claims(), "and nothing it carried changed a v1 claim");

        for (field, value) in [
            ("seats", serde_json::json!(-1)),
            ("seats", serde_json::json!("8")),
            ("items", serde_json::json!(1.5)),
            ("plan", serde_json::json!("pro")),
            ("period", serde_json::json!("week")),
            ("nbf", serde_json::json!("2026-10-01")),
            ("grace_days", serde_json::json!(-1)),
            ("ai", serde_json::json!({ "pooled": true, "gateway": true })),
        ] {
            let mut bad = full.clone();
            bad[field] = value.clone();
            assert!(
                serde_json::from_value::<Claims>(bad).is_err(),
                "{field} = {value} is not a v1 claim"
            );
        }
        for field in ["v", "iss", "kid", "jti", "sub", "name", "plan", "seats", "items", "period", "nbf", "exp", "grace_days"] {
            let mut missing = full.clone();
            missing.as_object_mut().unwrap().remove(field);
            assert!(serde_json::from_value::<Claims>(missing).is_err(), "{field} is required");
        }
        // `ai` and `prev` are the two that may be absent entirely: absent means the same as null.
        for field in ["ai", "prev"] {
            let mut missing = full.clone();
            missing.as_object_mut().unwrap().remove(field);
            assert!(serde_json::from_value::<Claims>(missing).is_ok(), "{field} may be absent");
        }
    }

    /// The four states of the spec's expiry table, and the boundaries between them, which is where
    /// money changes hands: `nbf` is inside the term, `exp` is the first instant of the grace, and
    /// `exp + grace_days` is the first instant of the lapse.
    /// MUST-RUN mutations: (2) `now < claims.exp` -> `true` in `status` -> the `exp` assertion
    /// fails; (3) `now < grace_until(claims)` -> `now <= grace_until(claims)` -> the
    /// "one second past the grace" assertion fails.
    #[test]
    fn the_status_walks_not_yet_valid_active_grace_lapsed() {
        let c = claims();
        assert_eq!(grace_until(&c), datetime!(2027-10-15 0:00 UTC), "exp plus fourteen days");

        assert_eq!(status(&c, datetime!(2026-09-30 23:59:59 UTC)), Status::NotYetValid);
        assert_eq!(status(&c, c.nbf), Status::Active, "nbf itself is inside the term");
        assert_eq!(status(&c, datetime!(2027-09-30 23:59:59 UTC)), Status::Active);
        assert_eq!(status(&c, c.exp), Status::Grace, "exp itself is already the grace");
        assert_eq!(status(&c, datetime!(2027-10-14 23:59:59 UTC)), Status::Grace);
        assert_eq!(status(&c, grace_until(&c)), Status::Lapsed, "the grace ends exactly here");
        assert_eq!(status(&c, grace_until(&c) + Duration::seconds(1)), Status::Lapsed);

        // A key sold with no grace at all lapses the instant it expires.
        let mut no_grace = claims();
        no_grace.grace_days = 0;
        assert_eq!(status(&no_grace, no_grace.exp), Status::Lapsed);

        assert_eq!(Status::NotYetValid.as_str(), "not_yet_valid");
        assert_eq!(Status::Active.as_str(), "active");
        assert_eq!(Status::Grace.as_str(), "grace");
        assert_eq!(Status::Lapsed.as_str(), "lapsed");
    }

    /// The plan rank the spec's "the strongest plan covers the inventory" rule reads, derived once
    /// here rather than written a second time where it is used.
    /// Mutation: swap `Teams` and `Home` in the enum -> the ordering assertion fails.
    #[test]
    fn a_plan_orders_by_strength_and_words_itself() {
        assert!(Plan::Home < Plan::Teams && Plan::Teams < Plan::Enterprise);
        assert_eq!(Plan::Home.as_str(), "home");
        assert_eq!(Plan::Teams.as_str(), "teams");
        assert_eq!(Plan::Enterprise.as_str(), "enterprise");
        assert_eq!(Period::Month.as_str(), "month");
        assert_eq!(Period::Year.as_str(), "year");
    }

    /// Every failure a client can provoke has a reason the API answers with, and the two that mean
    /// "we do not trust what signed this" answer the same one: a customer must not be able to tell
    /// an unknown key id from a bad signature, and the spec's error table has no third code.
    /// Mutation: give `UnknownKid` its own reason string -> the last assertion fails.
    #[test]
    fn every_failure_carries_the_reason_the_api_answers_with() {
        assert_eq!(KeyError::UnknownVersion.reason(), "plan_key_unknown_version");
        assert_eq!(KeyError::Malformed("x").reason(), "plan_key_malformed");
        assert_eq!(KeyError::Claims("x".to_owned()).reason(), "plan_key_malformed");
        assert_eq!(KeyError::Signature.reason(), "plan_key_signature");
        assert_eq!(KeyError::UnknownKid("2026z".to_owned()).reason(), "plan_key_signature");
    }
}
```

- [ ] **Step 3: Run them, see them fail**

Run: `git push -u origin feat/plan-key-module` then
`w0-build feat/plan-key-module 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`
Expected: the build fails with `error[E0433]: failed to resolve: use of undeclared crate or module` / `cannot find type Claims in this scope`, `EXIT=101`. Nothing has been implemented yet.

- [ ] **Step 4: The implementation**

`api/src/plan/key.rs`, above the test module:

```rust
//! The plan key: `taldro-plan-v1.<base64url payload>.<base64url Ed25519 signature>`.
//!
//! One line, no padding, only the base64url alphabet plus two dots and the literal prefix, so a key
//! survives a mail body, a `.env` file, a Kubernetes Secret and a text field. The version prefix
//! *is* the algorithm and it is compared as a literal, which is why the whole `alg`-confusion
//! family of JWT bugs cannot happen here; the payload is plain JSON a customer can read with
//! `base64 -d` and no tool, which matters while keys are mailed by hand.
//!
//! This module is pure and total. It reads no clock (`status` takes `now`), no environment
//! (`parse_pubkeys` takes the string the caller read), no file and no database; every input is a
//! `Result` and no input can panic it. The result is worth caching by `jti` -- but caching a pure
//! function is the caller's business, and it is `AppState`'s.
//!
//! The numbers a plan grants (`seats`, `items`, `ai`) are CLAIMS, not constants. There is no plan
//! table in this file and there must never be one: a working number that needs a release to change
//! is not a working number.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use time::{Duration, OffsetDateTime};

/// The literal every v1 key starts with. Compared, never parsed.
pub const PREFIX: &str = "taldro-plan-v1.";
/// The `v` claim a v1 key carries. The prefix and this field must agree.
const VERSION: u8 = 1;
/// Longer than any key this format can produce (a Teams key is about 380 characters). The bound is
/// here so that a megabyte of text costs a length check rather than an allocation.
const MAX_KEY_BYTES: usize = 4096;
/// The spec's range check on `grace_days`: a grace is weeks, not years.
const MAX_GRACE_DAYS: u16 = 90;

/// Everything that can be wrong with a key, one variant per answer a client gets.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum KeyError {
    /// A `taldro-plan-v2.` key on a v1 server, or a payload whose `v` is not 1.
    #[error("this key was issued for a newer taldro")]
    UnknownVersion,
    /// The string is not a key at all: the shape, the base64 or the JSON is wrong.
    #[error("the key is malformed: {0}")]
    Malformed(&'static str),
    /// The JSON parsed and the signature held, but a claim is missing, mistyped or out of range.
    #[error("the key's claims are invalid: {0}")]
    Claims(String),
    /// Signed with a key id this build does not trust.
    #[error("no public key is trusted under the id {0:?}")]
    UnknownKid(String),
    /// Signed with a key we trust the id of, by something that is not it.
    #[error("the signature does not match the payload")]
    Signature,
}

impl KeyError {
    /// The `details.reason` the API answers with. An unknown key id and a bad signature answer the
    /// same one on purpose: both mean "we do not trust what signed this", the customer can act on
    /// neither differently, and the spec's error table has no third code.
    pub fn reason(&self) -> &'static str {
        match self {
            KeyError::UnknownVersion => "plan_key_unknown_version",
            KeyError::Malformed(_) | KeyError::Claims(_) => "plan_key_malformed",
            KeyError::UnknownKid(_) | KeyError::Signature => "plan_key_signature",
        }
    }
}

/// The three plans a key can carry. `Free` is not one of them: Free is the absence of a key.
///
/// The derived `Ord` is the spec's plan rank -- Home < Teams < Enterprise -- which is what decides
/// which of several plans covers an inventory. Do not reorder the variants.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Plan {
    Home,
    Teams,
    Enterprise,
}

impl Plan {
    pub fn as_str(self) -> &'static str {
        match self {
            Plan::Home => "home",
            Plan::Teams => "teams",
            Plan::Enterprise => "enterprise",
        }
    }
}

/// The billing period that was PAID, which is what decides the AI unlock: a year is one period and
/// grants twelve months of actions on day one.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Period {
    Month,
    Year,
}

impl Period {
    pub fn as_str(self) -> &'static str {
        match self {
            Period::Month => "month",
            Period::Year => "year",
        }
    }
}

/// What the key buys of taldro's AI. `None` on the claim means it buys none at all.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Ai {
    /// Actions per seat per month, even when `period` is `year`; a year grants twelve times it.
    pub per_seat: u32,
    /// One bucket for the plan (Teams), or one bucket per seat-holder (Home).
    pub pooled: bool,
    /// Whether this key may buy AI from taldro's gateway on a self-hosted server.
    pub gateway: bool,
}

/// The v1 claim set, in the order the payload writes it.
///
/// `seats` and `items` of `0` mean unlimited (Enterprise). `sub` is the customer and is stable
/// across renewals -- everything that must survive one is keyed by it -- while `jti` is this key
/// and is new on every issue. Unknown fields are ignored: a v1 key that gains a field a future
/// release adds keeps working on today's binary.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Claims {
    pub v: u8,
    pub iss: String,
    pub kid: String,
    pub jti: String,
    pub sub: String,
    pub name: String,
    pub plan: Plan,
    pub seats: u32,
    pub items: u32,
    #[serde(default)]
    pub ai: Option<Ai>,
    pub period: Period,
    #[serde(with = "time::serde::rfc3339")]
    pub nbf: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub exp: OffsetDateTime,
    pub grace_days: u16,
    #[serde(default)]
    pub prev: Option<String>,
}

/// Where `now` falls in the key's term. The names are the ones `GET /me/plan` answers with.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Status {
    NotYetValid,
    Active,
    Grace,
    Lapsed,
}

impl Status {
    pub fn as_str(self) -> &'static str {
        match self {
            Status::NotYetValid => "not_yet_valid",
            Status::Active => "active",
            Status::Grace => "grace",
            Status::Lapsed => "lapsed",
        }
    }
}

/// The first instant at which the plan is no longer honoured: `exp` plus the key's own grace.
pub fn grace_until(claims: &Claims) -> OffsetDateTime {
    claims.exp + Duration::days(i64::from(claims.grace_days))
}

/// Which of the four states `now` is in. The clock is the caller's -- the server's, in production,
/// with no skew allowance: a server whose clock is badly wrong is the operator's problem and this
/// module does not try to detect it.
///
/// In grace NOTHING changes: seats, items and AI work exactly as they did. The grace is a fortnight
/// in which an invoice is paid, not a degraded mode.
pub fn status(claims: &Claims, now: OffsetDateTime) -> Status {
    if now < claims.nbf {
        Status::NotYetValid
    } else if now < claims.exp {
        Status::Active
    } else if now < grace_until(claims) {
        Status::Grace
    } else {
        Status::Lapsed
    }
}
```

`use base64::Engine;`, `URL_SAFE_NO_PAD` and `MAX_KEY_BYTES` are used by `verify` in Task 3; add them now and expect one `unused_imports` warning until then, or add them in Task 3 — either way `cargo clippy -- -D warnings` must be clean at the end of Task 3, not before.

- [ ] **Step 5: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-module 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`
Expected: `5 tests run: 5 passed`, `EXIT=0`.

- [ ] **Step 6: The mutations**

1. **MUST RUN (2/5, expiry ignored):** in `status`, replace `now < claims.exp` with `true` → `the_status_walks_not_yet_valid_active_grace_lapsed` fails on `assert_eq!(status(&c, c.exp), Status::Grace, "exp itself is already the grace")`.
2. **MUST RUN (3/5, grace mis-computed at the boundary):** in `status`, replace `now < grace_until(claims)` with `now <= grace_until(claims)` → the same test fails on `assert_eq!(status(&c, grace_until(&c)), Status::Lapsed, "the grace ends exactly here")`.
3. Not run: `Duration::days` → `Duration::hours` in `grace_until` → the same test fails on `assert_eq!(grace_until(&c), datetime!(2027-10-15 0:00 UTC), "exp plus fourteen days")`.
4. Not run: add `#[serde(deny_unknown_fields)]` to `Claims` → `unknown_fields_are_ignored_and_missing_or_mistyped_ones_are_not` fails on its first `expect("a v2 field is ignored, not fatal")`.
5. Not run: `#[serde(default)]` on every `Claims` field → the same test fails on `assert!(serde_json::from_value::<Claims>(missing).is_err(), "{field} is required")`.
6. Not run: give `KeyError::UnknownKid` the reason `"plan_key_unknown_key"` → `every_failure_carries_the_reason_the_api_answers_with` fails on its last assertion.

- [ ] **Step 7: Commit**

```bash
git add api/Cargo.toml api/Cargo.lock api/src/lib.rs api/src/plan/mod.rs api/src/plan/key.rs
git commit -m "feat(api): the plan key's claims and its four states"
```

`git diff --cached api/Cargo.lock` must show exactly one hunk: `"ring"` added to the `taldro` package's dependency list. If it shows anything else, unstage it and stop.

---

## Task 2: The public keys, compiled in and configurable

**Files:**
- Modify: `api/src/plan/key.rs`
- Branch: `feat/plan-key-module`

**Interfaces:**
- Produces `plan::key::PublicKey { pub kid: String, pub bytes: [u8; 32] }`.
- Produces `plan::key::PubkeyError { Shape(String), Kid(String), Base64(String), Length(String, usize), Duplicate(String) }`, `thiserror`, `Display` written to be wrapped by `ConfigError::Invalid("TALDRO_PLAN_PUBKEYS", e.to_string())` in plan 3.
- Produces `plan::key::parse_pubkeys(raw: &str) -> Result<Vec<PublicKey>, PubkeyError>`.
- Produces `plan::key::Verifier` with `new(Vec<PublicKey>) -> Verifier`, `builtin() -> Verifier`, `extended(&self, Vec<PublicKey>) -> Verifier`, `get(&self, kid: &str) -> Option<&PublicKey>`, `kids(&self) -> impl Iterator<Item = &str>`, `is_empty(&self) -> bool`.
- Produces the private `const BUILTIN: &str`, empty until Task 12.

- [ ] **Step 1: The failing tests**

Append to `mod tests`:

```rust
    /// One syntax for the built-in list and for `TALDRO_PLAN_PUBKEYS`, so `keygen` prints one line
    /// that can be pasted into either. Every way of getting it wrong is named, because the operator
    /// reading the error is holding a key they cannot use and needs to know which half is wrong.
    /// Mutation: accept a key of any length -> the `Length` assertion fails.
    #[test]
    fn the_public_key_list_is_kid_colon_base64url() {
        let a = URL_SAFE_NO_PAD.encode([1u8; 32]);
        let b = URL_SAFE_NO_PAD.encode([2u8; 32]);

        let keys = parse_pubkeys(&format!("2026a:{a},2026b:{b}")).expect("two good keys");
        assert_eq!(keys.len(), 2);
        assert_eq!(keys[0].kid, "2026a");
        assert_eq!(keys[0].bytes, [1u8; 32]);
        assert_eq!(keys[1].kid, "2026b");

        // Whitespace around the entries survives a copy out of a mail or a values file.
        let keys = parse_pubkeys(&format!("  2026a:{a} , 2026b:{b}  ")).expect("trimmed");
        assert_eq!(keys.len(), 2);

        // An unset variable and an empty one are the same thing: no extra keys.
        assert_eq!(parse_pubkeys("").unwrap(), vec![]);
        assert_eq!(parse_pubkeys("   ").unwrap(), vec![]);

        assert!(matches!(parse_pubkeys(&a), Err(PubkeyError::Shape(_))), "no kid");
        assert!(matches!(parse_pubkeys("2026a:"), Err(PubkeyError::Shape(_))), "no key");
        assert!(matches!(parse_pubkeys(&format!("2026 a:{a}")), Err(PubkeyError::Kid(_))));
        assert!(matches!(parse_pubkeys(&format!("2026A:{a}")), Err(PubkeyError::Kid(_))));
        assert!(matches!(parse_pubkeys("2026a:not base64!"), Err(PubkeyError::Base64(_))));
        assert!(matches!(
            parse_pubkeys(&format!("2026a:{}", URL_SAFE_NO_PAD.encode([1u8; 31]))),
            Err(PubkeyError::Length(_, 31))
        ));
        assert!(matches!(
            parse_pubkeys(&format!("2026a:{a},2026a:{b}")),
            Err(PubkeyError::Duplicate(_))
        ));
        // A padded key is a paste from the wrong tool and is refused rather than half-read.
        assert!(matches!(
            parse_pubkeys("2026a:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="),
            Err(PubkeyError::Base64(_))
        ));
    }

    /// The built-in list is what a self-hosted server verifies with, offline, with nothing to
    /// configure. This test is the only thing standing between a typo in a pasted key and a
    /// release that trusts nobody -- or, worse, that panics at startup.
    /// Mutation: make `Verifier::builtin` return `Verifier::new(vec![])` regardless -> the kid
    /// count assertion fails once Task 12 has filled the list.
    #[test]
    fn the_built_in_list_parses_and_its_kids_are_unique() {
        let parsed = parse_pubkeys(BUILTIN).expect("the built-in public key list parses");
        let builtin = Verifier::builtin();
        assert_eq!(builtin.kids().count(), parsed.len());
        for key in &parsed {
            assert_eq!(builtin.get(&key.kid).map(|k| k.bytes), Some(key.bytes));
        }
        assert!(builtin.get("nobody").is_none());
    }

    /// `TALDRO_PLAN_PUBKEYS` adds keys; it never replaces one. An operator who could swap the
    /// built-in key could sign their own plans -- which, as the spec says plainly, they can do by
    /// patching the binary anyway; what this rule buys is that an emergency setting cannot quietly
    /// turn a released, trusted key id into someone else's.
    /// Mutation: in `builtin_with`, push the extras BEFORE the built-in keys -> the assertion that
    /// the built-in bytes win fails.
    #[test]
    fn an_extra_key_never_replaces_a_built_in_one() {
        let builtin = PublicKey { kid: "2026a".to_owned(), bytes: [7u8; 32] };
        let impostor = PublicKey { kid: "2026a".to_owned(), bytes: [9u8; 32] };
        let extra = PublicKey { kid: "2026z".to_owned(), bytes: [8u8; 32] };

        let v = Verifier::new(vec![builtin.clone()]).extended(vec![impostor, extra]);
        assert_eq!(v.get("2026a").unwrap().bytes, [7u8; 32], "the build's own key wins");
        assert_eq!(v.get("2026z").unwrap().bytes, [8u8; 32], "and the new one is added");
        assert!(Verifier::new(vec![]).is_empty());
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build feat/plan-key-module 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`
Expected: `cannot find function parse_pubkeys in this scope` and `cannot find type Verifier in this scope`, `EXIT=101`.

- [ ] **Step 3: The implementation**

Append to `api/src/plan/key.rs`, after `status`:

```rust
/// The public keys this build trusts, in the same `kid:base64url[,kid:base64url…]` syntax as
/// `TALDRO_PLAN_PUBKEYS` -- one syntax, one parser, and one line for `keygen` to print.
///
/// EMPTY until the owner's first `plan_key keygen` (see the plan's last task). Nothing reads this
/// list yet; a test key committed here would be trusted by every release, so there is none.
///
/// Rotation, in order: generate the new kid with the tool; add it here and RELEASE; only then issue
/// keys signed with it; keep the old kid here until every key it signed has passed `exp +
/// grace_days`; remove it in a later release.
const BUILTIN: &str = "";

/// One Ed25519 public key and the id keys name it by.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PublicKey {
    pub kid: String,
    pub bytes: [u8; 32],
}

/// Everything that can be wrong with a public key list. The messages are written to read well
/// after `TALDRO_PLAN_PUBKEYS is invalid: `, which is how the API will refuse to start on one.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum PubkeyError {
    #[error("{0:?} is not `kid:base64url-public-key`")]
    Shape(String),
    #[error("the key id {0:?} is not one to sixteen characters of a-z, 0-9 or -")]
    Kid(String),
    #[error("the key for {0:?} is not base64url without padding")]
    Base64(String),
    #[error("the key for {0:?} is {1} bytes, and an Ed25519 public key is 32")]
    Length(String, usize),
    #[error("the key id {0:?} appears twice")]
    Duplicate(String),
}

/// `kid:base64url[,kid:base64url…]` into keys. Pure: the caller read the string, from the
/// environment or from `BUILTIN`, and this function never looks at either.
pub fn parse_pubkeys(raw: &str) -> Result<Vec<PublicKey>, PubkeyError> {
    let mut out: Vec<PublicKey> = Vec::new();
    for entry in raw.split(',') {
        let entry = entry.trim();
        if entry.is_empty() {
            // An unset variable, an empty one and a trailing comma all mean "no more keys".
            continue;
        }
        let (kid, encoded) = entry
            .split_once(':')
            .ok_or_else(|| PubkeyError::Shape(entry.to_owned()))?;
        let (kid, encoded) = (kid.trim(), encoded.trim());
        if kid.is_empty() || encoded.is_empty() {
            return Err(PubkeyError::Shape(entry.to_owned()));
        }
        if kid.len() > 16 || !kid.chars().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '-') {
            return Err(PubkeyError::Kid(kid.to_owned()));
        }
        let decoded = URL_SAFE_NO_PAD
            .decode(encoded)
            .map_err(|_| PubkeyError::Base64(kid.to_owned()))?;
        let bytes: [u8; 32] = decoded
            .as_slice()
            .try_into()
            .map_err(|_| PubkeyError::Length(kid.to_owned(), decoded.len()))?;
        if out.iter().any(|k| k.kid == kid) {
            return Err(PubkeyError::Duplicate(kid.to_owned()));
        }
        out.push(PublicKey { kid: kid.to_owned(), bytes });
    }
    Ok(out)
}

/// The keys a verification trusts, in precedence order.
#[derive(Debug, Clone, Default)]
pub struct Verifier {
    keys: Vec<PublicKey>,
}

impl Verifier {
    pub fn new(keys: Vec<PublicKey>) -> Verifier {
        Verifier { keys }
    }

    /// What this build trusts on its own, with nothing configured. `expect` is safe and is proved
    /// safe by `the_built_in_list_parses_and_its_kids_are_unique`: the argument is a literal in
    /// this file, so a bad paste is a failing test and never a failing boot.
    pub fn builtin() -> Verifier {
        Verifier::new(parse_pubkeys(BUILTIN).expect("the built-in public key list is a literal"))
    }

    /// The built-in list plus the operator's extras. A build ALWAYS trusts its own list first: an
    /// extra key with a built-in kid is ignored, never substituted.
    pub fn extended(&self, extra: Vec<PublicKey>) -> Verifier {
        let mut keys = self.keys.clone();
        for key in extra {
            if !keys.iter().any(|k| k.kid == key.kid) {
                keys.push(key);
            }
        }
        Verifier { keys }
    }

    pub fn get(&self, kid: &str) -> Option<&PublicKey> {
        self.keys.iter().find(|k| k.kid == kid)
    }

    pub fn kids(&self) -> impl Iterator<Item = &str> {
        self.keys.iter().map(|k| k.kid.as_str())
    }

    pub fn is_empty(&self) -> bool {
        self.keys.is_empty()
    }
}
```

Note the interface change the test drove: the combining method is `Verifier::extended(&self, extra)`, so plan 3 writes `Verifier::builtin().extended(parse_pubkeys(&raw)?)` and a test writes it against any base list.

- [ ] **Step 4: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-module 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`
Expected: `8 tests run: 8 passed`, `EXIT=0`.

- [ ] **Step 5: The mutations**

1. Not run: in `parse_pubkeys`, replace the `try_into` length check with `decoded.resize(32, 0)` → `the_public_key_list_is_kid_colon_base64url` fails on `Err(PubkeyError::Length(_, 31))`.
2. Not run: drop the duplicate check → the same test fails on `Err(PubkeyError::Duplicate(_))`.
3. Not run: allow any `kid` characters → the same test fails on `Err(PubkeyError::Kid(_))` for `"2026 a"`.
4. Not run: in `extended`, `keys.insert(0, key)` instead of the guarded push → `an_extra_key_never_replaces_a_built_in_one` fails on `assert_eq!(v.get("2026a").unwrap().bytes, [7u8; 32], "the build's own key wins")`.

- [ ] **Step 6: Commit**

```bash
git add api/src/plan/key.rs
git commit -m "feat(api): the compiled-in plan public keys and their syntax"
```

---

## Task 3: `verify` — the format, the signature and the range checks

**Files:**
- Modify: `api/src/plan/key.rs`
- Branch: `feat/plan-key-module`

**Interfaces:**
- Produces `plan::key::Verified { pub claims: Claims, pub key: String }` — `key` is the input with every whitespace character removed, which is what plan 4 stores in `plan_claims.key`.
- Produces `plan::key::verify(raw: &str, keys: &Verifier) -> Result<Verified, KeyError>`.
- Produces `impl Verified { pub fn status(&self, now: OffsetDateTime) -> Status }`.

- [ ] **Step 1: The failing tests**

Append to `mod tests`:

```rust
    use ring::rand::SystemRandom;
    use ring::signature::{Ed25519KeyPair, KeyPair};

    /// A signing pair made here and dropped when the test ends. No test in this crate ever needs
    /// the real private key, and none is committed: the fixture file in Task 4 carries public
    /// material only.
    pub(super) fn pair(kid: &str) -> (Ed25519KeyPair, Verifier) {
        let doc = Ed25519KeyPair::generate_pkcs8(&SystemRandom::new()).expect("ring generates");
        let signer = Ed25519KeyPair::from_pkcs8(doc.as_ref()).expect("its own document parses");
        let mut bytes = [0u8; 32];
        bytes.copy_from_slice(signer.public_key().as_ref());
        (signer, Verifier::new(vec![PublicKey { kid: kid.to_owned(), bytes }]))
    }

    /// Sign arbitrary payload BYTES, so a test can sign something that is not a valid claim set.
    pub(super) fn sign_payload(signer: &Ed25519KeyPair, payload_json: &[u8]) -> String {
        let payload = URL_SAFE_NO_PAD.encode(payload_json);
        let signature = URL_SAFE_NO_PAD.encode(signer.sign(payload.as_bytes()).as_ref());
        format!("{PREFIX}{payload}.{signature}")
    }

    pub(super) fn issue_test_key(signer: &Ed25519KeyPair, c: &Claims) -> String {
        sign_payload(signer, serde_json::to_string(c).expect("claims serialise").as_bytes())
    }

    /// The whole happy path: a key this build trusts reads back exactly the claims that were
    /// signed, and the normalised key string comes back with it for the claim row to store.
    /// Mutation: return `Claims::default()`-shaped values instead of the parsed ones -> the
    /// `assert_eq!(v.claims, claims())` fails.
    #[test]
    fn a_good_key_verifies_and_reads_back_every_claim() {
        let (signer, keys) = pair("test0000");
        let key = issue_test_key(&signer, &claims());
        assert!(key.starts_with("taldro-plan-v1."), "{key}");
        assert!(key.len() < 600, "a Teams key is about 380 characters, not {}", key.len());

        let v = verify(&key, &keys).expect("a key we just signed verifies");
        assert_eq!(v.claims, claims());
        assert_eq!(v.key, key, "the normalised key, for the claim row");
        assert_eq!(v.status(datetime!(2027-01-01 0:00 UTC)), Status::Active);
    }

    /// The signature is over the payload SEGMENT's bytes exactly as they appear in the key, never
    /// over a re-serialisation of the parsed JSON -- so canonicalisation can never become a forgery
    /// path. The second half of this test is that forgery attempt: the same claims, the same
    /// signature, different bytes.
    /// MUST-RUN mutation (1/5, the signature check removed): replace the `UnparsedPublicKey::new(
    /// ...).verify(...)` call with `Ok::<(), KeyError>(())` -> this test fails on
    /// `assert_eq!(verify(&forged, &keys), Err(KeyError::Signature), "the same claims, different
    /// bytes, the old signature")`.
    #[test]
    fn a_tampered_payload_or_signature_is_refused() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        let payload = good.strip_prefix(PREFIX).unwrap().split('.').next().unwrap().to_owned();
        let signature = good.rsplit('.').next().unwrap().to_owned();

        // A different claim set with the old signature: eight seats becomes eight hundred.
        let mut greedy = claims();
        greedy.seats = 800;
        let tampered = format!(
            "{PREFIX}{}.{signature}",
            URL_SAFE_NO_PAD.encode(serde_json::to_string(&greedy).unwrap())
        );
        assert_eq!(verify(&tampered, &keys), Err(KeyError::Signature));

        // The same claims in different bytes: serde_json sorts an object's keys, so a round trip
        // through `Value` re-serialises the identical claim set as a different string.
        let json = String::from_utf8(URL_SAFE_NO_PAD.decode(&payload).unwrap()).unwrap();
        let resorted =
            serde_json::to_string(&serde_json::from_str::<serde_json::Value>(&json).unwrap()).unwrap();
        assert_ne!(resorted, json, "the same claims, written in a different order");
        let forged = format!("{PREFIX}{}.{signature}", URL_SAFE_NO_PAD.encode(&resorted));
        assert_eq!(
            verify(&forged, &keys),
            Err(KeyError::Signature),
            "the same claims, different bytes, the old signature"
        );

        // A signature that is the right length and the wrong bytes.
        let mut bytes = URL_SAFE_NO_PAD.decode(&signature).unwrap();
        bytes[0] ^= 0x01;
        let flipped = format!("{PREFIX}{payload}.{}", URL_SAFE_NO_PAD.encode(&bytes));
        assert_eq!(verify(&flipped, &keys), Err(KeyError::Signature));

        // A signature that is not 64 bytes is malformed, not a signature failure.
        let short = format!("{PREFIX}{payload}.{}", URL_SAFE_NO_PAD.encode([0u8; 32]));
        assert!(matches!(verify(&short, &keys), Err(KeyError::Malformed(_))));
    }

    /// A key signed by a pair we do not hold, and a key naming an id we do not know, are two
    /// different mistakes to the owner and the same answer to a customer.
    /// Mutation: fall back to the first key in the list when the kid is unknown -> the
    /// `UnknownKid` assertion fails.
    #[test]
    fn a_key_from_another_pair_or_an_unknown_id_is_refused() {
        let (ours, keys) = pair("test0000");
        let (theirs, _) = pair("test0000");

        assert_eq!(
            verify(&issue_test_key(&theirs, &claims()), &keys),
            Err(KeyError::Signature),
            "the id is one we trust and the pair is not"
        );

        let mut elsewhere = claims();
        elsewhere.kid = "2026z".to_owned();
        assert_eq!(
            verify(&issue_test_key(&ours, &elsewhere), &keys),
            Err(KeyError::UnknownKid("2026z".to_owned()))
        );
        assert_eq!(
            verify(&issue_test_key(&ours, &claims()), &Verifier::new(vec![])),
            Err(KeyError::UnknownKid("test0000".to_owned())),
            "a build with no keys trusts nothing, and says so without panicking"
        );
    }

    /// The version prefix IS the algorithm, compared as a literal. A v2 key on a v1 server answers
    /// "this key was issued for a newer taldro" rather than being read as something it is not, and
    /// the `v` inside the payload must agree with the prefix outside it.
    /// MUST-RUN mutation (4/5, the version prefix not checked): replace the `strip_prefix(PREFIX)`
    /// branch with `key.split_once('.')` and read whatever follows -> this test fails on
    /// `assert_eq!(verify(&v2, &keys), Err(KeyError::UnknownVersion), "a v2 key on a v1 server")`.
    #[test]
    fn only_the_v1_prefix_is_read_and_anything_else_needs_a_newer_taldro() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());

        let v2 = good.replacen("taldro-plan-v1.", "taldro-plan-v2.", 1);
        assert_eq!(verify(&v2, &keys), Err(KeyError::UnknownVersion), "a v2 key on a v1 server");
        assert_eq!(
            verify(&good.replacen("taldro-plan-v1.", "taldro-plan-v11.", 1), &keys),
            Err(KeyError::UnknownVersion)
        );

        // A v1 envelope whose payload says v2: the same answer, because the payload decides what
        // the claims mean and this build only knows what v1 means.
        let mut future = claims();
        future.v = 2;
        assert_eq!(verify(&issue_test_key(&signer, &future), &keys), Err(KeyError::UnknownVersion));

        // Anything that is not a taldro plan key at all is malformed, not "a newer taldro".
        for other in ["eyJhbGciOiJIUzI1NiJ9.e30.x", "taldro-plan.v1.a.b", "", "Bearer abc"] {
            assert!(matches!(verify(other, &keys), Err(KeyError::Malformed(_))), "{other:?}");
        }
    }

    /// Verification is total: every malformed input is a typed error and none of them is a panic.
    /// This is the table; Task 4's sweep is the same claim made exhaustively.
    /// Mutation: index the segments with `parts[1]` instead of matching the iterator -> this test
    /// panics with "index out of bounds" instead of failing, which is the point of the rule.
    #[test]
    fn nothing_that_is_not_a_key_can_panic_it() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        let payload = good.strip_prefix(PREFIX).unwrap().split('.').next().unwrap().to_owned();

        let cases: Vec<String> = vec![
            PREFIX.to_owned(),                                     // prefix and nothing else
            format!("{PREFIX}."),                                  // two empty segments
            format!("{PREFIX}{payload}"),                          // one segment
            format!("{PREFIX}{payload}.."),                        // three segments
            format!("{PREFIX}{payload}.a.b"),                      // three segments, all present
            format!("{PREFIX}.{payload}"),                         // empty payload
            format!("{PREFIX}not+base64url/.{payload}"),           // the wrong alphabet
            format!("{PREFIX}{}.{payload}", URL_SAFE_NO_PAD.encode("not json")),
            format!("{PREFIX}{}.{payload}", URL_SAFE_NO_PAD.encode("[]")),
            format!("{PREFIX}{}.{payload}", URL_SAFE_NO_PAD.encode(r#"{"v":1}"#)), // no kid
            format!("{PREFIX}{}.{payload}", URL_SAFE_NO_PAD.encode(r#"{"v":"1","kid":"x"}"#)),
            format!("{PREFIX}{}", "A".repeat(MAX_KEY_BYTES)),      // too long
            good.replacen('.', "", 1),                             // the prefix's dot removed
            "\u{0}\u{1}\u{2}".to_owned(),                          // control characters
            "taldro-plan-v1".to_owned(),                           // the prefix without its dot
        ];
        for case in cases {
            let answer = verify(&case, &keys);
            assert!(answer.is_err(), "{case:?} verified");
            // And the error is one of ours, with a reason an API answer can carry.
            let reason = answer.unwrap_err().reason();
            assert!(
                ["plan_key_malformed", "plan_key_unknown_version", "plan_key_signature"]
                    .contains(&reason),
                "{case:?} answered {reason}"
            );
        }
    }

    /// A key arrives by mail and mail clients wrap lines, so every whitespace character is removed
    /// before anything else -- the alphabet is base64url plus two dots and a literal prefix, none
    /// of which is whitespace, so stripping cannot destroy a good key.
    /// Mutation: `raw.trim()` instead of stripping throughout -> the wrapped-key assertion fails.
    #[test]
    fn a_key_wrapped_by_a_mail_client_still_verifies() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        let wrapped: String = good
            .as_bytes()
            .chunks(76)
            .map(|line| String::from_utf8_lossy(line).into_owned())
            .collect::<Vec<_>>()
            .join("\r\n");
        assert_ne!(wrapped, good);
        let v = verify(&format!("  \n{wrapped}\n\t"), &keys).expect("a wrapped key still verifies");
        assert_eq!(v.key, good, "and the stored form is the unwrapped one");
    }

    /// The range checks run AFTER the signature, never before: a claim set nobody signed must not
    /// be able to tell an attacker which of its fields we would have objected to. Each of these is
    /// signed by a pair we trust, so each answer is about the claims and not about the signature.
    /// Mutation: move `check(&claims)?` above the signature verification -> the last assertion,
    /// which signs the same nonsense with an untrusted pair, gets `Claims` instead of `Signature`.
    #[test]
    fn the_claims_are_range_checked_and_only_after_the_signature() {
        let (ours, keys) = pair("test0000");
        let (theirs, _) = pair("test0000");

        let mut negative_term = claims();
        negative_term.exp = negative_term.nbf;
        let mut long_grace = claims();
        long_grace.grace_days = 400;
        let mut nameless = claims();
        nameless.name = "   ".to_owned();
        let mut not_ours = claims();
        not_ours.iss = "someone-else".to_owned();
        let mut no_customer = claims();
        no_customer.sub = String::new();

        for bad in [&negative_term, &long_grace, &nameless, &not_ours, &no_customer] {
            let answer = verify(&issue_test_key(&ours, bad), &keys);
            assert!(matches!(answer, Err(KeyError::Claims(_))), "{bad:?} answered {answer:?}");
            assert_eq!(answer.unwrap_err().reason(), "plan_key_malformed");
        }

        // Unlimited is a real claim, not an out-of-range one: Enterprise is seats 0, items 0.
        let mut unlimited = claims();
        unlimited.plan = Plan::Enterprise;
        unlimited.seats = 0;
        unlimited.items = 0;
        unlimited.ai = None;
        verify(&issue_test_key(&ours, &unlimited), &keys).expect("an Enterprise key is valid");

        assert_eq!(
            verify(&issue_test_key(&theirs, &long_grace), &keys),
            Err(KeyError::Signature),
            "nonsense nobody signed is a signature failure and says nothing about the claims"
        );
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build feat/plan-key-module 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`
Expected: `cannot find function verify in this scope`, `EXIT=101`.

- [ ] **Step 3: The implementation**

Append to `api/src/plan/key.rs`:

```rust
/// A key whose signature held and whose claims are in range.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Verified {
    pub claims: Claims,
    /// The key as it will be stored: the input with every whitespace character removed.
    pub key: String,
}

impl Verified {
    pub fn status(&self, now: OffsetDateTime) -> Status {
        status(&self.claims, now)
    }
}

/// Turn a key string into claims, or into a typed refusal. Total: no input panics this function.
///
/// The order is the spec's, and the order is the security: the prefix is compared as a literal, the
/// two segments are decoded, the key id is read from the payload ONLY to choose a public key with,
/// the signature is checked over the payload segment's own bytes, and only then is anything the
/// payload says believed -- which is why the range checks are last.
pub fn verify(raw: &str, keys: &Verifier) -> Result<Verified, KeyError> {
    if raw.len() > MAX_KEY_BYTES {
        return Err(KeyError::Malformed("the key is longer than any key this format produces"));
    }
    // Mail clients wrap long lines; the alphabet contains no whitespace, so removing all of it
    // cannot damage a good key and saves every caller a trimming rule of its own.
    let key: String = raw.chars().filter(|c| !c.is_whitespace()).collect();

    let rest = match key.strip_prefix(PREFIX) {
        Some(rest) => rest,
        None if key.starts_with("taldro-plan-v") => return Err(KeyError::UnknownVersion),
        None => return Err(KeyError::Malformed("this is not a taldro plan key")),
    };

    let mut segments = rest.split('.');
    let (payload, signature) = match (segments.next(), segments.next(), segments.next()) {
        (Some(payload), Some(signature), None) if !payload.is_empty() && !signature.is_empty() => {
            (payload, signature)
        }
        _ => return Err(KeyError::Malformed("a key is a prefix, a payload and a signature")),
    };

    let payload_bytes = URL_SAFE_NO_PAD
        .decode(payload)
        .map_err(|_| KeyError::Malformed("the payload is not base64url without padding"))?;
    let signature_bytes = URL_SAFE_NO_PAD
        .decode(signature)
        .map_err(|_| KeyError::Malformed("the signature is not base64url without padding"))?;
    if signature_bytes.len() != 64 {
        return Err(KeyError::Malformed("an Ed25519 signature is 64 bytes"));
    }

    /// Read out of the payload BEFORE anything in it is trusted, and used for nothing but choosing
    /// a public key. A wrong guess here costs a signature check that then fails.
    #[derive(serde::Deserialize)]
    struct Header {
        v: u8,
        kid: String,
    }
    let header: Header = serde_json::from_slice(&payload_bytes)
        .map_err(|_| KeyError::Malformed("the payload is not a v1 claim set"))?;
    if header.v != VERSION {
        return Err(KeyError::UnknownVersion);
    }
    let public = keys
        .get(&header.kid)
        .ok_or_else(|| KeyError::UnknownKid(header.kid.clone()))?;

    ring::signature::UnparsedPublicKey::new(&ring::signature::ED25519, public.bytes.as_slice())
        .verify(payload.as_bytes(), &signature_bytes)
        .map_err(|_| KeyError::Signature)?;

    let claims: Claims =
        serde_json::from_slice(&payload_bytes).map_err(|e| KeyError::Claims(e.to_string()))?;
    check(&claims)?;
    Ok(Verified { claims, key })
}

/// The claim ranges, checked after the signature. `seats`, `items`, `grace_days` and `ai.per_seat`
/// cannot be negative because they are unsigned -- serde refuses `-1` before this function is
/// reached -- so what is left is the arithmetic that has to hold and the strings that have to be
/// there.
fn check(c: &Claims) -> Result<(), KeyError> {
    let bad = |message: &str| Err(KeyError::Claims(message.to_owned()));
    if c.v != VERSION {
        return Err(KeyError::UnknownVersion);
    }
    if c.iss != "taldro" {
        return bad("iss is not taldro");
    }
    if c.kid.is_empty() || c.jti.is_empty() || c.sub.is_empty() {
        return bad("kid, jti and sub are required");
    }
    if c.jti.len() > 64 || c.sub.len() > 64 || c.kid.len() > 16 {
        return bad("kid, jti and sub are short identifiers");
    }
    if c.name.trim().is_empty() || c.name.chars().count() > 200 {
        return bad("name is one to two hundred characters");
    }
    if c.nbf >= c.exp {
        return bad("nbf is not before exp");
    }
    if c.grace_days > MAX_GRACE_DAYS {
        return bad("grace_days is at most ninety");
    }
    if let Some(prev) = &c.prev
        && (prev.is_empty() || prev.len() > 64)
    {
        return bad("prev is a key id");
    }
    Ok(())
}
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-module 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`
Expected: `15 tests run: 15 passed`, `EXIT=0`.

If `let … && …` (let-chains) is rejected by the toolchain, write the `prev` check as a nested `if let`; the crate is edition 2024 on 1.94, where let-chains are stable.

- [ ] **Step 5: The mutations**

1. **MUST RUN (1/5, the signature check removed):** replace the `UnparsedPublicKey::new(...).verify(...)` call and its `?` with nothing → `a_tampered_payload_or_signature_is_refused` fails on `assert_eq!(verify(&forged, &keys), Err(KeyError::Signature), "the same claims, different bytes, the old signature")`.
2. **MUST RUN (4/5, the version prefix not checked):** replace the `strip_prefix(PREFIX)` match with `key.split_once('.').map(|(_, rest)| rest)` → `only_the_v1_prefix_is_read_and_anything_else_needs_a_newer_taldro` fails on `assert_eq!(verify(&v2, &keys), Err(KeyError::UnknownVersion), "a v2 key on a v1 server")`.
3. Not run: verify over `&payload_bytes` (the decoded JSON) instead of `payload.as_bytes()` → the same-claims-different-bytes assertion in `a_tampered_payload_or_signature_is_refused` fails, because the forgery then verifies.
4. Not run: drop the `signature_bytes.len() != 64` check → the same test fails on `assert!(matches!(verify(&short, &keys), Err(KeyError::Malformed(_))))` (ring answers `Signature`, which is the wrong answer to "this is not a signature").
5. Not run: move `check(&claims)?` above the signature check → `the_claims_are_range_checked_and_only_after_the_signature` fails on its last assertion.
6. Not run: `c.nbf >= c.exp` → `c.nbf > c.exp` → the same test fails on the `negative_term` row.
7. Not run: drop the whitespace filter and use `raw.trim()` → `a_key_wrapped_by_a_mail_client_still_verifies` fails on `.expect("a wrapped key still verifies")`.

- [ ] **Step 6: Commit**

```bash
git add api/src/plan/key.rs
git commit -m "feat(api): verify a plan key, totally and in the spec's order"
```

---

## Task 4: The committed vectors and the reject sweep

**Files:**
- Create: `api/tests/fixtures/plan-key-v1-vectors.json`
- Modify: `api/src/plan/key.rs`
- Branch: `feat/plan-key-module`

**Interfaces:** none new. Two tests and one `#[ignore]`d generator.

- [ ] **Step 1: The failing tests**

Append to `mod tests`:

```rust
    /// The committed vectors, so that a refactor which changes what a byte on the wire MEANS
    /// breaks a test -- which a suite that mints a fresh pair every run cannot do. The file holds
    /// public material only: a TEST-ONLY key id, its 32-byte public key, and the answer each
    /// string must produce. Regenerate it with `regenerate_the_committed_vectors` below.
    /// Mutation: decode the payload with the standard alphabet instead of base64url -> the `ok`
    /// row fails, because the vector key carries a `-` or `_` in its payload.
    #[test]
    fn every_committed_vector_answers_exactly_what_the_file_says() {
        #[derive(serde::Deserialize)]
        struct Vectors {
            kid: String,
            public_key: String,
            cases: Vec<Case>,
        }
        #[derive(serde::Deserialize)]
        struct Case {
            name: String,
            key: String,
            expect: String,
            #[serde(default)]
            #[serde(with = "time::serde::rfc3339::option")]
            now: Option<OffsetDateTime>,
            #[serde(default)]
            status: Option<String>,
        }

        let raw = include_str!("../../tests/fixtures/plan-key-v1-vectors.json");
        let vectors: Vectors = serde_json::from_str(raw).expect("the vector file parses");
        let keys = parse_pubkeys(&format!("{}:{}", vectors.kid, vectors.public_key))
            .map(Verifier::new)
            .expect("the vector public key parses");
        assert_eq!(vectors.kid, "test0000", "the vectors are signed by a TEST pair, never by ours");
        assert!(!vectors.cases.is_empty());

        for case in &vectors.cases {
            let answer = verify(&case.key, &keys);
            let got = match &answer {
                Ok(_) => "ok".to_owned(),
                Err(e) => e.reason().to_owned(),
            };
            assert_eq!(got, case.expect, "{}: {answer:?}", case.name);
            if let (Ok(v), Some(now), Some(expected)) = (&answer, case.now, case.status.as_deref()) {
                assert_eq!(v.status(now).as_str(), expected, "{}", case.name);
            }
        }
    }

    /// Exhaustively: every one-byte change to a good key, and every truncation of it, is refused
    /// and none of them panics. This is the property test the spec asks for over the rejects, and
    /// it needs no new dependency -- the input space that matters here is one key's own bytes.
    /// Mutation: in `verify`, `payload.is_empty()` -> `false` in the segment match -> the
    /// truncation sweep panics or returns Ok on the empty-payload case and the assertion fails.
    #[test]
    fn every_one_byte_change_and_every_truncation_is_refused() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        verify(&good, &keys).expect("the key we are mutating is a good one");

        let bytes = good.as_bytes();
        // Four representative replacements per position: a different base64url character, a dot,
        // a space (which the normaliser removes, so the key becomes one character shorter), and a
        // byte outside the alphabet entirely.
        for position in 0..bytes.len() {
            for replacement in [b'A', b'.', b' ', b'%'] {
                if bytes[position] == replacement {
                    continue;
                }
                let mut changed = bytes.to_vec();
                changed[position] = replacement;
                let candidate = String::from_utf8(changed).expect("ascii in, ascii out");
                assert!(
                    verify(&candidate, &keys).is_err(),
                    "byte {position} as {:?} still verified",
                    replacement as char
                );
            }
        }
        for length in 0..bytes.len() {
            let candidate = &good[..length];
            assert!(verify(candidate, &keys).is_err(), "the first {length} bytes verified");
        }
        // And one byte appended, which base64url will usually still decode.
        for suffix in ["A", "=", ".", "\u{0}"] {
            assert!(verify(&format!("{good}{suffix}"), &keys).is_err(), "{suffix:?}");
        }
    }

    /// How `api/tests/fixtures/plan-key-v1-vectors.json` was made, kept in the repository so it can
    /// be made again. It is `#[ignore]`d: it mints a signing pair, prints the file to stdout and
    /// DISCARDS the private key, which is why the vectors can be regenerated but never re-signed
    /// with the same pair -- and why no signing key is committed anywhere in this repository.
    ///
    ///     cargo test --lib plan::key::tests::regenerate_the_committed_vectors -- --ignored --nocapture
    #[test]
    #[ignore = "writes nothing; prints a new vector file for a human to commit"]
    fn regenerate_the_committed_vectors() {
        let (signer, _) = pair("test0000");
        let mut public = [0u8; 32];
        public.copy_from_slice(signer.public_key().as_ref());

        let good = issue_test_key(&signer, &claims());
        let payload = good.strip_prefix(PREFIX).unwrap().split('.').next().unwrap().to_owned();
        let signature = good.rsplit('.').next().unwrap().to_owned();
        let mut greedy = claims();
        greedy.seats = 800;
        let mut lapsing = claims();
        lapsing.jti = "01K6M3F0RS5T7V9XZB2D4G6H8K".to_owned();
        let mut future = claims();
        future.v = 2;
        let mut elsewhere = claims();
        elsewhere.kid = "2026z".to_owned();
        let mut long_grace = claims();
        long_grace.grace_days = 400;

        let cases = serde_json::json!([
            { "name": "a good Teams key, active", "key": good, "expect": "ok",
              "now": "2027-01-01T00:00:00Z", "status": "active" },
            { "name": "the same key, in its grace", "key": issue_test_key(&signer, &lapsing),
              "expect": "ok", "now": "2027-10-08T00:00:00Z", "status": "grace" },
            { "name": "the same key, lapsed", "key": issue_test_key(&signer, &lapsing),
              "expect": "ok", "now": "2027-11-01T00:00:00Z", "status": "lapsed" },
            { "name": "the same key, before its term", "key": good, "expect": "ok",
              "now": "2026-01-01T00:00:00Z", "status": "not_yet_valid" },
            { "name": "a tampered payload with the old signature",
              "key": format!("{PREFIX}{}.{signature}",
                             URL_SAFE_NO_PAD.encode(serde_json::to_string(&greedy).unwrap())),
              "expect": "plan_key_signature" },
            { "name": "a v2 prefix", "key": good.replacen("taldro-plan-v1.", "taldro-plan-v2.", 1),
              "expect": "plan_key_unknown_version" },
            { "name": "a v2 payload in a v1 envelope", "key": issue_test_key(&signer, &future),
              "expect": "plan_key_unknown_version" },
            { "name": "an unknown key id", "key": issue_test_key(&signer, &elsewhere),
              "expect": "plan_key_signature" },
            { "name": "a truncated payload segment",
              "key": format!("{PREFIX}{}.{signature}", &payload[..payload.len() - 4]),
              "expect": "plan_key_malformed" },
            { "name": "a payload that is not base64url",
              "key": format!("{PREFIX}not+base64/.{signature}"), "expect": "plan_key_malformed" },
            { "name": "one segment", "key": format!("{PREFIX}{payload}"),
              "expect": "plan_key_malformed" },
            { "name": "valid JSON, invalid claims", "key": issue_test_key(&signer, &long_grace),
              "expect": "plan_key_malformed" },
        ]);

        let file = serde_json::json!({
            "README": concat!(
                "TEST-ONLY vectors for api/src/plan/key.rs. The pair that signed these was ",
                "generated inside `regenerate_the_committed_vectors`, used once and discarded: ",
                "this file holds PUBLIC material only, and `test0000` is never a production key ",
                "id. Regenerate with `cargo test --lib ",
                "plan::key::tests::regenerate_the_committed_vectors -- --ignored --nocapture`."
            ),
            "kid": "test0000",
            "public_key": URL_SAFE_NO_PAD.encode(public),
            "cases": cases,
        });
        println!("{}", serde_json::to_string_pretty(&file).unwrap());
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push` then
`w0-build feat/plan-key-module 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`
Expected: the build fails with `couldn't read api/src/plan/../../tests/fixtures/plan-key-v1-vectors.json: No such file or directory`, `EXIT=101`. The sweep does not compile-fail; it is the vector file that is missing.

- [ ] **Step 3: Generate the vectors**

Run:
`w0-build feat/plan-key-module 'cd api && cargo test --lib plan::key::tests::regenerate_the_committed_vectors -- --ignored --nocapture; echo "EXIT=$?"'`

The build fails the same way (the file is still missing and `include_str!` is compile-time), so first comment out the whole `every_committed_vector_answers_exactly_what_the_file_says` body with a `/* … */`, run the generator, restore the body. Then copy the printed JSON — from the line beginning `{` to its matching `}` — into `api/tests/fixtures/plan-key-v1-vectors.json` on the workstation, verbatim, with a trailing newline. Nothing is copied back from the build host: the file is text on stdout.

Check by eye before saving: `"kid": "test0000"`, a `public_key` of 43 base64url characters, twelve cases, and no field anywhere containing a private key (the generator never prints one — if you see a `MC4CAQAw…` string, stop and report).

- [ ] **Step 4: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-module 'cd api && cargo nextest run --lib plan::; echo "EXIT=$?"'`
Expected: `17 tests run: 17 passed` (the `#[ignore]`d generator is skipped), `EXIT=0`. The sweep is about 1 600 verifications and takes well under a second.

- [ ] **Step 5: The mutations**

1. Not run: in `verify`, swap `URL_SAFE_NO_PAD` for `STANDARD` on the payload → `every_committed_vector_answers_exactly_what_the_file_says` fails on the first `ok` row (or on one of the `plan_key_malformed` rows), and `a_good_key_verifies_and_reads_back_every_claim` fails too.
2. Not run: in `verify`, drop the `!payload.is_empty() && !signature.is_empty()` guard → `every_one_byte_change_and_every_truncation_is_refused` fails on `assert!(verify(candidate, &keys).is_err(), "the first {length} bytes verified")` for `length == PREFIX.len()`.
3. Not run: edit one character of the `public_key` field in the fixture → the vector test fails on every row, which is the file proving it is load-bearing. Revert it.

- [ ] **Step 6: Commit**

```bash
git add api/src/plan/key.rs api/tests/fixtures/plan-key-v1-vectors.json
git commit -m "test(api): committed plan key vectors and the reject sweep"
```

---

## Task 5: PR 1 — the whole gate, the must-run mutations and the merge

**Files:** none changed; this task is the gate.
**Branch:** `feat/plan-key-module`

- [ ] **Step 1: Prove `ring` is not a new dependency**

Run:
`w0-build feat/plan-key-module 'cd api && cargo tree -i ring --edges normal; echo "EXIT=$?"'`

Expected: `ring v0.17.14` with `rustls`, `rustls-webpki` and `quinn-proto` among its reverse dependencies as well as `taldro`. **If `taldro` is the only reverse dependency, stop and report** — decided question 1 says that is an owner decision, not an executor one. Paste the tree into the PR body.

Then confirm the lock file moved by exactly one edge:

```bash
git diff main -- api/Cargo.lock
```
Expected: one hunk, `"ring",` added to the `taldro` package's dependency list. Nothing else.

- [ ] **Step 2: Formatting and lints**

Run: `w0-build feat/plan-key-module 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings; echo "EXIT=$?"'` → `EXIT=0`.
If `fmt` objects: `w0-fmt feat/plan-key-module api/src/plan/key.rs api/src/plan/mod.rs | git apply`, then commit as `style(api): format the plan key module`.

- [ ] **Step 3: The whole suite, and the document's freshness**

Run: `w0-build feat/plan-key-module 'cd api && cargo nextest run && cargo deny --config ../deny.toml check; echo "EXIT=$?"'`
Expected: the whole API suite green with seventeen more tests than `main` has, `cargo deny` clean on advisories, licences, bans and sources, `EXIT=0`.

Run: `w0-build feat/plan-key-module 'scripts/check-openapi-fresh.sh; echo "EXIT=$?"'` → `EXIT=0` **and no diff**. This lane adds no route; a diff here means something outside its scope changed and must not ride along.

- [ ] **Step 4: The must-run mutations, batched**

One script, one build-host call. Three of the five must-run mutations live in this PR (1, 2 and 4 of the plan's list); 3 and 5 are in PR 2.

```bash
cat > /tmp/mut.sh <<'SH'
set -u
cd api
run() { # run <name> <test>
  echo "--- $1"
  cargo nextest run --lib "$2" >/dev/null 2>&1 && echo "GREEN (BAD)" || echo "RED (good)"
  git checkout -- src/plan/key.rs
}
# 1. the signature check removed
perl -0pi -e 's/    ring::signature::UnparsedPublicKey.*?\.map_err\(\|_\| KeyError::Signature\)\?;/    \/\/ mutation/s' src/plan/key.rs
run "signature check removed" plan::key::tests::a_tampered_payload_or_signature_is_refused
# 2. expiry ignored
perl -0pi -e 's/\} else if now < claims\.exp \{/} else if true {/s' src/plan/key.rs
run "expiry ignored" plan::key::tests::the_status_walks_not_yet_valid_active_grace_lapsed
# 3. grace mis-computed at the boundary
perl -0pi -e 's/\} else if now < grace_until\(claims\) \{/} else if now <= grace_until(claims) {/s' src/plan/key.rs
run "grace boundary" plan::key::tests::the_status_walks_not_yet_valid_active_grace_lapsed
# 4. the version prefix not checked
perl -0pi -e 's/        None if key\.starts_with\("taldro-plan-v"\) => return Err\(KeyError::UnknownVersion\),/        None if false => unreachable!(),/s' src/plan/key.rs
perl -0pi -e 's/    let rest = match key\.strip_prefix\(PREFIX\) \{/    let rest = match key.split_once(\x27.\x27).map(|(_, rest)| rest) {/s' src/plan/key.rs
run "version prefix not checked" plan::key::tests::only_the_v1_prefix_is_read_and_anything_else_needs_a_newer_taldro
git status --porcelain src/plan/key.rs
SH
scp /tmp/mut.sh w0:/tmp/mut.sh   # or paste it inside the w0-build quotes
w0-build feat/plan-key-module 'bash /tmp/mut.sh; echo "EXIT=$?"'
```

Expected: four `RED (good)` lines, an empty `git status` line at the end (every mutation reverted), `EXIT=0`. If any line says `GREEN (BAD)`, the test does not defend the rule — fix the test, not the script. If a `perl` substitution does not match (the source moved), apply that mutation by hand and say so in the PR body.

- [ ] **Step 5: The PR**

```bash
git push
gh pr create --title "feat(api): the plan key — format, Ed25519 verification and status" --body "$(cat <<'BODY'
`api/src/plan/key.rs`: the first of the plan slices (design item 1). Pure, total, no API surface, no
database, no migration, no document change.

- `taldro-plan-v1.<base64url payload>.<base64url Ed25519 signature>`, the prefix compared as a
  literal, the signature verified over the payload segment's own bytes.
- The v1 claims, unknown fields ignored, missing or mistyped ones refused; the range checks run
  after the signature.
- `Verifier`: the compiled-in list (empty until the owner's keygen lands) plus
  `TALDRO_PLAN_PUBKEYS`, which adds keys and never replaces one. Parsed here; read by plan 3.
- `status(&Claims, now)`: not_yet_valid / active / grace / lapsed, clock injected.
- Committed TEST-ONLY vectors (public material only) and an exhaustive one-byte + truncation sweep.

**No new dependency.** `ring` is already in `api/Cargo.lock` through rustls; `cargo tree -i ring`:

```
<paste the tree from step 1>
```

`api/Cargo.lock` moves by one edge (`"ring"` in the `taldro` package). `deny.toml`, `deploy/Dockerfile`,
`api/src/config.rs` and `api/openapi.json` are untouched.

**Mutations run** (3 of the plan's 5 must-run; the other two are in the tool's PR):
1. the signature check removed → `a_tampered_payload_or_signature_is_refused` red;
2. the expiry comparison always true → `the_status_walks_not_yet_valid_active_grace_lapsed` red;
3. the grace boundary `<` → `<=` → the same test red;
4. the version prefix not checked → `only_the_v1_prefix_is_read_and_anything_else_needs_a_newer_taldro` red.

**Not run** (listed per task in `docs/superpowers/plans/2026-09-18-plan-key-and-issuing-tool.md`): the
`deny_unknown_fields` and `serde(default)` mutations on the claims, the four `parse_pubkeys` ones, the
`extended` precedence one, the six remaining `verify` ones, and the two vector ones.

🤖 Generated with [Claude Code](https://claude.com/claude-code)

https://claude.ai/code/session_01P1rYtcUKj6trLCVpZEgpyJ
BODY
)"
```

- [ ] **Step 6: The merge gate**

```bash
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```
Expected: `EXIT=0`, and exactly these six paths:
`api/Cargo.lock`, `api/Cargo.toml`, `api/src/lib.rs`, `api/src/plan/key.rs`, `api/src/plan/mod.rs`, `api/tests/fixtures/plan-key-v1-vectors.json`.
Anything else — stop, and rebase the stray file out.

Then `gh pr merge --squash <url>`.

---

## Task 6: `api/src/plan/period.rs` — the periods and their grants

**Files:**
- Create: `api/src/plan/period.rs`
- Modify: `api/src/plan/mod.rs` (one line)
- Branch: `feat/plan-key-issuing-tool` (shared with Tasks 7–11; the PR opens at the end of Task 11). Start it with `git switch main && git pull && git switch -c feat/plan-key-issuing-tool`.

**Interfaces:**
- Produces `plan::period::PeriodSpan { pub index: u32, pub start: OffsetDateTime, pub end: OffsetDateTime, pub grant: Option<u64> }`.
- Produces `plan::period::add_months(from: OffsetDateTime, months: u32) -> OffsetDateTime` — total, saturating at `Date::MAX`.
- Produces `plan::period::grant(claims: &Claims) -> Option<u64>` — `None` when the key sells no AI, or when the pool is unbounded (`pooled` with `seats == 0`).
- Produces `plan::period::periods(claims: &Claims) -> Vec<PeriodSpan>`.

- [ ] **Step 1: The failing tests**

`api/src/plan/period.rs`, the test module (the file's head comes in step 2):

```rust
#[cfg(test)]
mod tests {
    use super::*;
    use crate::plan::key::{Ai, Period as Billing, Plan};
    use time::macros::datetime;

    fn monthly() -> Claims {
        Claims {
            v: 1,
            iss: "taldro".to_owned(),
            kid: "test0000".to_owned(),
            jti: "01K6M3F0RS5T7V9XZB2D4G6H8J".to_owned(),
            sub: "cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8".to_owned(),
            name: "Acme GmbH".to_owned(),
            plan: Plan::Teams,
            seats: 8,
            items: 20_000,
            ai: Some(Ai { per_seat: 300, pooled: true, gateway: true }),
            period: Billing::Month,
            nbf: datetime!(2026-01-31 0:00 UTC),
            exp: datetime!(2026-07-31 0:00 UTC),
            grace_days: 14,
            prev: None,
        }
    }

    /// Periods derive from the term start, never from the calendar, so a term that starts on the
    /// 31st has periods that start on the 31st -- clamped to the last day where the month is
    /// shorter, because the alternative (rolling into the next month) makes a period start before
    /// the previous one ended.
    /// Mutation: add thirty days instead of a month -> the February assertion fails.
    #[test]
    fn a_month_is_a_month_and_a_short_month_clamps() {
        let start = datetime!(2026-01-31 0:00 UTC);
        assert_eq!(add_months(start, 0), start);
        assert_eq!(add_months(start, 1), datetime!(2026-02-28 0:00 UTC), "February has no 31st");
        assert_eq!(add_months(start, 2), datetime!(2026-03-31 0:00 UTC), "and the 31st comes back");
        assert_eq!(add_months(start, 3), datetime!(2026-04-30 0:00 UTC));
        assert_eq!(add_months(start, 12), datetime!(2027-01-31 0:00 UTC));
        assert_eq!(add_months(start, 13), datetime!(2027-02-28 0:00 UTC));
        assert_eq!(add_months(datetime!(2028-01-31 0:00 UTC), 1), datetime!(2028-02-29 0:00 UTC),
                   "a leap February has a 29th");
        assert_eq!(add_months(datetime!(2026-11-15 12:30 UTC), 2), datetime!(2027-01-15 12:30 UTC),
                   "the time of day rides along");
        // Total, not panicking: a key from the end of the calendar saturates.
        let far = add_months(datetime!(9999-12-01 0:00 UTC), 24);
        assert!(far >= datetime!(9999-12-01 0:00 UTC));
    }

    /// A monthly term is one period per month of the term; a yearly term is EXACTLY ONE period, the
    /// whole term, which is the strategy's "paying yearly unlocks the whole year's allowance at
    /// once" expressed as a boundary rather than as a special case.
    /// Mutation: give a yearly term twelve periods -> the yearly assertion fails on the count.
    #[test]
    fn a_monthly_term_has_a_period_a_month_and_a_yearly_term_has_one() {
        let spans = periods(&monthly());
        assert_eq!(spans.len(), 6, "six months");
        assert_eq!(spans[0].index, 0);
        assert_eq!(spans[0].start, datetime!(2026-01-31 0:00 UTC));
        assert_eq!(spans[0].end, datetime!(2026-02-28 0:00 UTC), "and the next one starts there");
        assert_eq!(spans[1].start, spans[0].end, "no gap between periods");
        assert_eq!(spans[5].end, datetime!(2026-07-31 0:00 UTC), "the last one ends at exp");
        assert!(spans.iter().all(|s| s.grant == Some(2400)), "8 seats x 300, pooled");

        let mut yearly = monthly();
        yearly.period = Billing::Year;
        yearly.exp = datetime!(2027-01-31 0:00 UTC);
        let spans = periods(&yearly);
        assert_eq!(spans.len(), 1, "a yearly plan has one period and so has no rollover question");
        assert_eq!(spans[0].start, yearly.nbf);
        assert_eq!(spans[0].end, yearly.exp);
        assert_eq!(spans[0].grant, Some(28_800), "twelve times 8 x 300, available on day one");
    }

    /// Pooled is one bucket for the plan; not pooled is one bucket per seat-holder, and the grant
    /// is then per person and says nothing about how many people there are.
    /// Mutation: multiply by `seats` in both branches -> the Home assertion fails.
    #[test]
    fn a_pool_is_seats_times_per_seat_and_a_private_bucket_is_not() {
        let mut home = monthly();
        home.plan = Plan::Home;
        home.seats = 2;
        home.ai = Some(Ai { per_seat: 100, pooled: false, gateway: true });
        assert_eq!(grant(&home), Some(100), "a hundred each, not two hundred between them");

        let mut teams = monthly();
        teams.ai = Some(Ai { per_seat: 300, pooled: true, gateway: true });
        assert_eq!(grant(&teams), Some(2400));

        let mut no_ai = monthly();
        no_ai.ai = None;
        assert_eq!(grant(&no_ai), None, "this key buys no taldro AI at all");
        assert!(periods(&no_ai).iter().all(|s| s.grant.is_none()));

        let mut unlimited_seats = monthly();
        unlimited_seats.plan = Plan::Enterprise;
        unlimited_seats.seats = 0;
        assert_eq!(grant(&unlimited_seats), None, "an unbounded pool is not a number");

        let mut yearly_home = home.clone();
        yearly_home.period = Billing::Year;
        assert_eq!(grant(&yearly_home), Some(1200), "twelve months of one person's hundred");
    }
}
```

- [ ] **Step 2: Run them, see them fail, then implement**

Run: `git push -u origin feat/plan-key-issuing-tool` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --lib plan::period; echo "EXIT=$?"'`
Expected: `cannot find function add_months in this scope`, `EXIT=101`.

`api/src/plan/mod.rs` gains one line after `pub mod key;`:

```rust
pub mod period;
```

`api/src/plan/period.rs`, above the tests:

```rust
//! Period boundaries and grants, derived from a key's own claims.
//!
//! This is here rather than in the `plan_key` binary because the binary prints a period table and
//! the server counts an allowance over the same periods: two copies of this arithmetic would be two
//! answers to "how many actions are left", and the whole reason the tool lives in this package is
//! that it cannot drift from the server. The allowance slice builds its rollover and its
//! oldest-grant-first consumption ON these functions and writes no second `add_months`.
//!
//! Nothing here reads a clock: every boundary comes from `nbf`.

use time::{Date, Month, OffsetDateTime};

use crate::plan::key::{Claims, Period};

/// One billing period of a term, and what it grants.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PeriodSpan {
    /// 0 for the first period of the term.
    pub index: u32,
    pub start: OffsetDateTime,
    /// Exclusive: the next period's `start`, or the term's `exp` for the last one.
    pub end: OffsetDateTime,
    /// AI actions granted in this period, or `None` when the key sells no AI or the pool is
    /// unbounded (Enterprise with `seats: 0`).
    pub grant: Option<u64>,
}

/// A term that starts on the 31st has periods that start on the 31st, clamped to the last day of
/// any month that is shorter -- rolling into the next month instead would make a period start
/// before the previous one ended.
///
/// Total: a date beyond the calendar saturates rather than panicking, because `nbf` comes out of a
/// key and a key comes from outside.
pub fn add_months(from: OffsetDateTime, months: u32) -> OffsetDateTime {
    let zero_based = u32::from(u8::from(from.month())).saturating_sub(1).saturating_add(months);
    let year = from.year().saturating_add((zero_based / 12) as i32);
    let month = Month::try_from((zero_based % 12) as u8 + 1).unwrap_or(Month::January);
    let day = from.day().min(time::util::days_in_month(month, year));
    match Date::from_calendar_date(year, month, day) {
        Ok(date) => from.replace_date(date),
        Err(_) => from.replace_date(Date::MAX),
    }
}

/// What one period grants: `seats × per_seat` for a pooled plan, `per_seat` for a plan whose
/// buckets are per seat-holder, and twelve times either for a term paid by the year — the whole
/// year's allowance, available on day one.
pub fn grant(claims: &Claims) -> Option<u64> {
    let ai = claims.ai?;
    let months = match claims.period {
        Period::Month => 1,
        Period::Year => 12,
    };
    let per_period = u64::from(ai.per_seat).saturating_mul(months);
    if ai.pooled {
        if claims.seats == 0 {
            // Unlimited seats and a pooled allowance: there is no number to print or to count
            // against. An Enterprise contract that sells AI sells it with a seat count.
            return None;
        }
        Some(per_period.saturating_mul(u64::from(claims.seats)))
    } else {
        Some(per_period)
    }
}

/// Every period of the term, in order. A yearly term is exactly one period: that is what makes a
/// year's allowance available on day one and leaves a yearly plan with no rollover question.
pub fn periods(claims: &Claims) -> Vec<PeriodSpan> {
    let grant = grant(claims);
    if claims.period == Period::Year || claims.exp <= claims.nbf {
        return vec![PeriodSpan { index: 0, start: claims.nbf, end: claims.exp, grant }];
    }
    let mut spans = Vec::new();
    for index in 0..600u32 {
        let start = add_months(claims.nbf, index);
        if start >= claims.exp {
            break;
        }
        let end = add_months(claims.nbf, index + 1).min(claims.exp);
        spans.push(PeriodSpan { index, start, end, grant });
    }
    spans
}
```

- [ ] **Step 3: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --lib plan::period; echo "EXIT=$?"'`
Expected: `3 tests run: 3 passed`, `EXIT=0`.

- [ ] **Step 4: The mutations**

1. Not run: in `add_months`, `from + Duration::days(30 * months)` → `a_month_is_a_month_and_a_short_month_clamps` fails on `assert_eq!(add_months(start, 1), datetime!(2026-02-28 0:00 UTC), "February has no 31st")`.
2. Not run: drop the `.min(days_in_month(...))` clamp → the same test fails on the same assertion (with a panic-free `Date::MAX` instead, which is the wrong answer).
3. Not run: treat `Period::Year` like `Period::Month` in `periods` → `a_monthly_term_has_a_period_a_month_and_a_yearly_term_has_one` fails on `assert_eq!(spans.len(), 1, …)`.
4. Not run: in `grant`, multiply by `seats` in the non-pooled branch → `a_pool_is_seats_times_per_seat_and_a_private_bucket_is_not` fails on `assert_eq!(grant(&home), Some(100), "a hundred each, not two hundred between them")`.
5. Not run: in `grant`, `months = 1` for `Period::Year` → the same test fails on `assert_eq!(grant(&yearly_home), Some(1200), …)`.

- [ ] **Step 5: Commit**

```bash
git add api/src/plan/mod.rs api/src/plan/period.rs
git commit -m "feat(api): period boundaries and grants from a plan key's claims"
```

---

## Task 7: The `plan_key` binary and `inspect`

**Files:**
- Create: `api/src/bin/plan_key.rs`
- Branch: `feat/plan-key-issuing-tool`

**Interfaces:**
- Produces the binary `plan_key`, auto-discovered from `api/src/bin/` exactly as `ai_eval` is — **no `[[bin]]` entry, no `Cargo.toml` change, no `Dockerfile` change**: the image builds `--bin taldro`.
- Produces `Cli`, `Command { Keygen, Issue, Inspect }` (clap derive); this task fills `Inspect` and leaves the other two as `todo!()`-free stubs that print "not built yet" and exit 2 — they land in Tasks 8 and 9.
- Produces `fn rfc3339(t: OffsetDateTime) -> String`.
- Produces `fn render_claims(c: &Claims, status: Status, now: OffsetDateTime) -> String`.
- Produces `fn render_periods(c: &Claims) -> String`.

- [ ] **Step 1: The failing tests**

`api/src/bin/plan_key.rs`, the test module:

```rust
#[cfg(test)]
mod tests {
    use super::*;
    use clap::Parser;
    use ring::rand::SystemRandom;
    use ring::signature::{Ed25519KeyPair, KeyPair};
    use time::macros::datetime;

    pub(super) fn pair() -> (Ed25519KeyPair, Verifier) {
        let doc = Ed25519KeyPair::generate_pkcs8(&SystemRandom::new()).expect("ring generates");
        let signer = Ed25519KeyPair::from_pkcs8(doc.as_ref()).expect("its own document parses");
        let mut bytes = [0u8; 32];
        bytes.copy_from_slice(signer.public_key().as_ref());
        (signer, Verifier::new(vec![PublicKey { kid: "test0000".to_owned(), bytes }]))
    }

    pub(super) fn claims() -> Claims {
        Claims {
            v: 1,
            iss: "taldro".to_owned(),
            kid: "test0000".to_owned(),
            jti: "01K6M3F0RS5T7V9XZB2D4G6H8J".to_owned(),
            sub: "cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8".to_owned(),
            name: "Acme GmbH".to_owned(),
            plan: Plan::Teams,
            seats: 8,
            items: 20_000,
            ai: Some(Ai { per_seat: 300, pooled: true, gateway: true }),
            period: Period::Year,
            nbf: datetime!(2026-10-01 0:00 UTC),
            exp: datetime!(2027-10-01 0:00 UTC),
            grace_days: 14,
            prev: None,
        }
    }

    /// What support reads out to a customer who asks what they bought. Every claim is on it,
    /// spelled the way the About line and the invoice spell it, and the status carries the dates
    /// that matter -- in grace, the day the grace ends; lapsed, the day it lapsed.
    /// Mutation: print `status.as_str()` without the grace date -> the grace assertion fails.
    #[test]
    fn inspect_prints_every_claim_and_a_status_with_its_dates() {
        let c = claims();
        let text = render_claims(&c, Status::Active, datetime!(2027-01-01 0:00 UTC));
        for expected in [
            "key id       test0000",
            "key          01K6M3F0RS5T7V9XZB2D4G6H8J",
            "customer     cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8",
            "licensee     Acme GmbH",
            "plan         teams",
            "seats        8",
            "items        20000",
            "300 actions per seat per month",
            "pooled",
            "taldro gateway allowed",
            "2026-10-01T00:00:00Z",
            "2027-10-01T00:00:00Z",
            "grace 14 days",
            "status       active",
        ] {
            assert!(text.contains(expected), "{expected:?} missing from:\n{text}");
        }

        let grace = render_claims(&c, Status::Grace, datetime!(2027-10-08 0:00 UTC));
        assert!(grace.contains("status       grace"), "{grace}");
        assert!(grace.contains("expired 2027-10-01T00:00:00Z"), "{grace}");
        assert!(grace.contains("grace until 2027-10-15T00:00:00Z"), "{grace}");

        let lapsed = render_claims(&c, Status::Lapsed, datetime!(2027-11-01 0:00 UTC));
        assert!(lapsed.contains("status       lapsed"), "{lapsed}");
        assert!(lapsed.contains("this plan is now Free"), "{lapsed}");

        let mut unlimited = claims();
        unlimited.plan = Plan::Enterprise;
        unlimited.seats = 0;
        unlimited.items = 0;
        unlimited.ai = None;
        let text = render_claims(&unlimited, Status::Active, datetime!(2027-01-01 0:00 UTC));
        assert!(text.contains("seats        unlimited"), "{text}");
        assert!(text.contains("items        unlimited"), "{text}");
        assert!(text.contains("ai           none"), "{text}");

        let mut renewal = claims();
        renewal.prev = Some("01K5AAAAAAAAAAAAAAAAAAAAAA".to_owned());
        assert!(render_claims(&renewal, Status::Active, renewal.nbf)
            .contains("renews       01K5AAAAAAAAAAAAAAAAAAAAAA"));
    }

    /// The period table is what the owner reads before mailing a key: when each period starts and
    /// how many actions it grants. A yearly key has one row with the whole year's grant on it,
    /// which is the single most surprising thing about the pricing and so is the thing to print.
    /// Mutation: print the periods of a yearly key as twelve rows -> the row-count assertion fails.
    #[test]
    fn the_period_table_shows_each_period_and_its_grant() {
        let yearly = render_periods(&claims());
        assert_eq!(yearly.lines().filter(|l| l.starts_with("  1 ")).count(), 1);
        assert_eq!(yearly.lines().filter(|l| l.starts_with("  2 ")).count(), 0, "a year is one period");
        assert!(yearly.contains("28800"), "twelve times 8 x 300, on day one:\n{yearly}");
        assert!(yearly.contains("pooled"), "{yearly}");

        let mut home = claims();
        home.plan = Plan::Home;
        home.period = Period::Month;
        home.exp = datetime!(2027-01-01 0:00 UTC);
        home.seats = 2;
        home.ai = Some(Ai { per_seat: 100, pooled: false, gateway: true });
        let monthly = render_periods(&home);
        assert_eq!(monthly.lines().filter(|l| l.trim_start().starts_with(char::is_numeric)).count(), 3);
        assert!(monthly.contains("100"), "{monthly}");
        assert!(monthly.contains("per seat-holder"), "{monthly}");

        let mut no_ai = claims();
        no_ai.ai = None;
        assert!(render_periods(&no_ai).contains("no taldro AI"), "{}", render_periods(&no_ai));
    }

    /// `inspect` needs no private key: it verifies against what the binary was built to trust, plus
    /// whatever `--pubkeys` or `TALDRO_PLAN_PUBKEYS` adds -- which is how a key can be read before
    /// the release that trusts its id has shipped.
    /// Mutation: ignore the `--pubkeys` list -> the first assertion fails with `UnknownKid`.
    #[test]
    fn inspect_verifies_against_the_built_in_list_plus_the_extras() {
        let (signer, keys) = pair();
        let key = sign_claims(&claims(), &signer);
        let printed = URL_SAFE_NO_PAD.encode(keys.get("test0000").unwrap().bytes);

        let verified = inspect(&key, Some(&format!("test0000:{printed}")))
            .expect("an extra public key is enough to read a key");
        assert_eq!(verified.claims, claims());

        assert!(
            matches!(inspect(&key, None), Err(e) if e.to_string().contains("test0000")),
            "without the extra key this build trusts nobody who signed it"
        );
        assert!(inspect(&key, Some("nonsense")).is_err(), "and a broken list is refused, not ignored");
    }

    /// Three commands, and the flags the spec's command lines use, parse.
    /// Mutation: make `--plan` a free string -> the `pro` assertion fails.
    #[test]
    fn the_command_line_is_the_specs_command_line() {
        let cli = Cli::try_parse_from([
            "plan_key", "issue", "--plan", "teams", "--name", "Acme GmbH", "--seats", "8",
            "--period", "year", "--start", "2026-10-01",
        ])
        .expect("the spec's issue line parses");
        assert!(matches!(cli.command, Command::Issue(_)));

        Cli::try_parse_from(["plan_key", "keygen", "--kid", "2026b"]).expect("keygen");
        Cli::try_parse_from(["plan_key", "inspect", "taldro-plan-v1.a.b"]).expect("inspect");

        assert!(
            Cli::try_parse_from(["plan_key", "issue", "--plan", "pro", "--name", "x",
                                 "--start", "2026-10-01"]).is_err(),
            "there are three plans and `pro` is not one of them"
        );
        assert!(Cli::try_parse_from(["plan_key", "issue", "--name", "x"]).is_err(), "--plan is required");
    }
}
```

- [ ] **Step 2: Run them, see them fail, then implement**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --bin plan_key; echo "EXIT=$?"'`
Expected: `error: no bin target named plan_key`, `EXIT=101`.

`api/src/bin/plan_key.rs`, above the tests:

```rust
//! Generate, issue and inspect taldro plan keys. The owner's command line, and nothing else's.
//!
//!     cargo run -p taldro --bin plan_key -- keygen --kid 2026b
//!     cargo run -p taldro --bin plan_key -- issue --plan teams --name "Acme GmbH" --seats 8 \
//!         --period year --start 2026-10-01
//!     cargo run -p taldro --bin plan_key -- inspect <key>
//!
//! It shares `taldro::plan::key` with the API by construction, so the tool that issues a key and
//! the server that reads one can never disagree about what it means. It is NOT in the container
//! image: `deploy/Dockerfile` builds `--bin taldro`, exactly as it keeps `ai_eval` out.
//!
//! THE PRIVATE KEY IS NEVER WRITTEN BY THIS TOOL. `keygen` prints it once, for Bitwarden; `issue`
//! reads it from `TALDRO_PLAN_SIGNING_KEY` or `--signing-key-file` and never echoes it; and a path
//! inside a git working tree is refused, because the one place a signing key must never be is this
//! repository.

use std::path::PathBuf;

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use taldro::plan::key::{
    Ai, Claims, Period, Plan, PublicKey, Status, Verified, Verifier, parse_pubkeys, status, verify,
};
use taldro::plan::period::{grant, periods};
use time::OffsetDateTime;

#[derive(clap::Parser)]
#[command(name = "plan_key", about = "Generate, issue and inspect taldro plan keys")]
struct Cli {
    #[command(subcommand)]
    command: Command,
}

#[derive(clap::Subcommand)]
enum Command {
    /// Generate a signing pair: the public half to paste into the source, the private half for
    /// Bitwarden. Neither is written to disk.
    Keygen {
        /// The key id the pair will be known by, e.g. `2026b`.
        #[arg(long)]
        kid: String,
    },
    /// Issue a key for a customer, record it in the ledger and print a mail body.
    Issue(IssueArgs),
    /// Decode and verify a key and print its claims, its periods and its status. No private key.
    Inspect {
        /// The key, as the customer has it. Whitespace and line wrapping are removed.
        key: String,
        /// Extra public keys, `kid:base64url[,…]`, as `TALDRO_PLAN_PUBKEYS` spells them. Without
        /// it the variable itself is read.
        #[arg(long)]
        pubkeys: Option<String>,
    },
}

fn rfc3339(t: OffsetDateTime) -> String {
    t.format(&time::format_description::well_known::Rfc3339)
        .unwrap_or_else(|_| t.to_string())
}

fn seats_or_unlimited(seats: u32) -> String {
    if seats == 0 { "unlimited".to_owned() } else { seats.to_string() }
}

/// What the customer bought, in the words the About line and the invoice use.
fn render_claims(c: &Claims, state: Status, now: OffsetDateTime) -> String {
    let mut out = String::new();
    let ai = match c.ai {
        None => "none (this key sells no taldro AI)".to_owned(),
        Some(ai) => format!(
            "{} actions per seat per month, {}, {}",
            ai.per_seat,
            if ai.pooled { "pooled across the plan" } else { "per seat-holder" },
            if ai.gateway { "taldro gateway allowed" } else { "no taldro gateway" },
        ),
    };
    out.push_str(&format!("key id       {}\n", c.kid));
    out.push_str(&format!("key          {}\n", c.jti));
    out.push_str(&format!("customer     {}\n", c.sub));
    out.push_str(&format!("licensee     {}\n", c.name));
    out.push_str(&format!("plan         {}\n", c.plan.as_str()));
    out.push_str(&format!("seats        {}\n", seats_or_unlimited(c.seats)));
    out.push_str(&format!("items        {}\n", seats_or_unlimited(c.items)));
    out.push_str(&format!("ai           {ai}\n"));
    out.push_str(&format!(
        "term         {} .. {} ({}), grace {} days\n",
        rfc3339(c.nbf),
        rfc3339(c.exp),
        c.period.as_str(),
        c.grace_days,
    ));
    let grace_until = taldro::plan::key::grace_until(c);
    let detail = match state {
        Status::Active => format!("renews {}", rfc3339(c.exp)),
        Status::Grace => format!(
            "expired {}, grace until {} — everything works unchanged until then",
            rfc3339(c.exp),
            rfc3339(grace_until)
        ),
        Status::Lapsed => format!(
            "expired {}, grace ended {} — this plan is now Free",
            rfc3339(c.exp),
            rfc3339(grace_until)
        ),
        Status::NotYetValid => format!("starts {}", rfc3339(c.nbf)),
    };
    out.push_str(&format!("status       {}  ({detail})\n", state.as_str()));
    out.push_str(&format!(
        "renews       {}\n",
        c.prev.as_deref().unwrap_or("— (a new customer, not a renewal)")
    ));
    out.push_str(&format!("checked at   {}\n", rfc3339(now)));
    out
}

/// Each period of the term and what it grants. A yearly key has one row, on purpose.
fn render_periods(c: &Claims) -> String {
    let mut out = String::from("\nperiod  from                      to                        grant\n");
    let shape = match c.ai {
        None => "no taldro AI".to_owned(),
        Some(ai) if ai.pooled => format!("pooled, {} seats x {}", seats_or_unlimited(c.seats), ai.per_seat),
        Some(ai) => format!("per seat-holder, {}", ai.per_seat),
    };
    for span in periods(c) {
        out.push_str(&format!(
            "{:>3} {:<25} {:<25} {}\n",
            span.index + 1,
            rfc3339(span.start),
            rfc3339(span.end),
            match span.grant {
                Some(n) => format!("{n} actions ({shape})"),
                None => shape.clone(),
            },
        ));
    }
    if grant(c).is_none() && c.ai.is_some() {
        out.push_str("             (unlimited seats: the pool is not a number)\n");
    }
    out
}

/// Verify a key against the built-in list plus the extras, without any private key.
fn inspect(key: &str, pubkeys: Option<&str>) -> anyhow::Result<Verified> {
    let raw = match pubkeys {
        Some(raw) => Some(raw.to_owned()),
        None => std::env::var("TALDRO_PLAN_PUBKEYS").ok(),
    };
    let extra = match raw {
        Some(raw) => parse_pubkeys(&raw)?,
        None => Vec::new(),
    };
    Ok(verify(key, &Verifier::builtin().extended(extra))?)
}

fn main() -> anyhow::Result<()> {
    let cli = <Cli as clap::Parser>::parse();
    match cli.command {
        Command::Inspect { key, pubkeys } => {
            let verified = inspect(&key, pubkeys.as_deref())?;
            let now = OffsetDateTime::now_utc();
            print!("{}", render_claims(&verified.claims, status(&verified.claims, now), now));
            print!("{}", render_periods(&verified.claims));
        }
        Command::Keygen { .. } | Command::Issue(_) => {
            anyhow::bail!("not built yet");
        }
    }
    Ok(())
}
```

`IssueArgs` is a `#[derive(clap::Args)]` struct; Task 9 fills it. For this task it carries only the flags the parsing test uses (`plan`, `name`, `seats`, `period`, `start`), with `PlanArg` and `PeriodArg` as `clap::ValueEnum`s, and `sign_claims` is the one-line helper Task 9 grows into:

```rust
fn sign_claims(claims: &Claims, signer: &ring::signature::Ed25519KeyPair) -> String {
    let payload = URL_SAFE_NO_PAD.encode(serde_json::to_string(claims).expect("claims serialise"));
    let signature = URL_SAFE_NO_PAD.encode(signer.sign(payload.as_bytes()).as_ref());
    format!("{}{payload}.{signature}", taldro::plan::key::PREFIX)
}
```

- [ ] **Step 3: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --bin plan_key; echo "EXIT=$?"'`
Expected: `4 tests run: 4 passed`, `EXIT=0`.

`inspect_verifies_against_the_built_in_list_plus_the_extras` reads the process environment. It must not be run against a `TALDRO_PLAN_PUBKEYS` that is set: nextest runs each test in its own process, so an exported variable would reach it. Do not export one on the build host.

- [ ] **Step 4: The mutations**

1. Not run: in `render_claims`, drop the `Status::Grace` arm's dates → `inspect_prints_every_claim_and_a_status_with_its_dates` fails on `assert!(grace.contains("grace until 2027-10-15T00:00:00Z"))`.
2. Not run: in `seats_or_unlimited`, return `"0"` for zero → the same test fails on `assert!(text.contains("seats        unlimited"))`.
3. Not run: in `inspect`, ignore the `pubkeys` argument → `inspect_verifies_against_the_built_in_list_plus_the_extras` fails on `.expect("an extra public key is enough to read a key")`.
4. Not run: make `--plan` a `String` → `the_command_line_is_the_specs_command_line` fails on the `pro` assertion.

- [ ] **Step 5: Commit**

```bash
git add api/src/bin/plan_key.rs
git commit -m "feat(api): the plan_key binary and its inspect command"
```

---

## Task 8: `keygen`, the redacted secret and the repository guard

**Files:**
- Modify: `api/src/bin/plan_key.rs`
- Branch: `feat/plan-key-issuing-tool`

**Interfaces:**
- Produces `struct Secret(String)` — `Debug` prints `Secret([redacted])`, `expose(&self) -> &str` is the only way out, and it is called in exactly one place (`keygen`'s output).
- Produces `enum ToolError` (thiserror): `NoSigningKey`, `InsideRepository(String, String)`, `SigningKey`, `WrongKid(String)`, `UnknownSigningKid(String)`, `Refused(String)`, `Ledger(String, String)`.
- Produces `fn guard_outside_repository(path: &Path) -> Result<(), ToolError>`.
- Produces `fn read_signing_key(raw: &str) -> Result<Ed25519KeyPair, ToolError>` — base64 (standard, unpadded or url-safe) or a PEM block.
- Produces `fn load_signing_key(env: Option<String>, file: Option<&Path>) -> Result<Ed25519KeyPair, ToolError>`.
- Produces `fn render_keygen(kid: &str, public: &[u8; 32], private: &Secret) -> String`.
- Produces `fn public_bytes(signer: &Ed25519KeyPair) -> [u8; 32]`.

- [ ] **Step 1: The failing tests**

Append to `mod tests`:

```rust
    /// `keygen` prints both halves once and writes neither. The public line is exactly what goes
    /// into `BUILTIN` and into `TALDRO_PLAN_PUBKEYS`, and the private line is exactly what goes
    /// into Bitwarden -- so the owner pastes, never edits.
    /// Mutation: print the public key with the standard alphabet -> `parse_pubkeys` on the printed
    /// line fails and the round-trip assertion fails with it.
    #[test]
    fn keygen_prints_a_pasteable_pair_and_writes_nothing() {
        let (signer, _) = pair();
        let public = public_bytes(&signer);
        let private = Secret("MC4CAQAwBQYDK2VwBCIEIExample".to_owned());
        let text = render_keygen("2026b", &public, &private);

        assert!(text.contains("2026b:"), "{text}");
        let line = text
            .lines()
            .find(|l| l.trim().starts_with("2026b:"))
            .expect("the paste line is there");
        let parsed = parse_pubkeys(line.trim()).expect("the printed line parses as a public key");
        assert_eq!(parsed[0].bytes, public, "and it is the key that was generated");

        assert!(text.contains("TALDRO_PLAN_SIGNING_KEY=MC4CAQAwBQYDK2VwBCIEIExample"), "{text}");
        assert!(text.contains("Bitwarden"), "{text}");
        assert!(text.contains("AI Access"), "{text}");
        assert!(text.contains("taldro plan-key signing key (2026b)"), "{text}");
        assert!(text.contains("BUILTIN"), "it says where the public half goes:\n{text}");
        assert!(
            text.contains("Nothing above was written to disk"),
            "and that nothing was saved:\n{text}"
        );

        // A pair generated here signs a key this tool then verifies with the printed public half.
        let keys = Verifier::new(parse_pubkeys(line.trim()).unwrap());
        let key = sign_claims(&claims(), &signer);
        assert!(verify(&key, &keys).is_ok());
    }

    /// The signing key is never printed by anything but `keygen`, so the type that holds it says
    /// nothing when it is formatted -- including inside an `anyhow` chain, a `dbg!` or a panic
    /// message, which is where a secret usually escapes.
    /// Mutation: `#[derive(Debug)]` on `Secret` -> the `{:?}` assertion fails.
    #[test]
    fn a_secret_says_nothing_when_it_is_printed() {
        let secret = Secret("MC4CAQAwBQYDK2VwBCIEINotTheRealKey".to_owned());
        assert_eq!(format!("{secret:?}"), "Secret([redacted])");
        assert!(!format!("{secret:?}").contains("NotTheRealKey"));
        assert_eq!(secret.expose(), "MC4CAQAwBQYDK2VwBCIEINotTheRealKey");
    }

    /// THE RULE THIS TOOL EXISTS TO KEEP: the production signing key is never in the repository.
    /// A `--signing-key-file` or a `--ledger` under any git working tree is refused before it is
    /// read, because "it was only there for a minute" is how a private key gets committed.
    /// MUST-RUN mutation (5/5, a production-looking private key accepted from inside the repo
    /// tree): make `guard_outside_repository` return `Ok(())` unconditionally -> this test fails on
    /// `assert!(matches!(guard_outside_repository(&inside), Err(ToolError::InsideRepository(..))))`.
    #[test]
    fn a_signing_key_or_a_ledger_inside_a_repository_is_refused() {
        let root = scratch_dir("guard");
        std::fs::create_dir_all(root.join("worktree/.git")).unwrap();
        std::fs::create_dir_all(root.join("worktree/api/src")).unwrap();
        std::fs::create_dir_all(root.join("elsewhere")).unwrap();

        let inside = root.join("worktree/api/src/signing-key.b64");
        std::fs::write(&inside, "MC4CAQAwBQYDK2VwBCIEIExample").unwrap();
        assert!(
            matches!(guard_outside_repository(&inside), Err(ToolError::InsideRepository(..))),
            "a key file under a .git tree must be refused"
        );
        // Also when it does not exist yet, which is the ledger's case on its first write.
        assert!(matches!(
            guard_outside_repository(&root.join("worktree/plan-keys.jsonl")),
            Err(ToolError::InsideRepository(..))
        ));
        // And when the path reaches it the long way round.
        assert!(matches!(
            guard_outside_repository(&root.join("elsewhere/../worktree/api/key.b64")),
            Err(ToolError::InsideRepository(..))
        ));
        // A `.git` FILE, which is what a git worktree has instead of a directory.
        std::fs::create_dir_all(root.join("wt2")).unwrap();
        std::fs::write(root.join("wt2/.git"), "gitdir: /somewhere/else\n").unwrap();
        assert!(matches!(
            guard_outside_repository(&root.join("wt2/keys/signing.b64")),
            Err(ToolError::InsideRepository(..))
        ));

        let outside = root.join("elsewhere/signing-key.b64");
        std::fs::write(&outside, "MC4CAQAwBQYDK2VwBCIEIExample").unwrap();
        guard_outside_repository(&outside).expect("a path outside every repository is fine");

        // And the guard is what `--signing-key-file` goes through, not a separate check.
        assert!(matches!(
            load_signing_key(None, Some(&inside)),
            Err(ToolError::InsideRepository(..))
        ));
        assert!(matches!(load_signing_key(None, None), Err(ToolError::NoSigningKey)));
        std::fs::remove_dir_all(&root).ok();
    }

    /// The owner may have generated the pair with this tool (base64) or with `openssl genpkey
    /// -algorithm ED25519` (a PEM block). Both are read, and anything else is one clear error
    /// rather than a panic out of `ring`.
    /// Mutation: drop the PEM branch -> the PEM assertion fails.
    #[test]
    fn a_signing_key_is_read_as_base64_or_as_pem() {
        let doc = ring::signature::Ed25519KeyPair::generate_pkcs8(&SystemRandom::new()).unwrap();
        let base64_standard = base64::engine::general_purpose::STANDARD.encode(doc.as_ref());
        let expected = public_bytes(&Ed25519KeyPair::from_pkcs8(doc.as_ref()).unwrap());

        assert_eq!(public_bytes(&read_signing_key(&base64_standard).unwrap()), expected);
        assert_eq!(
            public_bytes(&read_signing_key(&format!("  {base64_standard}\n")).unwrap()),
            expected,
            "a copied line brings whitespace with it"
        );
        let pem = format!(
            "-----BEGIN PRIVATE KEY-----\n{}\n-----END PRIVATE KEY-----\n",
            base64_standard
                .as_bytes()
                .chunks(64)
                .map(|c| String::from_utf8_lossy(c).into_owned())
                .collect::<Vec<_>>()
                .join("\n")
        );
        assert_eq!(public_bytes(&read_signing_key(&pem).unwrap()), expected, "openssl's own output");

        for rubbish in ["", "not base64 at all !", "aGVsbG8=", "-----BEGIN PRIVATE KEY-----\n-----END PRIVATE KEY-----"] {
            assert!(matches!(read_signing_key(rubbish), Err(ToolError::SigningKey)), "{rubbish:?}");
        }
    }
```

And, once, at the top of `mod tests`, the scratch-directory helper the file-touching tests share (no new dev-dependency: `tempfile` is not in `api/Cargo.lock` and this is four lines):

```rust
    /// A directory of our own under the system temp directory, named so that two tests running in
    /// parallel cannot collide. Removed by the test that made it.
    pub(super) fn scratch_dir(what: &str) -> PathBuf {
        let path = std::env::temp_dir().join(format!("taldro-plan-key-{what}-{}", uuid::Uuid::now_v7()));
        std::fs::create_dir_all(&path).expect("a scratch directory");
        path
    }
```

- [ ] **Step 2: Run them, see them fail, then implement**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --bin plan_key; echo "EXIT=$?"'`
Expected: `cannot find function guard_outside_repository in this scope`, `EXIT=101`.

Add to `api/src/bin/plan_key.rs`:

```rust
use std::path::Path;

use ring::rand::SystemRandom;
use ring::signature::{Ed25519KeyPair, KeyPair};

/// Everything this tool refuses to do, and why. Each message is written to be read by the owner at
/// their own desk, holding an invoice.
#[derive(Debug, thiserror::Error)]
enum ToolError {
    #[error("no signing key: set TALDRO_PLAN_SIGNING_KEY or pass --signing-key-file")]
    NoSigningKey,
    #[error(
        "{0} is inside the git working tree at {1}. A signing key and an issuing ledger never live \
         in a repository: keep them beside the Bitwarden item, not beside the source."
    )]
    InsideRepository(String, String),
    #[error("that is not a PKCS#8 Ed25519 private key, as base64 or as a PEM block")]
    SigningKey,
    #[error(
        "the signing key's public half is not the key this build trusts under {0:?}: every key it \
         signed would be refused. Check which pair you are holding."
    )]
    WrongKid(String),
    #[error(
        "this build trusts no public key under {0:?}. Add it to BUILTIN in api/src/plan/key.rs and \
         RELEASE before issuing keys with it, or no server will accept them."
    )]
    UnknownSigningKid(String),
    #[error("{0}")]
    Refused(String),
    #[error("the ledger {0} could not be written: {1}")]
    Ledger(String, String),
}

/// A private key, held so that it cannot be printed by accident. `expose` is called in exactly one
/// place -- `keygen`'s output -- and nowhere else in this binary or this crate.
struct Secret(String);

impl std::fmt::Debug for Secret {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Secret([redacted])")
    }
}

impl Secret {
    fn expose(&self) -> &str {
        &self.0
    }
}

fn public_bytes(signer: &Ed25519KeyPair) -> [u8; 32] {
    let mut bytes = [0u8; 32];
    bytes.copy_from_slice(signer.public_key().as_ref());
    bytes
}

/// Refuse any path inside a git working tree. The check walks up from the path's absolute form --
/// which is lexical, so it does not need the file to exist and cannot be dodged with `..` -- and
/// looks for a `.git` entry, directory or file (a worktree has a file).
fn guard_outside_repository(path: &Path) -> Result<(), ToolError> {
    let absolute = std::path::absolute(path).unwrap_or_else(|_| path.to_path_buf());
    let mut here = absolute.parent();
    while let Some(dir) = here {
        if dir.join(".git").exists() {
            return Err(ToolError::InsideRepository(
                absolute.display().to_string(),
                dir.display().to_string(),
            ));
        }
        here = dir.parent();
    }
    Ok(())
}

/// A PKCS#8 Ed25519 private key, as this tool's `keygen` prints it (base64) or as `openssl genpkey
/// -algorithm ED25519` writes it (a PEM block). Both PKCS#8 versions are accepted: v2 carries the
/// public half and is checked against the private one, v1 does not and cannot be.
fn read_signing_key(raw: &str) -> Result<Ed25519KeyPair, ToolError> {
    let body: String = raw
        .lines()
        .filter(|line| !line.trim_start().starts_with("-----"))
        .flat_map(|line| line.chars())
        .filter(|c| !c.is_whitespace())
        .collect();
    if body.is_empty() {
        return Err(ToolError::SigningKey);
    }
    let bytes = base64::engine::general_purpose::STANDARD
        .decode(&body)
        .or_else(|_| base64::engine::general_purpose::STANDARD_NO_PAD.decode(&body))
        .or_else(|_| URL_SAFE_NO_PAD.decode(&body))
        .map_err(|_| ToolError::SigningKey)?;
    Ed25519KeyPair::from_pkcs8(&bytes)
        .or_else(|_| Ed25519KeyPair::from_pkcs8_maybe_unchecked(&bytes))
        .map_err(|_| ToolError::SigningKey)
}

/// `--signing-key-file` first, then `TALDRO_PLAN_SIGNING_KEY`. The file goes through the repository
/// guard before it is opened.
fn load_signing_key(env: Option<String>, file: Option<&Path>) -> Result<Ed25519KeyPair, ToolError> {
    match (file, env) {
        (Some(path), _) => {
            guard_outside_repository(path)?;
            let raw = std::fs::read_to_string(path).map_err(|_| ToolError::SigningKey)?;
            read_signing_key(&raw)
        }
        (None, Some(raw)) => read_signing_key(&raw),
        (None, None) => Err(ToolError::NoSigningKey),
    }
}

/// Both halves, once, for a human to move by hand. Nothing here is written to disk on purpose:
/// a file is a thing that gets committed, backed up, synced and forgotten.
fn render_keygen(kid: &str, public: &[u8; 32], private: &Secret) -> String {
    format!(
        "\
A new Ed25519 signing pair for taldro plan keys, key id {kid}.

1. PUBLIC half. Paste it into BUILTIN in api/src/plan/key.rs (comma-separated with the keys already
   there), commit it, and RELEASE before you issue anything with this pair:

  {kid}:{public}

2. PRIVATE half. Store it in Bitwarden, \"AI Access\" collection of the Lobster organisation, as
   \"taldro plan-key signing key ({kid})\". It never goes into a repository, a container image, a
   server or the build host:

  TALDRO_PLAN_SIGNING_KEY={private}

Nothing above was written to disk. Copy both lines now; this pair cannot be recovered.
",
        public = URL_SAFE_NO_PAD.encode(public),
        private = private.expose(),
    )
}
```

and the `Keygen` arm of `main`:

```rust
        Command::Keygen { kid } => {
            if kid.is_empty() || parse_pubkeys(&format!("{kid}:{}", URL_SAFE_NO_PAD.encode([0u8; 32]))).is_err() {
                anyhow::bail!(ToolError::Refused(format!(
                    "{kid:?} is not a key id: one to sixteen characters of a-z, 0-9 or -"
                )));
            }
            let document = Ed25519KeyPair::generate_pkcs8(&SystemRandom::new())
                .map_err(|_| ToolError::SigningKey)?;
            let signer = Ed25519KeyPair::from_pkcs8(document.as_ref())
                .map_err(|_| ToolError::SigningKey)?;
            let private = Secret(base64::engine::general_purpose::STANDARD.encode(document.as_ref()));
            print!("{}", render_keygen(&kid, &public_bytes(&signer), &private));
        }
```

- [ ] **Step 3: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --bin plan_key; echo "EXIT=$?"'`
Expected: `8 tests run: 8 passed`, `EXIT=0`.

- [ ] **Step 4: The mutations**

1. **MUST RUN (5/5, a production-looking private key accepted from inside the repo tree):** make `guard_outside_repository` return `Ok(())` unconditionally → `a_signing_key_or_a_ledger_inside_a_repository_is_refused` fails on the first `assert!(matches!(guard_outside_repository(&inside), Err(ToolError::InsideRepository(..))), "a key file under a .git tree must be refused")`.
2. Not run: check only `dir.join(".git").is_dir()` → the same test fails on the `.git`-as-a-file case (which is every agent worktree in this repository).
3. Not run: derive `Debug` on `Secret` → `a_secret_says_nothing_when_it_is_printed` fails on `assert_eq!(format!("{secret:?}"), "Secret([redacted])")`.
4. Not run: drop the PEM-stripping filter in `read_signing_key` → `a_signing_key_is_read_as_base64_or_as_pem` fails on the `openssl's own output` assertion.
5. Not run: encode the public key with `STANDARD` in `render_keygen` → `keygen_prints_a_pasteable_pair_and_writes_nothing` fails on `.expect("the printed line parses as a public key")` (for a key whose bytes need `-` or `_`; if a run is unlucky and the key is alphanumeric, repeat it — the assertion is the round trip, not the alphabet).

- [ ] **Step 5: Commit**

```bash
git add api/src/bin/plan_key.rs
git commit -m "feat(api): plan_key keygen, and the rule that a signing key is never in the repo"
```

---

## Task 9: `issue` — the defaults, the refusals, the mail body

**Files:**
- Modify: `api/src/bin/plan_key.rs`
- Branch: `feat/plan-key-issuing-tool`

**Interfaces:**
- Produces `IssueArgs` in full, `PlanArg`, `PeriodArg` (`clap::ValueEnum`).
- Produces `fn crockford(bytes: [u8; 16]) -> String` and `fn mint_ulid() -> String`.
- Produces `fn build_claims(args: &IssueArgs, kid: &str, jti: String, sub: String) -> Result<Claims, ToolError>`.
- Produces `struct Issued { pub key: String, pub claims: Claims }` and
  `fn issue(args: &IssueArgs, kid: &str, signer: &Ed25519KeyPair, trusted: &Verifier) -> Result<Issued, ToolError>`.
- Produces `fn render_mail(c: &Claims, key: &str) -> String`.

- [ ] **Step 1: The failing tests**

Append to `mod tests`:

```rust
    fn issue_args(plan: PlanArg, seats: Option<u32>) -> IssueArgs {
        IssueArgs {
            plan,
            name: "Acme GmbH".to_owned(),
            seats,
            period: PeriodArg::Year,
            start: "2026-10-01".to_owned(),
            terms: 1,
            customer: None,
            renews: None,
            items: None,
            ai_per_seat: None,
            pooled: false,
            no_gateway: false,
            no_ai: false,
            grace_days: 14,
            kid: Some("test0000".to_owned()),
            signing_key_file: None,
            ledger: None,
        }
    }

    /// The per-plan defaults, which are the strategy's working numbers and live in the KEY, not in
    /// the API: changing them is a flag on the next issue, never a release.
    /// Mutation: give Teams 2 000 items -> the Teams assertion fails.
    #[test]
    fn issue_fills_each_plans_defaults() {
        let home = build_claims(&issue_args(PlanArg::Home, None), "test0000", "j".into(), "s".into())
            .expect("a Home key needs nothing but a name and a start");
        assert_eq!(home.plan, Plan::Home);
        assert_eq!(home.seats, 1);
        assert_eq!(home.items, 2_000);
        assert_eq!(home.ai, Some(Ai { per_seat: 100, pooled: false, gateway: true }));
        assert_eq!(home.nbf, datetime!(2026-10-01 0:00 UTC));
        assert_eq!(home.exp, datetime!(2027-10-01 0:00 UTC), "a year is a year");
        assert_eq!(home.grace_days, 14);

        let teams = build_claims(&issue_args(PlanArg::Teams, Some(8)), "test0000", "j".into(), "s".into())
            .expect("a Teams key needs its seat count");
        assert_eq!(teams.seats, 8);
        assert_eq!(teams.items, 20_000);
        assert_eq!(teams.ai, Some(Ai { per_seat: 300, pooled: true, gateway: true }));

        let mut args = issue_args(PlanArg::Enterprise, None);
        args.ai_per_seat = Some(1_000);
        args.pooled = true;
        let enterprise = build_claims(&args, "test0000", "j".into(), "s".into()).expect("enterprise");
        assert_eq!(enterprise.seats, 0, "unlimited");
        assert_eq!(enterprise.items, 0, "unlimited");
        assert_eq!(enterprise.ai, Some(Ai { per_seat: 1_000, pooled: true, gateway: true }));

        // An Enterprise contract with its own model buys no taldro AI, and says so.
        let bare = build_claims(&issue_args(PlanArg::Enterprise, None), "test0000", "j".into(), "s".into())
            .expect("enterprise without AI");
        assert_eq!(bare.ai, None);

        // Every flag overrides its default.
        let mut args = issue_args(PlanArg::Teams, Some(3));
        args.items = Some(50_000);
        args.ai_per_seat = Some(500);
        args.no_gateway = true;
        args.grace_days = 30;
        args.period = PeriodArg::Month;
        args.terms = 6;
        let custom = build_claims(&args, "test0000", "j".into(), "s".into()).unwrap();
        assert_eq!(custom.items, 50_000);
        assert_eq!(custom.ai, Some(Ai { per_seat: 500, pooled: true, gateway: false }));
        assert_eq!(custom.grace_days, 30);
        assert_eq!(custom.period, Period::Month);
        assert_eq!(custom.exp, datetime!(2027-04-01 0:00 UTC), "six monthly periods");
    }

    /// Issuing refuses nonsense at the owner's desk rather than at the customer's. Every one of
    /// these would otherwise become a key that verifies and means something nobody sold.
    /// Mutation: drop the `seats == 0` check -> the zero-seats row fails.
    #[test]
    fn issue_refuses_nonsense() {
        let mut zero_seats = issue_args(PlanArg::Teams, Some(0));
        let mut teams_without_seats = issue_args(PlanArg::Teams, None);
        let mut zero_items = issue_args(PlanArg::Home, None);
        zero_items.items = Some(0);
        let mut renewal_without_customer = issue_args(PlanArg::Teams, Some(8));
        renewal_without_customer.renews = Some("01K5AAAAAAAAAAAAAAAAAAAAAA".to_owned());
        let mut long_grace = issue_args(PlanArg::Teams, Some(8));
        long_grace.grace_days = 400;
        let mut no_terms = issue_args(PlanArg::Teams, Some(8));
        no_terms.terms = 0;
        let mut two_years = issue_args(PlanArg::Teams, Some(8));
        two_years.terms = 2;
        let mut nameless = issue_args(PlanArg::Teams, Some(8));
        nameless.name = "   ".to_owned();
        let mut bad_start = issue_args(PlanArg::Teams, Some(8));
        bad_start.start = "1 October 2026".to_owned();
        let mut free_ai = issue_args(PlanArg::Teams, Some(8));
        free_ai.ai_per_seat = Some(0);
        let mut contradiction = issue_args(PlanArg::Teams, Some(8));
        contradiction.no_ai = true;
        contradiction.pooled = true;

        for (why, args) in [
            ("a plan with no seats is not a plan", &zero_seats),
            ("a Teams key is sold by the seat", &teams_without_seats),
            ("an inventory with no room is not a plan", &zero_items),
            ("a renewal must name the customer it renews", &renewal_without_customer),
            ("a grace is weeks, not a year", &long_grace),
            ("a term of no periods", &no_terms),
            ("a yearly plan is exactly one period", &two_years),
            ("a licensee has a name", &nameless),
            ("the start is a date", &bad_start),
            ("AI that grants nothing", &free_ai),
            ("--no-ai and --pooled contradict each other", &contradiction),
        ] {
            let answer = build_claims(args, "test0000", "j".into(), "s".into());
            assert!(matches!(answer, Err(ToolError::Refused(_))), "{why}: {answer:?}");
        }

        // Zero seats and zero items ARE valid for Enterprise: there they mean unlimited.
        let mut unlimited = issue_args(PlanArg::Enterprise, Some(0));
        unlimited.items = Some(0);
        build_claims(&unlimited, "test0000", "j".into(), "s".into()).expect("enterprise is unlimited");
    }

    /// Nothing is printed or recorded before the key has been read back with the very code the API
    /// uses, against the public key the API is built with. A key this build would not accept must
    /// never reach a customer.
    /// Mutation: return the signed key without the `verify` round trip -> the `WrongKid` assertion
    /// fails, because the mismatched pair is only caught by that check.
    #[test]
    fn an_issued_key_is_verified_before_it_leaves_the_tool() {
        let (signer, keys) = pair();
        let issued = issue(&issue_args(PlanArg::Teams, Some(8)), "test0000", &signer, &keys)
            .expect("a key signed by the pair the build trusts");
        assert_eq!(verify(&issued.key, &keys).unwrap().claims, issued.claims);
        assert!(issued.claims.jti.len() == 26, "a fresh key id: {}", issued.claims.jti);
        assert!(issued.claims.sub.starts_with("cus_"), "a fresh customer: {}", issued.claims.sub);

        let (other, _) = pair();
        assert!(
            matches!(issue(&issue_args(PlanArg::Teams, Some(8)), "test0000", &other, &keys),
                     Err(ToolError::WrongKid(_))),
            "signing with a pair the build does not trust is caught here, not by the customer"
        );
        assert!(
            matches!(issue(&issue_args(PlanArg::Teams, Some(8)), "2026z", &signer, &keys),
                     Err(ToolError::UnknownSigningKid(_))),
            "and so is a key id no release has shipped"
        );
    }

    /// `sub` is the customer and survives renewals; `jti` is this key and never repeats. A renewal
    /// carries both: the same customer, a new key, and `prev` naming the one it replaces -- which
    /// is what keeps the AI rollover chain and the ledger's audit trail intact.
    /// Mutation: mint a new `sub` when `--customer` is given -> the renewal assertion fails.
    #[test]
    fn a_renewal_keeps_the_customer_and_names_the_key_it_replaces() {
        let (signer, keys) = pair();
        let first = issue(&issue_args(PlanArg::Teams, Some(8)), "test0000", &signer, &keys).unwrap();

        let mut renewal = issue_args(PlanArg::Teams, Some(8));
        renewal.customer = Some(first.claims.sub.clone());
        renewal.renews = Some(first.claims.jti.clone());
        renewal.start = "2027-10-01".to_owned();
        let second = issue(&renewal, "test0000", &signer, &keys).unwrap();

        assert_eq!(second.claims.sub, first.claims.sub, "the same customer");
        assert_ne!(second.claims.jti, first.claims.jti, "a new key");
        assert_eq!(second.claims.prev.as_deref(), Some(first.claims.jti.as_str()));
        assert_eq!(second.claims.nbf, datetime!(2027-10-01 0:00 UTC));

        // The id is a ULID: twenty-six Crockford characters, and time-ordered by construction.
        assert_eq!(crockford([0u8; 16]), "0".repeat(26));
        assert_eq!(crockford([0xffu8; 16]), format!("7{}", "Z".repeat(25)));
        assert!(mint_ulid().chars().all(|c| "0123456789ABCDEFGHJKMNPQRSTVWXYZ".contains(c)));
    }

    /// The mail body is what the owner sends. It names the plan and the term, and it says what to
    /// do in BOTH places -- the hosted setting and the environment variable -- because the same key
    /// works in both and the customer may not know which they are.
    /// Mutation: drop the self-hosted line -> the TALDRO_PLAN_KEY assertion fails.
    #[test]
    fn the_mail_body_says_what_to_do_in_both_places() {
        let key = "taldro-plan-v1.payload.signature";
        let mail = render_mail(&claims(), key);
        assert!(mail.contains("Acme GmbH"), "{mail}");
        assert!(mail.contains("Teams"), "{mail}");
        assert!(mail.contains("8 seats"), "{mail}");
        assert!(mail.contains("20000 items") || mail.contains("20 000 items"), "{mail}");
        assert!(mail.contains(key), "{mail}");
        assert!(mail.contains("2026-10-01"), "{mail}");
        assert!(mail.contains("2027-10-01"), "{mail}");
        assert!(mail.contains("Settings → Plan → Enter plan key"), "{mail}");
        assert!(mail.contains("TALDRO_PLAN_KEY="), "{mail}");
        assert!(mail.contains("not a password"), "the key grants a plan, not access:\n{mail}");

        let mut free_of_ai = claims();
        free_of_ai.ai = None;
        assert!(!render_mail(&free_of_ai, key).contains("AI actions"), "no AI, no AI sentence");
    }
```

- [ ] **Step 2: Run them, see them fail, then implement**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --bin plan_key; echo "EXIT=$?"'`
Expected: `cannot find function build_claims in this scope`, `EXIT=101`.

Add to `api/src/bin/plan_key.rs`:

```rust
#[derive(Debug, Clone, Copy, PartialEq, Eq, clap::ValueEnum)]
enum PlanArg {
    Home,
    Teams,
    Enterprise,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, clap::ValueEnum)]
enum PeriodArg {
    Month,
    Year,
}

#[derive(clap::Args)]
struct IssueArgs {
    /// home, teams or enterprise.
    #[arg(long, value_enum)]
    plan: PlanArg,
    /// The licensee, exactly as the invoice spells it. It is shown verbatim in About.
    #[arg(long)]
    name: String,
    /// Required for teams. Defaults to 1 for home and to 0 (unlimited) for enterprise.
    #[arg(long)]
    seats: Option<u32>,
    #[arg(long, value_enum, default_value = "year")]
    period: PeriodArg,
    /// The first day of the term, YYYY-MM-DD, taken as midnight UTC.
    #[arg(long)]
    start: String,
    /// How many billing periods were paid for. Monthly only: a yearly plan is exactly one period.
    #[arg(long, default_value_t = 1)]
    terms: u32,
    /// An existing customer id. Omitted, a new one is minted.
    #[arg(long)]
    customer: Option<String>,
    /// The key id this one renews. Requires --customer, so a renewal cannot silently start a new
    /// customer and lose the rollover chain.
    #[arg(long)]
    renews: Option<String>,
    #[arg(long)]
    items: Option<u32>,
    #[arg(long)]
    ai_per_seat: Option<u32>,
    /// One AI bucket for the whole plan instead of one per seat-holder.
    #[arg(long)]
    pooled: bool,
    /// This key may not buy AI from taldro's gateway.
    #[arg(long)]
    no_gateway: bool,
    /// This key sells no taldro AI at all.
    #[arg(long)]
    no_ai: bool,
    #[arg(long, default_value_t = 14)]
    grace_days: u16,
    /// The signing key id. Defaults to TALDRO_PLAN_SIGNING_KID.
    #[arg(long)]
    kid: Option<String>,
    #[arg(long)]
    signing_key_file: Option<PathBuf>,
    /// Defaults to $XDG_CONFIG_HOME/taldro/plan-keys.jsonl, else ~/.config/taldro/plan-keys.jsonl.
    #[arg(long)]
    ledger: Option<PathBuf>,
}

/// Crockford base32, which is what makes a ULID a ULID: 128 bits in 26 characters, sortable as a
/// string because the bytes are big-endian and the alphabet is in order.
fn crockford(bytes: [u8; 16]) -> String {
    const ALPHABET: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    let value = u128::from_be_bytes(bytes);
    (0..26)
        .map(|i| ALPHABET[((value >> (5 * (25 - i))) & 0x1f) as usize] as char)
        .collect()
}

/// A fresh, time-ordered id. UUIDv7's bytes in Crockford base32 IS a ULID -- same 48-bit
/// millisecond prefix, same random tail -- so the ids look like the spec's without a new crate.
fn mint_ulid() -> String {
    crockford(*uuid::Uuid::now_v7().as_bytes())
}

struct Issued {
    key: String,
    claims: Claims,
}

/// Every omitted flag filled from the plan's defaults, and every piece of nonsense refused.
fn build_claims(args: &IssueArgs, kid: &str, jti: String, sub: String) -> Result<Claims, ToolError> {
    let refuse = |why: &str| ToolError::Refused(why.to_owned());
    let plan = match args.plan {
        PlanArg::Home => Plan::Home,
        PlanArg::Teams => Plan::Teams,
        PlanArg::Enterprise => Plan::Enterprise,
    };
    let period = match args.period {
        PeriodArg::Month => Period::Month,
        PeriodArg::Year => Period::Year,
    };
    if args.name.trim().is_empty() {
        return Err(refuse("--name is the licensee and cannot be blank"));
    }
    if args.terms == 0 {
        return Err(refuse("--terms is at least 1"));
    }
    if period == Period::Year && args.terms != 1 {
        return Err(refuse(
            "a yearly plan is exactly one period, so --terms must be 1; sell two years as two keys",
        ));
    }
    if args.grace_days > 90 {
        return Err(refuse("--grace-days is at most 90"));
    }
    if args.renews.is_some() && args.customer.is_none() {
        return Err(refuse("--renews needs --customer: a renewal keeps the customer it renews"));
    }
    if args.no_ai && (args.ai_per_seat.is_some() || args.pooled || args.no_gateway) {
        return Err(refuse("--no-ai sells no AI, so --ai-per-seat, --pooled and --no-gateway mean nothing with it"));
    }

    let seats = match (args.seats, plan) {
        (Some(n), _) => n,
        (None, Plan::Home) => 1,
        (None, Plan::Enterprise) => 0,
        (None, Plan::Teams) => {
            return Err(refuse("--seats is required for a Teams key: it is sold by the seat"));
        }
    };
    let items = match (args.items, plan) {
        (Some(n), _) => n,
        (None, Plan::Home) => 2_000,
        (None, Plan::Teams) => 20_000,
        (None, Plan::Enterprise) => 0,
    };
    if plan != Plan::Enterprise && seats == 0 {
        return Err(refuse("only an Enterprise key may have 0 seats, where 0 means unlimited"));
    }
    if plan != Plan::Enterprise && items == 0 {
        return Err(refuse("only an Enterprise key may have 0 items, where 0 means unlimited"));
    }

    let ai = if args.no_ai {
        None
    } else {
        let per_seat = match (args.ai_per_seat, plan) {
            (Some(n), _) => Some(n),
            (None, Plan::Home) => Some(100),
            (None, Plan::Teams) => Some(300),
            // An Enterprise contract sells AI explicitly or not at all.
            (None, Plan::Enterprise) => None,
        };
        match per_seat {
            None => None,
            Some(0) => return Err(refuse("--ai-per-seat 0 grants nothing; pass --no-ai instead")),
            Some(per_seat) => Some(Ai {
                per_seat,
                pooled: args.pooled || plan == Plan::Teams,
                gateway: !args.no_gateway,
            }),
        }
    };

    let start = time::Date::parse(
        args.start.trim(),
        time::macros::format_description!("[year]-[month]-[day]"),
    )
    .map_err(|_| refuse("--start is a date, YYYY-MM-DD"))?;
    let nbf = start.midnight().assume_utc();
    let exp = match period {
        Period::Year => taldro::plan::period::add_months(nbf, 12),
        Period::Month => taldro::plan::period::add_months(nbf, args.terms),
    };
    if exp <= nbf {
        return Err(refuse("the term ends before it starts"));
    }
    if let Some(customer) = &args.customer
        && (customer.trim().is_empty() || customer.len() > 64 || customer.split_whitespace().count() != 1)
    {
        return Err(refuse("--customer is a customer id, not a name"));
    }

    Ok(Claims {
        v: 1,
        iss: "taldro".to_owned(),
        kid: kid.to_owned(),
        jti,
        sub,
        name: args.name.trim().to_owned(),
        plan,
        seats,
        items,
        ai,
        period,
        nbf,
        exp,
        grace_days: args.grace_days,
        prev: args.renews.clone(),
    })
}

/// Build, sign, and READ BACK with the API's own code before anything leaves this function.
fn issue(
    args: &IssueArgs,
    kid: &str,
    signer: &Ed25519KeyPair,
    trusted: &Verifier,
) -> Result<Issued, ToolError> {
    let public = trusted
        .get(kid)
        .ok_or_else(|| ToolError::UnknownSigningKid(kid.to_owned()))?;
    if public.bytes != public_bytes(signer) {
        return Err(ToolError::WrongKid(kid.to_owned()));
    }
    let sub = args.customer.clone().unwrap_or_else(|| format!("cus_{}", mint_ulid()));
    let claims = build_claims(args, kid, mint_ulid(), sub)?;
    let key = sign_claims(&claims, signer);
    let verified = verify(&key, trusted)
        .map_err(|e| ToolError::Refused(format!("the key we just signed does not verify: {e}")))?;
    if verified.claims != claims {
        return Err(ToolError::Refused("the key we just signed reads back differently".to_owned()));
    }
    Ok(Issued { key, claims })
}

/// The mail the owner sends, ready to paste. It says what the customer bought, what to do on
/// taldro.com, what to do on their own server, and what the key is not.
fn render_mail(c: &Claims, key: &str) -> String {
    let plan = match c.plan {
        Plan::Home => "Home",
        Plan::Teams => "Teams",
        Plan::Enterprise => "Enterprise",
    };
    let seats = if c.seats == 0 { "unlimited seats".to_owned() } else { format!("{} seats", c.seats) };
    let items = if c.items == 0 { "unlimited items".to_owned() } else { format!("{} items", c.items) };
    let ai = match c.ai {
        None => String::new(),
        Some(ai) => format!(
            "It includes {} AI actions per seat per month, {}.\n",
            ai.per_seat,
            if ai.pooled { "shared across the plan" } else { "for each person who uses AI" }
        ),
    };
    format!(
        "\
Subject: Your taldro plan key — {plan}, {seats}

Hello,

here is the plan key for {name}. It is a {plan} plan with {seats} and {items}, valid from {from}
to {to}.
{ai}
Your key:

{key}

On taldro.com: Settings → Plan → Enter plan key, and paste the line above.
On your own server: set TALDRO_PLAN_KEY to that line and restart taldro.

The key is not a password — it grants a plan, not access to anything — so it is safe in a
configuration file or a Kubernetes Secret. Keep it anyway: it is what proves what you bought, and
you can paste it wherever you run taldro.

We will send a new key with each renewal.
",
        name = c.name,
        from = c.nbf.date(),
        to = c.exp.date(),
    )
}
```

The `Issue` arm of `main` is written in Task 10, where the ledger decides its order.

- [ ] **Step 3: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --bin plan_key; echo "EXIT=$?"'`
Expected: `13 tests run: 13 passed`, `EXIT=0`.

- [ ] **Step 4: The mutations**

1. Not run: in `build_claims`, `(None, Plan::Teams) => 2_000` for items → `issue_fills_each_plans_defaults` fails on `assert_eq!(teams.items, 20_000)`.
2. Not run: drop the `plan != Plan::Enterprise && seats == 0` refusal → `issue_refuses_nonsense` fails on the `"a plan with no seats is not a plan"` row.
3. Not run: drop the `--renews` needs `--customer` refusal → the same test fails on `"a renewal must name the customer it renews"`.
4. Not run: in `issue`, mint a fresh `sub` even when `--customer` was given → `a_renewal_keeps_the_customer_and_names_the_key_it_replaces` fails on `assert_eq!(second.claims.sub, first.claims.sub, "the same customer")`.
5. **Run it (a lane doubt, batched with the must-runs):** in `issue`, return `Issued { key, claims }` without the `verify` round trip and without the `public.bytes != public_bytes(signer)` check → `an_issued_key_is_verified_before_it_leaves_the_tool` fails on the `WrongKid` assertion.
6. Not run: `pooled: args.pooled` only (dropping `|| plan == Plan::Teams`) → `issue_fills_each_plans_defaults` fails on the Teams `ai` assertion.
7. Not run: in `render_mail`, drop the `TALDRO_PLAN_KEY` line → `the_mail_body_says_what_to_do_in_both_places` fails on `assert!(mail.contains("TALDRO_PLAN_KEY="))`.
8. Not run: `crockford` with the standard base32 alphabet → `a_renewal_keeps_the_customer_and_names_the_key_it_replaces` fails on `assert_eq!(crockford([0u8; 16]), "0".repeat(26))`.

- [ ] **Step 5: Commit**

```bash
git add api/src/bin/plan_key.rs
git commit -m "feat(api): plan_key issue — the per-plan defaults, the refusals and the mail body"
```

---

## Task 10: The issuing ledger, and the order it forces

**Files:**
- Modify: `api/src/bin/plan_key.rs`
- Branch: `feat/plan-key-issuing-tool`

**Interfaces:**
- Produces `struct LedgerEntry { issued_at: OffsetDateTime, key: String, claims: Claims }` (Serialize + Deserialize).
- Produces `fn ledger_path(explicit: Option<PathBuf>, xdg: Option<String>, home: Option<String>) -> Result<PathBuf, ToolError>` — pure; `main` reads the two variables and passes them.
- Produces `fn append_ledger(path: &Path, entry: &LedgerEntry) -> Result<(), ToolError>`.
- Produces `fn run_issue(args: &IssueArgs, kid: &str, signer: &Ed25519KeyPair, trusted: &Verifier, ledger: &Path, now: OffsetDateTime) -> Result<String, ToolError>` — the whole command, returning what to print, so a test can prove that nothing is printed when nothing was recorded.

- [ ] **Step 1: The failing tests**

Append to `mod tests`:

```rust
    /// One JSON line per key, holding the claims as signed and the key itself -- the key is not a
    /// secret and being able to re-send one without reissuing it is the point of a ledger kept by
    /// hand. It lives OUTSIDE the repository, because it holds customer names and terms and the
    /// repository is the one place those must not be.
    /// Mutation: write the file with `create(true).truncate(true)` -> the two-line assertion fails.
    #[test]
    fn the_ledger_is_one_json_line_per_key_outside_the_repository() {
        let root = scratch_dir("ledger");
        let ledger = root.join("config/taldro/plan-keys.jsonl");
        let (signer, keys) = pair();
        let now = datetime!(2026-09-18 10:00 UTC);

        let first = run_issue(&issue_args(PlanArg::Teams, Some(8)), "test0000", &signer, &keys, &ledger, now)
            .expect("the first key");
        let second = run_issue(&issue_args(PlanArg::Home, None), "test0000", &signer, &keys, &ledger, now)
            .expect("the second key");
        assert!(first.contains("taldro-plan-v1."), "{first}");
        assert!(first.contains("mail below this line"), "{first}");
        assert!(first.contains(&ledger.display().to_string()), "it says where it was recorded");

        let written = std::fs::read_to_string(&ledger).expect("the ledger exists");
        let lines: Vec<&str> = written.lines().collect();
        assert_eq!(lines.len(), 2, "appended, never rewritten");
        let entries: Vec<LedgerEntry> = lines
            .iter()
            .map(|l| serde_json::from_str(l).expect("each line is one entry"))
            .collect();
        assert_eq!(entries[0].claims.plan, Plan::Teams);
        assert_eq!(entries[0].claims.name, "Acme GmbH");
        assert_eq!(entries[0].issued_at, now);
        assert_eq!(entries[1].claims.plan, Plan::Home);
        assert_ne!(entries[0].claims.jti, entries[1].claims.jti);
        assert!(second.contains(&entries[1].key), "what was printed is what was recorded");
        verify(&entries[0].key, &keys).expect("a recorded key still verifies");

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = std::fs::metadata(&ledger).unwrap().permissions().mode() & 0o777;
            assert_eq!(mode, 0o600, "customer names are not world-readable");
        }
        std::fs::remove_dir_all(&root).ok();
    }

    /// A key that could not be written down is a key nobody can account for a year later, so it is
    /// never printed and never mailed: the ledger append comes first and its failure ends the
    /// command.
    /// Mutation: append to the ledger AFTER building the output -> the "nothing was printed"
    /// assertion still passes, but move the append after the `Ok(out)` and the test fails to
    /// compile; move it into a `let _ = append_ledger(...)` and the `is_err()` assertion fails.
    #[test]
    fn a_key_that_could_not_be_recorded_is_never_printed() {
        let root = scratch_dir("ledger-refused");
        std::fs::create_dir_all(root.join("repo/.git")).unwrap();
        let (signer, keys) = pair();
        let now = datetime!(2026-09-18 10:00 UTC);

        let inside = root.join("repo/plan-keys.jsonl");
        let answer = run_issue(&issue_args(PlanArg::Teams, Some(8)), "test0000", &signer, &keys, &inside, now);
        assert!(matches!(answer, Err(ToolError::InsideRepository(..))), "{answer:?}");
        assert!(!inside.exists(), "and nothing was written");

        // A path that cannot be created at all is the same refusal, not a panic.
        std::fs::write(root.join("a-file"), "not a directory").unwrap();
        let impossible = root.join("a-file/plan-keys.jsonl");
        assert!(matches!(
            run_issue(&issue_args(PlanArg::Teams, Some(8)), "test0000", &signer, &keys, &impossible, now),
            Err(ToolError::Ledger(..))
        ));
        std::fs::remove_dir_all(&root).ok();
    }

    /// Where the ledger lives by default, and that the answer never depends on where the tool was
    /// run from -- least of all on a checkout.
    /// Mutation: default to `plan-keys.jsonl` in the working directory -> the HOME assertion fails.
    #[test]
    fn the_default_ledger_is_in_the_config_directory() {
        assert_eq!(
            ledger_path(None, None, Some("/home/owner".to_owned())).unwrap(),
            PathBuf::from("/home/owner/.config/taldro/plan-keys.jsonl")
        );
        assert_eq!(
            ledger_path(None, Some("/home/owner/.config".to_owned()), Some("/home/owner".to_owned())).unwrap(),
            PathBuf::from("/home/owner/.config/taldro/plan-keys.jsonl")
        );
        assert_eq!(
            ledger_path(Some(PathBuf::from("/tmp/other.jsonl")), None, Some("/home/owner".to_owned())).unwrap(),
            PathBuf::from("/tmp/other.jsonl"),
            "--ledger wins"
        );
        assert!(ledger_path(None, None, None).is_err(), "no HOME is an error, not a guess");
        assert!(ledger_path(None, Some("  ".to_owned()), None).is_err());
    }
```

- [ ] **Step 2: Run them, see them fail, then implement**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --bin plan_key; echo "EXIT=$?"'`
Expected: `cannot find function run_issue in this scope`, `EXIT=101`.

Add to `api/src/bin/plan_key.rs`:

```rust
/// One issued key, as one line of the ledger. The claims are the ones that were signed, and the
/// key is the string that was mailed: a plan key is not a secret (it grants a plan, not access),
/// and being able to re-send one without reissuing it is why this file exists.
#[derive(serde::Serialize, serde::Deserialize)]
struct LedgerEntry {
    #[serde(with = "time::serde::rfc3339")]
    issued_at: OffsetDateTime,
    key: String,
    claims: Claims,
}

/// `--ledger`, else `$XDG_CONFIG_HOME/taldro/plan-keys.jsonl`, else `~/.config/taldro/…`. The
/// environment is read by `main` and passed in, so this is testable and so that "where does the
/// ledger live" has exactly one answer that does not depend on the working directory.
fn ledger_path(
    explicit: Option<PathBuf>,
    xdg: Option<String>,
    home: Option<String>,
) -> Result<PathBuf, ToolError> {
    if let Some(path) = explicit {
        return Ok(path);
    }
    if let Some(dir) = xdg.filter(|s| !s.trim().is_empty()) {
        return Ok(PathBuf::from(dir).join("taldro").join("plan-keys.jsonl"));
    }
    let home = home
        .filter(|s| !s.trim().is_empty())
        .ok_or_else(|| ToolError::Refused("no HOME and no XDG_CONFIG_HOME: pass --ledger".to_owned()))?;
    Ok(PathBuf::from(home).join(".config").join("taldro").join("plan-keys.jsonl"))
}

fn append_ledger(path: &Path, entry: &LedgerEntry) -> Result<(), ToolError> {
    guard_outside_repository(path)?;
    let fail = |e: std::io::Error| ToolError::Ledger(path.display().to_string(), e.to_string());
    if let Some(parent) = path.parent().filter(|p| !p.as_os_str().is_empty()) {
        let mut dir = std::fs::DirBuilder::new();
        dir.recursive(true);
        #[cfg(unix)]
        std::os::unix::fs::DirBuilderExt::mode(&mut dir, 0o700);
        dir.create(parent).map_err(fail)?;
    }
    let mut options = std::fs::OpenOptions::new();
    options.create(true).append(true);
    #[cfg(unix)]
    std::os::unix::fs::OpenOptionsExt::mode(&mut options, 0o600);
    let mut file = options.open(path).map_err(fail)?;
    let line = serde_json::to_string(entry)
        .map_err(|e| ToolError::Ledger(path.display().to_string(), e.to_string()))?;
    std::io::Write::write_all(&mut file, format!("{line}\n").as_bytes()).map_err(fail)
}

/// Issue, RECORD, and only then produce what to print. The order is the rule: a key that could not
/// be written down must not be mailed, because a year later the ledger is the only record of what
/// a customer was sold.
fn run_issue(
    args: &IssueArgs,
    kid: &str,
    signer: &Ed25519KeyPair,
    trusted: &Verifier,
    ledger: &Path,
    now: OffsetDateTime,
) -> Result<String, ToolError> {
    let issued = issue(args, kid, signer, trusted)?;
    append_ledger(
        ledger,
        &LedgerEntry {
            issued_at: now,
            key: issued.key.clone(),
            claims: issued.claims.clone(),
        },
    )?;
    let mut out = String::new();
    out.push_str(&issued.key);
    out.push_str("\n\n");
    out.push_str(&render_claims(&issued.claims, status(&issued.claims, now), now));
    out.push_str(&render_periods(&issued.claims));
    out.push_str(&format!("\nrecorded in {}\n", ledger.display()));
    out.push_str("\n----- mail below this line -----\n\n");
    out.push_str(&render_mail(&issued.claims, &issued.key));
    Ok(out)
}
```

and the `Issue` arm of `main`:

```rust
        Command::Issue(args) => {
            let kid = args
                .kid
                .clone()
                .or_else(|| std::env::var("TALDRO_PLAN_SIGNING_KID").ok())
                .ok_or_else(|| {
                    ToolError::Refused("--kid, or TALDRO_PLAN_SIGNING_KID, names the signing key".to_owned())
                })?;
            let signer = load_signing_key(
                std::env::var("TALDRO_PLAN_SIGNING_KEY").ok(),
                args.signing_key_file.as_deref(),
            )?;
            let ledger = ledger_path(
                args.ledger.clone(),
                std::env::var("XDG_CONFIG_HOME").ok(),
                std::env::var("HOME").ok(),
            )?;
            print!(
                "{}",
                run_issue(&args, &kid, &signer, &Verifier::builtin(), &ledger, OffsetDateTime::now_utc())?
            );
        }
```

- [ ] **Step 3: Run them, see them pass**

Run: `git push` then
`w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run --bin plan_key; echo "EXIT=$?"'`
Expected: `16 tests run: 16 passed`, `EXIT=0`.

- [ ] **Step 4: The mutations**

1. **Run it (a lane doubt, batched with the must-runs):** in `run_issue`, replace `append_ledger(...)?` with `let _ = append_ledger(...);` → `a_key_that_could_not_be_recorded_is_never_printed` fails on `assert!(matches!(answer, Err(ToolError::InsideRepository(..))))`.
2. Not run: `options.create(true).truncate(true)` instead of `append(true)` → `the_ledger_is_one_json_line_per_key_outside_the_repository` fails on `assert_eq!(lines.len(), 2, "appended, never rewritten")`.
3. Not run: drop the `mode(0o600)` → the same test fails on `assert_eq!(mode, 0o600, "customer names are not world-readable")`.
4. Not run: in `ledger_path`, return `PathBuf::from("plan-keys.jsonl")` when nothing is set → `the_default_ledger_is_in_the_config_directory` fails on the HOME assertion.
5. Not run: drop `guard_outside_repository` from `append_ledger` (keeping it in `load_signing_key`) → `a_key_that_could_not_be_recorded_is_never_printed` fails on the first assertion.

- [ ] **Step 5: Commit**

```bash
git add api/src/bin/plan_key.rs
git commit -m "feat(api): the plan key issuing ledger, written before anything is printed"
```

---

## Task 11: PR 2 — the whole gate, the mutations and the merge

**Files:** none changed; this task is the gate.
**Branch:** `feat/plan-key-issuing-tool`

- [ ] **Step 1: Rebase, format, lint**

```bash
git fetch origin && git rebase origin/main
```
(PR 1 is on `main` by now; `api/src/plan/key.rs` must come back unchanged by this rebase — this branch never edited it.)

Run: `w0-build feat/plan-key-issuing-tool 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings; echo "EXIT=$?"'` → `EXIT=0`.
If `fmt` objects: `w0-fmt feat/plan-key-issuing-tool api/src/bin/plan_key.rs api/src/plan/period.rs | git apply` and commit as `style(api): format the plan key tool`.

- [ ] **Step 2: The whole suite, and proof the binary is not in the image**

Run: `w0-build feat/plan-key-issuing-tool 'cd api && cargo nextest run; echo "EXIT=$?"'` → the whole API suite green, `EXIT=0`.

Run: `w0-build feat/plan-key-issuing-tool 'cd api && cargo build --release --locked --bin taldro 2>&1 | tail -3; ls target/release/plan_key 2>&1; echo "EXIT=$?"'`
Expected: the build succeeds and `ls` answers `No such file or directory` — the image's build command does not produce this binary. (`EXIT` here is `ls`'s, so a `2` is the expected answer; read the `ls` line, not the exit code.)

Run: `w0-build feat/plan-key-issuing-tool 'scripts/check-openapi-fresh.sh; echo "EXIT=$?"'` → `EXIT=0`, no diff.

- [ ] **Step 3: The mutations, batched**

```bash
cat > /tmp/mut2.sh <<'SH'
set -u
cd api
run() { echo "--- $1"; cargo nextest run --bin plan_key "$2" >/dev/null 2>&1 && echo "GREEN (BAD)" || echo "RED (good)"; git checkout -- src/bin/plan_key.rs; }
# MUST RUN 5/5: a production-looking private key accepted from inside the repo tree
perl -0pi -e 's/fn guard_outside_repository\(path: &Path\) -> Result<\(\), ToolError> \{/fn guard_outside_repository(_path: \&Path) -> Result<(), ToolError> { return Ok(());/s' src/bin/plan_key.rs
run "repository guard removed" tests::a_signing_key_or_a_ledger_inside_a_repository_is_refused
# a lane doubt: an issued key that was never read back
perl -0pi -e 's/    if public\.bytes != public_bytes\(signer\) \{\n        return Err\(ToolError::WrongKid\(kid\.to_owned\(\)\)\);\n    \}\n//s' src/bin/plan_key.rs
run "issue does not check its own pair" tests::an_issued_key_is_verified_before_it_leaves_the_tool
# a lane doubt: a key printed before it was recorded
perl -0pi -e 's/    \)\?;\n    let mut out = String::new\(\);/    );\n    let mut out = String::new();/s' src/bin/plan_key.rs
run "ledger failure ignored" tests::a_key_that_could_not_be_recorded_is_never_printed
git status --porcelain src/bin/plan_key.rs
SH
w0-build feat/plan-key-issuing-tool 'bash /tmp/mut2.sh; echo "EXIT=$?"'
```

Expected: three `RED (good)` lines and an empty `git status`. If a `perl` substitution does not match, apply that mutation by hand and say so in the PR body.

- [ ] **Step 4: The PR**

```bash
git push
gh pr create --title "feat(api): the plan_key issuing tool — keygen, issue, inspect and its ledger" --body "$(cat <<'BODY'
Design item 8, the owner's command line. A third binary in the `taldro` package beside `taldro` and
`ai_eval`, auto-discovered from `api/src/bin/`; `deploy/Dockerfile` builds `--bin taldro`, so it is
not in the image (proved in the PR run: `ls target/release/plan_key` after the image's own build
command answers "No such file or directory").

- `keygen --kid <id>`: a pair, printed once, written nowhere. The public line is exactly what goes
  into `BUILTIN` and `TALDRO_PLAN_PUBKEYS`; the private line is exactly what goes into Bitwarden.
- `issue`: the per-plan defaults (Home 1/2000/100 not pooled, Teams 20000/300 pooled, Enterprise
  unlimited and AI only if sold), every piece of nonsense refused (zero seats, a Teams key without
  seats, a term that ends before it starts, `--renews` without `--customer`, a grace over 90 days,
  `--ai-per-seat 0`, a start that is not a date), the claims, the period table and a ready-to-send
  mail body. The key is read back with the API's own `verify` before it is printed.
- `inspect <key>`: claims, periods and status, with no private key, against the built-in list plus
  `--pubkeys` / `TALDRO_PLAN_PUBKEYS`.
- The ledger: one JSON line per issue at `~/.config/taldro/plan-keys.jsonl` (0600, 0700 directory),
  **outside the repository and refused inside one**, written before anything is printed.
- `api/src/plan/period.rs`: period boundaries and grants from the claims, the module plan 7 will
  build its rollover on rather than writing a second copy.

No route, no DTO, no document, no migration, no client. The only shared file this PR touches is
`api/src/plan/mod.rs`, by one line.

**Mutations run:**
1. **must-run** the repository guard removed → `a_signing_key_or_a_ledger_inside_a_repository_is_refused` red;
2. `issue` stops checking that its pair is the one the build trusts → `an_issued_key_is_verified_before_it_leaves_the_tool` red;
3. a ledger failure ignored → `a_key_that_could_not_be_recorded_is_never_printed` red.

**Not run:** the period and grant mutations (5), the rendering ones (4), the issue-default and
refusal ones (7) and the ledger ones (4) — each named in
`docs/superpowers/plans/2026-09-18-plan-key-and-issuing-tool.md`.

🤖 Generated with [Claude Code](https://claude.com/claude-code)

https://claude.ai/code/session_01P1rYtcUKj6trLCVpZEgpyJ
BODY
)"
```

- [ ] **Step 5: The merge gate**

```bash
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```
Expected: `EXIT=0`, and exactly `api/src/bin/plan_key.rs`, `api/src/plan/mod.rs`, `api/src/plan/period.rs`. Then `gh pr merge --squash <url>`.

---

## Task 12: The owner's keys — Bitwarden, the built-in list, and one real key end to end

**Files:**
- Modify: `api/src/plan/key.rs` (the `BUILTIN` line and one new test)
- Branch: `feat/plan-key-production-pubkeys` (`git switch main && git pull && git switch -c feat/plan-key-production-pubkeys`)

This is the owner-side task. It is the only one that touches a real private key, and it is written so that **no private key ever appears in a transcript, a file, a log or a commit**: `keygen`'s output is captured inside a single shell invocation, the public half is echoed, the private half is piped into `bw`, and the variables are unset before the call ends.

- [ ] **Step 1: Bitwarden is unlocked**

```bash
bw status | python3 -c 'import json,sys; print(json.load(sys.stdin)["status"])'
```
Expected: `unlocked`. If it says `locked`, unlock it in an interactive terminal (`export BW_SESSION=$(bw unlock --raw)`) and re-run; do not put a master password on a command line.

- [ ] **Step 2: Generate `2026a` and store it — one call, nothing on disk, nothing echoed**

Run this as **one** command (the shell's state does not survive between calls, which is what keeps the key inside it):

```bash
cd /home/schaurian/Sync/code/taldro/api && \
OUT="$(cargo run -q --bin plan_key -- keygen --kid 2026a)" && \
echo "$OUT" | grep -E '^\s+2026a:' && \
SIGNING="$(printf '%s' "$OUT" | sed -n 's/.*TALDRO_PLAN_SIGNING_KEY=//p')" && \
test -n "$SIGNING" && \
bw get template item | python3 -c '
import json, os, sys
item = json.load(sys.stdin)
item.update({
  "type": 2, "name": "taldro plan-key signing key (2026a)",
  "notes": os.environ["SIGNING"],
  "organizationId": "<org-id>",
  "collectionIds": ["<collection-id>"],
  "secureNote": {"type": 0},
  "login": None, "card": None, "identity": None,
})
print(json.dumps(item))' | SIGNING="$SIGNING" bw encode | bw create item > /dev/null && \
unset SIGNING OUT && bw sync && \
bw list items --search "taldro plan-key signing key" | python3 -c 'import json,sys; print([i["name"] for i in json.load(sys.stdin)])'
```

Expected: the `2026a:<43 characters>` line on screen (this is public — copy it), nothing else of the pair, and a final list containing `taldro plan-key signing key (2026a)`. **The private half is now only in Bitwarden.** If any step fails, re-run the whole command from the start: a pair that was generated and not stored is simply discarded, and generating another costs nothing.

This is the one local `cargo run` in this plan. It is a debug build of one binary; the signing key may not exist on the build host, which is what makes this the exception the Global Constraints name.

- [ ] **Step 3: Generate `2026b` the same way**

The same command with `2026a` replaced by `2026b` throughout, and the item named `taldro plan-key signing key (2026b)`. `2026b` is the rehearsal of the rotation the spec asks for (open item 7): it is compiled in **and nothing is ever issued with it** until a rotation.

- [ ] **Step 4: The built-in list**

`api/src/plan/key.rs`, replacing the empty `BUILTIN`:

```rust
const BUILTIN: &str = "2026a:<the 2026a line's key>,2026b:<the 2026b line's key>";
```

and one new test beside `the_built_in_list_parses_and_its_kids_are_unique`:

```rust
    /// The production key ids this build trusts. A release may only ADD one: removing a kid while
    /// keys it signed are still inside `exp + grace_days` would refuse a paying customer's key, and
    /// this assertion is what makes that a deliberate edit rather than a merge accident.
    /// Mutation: empty `BUILTIN` -> this test fails on the kid list.
    #[test]
    fn this_build_trusts_the_production_key_ids() {
        let builtin = Verifier::builtin();
        assert_eq!(builtin.kids().collect::<Vec<_>>(), vec!["2026a", "2026b"]);
        assert!(builtin.get("2026a").is_some_and(|k| k.bytes != [0u8; 32]));
        assert!(builtin.get("2026b").is_some_and(|k| k.bytes != [0u8; 32]));
        assert_ne!(
            builtin.get("2026a").unwrap().bytes,
            builtin.get("2026b").unwrap().bytes,
            "two ids, two pairs"
        );
    }
```

```bash
git add api/src/plan/key.rs
git commit -m "feat(api): trust the production plan key ids 2026a and 2026b"
```

- [ ] **Step 5: Issue one real key, locally, and read it back**

One call again, so the signing key lives only inside it. The licensee is the owner's own test customer, not a real one:

```bash
cd /home/schaurian/Sync/code/taldro/api && \
TALDRO_PLAN_SIGNING_KEY="$(bw get notes 'taldro plan-key signing key (2026a)')" \
cargo run -q --bin plan_key -- issue \
  --plan teams --name "taldro (owner test)" --seats 8 --period year \
  --start 2026-09-18 --kid 2026a | tee /dev/stderr | head -1
```

Expected: the key on the first line, then the claims, the one-row period table (`28800 actions`), the ledger path, and the mail body. The key string itself is **not** a secret and may be pasted into the next step.

Check by hand: `~/.config/taldro/plan-keys.jsonl` now has one line (`wc -l`), owned by the owner, mode `600` (`stat -c '%a %n'`), and it is **not** inside any checkout.

- [ ] **Step 6: Prove it verifies where it matters — on a machine with no private key**

```bash
git push -u origin feat/plan-key-production-pubkeys
w0-build feat/plan-key-production-pubkeys 'cd api && cargo run -q --bin plan_key -- inspect "<the key from step 5>"; echo "EXIT=$?"'
```

Expected: `key id       2026a`, `licensee     taldro (owner test)`, `plan         teams`, `seats        8`, `status       active`, and `EXIT=0`. **This is the end-to-end proof**: a key signed on the owner's machine by a key that exists only in Bitwarden, verified on a host that has never seen the private half, by the code the API will run.

Then the gate: `w0-build feat/plan-key-production-pubkeys 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo nextest run; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 7: The mutation**

Empty `BUILTIN` back to `""` → `this_build_trusts_the_production_key_ids` fails on `assert_eq!(builtin.kids().collect::<Vec<_>>(), vec!["2026a", "2026b"])`, and `inspect` on the key from step 5 answers `no public key is trusted under "2026a"`. Revert.

- [ ] **Step 8: The PR**

```bash
gh pr create --title "feat(api): trust the production plan key ids 2026a and 2026b" --body "$(cat <<'BODY'
The two public keys this build trusts. Generated with `plan_key keygen` on the owner's workstation;
both private halves are in Bitwarden ("AI Access", Lobster) as `taldro plan-key signing key (2026a)`
and `(2026b)`, and have never been on this repository, in CI, in an image or on the build host.
`2026b` is the rotation rehearsal the design asks for: compiled in, and nothing is issued with it.

**Proved end to end:** a Teams key issued locally with `2026a` was verified on the build host, which
holds no private key, by `plan_key inspect` — `status active`, `licensee taldro (owner test)`.

Mutation: emptying `BUILTIN` → `this_build_trusts_the_production_key_ids` red, and `inspect` on that
key answers `no public key is trusted under "2026a"`.

🤖 Generated with [Claude Code](https://claude.com/claude-code)

https://claude.ai/code/session_01P1rYtcUKj6trLCVpZEgpyJ
BODY
)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only     # exactly: api/src/plan/key.rs
gh pr merge --squash <url>
```

---

## Task 13: The whole gate and the PR checklist

**Files:** none. This is the closing check, run once on `main` after all three PRs are in.

- [ ] **Step 1: `main` is green, whole**

```bash
git switch main && git pull
```
Run: `w0-build main 'cd api && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo nextest run && cargo deny --config ../deny.toml check; echo "EXIT=$?"'` → `EXIT=0`.
Run: `w0-build main 'scripts/check-openapi-fresh.sh; echo "EXIT=$?"'` → `EXIT=0`, no diff.
Run: `w0-build main 'cd api && cargo tree -i ring --edges normal | head -20; echo "EXIT=$?"'` → rustls among the reverse dependencies, `EXIT=0`.

- [ ] **Step 2: The image is unchanged in what it contains**

Run: `w0-build main 'cd api && cargo build --release --locked --bin taldro >/dev/null 2>&1; ls target/release/ | grep -c plan_key; echo "EXIT=$?"'` → `0` binaries named `plan_key`.

- [ ] **Step 3: The checklist for each of the three PRs**

- [ ] Conventional title, `feat(api): …`.
- [ ] `gh pr checks <url> --watch --fail-fast` run in the **foreground** and green before merging.
- [ ] `gh pr diff <n> --name-only` shows only the paths that PR's tasks name — nothing from `api/src/config.rs`, `api/src/error.rs`, `api/openapi.json`, `api/.sqlx/`, `deny.toml`, `deploy/Dockerfile` or any client.
- [ ] The PR body lists the mutations **run** with the assertion each one broke, and the ones **not run**.
- [ ] Staged by explicit path; no `git add -A`, no `git add .`, no `git commit -a`.
- [ ] Rebased on `main` immediately before pushing (the AI and import lanes are moving `api/Cargo.toml` and `api/src/lib.rs` in their own regions).
- [ ] Squash-merged, branch deleted.

- [ ] **Step 4: The two facts the next slices need, written into the PR of record**

State in PR 3's body, or in a comment on issue #186, so plans 3, 4 and 7 can start without reading this plan:
- `taldro::plan::key::{verify, Verifier, parse_pubkeys, status, grace_until, Claims, Plan, Period, Ai, Status, KeyError}` is the whole surface; `KeyError::reason()` gives the `details.reason` for the API answers.
- `taldro::plan::period::{periods, grant, add_months}` is the period arithmetic — plan 7 builds the four-period rollover and the oldest-first consumption **on** it and writes no second copy.

- [ ] **Step 5: Nothing was left behind**

```bash
grep -rn "MC4CAQAw" --include='*' . | grep -v '\.md:' || echo "no PKCS#8 private key anywhere in the tree"
git log --oneline -5
```
Expected: the `no PKCS#8 private key` line (the plan's own examples are `.md`, and the one in a test is a literal that is not a key), and the three squashed commits on `main`.

---

## Self-review

| Spec requirement (2026-09-18, items 1 and 8 and the sections they rest on) | Task |
|---|---|
| Format `taldro-plan-v1.<base64url payload>.<base64url signature>`, one line, no padding | 3 (`a_good_key_verifies_and_reads_back_every_claim`) |
| The version prefix compared as a literal; unknown version refused | 3 (`only_the_v1_prefix_is_read_and_anything_else_needs_a_newer_taldro`) |
| Ed25519 verified with `ring`, no new dependency | 1 (the dependency line), 5 (`cargo tree -i ring` as a gate) |
| The signature is over the payload segment's own bytes, never a re-serialisation | 3 (the resorted-JSON forgery in `a_tampered_payload_or_signature_is_refused`) |
| The v1 claims, exactly | 1 (`the_payload_is_the_specs_json_with_every_field_written_out`) |
| `seats`/`items` `0` = unlimited; `ai: null` = no taldro AI | 1, 3 (the Enterprise case), 6 (`grant` → `None`), 7 (`inspect` prints "unlimited") |
| Unknown fields in a v1 payload ignored; missing or mistyped ones refused | 1 (`unknown_fields_are_ignored_and_missing_or_mistyped_ones_are_not`) |
| `kid` looked up in the built-in list, then in `TALDRO_PLAN_PUBKEYS`; extras never replace | 2 (`an_extra_key_never_replaces_a_built_in_one`), 3 (`a_key_from_another_pair_or_an_unknown_id_is_refused`) |
| Range checks (`nbf < exp`, `grace_days ≤ 90`, the plan enum), **after** verification | 3 (`the_claims_are_range_checked_and_only_after_the_signature`) |
| `now < nbf` refused; `now ≥ exp + grace` lapsed; grace changes nothing | 1 (`the_status_walks_not_yet_valid_active_grace_lapsed`), 7 (the words `inspect` prints) |
| Verification pure and synchronous: no clock, no network, no database | 1 (`status` takes `now`), Global Constraints, and no `std::env` in the module |
| Public keys compiled in; rotation by adding a kid and releasing first | 2 (`BUILTIN`, `the_built_in_list_parses_and_its_kids_are_unique`), 12 (`this_build_trusts_the_production_key_ids`) |
| Every malformed input a typed error, never a panic | 3 (`nothing_that_is_not_a_key_can_panic_it`), 4 (the one-byte and truncation sweep) |
| A test signing pair generated at test time; no signing key committed | 3 (`pair()`), 4 (decided question 4: the vectors carry public material only) |
| The private key lives in Bitwarden and never in the repo, CI, an image or the build host | 8 (the guard and `Secret`), 12 (the `bw` step, in one shell invocation) |
| A third binary `plan_key` beside `taldro` and `ai_eval`; not in the image | 7 (auto-discovered from `src/bin/`), 11 step 2 and 13 step 2 (proved by `ls`) |
| `keygen --kid`: both halves printed, neither written | 8 (`keygen_prints_a_pasteable_pair_and_writes_nothing`) |
| `issue` with the per-plan defaults, `--customer`, `--renews` requiring it, the mail body | 9 (four tests) |
| Issuing refuses nonsense: zero seats, expiry before start, an unknown plan name | 9 (`issue_refuses_nonsense`), 7 (`the_command_line_is_the_specs_command_line` for the plan name) |
| `inspect` prints claims, the period table and the status without the private key | 7 (three tests), 12 step 6 (on a host that holds no private key) |
| The period table with each period's grant; a yearly term is one period | 6 (`a_monthly_term_has_a_period_a_month_and_a_yearly_term_has_one`), 7 (`the_period_table_shows_each_period_and_its_grant`) |
| The ledger: one JSON line per issue, `~/.config/taldro/plan-keys.jsonl`, never in the repository | 10 (three tests) |
| The numbers live in the key, never in the API | Global Constraints; the only figures in code are the tool's defaults (Task 9) |
| Must-run mutations: signature, expiry, grace boundary, version prefix, a repo-tree private key | 1 (2 and 3), 3 (1 and 4), 8 (5); batched in Tasks 5 and 11 |

**Deviations from the spec, each deliberate:**

1. **`api/src/plan/period.rs` ships with the tool (PR 2), although the spec files period arithmetic under plan 7.** The tool must print a period table; writing that arithmetic in the binary would give the server and the tool two copies of a money rule. Plan 7 builds on it. (Decided question 7.)
2. **`issue` gains `--terms` and `--no-ai`.** Both default to the spec's behaviour, so every command line in the spec works verbatim; without `--terms` a monthly plan could only ever be sold one month at a time, and without `--no-ai` a Home or Teams key could not be sold without AI although the claim set allows it. `--terms` is refused with `--period year`, because a yearly term is one period by definition. (Decided question 9.)
3. **`--seats` is required for Teams.** The spec's example passes it; a default would be an invoice mismatch waiting to happen. (Decided question 10.)
4. **`verify` strips all whitespace, not just the ends.** The spec asks for trimming at the redemption route; mail wrapping puts whitespace inside the string, so trimming the ends does not do what the sentence intends. Doing it in the module makes every caller — the route, the tool, the startup check — safe by construction. (Decided question 5.)
5. **An unknown `kid` answers `plan_key_signature`.** The spec's error table has three 403 reasons and no fourth; a customer cannot act differently on the two, and the tool still says which it was. (Decided question 6.)
6. **The built-in list is a `&str` in the environment variable's own syntax, not a `&[(&str, [u8; 32])]`.** One syntax, one parser, one line for `keygen` to print, and a paste that cannot be mistyped into a 32-element byte array. The cost is a parse at construction, which happens once per process.
7. **The committed vectors exist, although the spec's testing section says no fixture key is committed.** No *signing* key is committed: the file holds a TEST-ONLY public key and key strings. The spec's concern is a private key in the repository, and this plan keeps it; what the file adds is a regression net a freshly-minted pair cannot give. (Decided question 4.)
8. **`ids` are ULIDs encoded from UUIDv7 bytes rather than from a ULID crate.** Same 48-bit millisecond prefix, same sortability, same 26 characters as the spec's examples, and no new dependency in a lane whose whole dependency budget is one already-present crate.
9. **One local `cargo run` in Task 12.** The spec forbids the signing key from ever reaching the build host, and `CLAUDE.md` forbids heavy compute on the workstation. The security rule wins for the one command that must hold a private key; every gate still runs on the build host.
10. **`BUILTIN` is empty on `main` between PR 1 and PR 3.** Nothing reads it until plan 3, so an empty list is inert — and it is the honest state of a build that trusts no key yet. The alternative, committing a placeholder, would be a build that trusts a key nobody controls.

### Critical Files for Implementation

- /home/schaurian/Sync/code/taldro/api/src/plan/key.rs
- /home/schaurian/Sync/code/taldro/api/src/plan/period.rs
- /home/schaurian/Sync/code/taldro/api/src/bin/plan_key.rs
- /home/schaurian/Sync/code/taldro/api/tests/fixtures/plan-key-v1-vectors.json
- /home/schaurian/Sync/code/taldro/api/src/bin/ai_eval.rs (the binary this one is modelled on)
- /home/schaurian/Sync/code/taldro/api/Cargo.toml
