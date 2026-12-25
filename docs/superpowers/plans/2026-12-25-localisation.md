# taldro localisation: infrastructure, German, pseudo-locale, open contribution — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
>
> **Supersedes** `docs/superpowers/plans/2026-10-17-localisation.md` (fifteen languages; never started — HEAD has no `ui/web/src/i18n/`, no `users.locale`) and, through it, `2026-09-16-localisation-infra.md`. Nothing in either is to be executed. Their exact contracts are carried over below where they still hold, cut to `en`, `de` and the pseudo-locale `en-XA`. Roadmap: localisation (all major languages) — this plan is the "infrastructure first" step; further languages are catalogue PRs under the contribution workflow of Decided question 8.

**Goal:** The web UI, the Android/iOS app and the API's mails speak English and German; the user's language choice is stored on the account and follows them across devices; a pseudo-locale exposes clipped and concatenated text; a hard-coded user-facing string, a missing German key, a broken ICU message or a stale generated catalogue cannot merge; and anyone can contribute a new language as plain files through a pull request.

**Architecture:** ONE catalogue per language, `ui/web/src/i18n/<tag>.json` (flat, snake_case keys, an ICU MessageFormat subset), is the wording table of both clients. The web reads it with `react-intl`'s `createIntl` behind a small `t()` module, English bundled, every other language one lazily loaded chunk. A Node generator (`ui/web/scripts/i18n/gen.mjs`) turns the same files into Compose Multiplatform `composeResources/values*/strings.xml`, the Android `locales_config.xml`, a Kotlin `SupportedLocales.kt` and the iOS `InfoPlist.strings`, all committed and checked for freshness like `api/openapi.json`. `users.locale` (nullable BCP 47 tag, `PATCH /me`) holds an explicit choice; the API renders a mail in `users.locale` → `Accept-Language` → `en`. Dates and numbers go through `Intl` (web) and the platform ICU/Foundation formatters (app). The checks ride on jobs CI already runs (`npm run lint`, the app's unit tests, `cargo nextest`) so no workflow file changes.

**Tech Stack:** Web — TypeScript 5.9 strict, React 19.2, Mantine 9.9, ESLint 10.17, Vitest 5, `react-intl` (newest release at least two weeks old, exact pin), `@formatjs/icu-messageformat-parser` (exact pin), `playwright-core` (already used by `npm run a11y`). App — Kotlin 2.5.0, Compose Multiplatform 1.13.0 resources (`stringResource`, `pluralStringResource`, `getString`), Ktor 3.6, `android.icu` (minSdk 28), `LocaleManager` (API 33+), Foundation formatters on iOS. API — Rust 2024, axum, utoipa, sqlx, PostgreSQL 18. Tooling — Node (the ui job's), bash.

**Spec:** `docs/superpowers/specs/2026-09-16-localisation-design.md`, amended by the Decided questions below (Task 2 writes a dated "Amended 2026-12-25" section into the spec pointing here: first full language German only, community languages by PR, RTL and the other languages are later plans).

## Coordinator rulings

---

## Global Constraints

Every task inherits these.

- **Languages in this plan:** `en` (source), `de` (first full language), `en-XA` (pseudo, generated, never shipped). The one machine-readable list is `ui/web/src/i18n/locales.json` (Decided question 1); every other list is generated from it or checked against it.
- **ONE wording table.** `ui/web/src/i18n/en.json` is the English of both clients. The web's `*copy.ts`/`*Copy.ts` modules and the app's `*Copy.kt` objects stay as the code-facing names but hold keys, never words. A key without a `web_`/`app_`/`ios_` prefix is used by BOTH clients. When the two clients word the same element differently today, the app lane keeps the app's wording under an `app_` key (no visible change) and lists the pair in its PR body; unifying wording is not this plan's job.
- **Extraction changes no English.** Every W/AP lane is behaviour-preserving in English: an existing test's expected English string is never edited (a test's diff may change imports and how the subject is reached, e.g. `AiCopy.EXHAUSTED` → `en(AiCopy.EXHAUSTED)`, never the quoted words). The reviewer checks `gh pr diff` of test files for that.
- **German grows with extraction.** `de.json` is `"complete": true` from Task 2: every PR that adds or changes an English message adds or changes the German one in the same PR (Claude translates, informal `du`, as `docs/store/*/de-DE` already does; glossary `docs/i18n/glossary.md`). Nothing shows half-German text before Task 14 flips its `ship` flag: the web negotiates only over `selectableTags()` (German only under the preview switch, Decided question 1), and the generator writes app resources (`values-de`, `de.lproj`) only for `ship` rows, so a German phone sees English until Task 14. Mails are the exception by design: S ships the complete German mail texts, so a German browser's reset request gets a German mail from S on.
- **Contract first.** PR **A** (Task 1) is the API contract and its small implementation: `users.locale`, `UserDto.locale`, `PATCH /me { display_name?, locale? }`, `FieldError.code/min/max`, the regenerated `api/openapi.json`, **both** generated clients (`mise run ui:client`, `mise run app:client`) and `ui/web/src/api/schema.d.ts`. No later task hand-edits a generated file. On a conflict in `api/openapi.json`, `api/.sqlx/`, a generated client or a file `gen.mjs` writes: take `main`'s and rerun the generator.
- **No workflow edits.** The gh token has no `workflow` scope, so the checks ride on jobs that already run: the catalogue check inside `npm run lint` (the `ui` job), the catalogue-against-XML key check inside the app's unit tests (the `app` job), the mail-template checks inside `cargo nextest` (the `api` job), the pseudo-locale clipping check inside `npm run a11y` (the `ui` job). A catalogue edit regenerates files under `app/`, so `ui` and `app` both run. Accepted gap: an app-only PR that stops using a key is caught by strict mode only on the next PR touching `ui/**`, and a hand-edited generated XML value (not key) only then; both are recorded as a follow-up for whoever next holds a `workflow`-scoped token (run `i18n:check` also on `app/**`). Every web lane also triggers the Mac job, through the generated `app/shared` files.
- **Generated, committed, checked:** `app/shared/src/commonMain/composeResources/values{,-en-rXA}/strings.xml` (plus `values-de` from Task 14), `app/shared/src/commonMain/kotlin/com/taldro/app/i18n/SupportedLocales.kt`, `app/androidApp/src/main/res/xml/locales_config.xml`, `app/iosApp/taldro/en.lproj/InfoPlist.strings` (plus `de.lproj` from Task 14), `ui/web/src/i18n/en-XA.json`. Only `npm run i18n:gen` writes them.
- **Nothing heavy on the workstation.** Every cargo, npm, gradle, generator and emulator run is on the build host: push, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`; read the `w0-build: <ref> = <sha>` line (it must be the pushed commit) and the `EXIT=` line. Never pipe a gate into `tail`/`head`/`grep`. A command longer than two lines is a committed script. Formatting: `w0-fmt <git-ref> <path>… | git apply`, committed as `style(<area>): format`. Generated files: run the generator on w0 and apply its diff.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Before every merge `gh pr diff <n> --name-only` lists only the paths that PR's tasks name (an extraction lane may touch `ui/web/src/i18n/{en,de,en-XA}.json` and every generated file). Merge gate: `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground, then `gh pr merge --merge <url>` (main's history is merge commits). No auto-merge.
- **Parallel lanes and the catalogues.** Keys are sorted and grouped by area (Decided question 3), so parallel lanes touch different regions of `en.json`/`de.json`. On a conflict: keep both sides' keys, run `npm run i18n:gen` on w0 (it re-sorts and regenerates), commit.
- **Additive migration** (CLAUDE.md, Deploy): a nullable column, the previous binary still inserts. Its number is the next free one when PR A opens (`0030` at the time of writing).
- **Mutations.** Every rule has a test that fails without it; each task names its mutation. Per PR the lane RUNS the **must-run** ones (bold), batched in ONE committed script `scripts/mut-i18n-<pr>.sh` (apply by exact anchor, run the named test, record red/green, revert; an anchor that no longer matches fails the batch) and ONE `w0-build` call, and lists the rest in the PR body as "not run".

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | **MA1** | A malformed tag is never stored | 1 | A | drop the `locale` shape check from `update_me` (the SQL `check` stays) | `me_locale::a_malformed_tag_is_422_with_code_invalid` |
  | **MA2** | `PATCH /me` without `locale` leaves it | 1 | A | `Patch::Absent => Some(None)` in `update_me`'s locale arm | `me_locale::a_name_change_keeps_the_locale` |
  | MA3 | `text()` reports its bound | 1 | A | `code: FieldCode::Invalid` in `Validator::text`'s too-long branch | `validate::tests::too_long_carries_code_and_max` |
  | **MI1** | A complete language missing a key cannot merge | 2 | I | `check.mjs`: skip `missingKeys` when `complete` | `test/i18n/check.test.ts`: `a complete catalogue missing a key fails` |
  | MI2 | A community language may be partial | 2 | I | `check.mjs`: treat every row as complete | `check.test.ts`: `a partial community catalogue passes and reports coverage` |
  | **MI3** | A stale generated file cannot merge | 2 | I | `gen.mjs --check` compares file names, not contents | `test/i18n/gen.test.ts`: `a changed value is stale` |
  | **MI4** | Placeholders match English | 2 | I | compare placeholder count, not names | `check.test.ts`: `a renamed placeholder fails` |
  | MI5 | Pseudo keeps ICU syntax | 2 | I | `pseudo.mjs` accents inside `{…}` too | `gen.test.ts`: `pseudo leaves arguments and plural keywords alone` |
  | **MS1** | A mail speaks the recipient's language | 3 | S | `send_link` uses only `out.fallback` | `mail_locale::the_account_language_beats_the_header` |
  | **MS2** | An anonymous request's header picks the language | 3 | S | `parse_accept_language` returns an empty list | `mail_locale::a_reset_for_an_account_without_locale_follows_the_header` |
  | **MS3** | A display name never becomes a second link (in German too) | 3 | S | substitute `{{display_name}}` before `{{link}}` in `render` | `mail::template::tests::a_name_containing_the_link_placeholder_stays_text_in_german` |
  | **MW1** | Negotiation | 4 | IW | drop the primary-subtag fallback | `negotiate.test.ts` vector `de-AT` |
  | **MW2** | The account's language wins on a fresh browser | 5 | IW | skip `adoptAccountLocale` in `useMe`'s success path | `LanguageSetting.test.tsx`: `a fresh browser takes the account's language` |
  | **MW3** | A JSX literal fails lint | 5 | IW | turn the literal rule `off` in `eslint.config.js` | `test/i18n/guard.test.ts`: `the guard flags a literal` |
  | **MW4** | Tests fail on a key that does not exist | 4 | IW | `testing.ts` falls back to the key instead of throwing | `i18n.test.ts`: `an unknown key throws in tests` |
  | MW5 | Dates follow the language | 4 | IW | `formatDate` ignores `formatLocale()` | `format.test.ts`: `a date in German` |
  | **MAp1** | A composable literal fails the build | 6 | IA | the guard skips files under `ui/screens` | `NoLiteralStringsTest.flags_a_text_literal` |
  | **MAp2** | Every request names the app language | 6 | IA | remove the `Accept-Language` header from `defaultRequest` | `TaldroClientTest.sends_accept_language` |
  | **MAp3** | The generated XML is en.json | 6 | IA | delete the last `<string>` element from the committed `values/strings.xml` | `GeneratedCatalogueTest.every_english_key_is_in_values` |
  | **MAp4** | The choice survives a restart and syncs | 7 | IA | `LocalePreference.set` does not persist | `LocaleSettingTest.choice_is_persisted_and_patched` |
  | MAp5 | Dates follow the locale | 6 | IA | ignore `localeTag` in `PlatformFormat.date` | `FormatsTest.date_in_german` |
  | **MX1** | Converted files stay converted | 8–13 | W1–W3, AP1–AP3 | re-add one English literal in a converted file of that lane | the web guard (`npm run lint`) / `NoLiteralStringsTest` |
  | **MX2** | An error code is shown from the catalogue, never as server English | 8, 11 | W1, AP1 | map `email_taken` to `err.message` | `errors.test.ts`: `email_taken in German` / `ErrorMessagesTest.email_taken_is_a_key` |
  | **MX3** | Shared keys are used by both clients | 14 | X | strict mode accepts an unprefixed key used by one client | `check.test.ts`: `a shared key used by one client fails in strict mode` |
  | **MX4** | German ships | 14 | X | `"ship": false` on the `de` row | `LanguageSetting.test.tsx`: `a release build offers Deutsch` |
  | MX5 | Pseudo clipping is checked | 14 | X | `a11y.mjs` skips the `en-XA` pass | `a11y` fixture test `test/i18n/a11y-lang.test.ts` |

  Why the must-runs are decisive: **MA1** — the SQL check also rejects the tag, but as a 500 `internal`; only the handler's check yields `422 validation_failed` with `field=locale, code=invalid`, which the test asserts. **MA2** — the test sets `de`, PATCHes `{display_name}` alone, and reads `locale == "de"` from a fresh `GET /me`, not the PATCH response. **MI1** — the fixture's `de` row is `complete: true` and its file lacks one key; nothing else in `check.mjs` reports a missing key. **MI3** — the fixture changes one value in `en.json` without regenerating; file names are unchanged, so only a content compare catches it. **MI4** — English `{count}` vs German `{anzahl}`: same count, different name. **MS1** — the account is `de`, the request `Accept-Language: en`; the test reads the German subject from Mailpit, which only the account path yields. **MS2** — the account's locale is null, the request `de-AT, en;q=0.5`; with no parsed header the fallback is English. **MS3** — the German template has the same three placeholders; the name `{{link}}` must arrive literally, which only last-substitution gives. **MW1** — `de-AT` has no exact match; only the primary-subtag rule yields `de`. **MW2** — empty storage, `navigator.languages = ['en-US']`, `/me` answers `locale: "de"`, the test asserts the German Settings title on screen; nothing but the adopt path produces German. **MW3** — the test runs ESLint's API on a fixture `.tsx` with `<Button>Save</Button>`; no other rule reports a JSX text node. **MW4** — the test calls `t('no_such_key')` through `testing.ts`; this throw is what kills Stryker's string mutants on keys (Decided question 10). **MAp1** — the fixture is a copied screen file under `ui/screens` with `Text("Save")`. **MAp2** — asserts on the request a `MockEngine` received, not on the client config. **MAp3** — compares key sets parsed from both files; the XML being otherwise valid keeps every other test green. **MAp4** — reads the stored tag through a new `LocalePreference` instance and the `PATCH /me` body from a `MockEngine`. **MX1** — the guard is the only check on literals. **MX2** — the test's server message is English and the expected text German; English cannot satisfy it. **MX3** — the fixture key is used by the web only. **MX4** — the test stubs `previewEnabled()` to false, so only `ship: true` puts Deutsch in the list.

  **Must-run per PR:** A — MA1, MA2. I — MI1, MI3, MI4. S — MS1, MS2, MS3. IW — MW1, MW2, MW3, MW4. IA — MAp1, MAp2, MAp3, MAp4. W1–W3, AP1–AP3 — MX1 each; W1, AP1 also MX2. X — MX3, MX4. G — none.
- **The emulator** runs once per app PR, at its end, for the flows the PR can affect: IA the settings flow plus one flow with the emulator in `en-XA` (Android developer pseudolocales; proves resources resolve at runtime); AP1–AP3 the Maestro flows of their screens in English (the words did not change) and one screen of the lane in `en-XA`; X the store capture (`docs/store/capture/lang.sh`) in `en-XA` and `de`; G the full Android suite in German once. Never per task.
- **Verify in Chrome.** Every web lane loads its converted screens in Chrome in German (preview switch, Decided question 1) and in `en-XA` before its PR is done and attaches two screenshots to the PR.
- **Builders dispatch no subagents.** The coordinator sequences.

---

## PRs, lanes and the order they merge

| PR | Branch | Tasks | Needs merged first | Runs in parallel with |
|---|---|---|---|---|
| A | `feat/i18n-contract` | 1 | — | I |
| I | `feat/i18n-tooling` | 2 | — | A |
| S | `feat/i18n-mail` | 3 | A | IW, IA, extraction lanes |
| IW | `feat/i18n-web-runtime` | 4–5 | A, I | S, IA |
| IA | `feat/i18n-app-runtime` | 6–7 | A, I | S, IW |
| W1 / W2 / W3 | `feat/i18n-web-{shell,items,inventories}` | 8 / 9 / 10 | IW | each other, AP lanes of other areas |
| AP1 / AP2 / AP3 | `feat/i18n-app-{shell,items,inventories}` | 11 / 12 / 13 | IA and its twin W1 / W2 / W3 | each other |
| X | `feat/i18n-strict-pseudo-de` | 14 | W1–W3, AP1–AP3, S | — |
| G | `docs/i18n-gate` | 15 | all | — |

Graph: `{A ∥ I} → {S ∥ IW ∥ IA} → {W1 ∥ W2 ∥ W3} → APn after Wn → X → G`. **Task count: 15.** APn waits for Wn because the web lane decides the shared (unprefixed) keys of an area and the app lane reuses them.

---

## File structure

**Created:** `ui/web/src/i18n/{locales.json,en.json,de.json,en-XA.json(gen),index.ts,negotiate.ts,I18nProvider.tsx,LanguageSetting.tsx,testing.ts}`; `ui/web/scripts/i18n/{icu.mjs,gen.mjs,check.mjs,pseudo.mjs}`; `ui/web/test/i18n/{gen,check,guard,a11y-lang}.test.ts` + `fixtures/`; `ui/web/i18n-pending.txt` (deleted in 14); `scripts/i18n-check.sh`; `docs/i18n/{TRANSLATING.md,glossary.md,negotiation-cases.json}`; `api/migrations/0030_user_locale.sql`, `api/src/i18n.rs`, `api/src/mail/plural.rs`, `api/src/mail/templates/{en,de}/{verify.txt,reset.txt,email_change.txt,strings.json}` (the three English files move into `en/`), `api/tests/{me_locale,mail_locale}.rs`; `app/shared/src/commonMain/kotlin/com/taldro/app/i18n/{UiText,Formats,LocaleTag,PlatformFormat,SupportedLocales(gen)}.kt` + `androidMain`/`iosMain` actuals, `app/shared/src/commonMain/kotlin/com/taldro/app/platform/LocalePreference.kt` + actuals, `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorMessages.kt`, `app/shared/src/androidUnitTest/kotlin/com/taldro/app/i18n/{En,GeneratedCatalogueTest,NegotiationTest,FormatsTest,NoLiteralStringsTest,LocaleSettingTest}.kt`, `app/shared/i18n-pending.txt` (deleted in 14), generated `composeResources/values{,-de,-en-rXA}/strings.xml`, `app/androidApp/src/main/res/xml/locales_config.xml`, `app/iosApp/taldro/{en,de}.lproj/InfoPlist.strings`.

**Changed:** `api/src/{error.rs,validate.rs,lib.rs,openapi.rs,auth/dto.rs,auth/handlers.rs,auth/reset.rs,auth/verify.rs,auth/email_change.rs,mail/mod.rs,mail/template.rs}`, `api/.sqlx/`, `api/openapi.json`, both generated clients, `ui/server` proxy test; `ui/web/{package.json,package-lock.json,eslint.config.js,index.html,src/main.tsx,src/lib/format.ts,src/api/errors.ts,test/setup.ts,scripts/a11y.mjs,stryker.config.js}` and every page/copy module of the extraction lanes; `app/shared/build.gradle.kts`, `app/androidApp/{build.gradle.kts,src/main/AndroidManifest.xml,src/main/kotlin/com/taldro/app/android/MainActivity.kt}`, `app/iosApp/{project.yml,taldro/Info.plist}`, `app/shared/src/commonMain/kotlin/com/taldro/app/{net/TaldroClient.kt,ui/text/Dates.kt,di/AppGraph.kt}` and every screen/copy object of the app lanes; `CONTRIBUTING.md`, `CLAUDE.md` (one bullet), `docs/superpowers/specs/2026-09-16-localisation-design.md`.

---

## Conventions for every task

- Failing test first, then the implementation, then the passing run, then the named mutation, then the commit with explicit paths.
- Gates (each one `w0-build` call): API `mise run api:lint && cargo sqlx prepare --check -- --all-targets && mise run api:openapi:check && cargo nextest run`. Web `cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build && npm run a11y` (`lint` includes `i18n:check` from Task 2). App `mise run app:check && mise run app:client:check`.
- Unit runs: API `cd api && cargo nextest run --test <name>`; web `cd ui/web && npm ci && npm run test -- <path>`; app `cd app && ./gradlew :shared:testDebugUnitTest --tests '<class>'`.
- Web tests use English through `ui/web/src/i18n/testing.ts` (installed by `test/setup.ts`); a test asserting German imports `de.json` explicitly through `renderIn('de', …)`. App tests resolve `UiText` with the test helper `en()`/`de()` (Task 6) against the generated XML.

---

## Decided questions

### 1. The locale table (exact; `ui/web/src/i18n/locales.json`)

```json
[
  {"tag":"en","name":"English","english":"English","complete":true,"ship":true,"android":"values","ios":"en"},
  {"tag":"de","name":"Deutsch","english":"German","complete":true,"ship":false,"android":"values-de","ios":"de"},
  {"tag":"en-XA","name":"[Ēñğļîšħ]","english":"Pseudo (long)","pseudo":true,"complete":true,"ship":false,"android":"values-en-rXA","ios":null}
]
```
- `complete: true` — `check.mjs` fails on any missing or extra key (MI1). `complete: false` — a community language in progress: missing keys fall back to English at runtime on both clients and `check.mjs` prints `de 100% · xx 63% (412/655)` but passes; extra keys, broken ICU or mismatched placeholders still fail (MI2).
- `ship: true` — listed in the language picker of release builds and in `locales_config.xml`. `ship: false` — listed only when `previewEnabled()` is true: web `import.meta.env.DEV || localStorage['taldro.i18n.preview'] === '1'`; app debuggable builds (Android `ApplicationInfo.FLAG_DEBUGGABLE`, iOS `Platform.isDebugBinary`). The preview switch is how German is checked on staging in Chrome before Task 14.
- A row whose `<tag>.json` does not exist is skipped by every generator and the picker; a `<tag>.json` without a row fails `check.mjs`. `en-XA` is generated, never hand-edited, never `ship`.

### 2. Negotiation (one algorithm, three implementations)
`negotiate(candidates: string[], available: string[]): string | null`. Candidates in order (browser `navigator.languages`; the parsed `Accept-Language` sorted by q descending, stable, `q=0` dropped; the app uses it only for the API header — Android/iOS resolve resources themselves). For each candidate: compare case-insensitively; exact tag match; else primary-subtag match (`de-AT` → `de`); else next candidate. No match → `null` (callers use `en`). Pseudo tags are matched only exactly. Vectors in `docs/i18n/negotiation-cases.json`, each with its own `available` list, run by the web (`negotiate.test.ts`), the app (`NegotiationTest`) and the API (`i18n::tests`):
`[{"available":["en","de"],"in":["de-AT","en"],"out":"de"},{"available":["en","de"],"in":["EN-gb"],"out":"en"},{"available":["en","de"],"in":["fr-CA","de"],"out":"de"},{"available":["en","de"],"in":["nb-NO","sv"],"out":null},{"available":["en","de"],"in":[],"out":null},{"available":["en","de","en-XA"],"in":["en-XA"],"out":"en-XA"},{"available":["en","de"],"in":["en-XA"],"out":"en"}]`

### 3. Catalogue format and keys
- One flat JSON object per language, keys sorted (the generator rewrites order), two-space indent, UTF-8, final newline. Keys match `^_?[a-z][a-z0-9_]*$`; `_`-keys are metadata (`_machine_translated: boolean`, `_reviewed_by: string`) and excluded from every comparison.
- Key = `[prefix_]<area>_<what>`. Prefix `web_` = web only, `app_` = app only, `ios_` = `InfoPlist.strings` only, none = both clients. Areas: `common`, `nav`, `error`, `field`, `time`, `settings`, `auth`, `account`, `token`, `ai`, `ask`, `item`, `place`, `dup`, `lookup`, `scan`, `nfc`, `label`, `print`, `receipt`, `import`, `trash`, `inventory`, `member`, `invite`, `demo`, `legal`. Task 2 seeds `common_*` (save, cancel, delete, close, back, retry, loading, error_generic) and `settings_language*`; later lanes extend, never rename them.
- **ICU subset** (anything else fails `gen.mjs`): literal text; `{name}` arguments (`[a-z][a-zA-Z0-9]*`); `{count, number}`; and a plural that is the WHOLE message, `{count, plural, one {…} other {…}}` with `#` and other `{args}` inside, categories from `zero one two few many other`, no `=N`, no `offset`, no nested plural, no `select`, no rich-text tags. A sentence needing a count in the middle is written as a whole-message plural. An ASCII `'` next to `{`/`}` is refused (ICU quoting); translations write `’` (U+2019).
- **Plural categories** a language must provide = `new Intl.PluralRules(tag).resolvedOptions().pluralCategories` (Node's full ICU; no hand table, so a contributed language needs no code). A category the language lacks is refused.
- Placeholders of every message equal English's by name; plural-ness equals English's.

### 4. What `gen.mjs` writes (`npm run i18n:gen`; `--check` exits 1 listing stale paths and the command to fix them)
- For `en`, `en-XA` and each `ship` row with a file (a non-ship language reaches the app only when it ships, so a device in that language never sees half a translation): `app/shared/src/commonMain/composeResources/<android>/strings.xml` (header `<!-- generated by ui/web/scripts/i18n/gen.mjs from ui/web/src/i18n/<tag>.json; do not edit -->`). `values/` is English in full; other languages carry only their own keys (Compose resources fall back to `values/`). Non-plural → `<string name="key">`; arguments numbered in English's order of first appearance → `%1$s` (a `{x, number}` or a plural count → `%N$d`); whole-message plural → `<plurals name="key">` with one `<item quantity="…">` per category, `#` → the count's `%N$d`. Escaping: `&`→`&amp;`, `<`→`&lt;`, `>`→`&gt;`, `\`→`\\`, `"`→`\"`, ASCII `'`→`\'`, newline → `\n`, leading/trailing spaces kept.
- `en-XA.json`: every literal run accented by the fixed map `a→á e→é i→í o→ó u→ú A→Á c→ç n→ñ s→š y→ý`, padded with `·` to ceil(140 %) of its length, wrapped in `[` `]`; arguments, `#` and plural syntax untouched (MI5).
- `app/androidApp/src/main/res/xml/locales_config.xml` (the `ship` rows), `SupportedLocales.kt` (`data class SupportedLocale(val tag: String, val name: String, val ship: Boolean)`, `val SUPPORTED_LOCALES: List<SupportedLocale>`, table order, pseudo rows included with `ship = false`), and, for `ship` rows, `app/iosApp/taldro/<ios>.lproj/InfoPlist.strings` from the `ios_*` keys via a constant map in `gen.mjs` naming each `NS…UsageDescription` that `app/iosApp/taldro/Info.plist` holds today (the lane reads Info.plist and lists them; one `ios_*` key each).

### 5. What `check.mjs` enforces (`npm run i18n:check`; `scripts/i18n-check.sh` runs `cd ui/web && npm ci && npm run i18n:check` for humans)
Always: key shape; complete rows have exactly English's keys, community rows a subset; ICU subset, placeholders and plural categories per question 3; `gen.mjs --check`; every `<tag>.json` has a row. (Mail templates are checked by the API's own tests, Task 3, so an api-only PR cannot skip them.) **Strict mode** (on when `ui/web/i18n-pending.txt` and `app/shared/i18n-pending.txt` are both absent, i.e. from Task 14): every key is used (web: the key as a quoted string in `ui/web/src/**/*.{ts,tsx}` outside tests; app: `Res.string.<key>` / `Res.plurals.<key>` in `app/shared/src/*Main`; `ios_*` by the generator); an unprefixed key is used by both clients; a `web_` key is not used by the app and vice versa. Dynamic keys (`` `error_${code}` ``) are forbidden: mapping tables list literal keys.

### 6. The web runtime (exact interface; `ui/web/src/i18n/index.ts`)

**Library: `react-intl` (FormatJS).** It speaks ICU MessageFormat natively, the same syntax the app generator and hosted translation tools read, with plurals from `Intl.PluralRules` and no plugin; `createIntl` works outside React, which the copy modules and `errors.ts` need; it formats through the browser's `Intl` (no locale data shipped). Rejected: i18next (its own plural/interpolation syntax; ICU only through a plugin, two dialects in one catalogue), Lingui (a compile-time macro and Babel/SWC plugin in a Vite 8 build, for messages the app generator must also read), Paraglide (a compiler whose output the Kotlin side cannot share). Catalogues are loaded with Vite's `import.meta.glob`, so no loader library.

```ts
import { createIntl, createIntlCache, type IntlShape } from 'react-intl'
import en from './en.json'
import locales from './locales.json'

export type MessageId = Exclude<keyof typeof en, `_${string}`>
/** A key held by a copy module. An object, not a string, so a constant used as text is a type error. */
export interface Msg { readonly id: MessageId }
export const msg = (id: MessageId): Msg => Object.freeze({ id })
export type Values = Readonly<Record<string, string | number>>
export type Tag = (typeof locales)[number]['tag']

/** The current language's message; English where the catalogue lacks the key (production). */
export function t(m: Msg | MessageId, values?: Values): string
export function currentTag(): Tag
/** The locale Intl formats with: the browser's own tag when its language is the UI language (de-AT keeps
 *  Austrian dates), else the UI tag; `en-XA` formats as `en`. */
export function formatLocale(): string
/** Loads `<tag>.json` via `import.meta.glob('./*.json')` (one chunk per language, English bundled), swaps the
 *  instance, sets `<html lang>`, notifies subscribers. */
export function setLanguage(tag: Tag): Promise<void>
export function useLanguage(): Tag // useSyncExternalStore over the module state
/** The tags the picker offers: `ship` rows, plus the others when previewEnabled(). */
export function selectableTags(): Tag[]
export function previewEnabled(): boolean
/** `localStorage['taldro.lang']`, read/write in try/catch; null = automatic. */
export function storedChoice(): Tag | null
export function storeChoice(tag: Tag | null): void
/** When `me.locale` negotiates to a selectable tag different from currentTag(): storeChoice + setLanguage. */
export function adoptAccountLocale(meLocale: string | null): Promise<void>
```
- `I18nProvider` (inside `QueryClientProvider`) renders children with `key={useLanguage()}` so a switch re-renders the tree (the query cache survives) and wraps react-intl's `IntlProvider`. Boot in `main.tsx`: `storedChoice() ?? negotiate(navigator.languages, selectableTags()) ?? 'en'`, awaited before the first render.
- Choosing in Settings: `storeChoice(tag)`, `setLanguage(tag)`, `PATCH /me {locale: tag}`; "Automatic" → `storeChoice(null)`, negotiate, `PATCH {locale: null}`. A failed PATCH keeps the local choice and shows the existing error banner. Copy modules export `Msg` constants and functions returning strings through `t()` at call time — never a string computed at module load (it would freeze the boot language).
- `testing.ts`: `t` bound to `en.json`, **throwing** `Error('unknown i18n key: <id>')` on a missing key (MW4); `renderIn(tag, ui)` for German assertions.
- The guard (Task 5): `eslint-plugin-formatjs`'s `no-literal-string-in-jsx` as `error` (props `label|title|placeholder|description|aria-label|alt|confirmLabel|cancelLabel|message|tooltip` included), pinned to the newest release whose ESLint peer range admits ESLint 10; if none does, a local rule `ui/web/eslint-rules/no-literal-text.js` (JSX text nodes and those props, string or template literal containing a letter) — either way `guard.test.ts` proves it on a fixture. Plus `no-restricted-syntax` on string literals with a letter-space-letter run in `src/**/*copy.ts`/`*Copy.ts`. Files listed in `ui/web/i18n-pending.txt` are excluded from these two rules only, through the config's `ignores`.

### 7. The app runtime (exact interface)

```kotlin
// app/shared/src/commonMain/kotlin/com/taldro/app/i18n/UiText.kt
/** What a view model hands a screen instead of an English String. */
sealed interface UiText {
    data class Str(val res: StringResource, val args: List<Any> = emptyList()) : UiText
    data class Plural(val res: PluralStringResource, val count: Int, val args: List<Any> = emptyList()) : UiText
    /** Text that is not ours: user data, a server message we have no key for. */
    data class Raw(val text: String) : UiText
}
@Composable fun UiText.resolve(): String
suspend fun UiText.load(): String // getString / getPluralString: notifications, share sheets, speech

// LocaleTag.kt — the resolved UI locale (Android: LocalConfiguration.locales[0]; iOS: NSLocale.preferredLanguages[0])
@Composable expect fun currentLocaleTag(): String
expect fun currentLocaleTagNow(): String // non-composable, read per request by the HTTP client

// platform/LocalePreference.kt — shaped like ThemePreference (an interface plus an expect factory)
interface LocalePreference {
    /** The explicit choice, or null for "Automatic". */
    fun get(): String?
    /** Persists and applies. Android 33+: LocaleManager.applicationLocales; 28–32: the stored tag, applied in
     *  MainActivity.attachBaseContext, then recreate(). iOS: AppleLanguages, effective on next launch. */
    fun set(tag: String?)
}
expect fun localePreference(): LocalePreference
expect fun i18nPreviewEnabled(): Boolean

// Formats.kt — pure over a tag, so tests pin output without a device
object Formats {
    fun date(instant: Instant, localeTag: String, now: Instant, zone: TimeZone): String     // skeleton dMMM / dMMMy
    fun relative(instant: Instant, localeTag: String, now: Instant, zone: TimeZone): String // today's Dates.kt thresholds
    fun count(n: Long, localeTag: String): String
}
```
- The generated strings live in the existing `Res` (`packageOfResClass = "com.taldro.app.brand.resources"`), so code imports `com.taldro.app.brand.resources.Res` and `…resources.<key>`; the usage scan of question 5 matches that.
- `PlatformFormat` actuals: Android `android.icu.text.DateTimePatternGenerator` + `SimpleDateFormat`, `RelativeDateTimeFormatter`, `NumberFormat`; iOS `NSDateFormatter.dateFormatFromTemplate`, `NSRelativeDateTimeFormatter`, `NSNumberFormatter`.
- `TaldroClient`'s `defaultRequest` sets `Accept-Language` from a provider read per request (`currentLocaleTagNow()`, `en-XA` sent as `en`), so a switch applies without a new client.
- After `/me` on boot, a non-null `me.locale` different from `localePreference().get()` and selectable is adopted (`set`) — the web's rule. The Settings row lists "Automatic" plus the selectable `SUPPORTED_LOCALES` names (endonyms); choosing calls `set` and `PATCH /me {locale}`; iOS shows `app_settings_language_restart` under the row after a change.
- `app/shared/src/androidUnitTest/kotlin/com/taldro/app/i18n/En.kt` (test-only, JVM: `commonTest` also compiles for iOS and cannot read repo files): reads `ui/web/src/i18n/{en,de}.json` from disk and resolves a `UiText` by its resource key (the ICU subset: `{args}`, whole-message plural by `one` iff n == 1 else `other`, enough for en/de) — `fun en(t: UiText): String`, `fun de(t: UiText): String`. Copy and mapping tests assert through it, with no Robolectric; `GeneratedCatalogueTest` separately proves the XML equals `en.json`. A copy or mapping test converted to `en()` moves from `commonTest` to `androidUnitTest` (git mv, same package). Proof that Compose actually resolves at runtime is the emulator flow in `en-XA` (Compose resources under Robolectric are not relied on).

### 8. Contributing a language (open-source workflow; no paid service)
- The repo is the only source of translations: plain flat JSON plus the mail templates, changed by pull request. `docs/i18n/TRANSLATING.md` (Task 2) is the guide: copy `en.json` to `<tag>.json` (or start with a few keys), add a `locales.json` row with `"complete": false, "ship": false`, translate, run `npm run i18n:gen` (or let CI print the command), open a PR titled `feat(i18n): <language> translation`; mails optional (`api/src/mail/templates/<tag>/`, plus one match arm in `api/src/mail/plural.rs` and one entry in `template.rs` that a maintainer adds in the same PR). A language becomes `complete` when coverage is 100 % and a second speaker reviewed it (`_reviewed_by`), and `ship` in a follow-up PR after a Chrome and emulator pass in that language.
- `CONTRIBUTING.md` gets a short "Translating taldro" section linking the guide. The flat-JSON-with-ICU format is one that hosted translation platforms can import, so attaching one later is a configuration choice, not a format change; this plan attaches none.
- `CLAUDE.md` gets one bullet under "How lanes work": "English copy lives in `ui/web/src/i18n/en.json`; a PR that adds or changes an English message changes every `complete` catalogue in the same PR; `npm run i18n:gen` after any catalogue change."

### 9. The API (exact)
Migration `api/migrations/0030_user_locale.sql`:
```sql
-- Per-account language (docs/superpowers/plans/2026-12-25-localisation.md). Additive: a nullable column;
-- null means "follow the device or browser". Any well-formed tag is stored, so a contributed language never
-- needs a migration; the API only renders the languages it has mail templates for.
alter table users add column locale text
  constraint users_locale_shape check (
    locale is null or (char_length(locale) <= 35
      and locale ~ '^[a-z]{2,3}(-[A-Z][a-z]{3})?(-([A-Z]{2}|[0-9]{3}))?$'));
```
`UserDto` gains `locale: Option<String>` with `#[schema(required = true)]` — the key on every `UserDto`, value null when unset, the `email_verified_at` convention; every query building a `UserDto` selects `u.locale` (`update_me`, login/register/`me`, the demo session). `UpdateMeRequest`:
```rust
#[derive(Debug, Default, Deserialize, utoipa::ToSchema)]
pub struct UpdateMeRequest {
    /// Trimmed; no control characters. Absent leaves the name alone.
    #[serde(default)]
    #[schema(min_length = 1, max_length = 100)]
    pub display_name: Option<String>,
    /// BCP 47 tag for the account's language (mails now; the clients adopt it); null = follow the device.
    /// Absent leaves it alone.
    #[serde(default)]
    #[schema(value_type = Option<String>, max_length = 35, example = "de")]
    pub locale: crate::items::model::Patch<String>,
}
```
An empty object is a 200 no-op. A tag failing the regex → `422`, field `locale`, code `invalid`. `FieldError` gains `code: FieldCode` (`required | too_short | too_long | out_of_range | control_characters | invalid`, snake_case) and `min`/`max: Option<i64>` (`skip_serializing_if = "Option::is_none"`); `Validator::text` → `required` (empty with `min ≥ 1`) / `too_short` (`min`) / `too_long` (`max`); `long_text` → `too_long`; `range_i32` → `out_of_range` (both bounds); `no_nul`/`no_control` → `control_characters`; `fail` and every direct construction → `invalid`. `message` stays English (logs, API users); clients render from `code`.

`api/src/i18n.rs`: `pub const MAIL_LOCALES: [&str; 2] = ["en", "de"]`, `pub fn negotiate(candidates: &[&str], available: &[&str]) -> Option<&'static str>`, `pub fn parse_accept_language(h: &str) -> Vec<&str>`, and the extractor `RequestLocale(pub Option<String>)` (the negotiated header tag or `None`). Mail: `Outgoing` gains `pub fallback: Option<String>` (the caller's `RequestLocale`); `send_link` reads the recipient's `users.locale`, and the mail's language is `negotiate([users.locale, fallback], MAIL_LOCALES)`, else `en`. Texts: `api/src/mail/templates/<tag>/{verify,reset,email_change}.txt` and `strings.json` `{"subject_verify","subject_reset","subject_email_change","ttl_second","ttl_minute","ttl_hour","ttl_day"}`, each `ttl_*` an object category → text with `{n}`. `SUBJECT_PREFIX` stays `[taldro] `. English output stays byte-identical (existing `template::tests` unchanged). `plural.rs`: `pub fn category(tag: &str, n: u64) -> Category` with `Category { One, Other, … }` — `en`, `de`: `One` iff `n == 1`; an unknown tag → `Other`; a missing category in `strings.json` falls back to `other`. The UI proxy forwards `Accept-Language` already (its strip list does not name it); Task 3 adds the proving test.

Not in this plan (recorded, not dropped): the AI photo draft's language (it stays English; a follow-up plan adds `RequestLocale` to the draft prompt), right-to-left layout and the pseudo `ar-XB`, the other major languages (community PRs or a later batch plan), localised store listings beyond the existing `de-DE`, the marketing site, the demo inventory per language. **There is no invitation mail** (`api/src/inventories/invites.rs` sends none; invites are links), so the API's mails are the three link mails.

### 10. How existing tests and mutation tooling adapt
- **Web copy tests** (`src/ai/copy.test.ts`, `src/auth/copy.test.ts`, `src/demo/demoCopy.test.ts`, …) keep their English expectations; they now reach the words through `t()` bound to `en.json`, so they pin the English catalogue. Component tests asserting visible English stay untouched.
- **Stryker** (nightly, `--mutate <one file>`): a copy module now holds keys; a `StringLiteral` mutant on a key makes `t()` throw in tests (MW4), so every key a test renders is killed. Wording lives in JSON, which Stryker does not mutate; wording is pinned by the copy tests and by `check.mjs`. `stryker.config.js` gains `'!src/i18n/*.json'` for clarity and a comment saying this.
- **App mapping tests** (`AiCopyMappingTest`, `DuplicateCopyMappingTest`, `InviteCopyMappingTest`, `PlaceCopyMappingTest`, `PrintCopyMappingTest`, `ReceiptCopyMappingTest`, `TrashCopyMappingTest`) and copy tests (`AiCopyTest`, `AuthCopyTest`, `ImportCopyTest`, `NumberCopyTest`, `SheetCopyTest`, `VoiceCopyTest`) keep every assertion; the subject becomes `en(…)`. The drift they guarded against is now structural (one key, strict mode, MX3); their header comment says so. Each AP lane converts the tests of its area.
- **`scripts/mut-*.sh`** are per-PR records, run by no workflow; they are not updated. New must-run batches anchor on the converted code.
- **cargo-mutants** nightly covers `i18n.rs`, `plural.rs` and the mail changes like any Rust.

---

## Task 1: A — `users.locale`, `PATCH /me`, field codes, the contract

**Files:** create `api/migrations/0030_user_locale.sql`, `api/tests/me_locale.rs`, `scripts/mut-i18n-a.sh`; modify `api/src/{error.rs,validate.rs,auth/dto.rs,auth/handlers.rs}`, the demo session query that builds a `UserDto`, `api/.sqlx/`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, the web and app call sites of `PATCH /me` that the now-optional `display_name` changes (`ui/web/src/routes/account/useAccount.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt`; they pass it as before).

**Interfaces:** Decided question 9 (migration, `UserDto.locale`, `UpdateMeRequest`, `FieldError`, `FieldCode`, the `Validator` mapping).

**Behaviour:** `update_me` validates `display_name` only when present and `locale` only when `Patch::Value`; one `update … set display_name = coalesce($2, display_name), locale = case when $3 then $4 else locale end` (or equivalent) so absent fields are untouched; returns the full `UserDto`.

**Tests:** `me_locale.rs`: `a_new_account_has_no_locale` (register → `"locale": null`, key present); `set_and_clear` (PATCH `{locale:"de"}` → `"de"`; `{locale:null}` → `null`); **`a_name_change_keeps_the_locale`** (MA2); **`a_malformed_tag_is_422_with_code_invalid`** (MA1; `"DE"`, `"german"`, a 36-char tag, `"de-"` each → 422, `field=locale`, `code=invalid`); `regional_and_script_tags_are_accepted` (`"de-AT"`, `"zh-Hans"`, `"es-419"`); `an_empty_patch_is_a_no_op`; `the_display_name_rules_still_hold` (`""` → `code=required`; 101 chars → `code=too_long`, `max=100`). `validate::tests::too_long_carries_code_and_max` (MA3) and one test per other code.

**Steps:** migration and handler; `cargo sqlx prepare`, `mise run api:openapi`, `mise run ui:client`, `mise run app:client` on w0, apply the diffs; MA1, MA2 in one call (red); API, web and app gates; `gh pr diff --name-only` = the paths above. Merge.

**Commit:** `feat(api): users.locale, PATCH /me locale, field error codes` — the paths above.

---

## Task 2: I — catalogues, generator, checks, contribution guide

**Files:** create `ui/web/src/i18n/{locales.json,en.json,de.json,en-XA.json}`, `ui/web/scripts/i18n/{icu.mjs,gen.mjs,check.mjs,pseudo.mjs}`, `ui/web/test/i18n/{gen,check}.test.ts`, `ui/web/test/i18n/fixtures/**`, `scripts/i18n-check.sh`, `docs/i18n/{TRANSLATING.md,glossary.md,negotiation-cases.json}`, `scripts/mut-i18n-i.sh`, the generated files of question 4 (strings.xml for `values` and `values-en-rXA`; `SupportedLocales.kt`; `locales_config.xml`; `en.lproj/InfoPlist.strings`); modify `ui/web/package.json` (scripts `i18n:gen`, `i18n:check`; `lint` becomes `eslint . && prettier --check . && npm run i18n:check`; devDependency `@formatjs/icu-messageformat-parser` exact), `ui/web/package-lock.json`, `CONTRIBUTING.md`, `CLAUDE.md`, `docs/superpowers/specs/2026-09-16-localisation-design.md`.

**Interfaces:**
```js
// icu.mjs
export function parseMessage(text, tag) // → { args: string[] (first-appearance order), plural: null | { arg, categories: string[] } } or throws IcuError(reason)
// gen.mjs
export async function generate({ root, check }) // → { written: string[], stale: string[] }; CLI: node gen.mjs [--check]
// check.mjs
export async function check({ root, strict }) // → { errors: string[], coverage: Record<tag, {have, total}> }; CLI exits 1 on errors
// pseudo.mjs
export function pseudo(message) // → the en-XA text of one ICU message
```
Question 4 and 5 rules exactly. `strict` defaults to "both pending files absent". The generated files are not wired into the app build or the web yet (IW and IA do that); they exist so `--check` has something to hold fresh, and CMP's resource generator simply gains `Res.string.*` accessors.

**Content:** `en.json` and `de.json` seeded with the `common_*` and `settings_language*` keys (`settings_language` "Language"/"Sprache", `settings_language_automatic` "Automatic"/"Automatisch", `settings_language_preview_note` and `app_settings_language_restart` with their German), `de.json` with `"_machine_translated": true` (Task 14 sets false). `TRANSLATING.md` per question 8, including the ICU subset, the key format and a worked plural. `glossary.md`: an English section (term, meaning, never-translate list: `taldro` lowercase, `NFC`, `QR`, `AI`, item numbers `#42`, tag codes) and a `## de` section (term → Übersetzung → Grund; at least item→Gegenstand, inventory→Inventar, place→Ort, box→Kiste, label→Etikett, tag→Tag (NFC/QR) vs Schlagwort (keyword), trash→Papierkorb, member→Mitglied, invite→Einladung, receipt→Beleg, draft→Entwurf).

**Tests:** `check.test.ts` (each runs `check()` on a fixture tree): **`a complete catalogue missing a key fails`** (MI1); `a partial community catalogue passes and reports coverage` (MI2; `xx` row `complete:false`, 1 of 3 keys → passes, coverage `{have:1,total:3}`); `an extra key fails`; **`a renamed placeholder fails`** (MI4); `polish one/few/many/other is required` (a `pl` fixture with only `one other` fails — proves the `Intl.PluralRules` source); `a category the language lacks is refused` (`de` with `few`); `a file without a row fails`; `strict: an unused key fails`; `a shared key used by one client fails in strict mode` (the MX3 test, written here, exercised in Task 14). `gen.test.ts`: **`a changed value is stale`** (MI3); `plural becomes <plurals> with %1$d`; `escaping` (`&`, `<`, `"`, ASCII `'`, newline, leading space — exact XML); `arguments numbered by English order in German` (German reorders `{a} … {b}` → `%2$s … %1$s`); `select is refused`; `pseudo leaves arguments and plural keywords alone` (MI5: for `{count, plural, one {# item} other {# items}}` the test pins the full expected output string, computed by hand from question 4's map; `{count, plural,`, `one`, `other` and `#` survive byte for byte); `pseudo pads to 140 %`.

**Steps:** tests and scripts; generate on w0, apply; MI1, MI3, MI4 in one call; web gate (proves `npm run lint` now runs the check) and app gate (proves the generated XML compiles into `Res`). Merge.

**Commit:** `feat(i18n): catalogues, generator, checks and the translating guide` — the paths above.

---

## Task 3: S — mails in the recipient's language

**Files:** create `api/src/i18n.rs`, `api/src/mail/plural.rs`, `api/src/mail/templates/{en,de}/{verify.txt,reset.txt,email_change.txt,strings.json}`, `api/tests/mail_locale.rs`, `scripts/mut-i18n-s.sh`; move `api/src/mail/templates/{verify,reset,email_change}.txt` into `en/` (git mv, bytes unchanged); modify `api/src/{lib.rs,mail/mod.rs,mail/template.rs,auth/reset.rs,auth/verify.rs,auth/email_change.rs,auth/handlers.rs}` (every `Outgoing` construction passes `fallback`), the `ui/server` proxy test file that covers header forwarding.

**Interfaces:** question 9 (`MAIL_LOCALES`, `negotiate`, `parse_accept_language`, `RequestLocale`, `Outgoing.fallback`, `plural::category`); `template::render(kind, tag: &str, display_name, link, ttl) -> (String, String)` and `template::subject(kind, tag)`; `format_ttl(ttl, tag)`.

**German copy (exact; `de/strings.json`):** `subject_verify` "Bestätige deine E-Mail-Adresse", `subject_reset` "Setze dein Passwort zurück", `subject_email_change` "Bestätige deine neue E-Mail-Adresse", `ttl_second` `{"one":"{n} Sekunde","other":"{n} Sekunden"}`, `ttl_minute` `{"one":"{n} Minute","other":"{n} Minuten"}`, `ttl_hour` `{"one":"{n} Stunde","other":"{n} Stunden"}`, `ttl_day` `{"one":"{n} Tag","other":"{n} Tage"}`. The German bodies translate the English ones line for line (`du`), same placeholders, same link position.

**Tests:** `i18n::tests`: every vector of `docs/i18n/negotiation-cases.json` (`include_str!`); `accept_language_orders_by_q` (`"fr;q=0.5, de, en;q=0"` → `["de","fr"]`); `garbage_is_empty`. `template::tests`: existing English tests unchanged; `german_reset_subject_and_ttl` (`86400 s` → `24 Stunden`, `172800 s` → `2 Tage`, `3600 s` → `1 Stunde`, `60 s` → `1 Minute`, `45 s` → `45 Sekunden`; the subject `[taldro] Setze dein Passwort zurück`); **`a_name_containing_the_link_placeholder_stays_text_in_german`** (MS3); `every_template_dir_is_in_mail_locales`; `every_template_has_the_placeholders_and_keys` (each body has `{{link}}`, `{{ttl}}`, `{{display_name}}` exactly once; `strings.json` keys equal English's; walks `api/src/mail/templates/` at test time). `mail_locale.rs` (Mailpit): **`the_account_language_beats_the_header`** (MS1); **`a_reset_for_an_account_without_locale_follows_the_header`** (MS2); `an_unknown_language_gets_english` (account `fr`, header `fr` → English subject); `email_change_goes_out_in_the_account_language`. Proxy: `accept_language_reaches_the_api` (stub upstream echoes the header).

**Steps:** MS1–MS3 in one call; API gate; ui-server tests in the same call. Merge.

**Commit:** `feat(api): mails in the recipient's language (en, de)` — the paths above.

---

## Task 4: IW — the web runtime and formatting

**Files:** create `ui/web/src/i18n/{index.ts,negotiate.ts,I18nProvider.tsx,testing.ts}`, `ui/web/src/i18n/{i18n,negotiate}.test.ts`; modify `ui/web/{package.json,package-lock.json}` (`react-intl` exact), `ui/web/src/main.tsx`, `ui/web/test/setup.ts`, `ui/web/index.html` (`<html lang="en">` stays as the pre-boot value), `ui/web/src/lib/format.ts` + its test, `ui/web/stryker.config.js` (question 10).

**Interfaces:** question 6; `negotiate(candidates: readonly string[], available: readonly string[]): string | null`.

**Behaviour:** question 6 boot order; `t()` falls back to English per key in production, throws in tests. `format.ts`'s date, relative-time and count helpers take their locale from `formatLocale()` (dates `dMMM` this year / `dMMMy` otherwise via `Intl.DateTimeFormat` options `{day:'numeric', month:'short'[, year:'numeric']}`; relative via `Intl.RelativeTimeFormat` `numeric:'auto'` with today's thresholds and `time_just_now` from the catalogue; counts via `Intl.NumberFormat`). Money and item numbers unchanged. No `toUpperCase()` on catalogue text.

**Tests:** `negotiate.test.ts`: every vector (**`de-AT`** is MW1). `i18n.test.ts`: `t interpolates and pluralises` (en `{count, plural…}` with 1 and 2); `a missing German key falls back to English` (production mode); **`an unknown key throws in tests`** (MW4); `setLanguage sets html lang and notifies useLanguage`; `a stored choice wins over the browser`; `selectableTags hides de without preview and shows it with the flag` (storage stubbed). `format.test.ts`: existing English expectations unchanged except counts gaining grouping where the old output lacked it (list them in the PR); `a date in German` (MW5: `2026-03-04` → `4. März`); `relative time in German` (`gestern`, `vor 3 Minuten`).

**Commit:** `feat(web): i18n runtime, negotiation and Intl formatting` — the paths above.

---

## Task 5: IW — the language setting, adoption, the literal guard; gate; merge

**Files:** create `ui/web/src/i18n/LanguageSetting.tsx`, `LanguageSetting.test.tsx`, `ui/web/test/i18n/guard.test.ts` + fixture `ui/web/test/i18n/fixtures/Literal.tsx`, `ui/web/i18n-pending.txt`, `scripts/mut-i18n-iw.sh`, optionally `ui/web/eslint-rules/no-literal-text.js` (question 6); modify `ui/web/eslint.config.js`, `ui/web/src/routes/account/AccountPage.tsx` (the setting renders right under `AppearanceCard`), the hook that loads `/me` (call `adoptAccountLocale(me.locale)` on success), `ui/web/package.json`/lock if the plugin is used.

**Behaviour:** a Mantine `Select` labelled `t('settings_language')` with "Automatic" plus `selectableTags()` by endonym; choosing per question 6; when preview is on, a muted `settings_language_preview_note` under it. `i18n-pending.txt` lists every `.ts`/`.tsx` under `src/` (not tests, not `src/i18n/`, not `src/screenshots/`) that the guard flags today, one path per line, sorted; the extraction lanes delete lines. `npm run lint` is green with the guard on.

**Tests:** `LanguageSetting.test.tsx`: `choosing Deutsch switches the page and patches /me` (MSW asserts the body `{locale:"de"}`; the label now reads "Sprache"); `automatic clears and patches null`; `a failed patch keeps the choice and shows the banner`; **`a fresh browser takes the account's language`** (MW2); `an account language that is not selectable is ignored` (`locale:"fr"` → stays English, no storage write). `guard.test.ts`: **`the guard flags a literal`** (MW3), `the guard accepts t() and data-testid`, `a pending file is not flagged`.

**Steps:** MW1–MW4 in one call; web gate; Chrome: Account page in English, switch to Deutsch under preview (only seeded keys are German), reload keeps it, a second browser with the same account adopts it; screenshots in the PR. Merge.

**Commit:** `feat(web): language setting synced with the account, literal guard` — the paths above.

---

## Task 6: IA — the app runtime, formats, header, guard

**Files:** create the `i18n/` and `platform/LocalePreference` files of the file map with actuals, `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorMessages.kt` (empty map, filled by AP1), `app/shared/src/androidUnitTest/kotlin/com/taldro/app/i18n/{En,GeneratedCatalogueTest,NegotiationTest,FormatsTest,NoLiteralStringsTest}.kt`, `app/shared/i18n-pending.txt`, `scripts/mut-i18n-ia.sh`; modify `app/shared/src/commonMain/kotlin/com/taldro/app/{net/TaldroClient.kt,ui/text/Dates.kt,di/AppGraph.kt}`, `app/shared/src/commonTest/kotlin/com/taldro/app/net/TaldroClientTest.kt`, `app/androidApp/src/main/AndroidManifest.xml` (`android:localeConfig="@xml/locales_config"`), `app/androidApp/build.gradle.kts` (`androidResources { generateLocaleConfig = false }` if needed; debug `isPseudoLocalesEnabled = true`), `app/androidApp/src/main/kotlin/com/taldro/app/android/MainActivity.kt` (`attachBaseContext` for API < 33), `app/iosApp/project.yml` (the `*.lproj` resources; `CFBundleDevelopmentRegion en`, `CFBundleLocalizations [en]`, Task 14 adds `de`), `app/iosApp/taldro/Info.plist`.

**Interfaces:** question 7.

**Behaviour:** `Dates.kt` delegates to `Formats` with `currentLocaleTag()`; English output unchanged (its tests unchanged). `NoLiteralStringsTest` scans `app/shared/src/commonMain/kotlin/**/*.kt` (except files in `i18n-pending.txt`, `api/generated/`, `TestTags.kt`, `ui/icons/`) for `Text("…")`, `text = "…"`, `contentDescription = "…"`, `label = { Text("…") }`, `placeholder`, and string literals with a letter-space-letter run in `*Copy.kt`; literal allow-list: test tags, format patterns, the brand `taldro`. `i18n-pending.txt` lists every file it flags today.

**Tests:** `GeneratedCatalogueTest`: **`every_english_key_is_in_values`** (MAp3; parses `ui/web/src/i18n/en.json` and `values/strings.xml` from disk, key sets equal, `%N$` count equals the ICU argument count per key); `ship_rows_and_only_they_have_a_values_dir` (reads `locales.json`). `NegotiationTest`: every vector. `FormatsTest` (androidUnitTest, Robolectric for `android.icu`): `date_in_english` (`4 Mar`), **`date_in_german`** (MAp5, `4. März`), `relative_yesterday_in_german` (`gestern`). `TaldroClientTest`: **`sends_accept_language`** (MAp2; provider returns `de` → the MockEngine request carries `Accept-Language: de`; `en-XA` → `en`). `NoLiteralStringsTest`: **`flags_a_text_literal`** (MAp1; fixture copied under a temp `ui/screens` path), `accepts_stringResource`, `pending_files_are_skipped`. `En.kt` self-test: `resolves_args_and_plurals`.

**Commit:** `feat(app): i18n runtime, locale formats, Accept-Language, literal guard` — the paths above.

---

## Task 7: IA — the language row, adoption; gate; emulator; merge

**Files:** create `app/shared/src/androidUnitTest/kotlin/com/taldro/app/i18n/LocaleSettingTest.kt`; modify `app/shared/src/commonMain/kotlin/com/taldro/app/{ui/screens/SettingsScreen.kt,vm/SettingsViewModel.kt,repo/AccountRepository.kt}` and the boot path that loads `/me` (adoption), `app/e2e/flows/` (one settings flow: switch to Deutsch, assert "Sprache", back to Automatic).

**Behaviour:** question 7's Settings row, next to the theme row, in the account section; the row's own strings come from the catalogue from day one.

**Tests:** `LocaleSettingTest`: **`choice_is_persisted_and_patched`** (MAp4); `automatic_patches_null`; `adopts_account_locale_on_boot`; `ignores_an_unselectable_account_locale`. `SettingsViewModel` tests for the row's state.

**Steps:** MAp1–MAp4 in one call; app gate (includes both Apple compile tasks); the Mac job runs on this PR (`app/iosApp` changed) — its result is part of the merge gate; emulator: the new settings flow plus `app/e2e/flows` sign-in in `en-XA`. Merge.

**Commit:** `feat(app): language setting synced with the account` — the paths above.

---

## Tasks 8–10: W1, W2, W3 — web extraction

One task each, same shape; they differ in scope.

| Task | PR | Scope (non-test `.ts`/`.tsx`) | ≈ lines |
|---|---|---|---|
| 8 | W1 shell | `src/components/`, `src/lib/`, `src/auth/` (incl. `copy.ts`, `inviteCopy.ts`), `src/routes/auth/`, `src/routes/account/`, `src/demo/` (`demoCopy.ts`), `src/App.tsx`, `src/router.tsx`, `src/api/errors.ts` | 8 500 |
| 9 | W2 items | `src/routes/items/` (`duplicateCopy.ts`, `placeCopy.ts`), `src/routes/lookup/`, `src/routes/trash/`, `src/routes/labels/`, `src/routes/printers/` (`printCopy.ts`) | 6 700 |
| 10 | W3 inventories & AI | `src/routes/inventories/` (`importCopy.ts`), `src/routes/members/`, `src/routes/invites/`, `src/routes/receipts/` (`receiptCopy.ts`), `src/routes/ask/`, `src/ai/` (`copy.ts`) | 8 100 |

**Files:** the scope's files; `ui/web/src/i18n/{en,de,en-XA}.json`; the generated files; `ui/web/i18n-pending.txt` (the scope's lines removed); `scripts/mut-i18n-w<n>.sh`. W1 also `ui/web/src/api/errors.test.ts`.

**Behaviour:** every user-facing string of the scope (JSX text, the guarded props, toasts, `document.title`, confirm dialogs, aria labels) becomes a key of the scope's areas, English byte-identical, German added (question 3 naming; `web_` prefix only when the string is web-specific — the app has no such element). Copy modules hold `Msg` constants and `t()`-calling functions (question 6). Sentences built by concatenation become one message with arguments; counts become whole-message plurals. W1: `errors.ts` maps every `ERROR_CODES` entry to a literal `error_<code>` key and a `FieldError.code` to `field_<code>` (with `{min}`/`{max}`), shown instead of the server's English message; an unknown code shows `error_generic`.

**Tests:** existing tests stay green with unchanged English expectations (Global Constraints). Per lane, two German tests: one screen of the scope rendered with `renderIn('de', …)` asserting its title and primary button; W1 adds **`email_taken in German`** (MX2) and `field too_long shows the bound` (`Höchstens 100 Zeichen`). The guard over the scope is the proof of completeness (**MX1**: re-add one literal in a converted file → `npm run lint` red).

**Steps:** convert, generate on w0, apply; MX1 (+MX2 for W1) in one call; web gate; Chrome in German (preview) and `en-XA` over the scope's screens at 390 px and desktop, screenshots in the PR. Merge.

**Commit:** `feat(web): localise <scope>` — the paths above.

---

## Tasks 11–13: AP1, AP2, AP3 — app extraction

Same shape as 8–10, each after its twin web lane, reusing that lane's unprefixed keys.

| Task | PR | Twin | Scope (`app/shared/src/commonMain/kotlin/com/taldro/app/…`) | ≈ lines |
|---|---|---|---|---|
| 11 | AP1 shell | W1 | `ui/screens/{SignInScreen,SettingsScreen,EmailBlock,TokensBlock,HubScreen}.kt`, `ui/components/`, `ui/nav/`, `ui/TaldroApp.kt`, `auth/AuthCopy.kt`, `platform/PermissionCopy.kt`, `net/ErrorMessages.kt`, `ui/text/` (except the copy objects of AP2/AP3) | 3 700 |
| 12 | AP2 items | W2 | `ui/screens/{HomeScreen,ItemScreen,BrowseScreen,ItemActions,PurchaseSection,WarrantyBlock,PhotoScreen,CameraPanel,ScanScreen,LookupPanel,FindPanel,StowPanel,ResolveSheet,DuplicateSurfaces,InventoryPickSheet,TrashScreen,LabelsScreen,PrintersScreen,NfcCopy,SheetCopy}.kt`, `ui/labels/`, `print/PrintCopy.kt`, `ui/text/{TrashCopy,PrintersCopy}.kt` | 8 700 |
| 13 | AP3 inventories & AI | W3 | `ui/screens/{InventoriesScreen,MembersScreen,ReceiptScreen,AskScreen,ThreadsScreen,DraftScreen}.kt`, `ai/{AiCopy,VoiceCopy}.kt`, `vm/InviteCopy.kt`, `ui/text/ImportCopy.kt`, the view models of those screens | 3 400 + vms |

**Files:** the scope's files and their view models; `ui/web/src/i18n/{en,de,en-XA}.json` (only `app_` keys and keys the twin did not need); the generated files; `app/shared/i18n-pending.txt`; the area's copy/mapping tests (question 10: AP2 `DuplicateCopyMappingTest`, `PlaceCopyMappingTest`, `PrintCopyMappingTest`, `TrashCopyMappingTest`, `NumberCopyTest`, `SheetCopyTest`; AP3 `AiCopyMappingTest`, `InviteCopyMappingTest`, `ReceiptCopyMappingTest`, `AiCopyTest`, `ImportCopyTest`, `VoiceCopyTest`; AP1 `AuthCopyTest`, new `ErrorMessagesTest`); `scripts/mut-i18n-ap<n>.sh`.

**Behaviour:** view models expose `UiText`, screens `resolve()`; copy objects hold `StringResource`/`PluralStringResource` or `UiText`-returning functions; notifications, speech (`VoiceCopy`) and share text use `load()`. AP1: `ErrorMessages.forCode(code: String, field: FieldErrorDto?): UiText` with the same literal keys as W1.

**Tests:** converted copy/mapping tests keep every English assertion through `en(…)`; one `de(…)` assertion per converted copy object (German is tested from `de.json` before it ships); AP1 **`ErrorMessagesTest.email_taken_is_a_key`** (MX2). **MX1**: re-add one literal in a converted screen → `NoLiteralStringsTest` red.

**Steps:** convert, generate on w0, apply; MX1 (+MX2 for AP1) in one call; app gate; emulator: the scope's Maestro flows in English, one scope screen in `en-XA`. Merge.

**Commit:** `feat(app): localise <scope>` — the paths above.

---

## Task 14: X — strict mode, the pseudo-locale pass, German ships

**Files:** delete `ui/web/i18n-pending.txt`, `app/shared/i18n-pending.txt`; modify `ui/web/src/i18n/{locales.json,de.json,en.json}` (unused keys removed; `de` `ship: true`; `_machine_translated: false`, `_reviewed_by` set), `app/iosApp/project.yml` (`CFBundleLocalizations [en, de]`), the newly generated `values-de/strings.xml` and `de.lproj/InfoPlist.strings`, `ui/web/scripts/a11y.mjs` (an `en-XA` pass of the cut-off-label check on every route, desktop and 390 px: sets `taldro.i18n.preview=1` and `taldro.lang=en-XA` in storage before load; axe stays English-only), `ui/web/test/i18n/a11y-lang.test.ts` (asserts the script's pass list includes `en-XA`, MX5), `ui/web/src/i18n/LanguageSetting.test.tsx` (**`a release build offers Deutsch`**, MX4), layout fixes found by the pseudo pass in the files they concern, the generated files, `scripts/mut-i18n-x.sh`.

**Behaviour:** strict `check.mjs` green: every key used, unprefixed keys used by both clients (a key used by one client is renamed with its prefix, or the other client is pointed at it when it shows the same element). The `en-XA` pass of `a11y` green: a clipped label is fixed by layout (wrap, `Flex` wrap, a shorter English label only when the English was also clipped at 390 px), never by trimming German. App: `docs/store/capture/lang.sh` in `en-XA` and `de` on the emulator; every clipped or overlapping text fixed (`maxLines` + `TextOverflow.Ellipsis` only where the element is a single-line title by design). German review: a second agent reads the whole of `de.json` against `en.json` and the glossary and lists corrections; the lane applies them; `_reviewed_by` names that pass.

**Tests:** **`a shared key used by one client fails in strict mode`** (MX3, from Task 2, now active on the real tree too); **MX4**; MX5.

**Steps:** MX3, MX4 in one call; web gate (with `a11y` doing the `en-XA` pass), app gate; emulator store capture in `en-XA` and `de`; Chrome in German without preview (release build on staging after merge is G's check). Merge.

**Commit:** `feat(i18n): strict key checks, pseudo-locale layout pass, ship German` — the paths above.

---

## Task 15: G — the whole gate and the release checklist

**Files:** create nothing; modify `docs/superpowers/specs/2026-09-16-localisation-design.md` (status line: infrastructure and German done, with PR numbers).

**Steps (each recorded in the PR body with its sha and `EXIT=`):**
- [ ] `w0-build main 'mise run check; echo "EXIT=$?"'` → `EXIT=0`.
- [ ] `w0-build main 'scripts/i18n-check.sh; echo "EXIT=$?"'` → `EXIT=0`, coverage line `de 100%`.
- [ ] The full Android e2e suite in German once (`app/e2e/run.sh` with the emulator locale `de-DE`) → "Flows Passed".
- [ ] The Mac job green on the last app PR's merge sha.
- [ ] Staging, real Chrome: a fresh browser with `Accept-Language: de` lands in German; Account → Language → English switches at once and survives reload; the same account on Android shows English after its next `/me`; request a password reset from the German browser for an account with `locale: null` → Mailpit/inbox subject `[taldro] Setze dein Passwort zurück`; set the account to `de`, change the email → the confirmation mail is German.
- [ ] `en-XA` on staging under preview: no clipped label on Home, Item, New item, Account at 390 px.
- [ ] `gh pr diff --name-only` = the spec file only. Merge.

**Commit:** `docs(i18n): localisation infrastructure and German done` — `docs/superpowers/specs/2026-09-16-localisation-design.md`.
