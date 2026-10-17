# taldro in fifteen languages (both clients, mails, AI, demo, stores, site) — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
>
> **Supersedes** `docs/superpowers/plans/2026-09-16-localisation-infra.md` (never started; written before AI consent, receipts, plans, the demo and Tidewater landed). Nothing in it is to be executed. Roadmap issue #142.

**Goal:** Every screen of the web UI and of the Android/iOS app, every mail, the AI photo draft, the demo, the store listings and the marketing site exist in en (source), de, fr, es, it, pt, nl, pl, ru, tr, ja, zh-Hans, ko, ar and he; the user's choice follows them across devices; adding a language is catalogue files plus one line per list, not code; a hard-coded user-facing string, a missing key or a broken plural cannot merge.

**Architecture:** ONE catalogue per language, `ui/web/src/i18n/<tag>.json` (flat ICU messages, snake_case keys), is the wording table of both clients. The web reads it through `react-intl`'s `createIntl` behind a tiny `t()` module; a generator (`ui/web/scripts/i18n/gen.mjs`) turns the same files into Compose Multiplatform `app/shared/src/commonMain/composeResources/values-<q>/strings.xml`, the iOS `InfoPlist.strings`, the Android `locales_config.xml` and `SupportedLocales.kt`, all committed and re-checked in CI like `api/openapi.json`. `scripts/i18n-check.sh` enforces completeness, placeholders, plural categories, freshness, key shape and (once extraction is done) cross-client key usage — the replacement of the English wording-parity tests. `users.locale` (new migration, `PATCH /me`) carries an explicit choice; the API resolves the language of a mail or a draft as `users.locale` → `Accept-Language` → `en`. Dates, numbers and money go through `Intl` (web) and ICU/Foundation formatters (app). RTL (ar, he) is layout work on both clients, done before those two catalogues land.

**Tech Stack:** Web — TypeScript strict, React 19, Mantine 8 (`DirectionProvider`), `react-intl` (current 7.x, exact pin), `@formatjs/icu-messageformat-parser` (exact pin), `eslint-plugin-formatjs` (exact pin), Vitest + MSW. App — Kotlin 2.2.20, Compose Multiplatform 1.9.0 resources (`stringResource`, `pluralStringResource`), `android.icu` (minSdk 28), `LocaleManager` (API 33+), Foundation formatters on iOS, Robolectric. API — Rust 2024, axum 0.8, utoipa, sqlx 0.8, PostgreSQL 18. Tooling — Node (the ui job's), bash, Maestro (`app/e2e`, `docs/store/capture`). Site — static HTML + nginx in the k8s repo (GitLab).

**Spec:** `docs/superpowers/specs/2026-09-16-localisation-design.md`, as amended by the Decided questions below (Task 3 writes the amendments into the spec); the demo parts amend `docs/superpowers/specs/2026-10-13-demo-instance-design.md` D3, D5 and its non-goals (Task 27).

## Coordinator rulings

---

## Global Constraints

Every task inherits these.

- **Languages, in this order wherever a list is written:** `en`, `de`, `fr`, `es`, `it`, `pt`, `nl`, `pl`, `ru`, `tr`, `ja`, `zh-Hans`, `ko`, `ar`, `he`. Pseudo-locales `en-XA` (long accented) and `ar-XB` (right-to-left) exist in development builds only. The one machine-readable list is `ui/web/src/i18n/locales.json` (Decided question 1); every other list is generated from it or checked against it.
- **ONE wording table.** `ui/web/src/i18n/en.json` is the English of both clients. The web's `*copy.ts` / `*Copy.ts` modules and the app's `*Copy.kt` objects stay as the code-facing names, but hold keys, never words. A key without a `web_`/`app_`/`ios_` prefix is used by BOTH clients (Decided question 3); this is what replaces `AiCopyMappingTest`, `PlanCopyMappingTest`, `ReceiptCopyMappingTest`, `PrintCopyMappingTest`, `PlaceCopyMappingTest`, `DuplicateCopyMappingTest`, `InviteCopyMappingTest` and `TrashCopyMappingTest`, each deleted by the app lane of its area.
- **After a language's catalogue exists, every PR that adds or changes an English message changes it in every catalogue present** (Claude translates; `_machine_translated` stays as it is). `scripts/i18n-check.sh` fails otherwise. Task 3 writes this into `CLAUDE.md`.
- **Contract first.** PR **A** (Tasks 1–2) is the API contract and its small implementation: `users.locale`, `UserDto.locale`, `PATCH /me { display_name?, locale? }`, `FieldError.code/min/max`, the `Locale` schema, the regenerated `api/openapi.json`, **both** generated clients (`mise run ui:client`, `mise run app:client`) and `ui/web/src/api/schema.d.ts`. No later task hand-edits a generated file; only Task 27 changes the API document again (the demo `lang`). On a conflict in `api/openapi.json`, `api/.sqlx/`, a generated client or a file `gen.mjs` writes: take `main`'s and rerun the generator.
- **Generated, committed, checked:** `app/shared/src/commonMain/composeResources/values*/strings.xml`, `app/shared/src/commonMain/kotlin/com/taldro/app/i18n/SupportedLocales.kt`, `app/androidApp/src/main/res/xml/locales_config.xml`, `app/iosApp/taldro/*.lproj/InfoPlist.strings`, `ui/web/src/i18n/en-XA.json`, `ui/web/src/i18n/ar-XB.json`. Only `npm run i18n:gen` writes them.
- **Nothing heavy on the workstation.** Every cargo, npm, gradle, generator and emulator gate runs on the build host: push, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`; read the `w0-build: <ref> = <sha>` line (it must be the pushed commit) and the `EXIT=` line. Never pipe a gate into `tail`/`head`/`grep`/`jq`. A command longer than two lines is a committed script. Formatting: `w0-fmt <git-ref> <path>… | git apply`, committed as `style(<area>): format`. Generated files come back by running the generator on w0 and `git diff | git apply`.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Before every merge `gh pr diff <n> --name-only` lists only the paths that PR's tasks name (a catalogue lane may touch every `ui/web/src/i18n/*.json` and every generated file). Merge gate: `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground, then `gh pr merge --squash <url>`. No auto-merge. In the k8s repo (GitLab): `git diff --name-only origin/main...HEAD`, its own `CLAUDE.md` applies, and commit/push happen only after the coordinator relays the go.
- **Additive migrations** (CLAUDE.md, Deploy): the previous binary must still insert. Migration numbers are the next free sequential number when the PR opens (`0027` for A, the next after that for Task 27); never a gap-filler such as `0004`.
- **Mutations.** Every rule has a test that fails without it; each task names its mutation. Per PR the lane RUNS the **must-run** ones (bold), batched in ONE committed script `scripts/mut-i18n-<pr>.sh` (apply by exact anchor, run the named test, record red/green, revert; an anchor that no longer matches fails the batch) and ONE `w0-build` call, and lists the rest in the PR body as "not run".

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | **MA1** | A malformed tag is never stored | 1 | A | drop the `locale` shape check from `update_me` (the SQL check stays) | `me_locale::a_malformed_tag_is_422_with_code_invalid` — the SQL check would answer 500, not 422 `invalid` |
  | **MA2** | `PATCH /me` without `locale` leaves it | 1 | A | `Patch::Absent => Some(None)` in `update_me` | `me_locale::a_name_change_keeps_the_locale` |
  | **MA3** | The account's choice beats the header | 2 | A | swap the two arms in `RequestLocale::resolve` | `i18n::tests::account_beats_accept_language` |
  | MA4 | `text()` reports its bound | 1 | A | `code: FieldCode::Invalid` in `Validator::text`'s too-long branch | `validate::tests::too_long_carries_code_and_max` |
  | **MI1** | A language missing a key cannot merge | 3 | I | `check.mjs`: skip `missingKeys` | `test/i18n/check.test.ts`: `a missing key fails` |
  | **MI2** | Plural categories per language | 3 | I | `REQUIRED_CATEGORIES.pl = ['one','other']` | `check.test.ts`: `polish without few fails` |
  | **MI3** | A stale generated file cannot merge | 3 | I | `gen.mjs --check` compares only file names | `gen.test.ts`: `a changed value is stale` |
  | MI4 | Placeholders match English | 3 | I | compare placeholder count, not names | `check.test.ts`: `a renamed placeholder fails` |
  | MI5 | ICU subset only | 3 | I | accept `select` | `gen.test.ts`: `select is refused` |
  | **MW1** | Negotiation | 4 | IW | drop the `zh` → `zh-Hans` rule | `negotiate.test.ts` vector `zh-TW` |
  | **MW2** | The account's language wins on boot | 5 | IW | skip `adoptAccountLocale` in `useMe`'s success path | `LanguageSetting.test.tsx`: `a fresh browser takes the account's language` |
  | **MW3** | A JSX literal fails lint | 4 | IW | set `formatjs/no-literal-string-in-jsx` to `off` | `test/i18n/guard.test.ts`: `the guard flags a literal` (runs ESLint on a fixture) |
  | MW4 | Money uses the currency's minor digits | 4 | IW | `minimumFractionDigits: 2` fixed | `format.test.ts`: `JPY has no decimals` |
  | **MAp1** | A composable literal fails the build | 6 | IA | the guard skips files under `ui/screens` | `NoLiteralStringsTest.flags_a_text_literal` |
  | **MAp2** | Every request names the app language | 6 | IA | remove the `Accept-Language` header from `defaultRequest` | `TaldroClientTest.sends_accept_language` |
  | **MAp3** | The choice survives a restart and syncs | 7 | IA | `LocalePreference.set` does not persist | `LocaleSettingTest.choice_is_persisted_and_patched` |
  | MAp4 | Dates follow the locale | 6 | IA | ignore `localeTag` in `PlatformFormat.date` | `FormatsTest.date_in_german` |
  | **MS1** | A mail speaks the recipient's language | 8 | S | `send_link` uses only `out.fallback` | `mail_locale::the_account_language_beats_the_header` |
  | **MS2** | Slavic plurals | 8 | S | `plural_category` returns `Many` for `ru` `few` numbers | `mail::plural::tests::russian` |
  | **MS3** | A draft is asked for in the user's language | 9 | S | `draft::request` ignores `locale` | `draft::tests::the_user_turn_names_the_language` |
  | **MS4** | "No brand" in every language is no brand | 9 | S | delete the French row of `NO_BRAND` | `draft::tests::no_brand_in_every_language` |
  | **MX1** | Converted files stay converted | 10–17 | W1–W4, AP1–AP4 | re-add one English literal in a converted file of that lane | the web guard (`npm run lint`) / `NoLiteralStringsTest` |
  | **MX2** | An error code is never shown as server English | 11, 15 | W2, AP2 | map `email_taken` to the server message | `errors.test.ts`: `email_taken in German` / `ErrorMessagesTest.email_taken_is_a_key` |
  | **MX3** | Shared keys are used by both clients | 18 | X | `check.mjs` strict mode treats an unprefixed key used by one client as fine | `check.test.ts`: `a shared key used by one client fails in strict mode` |
  | **MR1** | Web layout mirrors | 19 | RW | `dir` stays `ltr` for `ar` | `I18nProvider.test.tsx`: `arabic sets dir rtl` |
  | **MR2** | No physical left/right in CSS | 19 | RW | remove `margin-left` from the forbidden list | `test/i18n/logical-css.test.ts` |
  | **MR3** | No absolute left/right in Compose | 20 | RA | the guard skips `Alignment.(Center)?Left` | `NoAbsoluteDirectionTest.flags_alignment_left` |
  | **MT1** | Each batch is complete | 21–26 | T1–T6 | delete one key from one of the batch's catalogues | `scripts/i18n-check.sh` |
  | **MD1** | A guest gets the language picked | 27 | D | omit `locale` from the guest insert | `demo_session::the_guest_speaks_the_picked_language` |
  | **MD2** | Every template builds | 27 | D | drop `Locale::Ja` from `Locale::ALL` used by `ensure_all` | `demo_template::every_language_has_a_template` |
  | MD3 | The check still refuses an unknown language | 27 | D | widen the migration's list with `'xx'` | `demo_session::an_unknown_lang_is_422` |
  | **MST1** | Store texts stay within limits | 28 | ST | raise `subtitle.txt`'s limit to 31 | `docs/store/check-lengths.test.sh` (31-char fixture must exit 1) |

  Decisive notes for the must-runs: MA1 — the SQL check also rejects the tag, but as a 500 `internal`, so only the handler's check yields `422 validation_failed` with `field=locale, code=invalid`. MA2 — the test PATCHes `{display_name}` alone after setting `de` and reads `locale == "de"` back from `GET /me`, not from the PATCH response. MA3 — the request carries `Accept-Language: fr` and the account `de`; English fallback cannot produce `de`. MW2 — the test starts with empty storage, browser `en-US`, `/me` returning `locale: "de"`, and asserts German text on screen, which nothing but the adopt path produces. MAp2 — asserts the header on a MockEngine request, not on the client config. MS1 — the account is `de`, the request `fr`; the test reads the Mailpit subject. MS3 — the test asserts the exact German sentence in `Completion.user`; English is the default and would fail it. MD1 — the test reads `users.locale` of the guest row in SQL, not the response DTO.

  **Must-run per PR:** A — MA1, MA2, MA3. I — MI1, MI2, MI3. IW — MW1, MW2, MW3. IA — MAp1, MAp2, MAp3. S — MS1, MS2, MS3, MS4. W1–W4, AP1–AP4 — MX1 each; W2, AP2 also MX2. X — MX3. RW — MR1, MR2. RA — MR3. T1–T6 — MT1. D — MD1, MD2. ST — MST1. SC, SI, G — none (their proof is the screenshots, the site check and the gate).
- **The emulator** runs once per app PR, at its end, for the flows the PR can affect: IA and AP1–AP4 the Maestro flows of their screens in English; X the store capture in `en-XA`; RA in `ar-XB`; each translation batch the store capture in its first language; G the e2e suite in German. Never per task.
- **iOS is parked** (CLAUDE.md): the two Apple compile tasks in the `app` job gate shared code; the Mac job runs the iOS parts (InfoPlist.strings, the iOS locale actuals) when a Mac is available. Nothing here waits for it except the iOS screenshot set (Task 29).
- **Builders dispatch no subagents.** At most four lanes at a time; the coordinator sequences.

---

## PRs, lanes and the order they merge

| PR | Branch | Tasks | Needs merged first | Runs in parallel with |
|---|---|---|---|---|
| A | `feat/i18n-contract` | 1–2 | — | I |
| I | `feat/i18n-tooling` | 3 | — | A |
| IW | `feat/i18n-web-runtime` | 4–5 | A, I | IA, S |
| IA | `feat/i18n-app-runtime` | 6–7 | A, I | IW, S |
| S | `feat/i18n-server` | 8–9 | A | IW, IA, all extraction lanes |
| W1 / W2 / W3 / W4 | `feat/i18n-web-<area>` | 10 / 11 / 12 / 13 | IW | each other, AP lanes of other areas |
| AP1 / AP2 / AP3 / AP4 | `feat/i18n-app-<area>` | 14 / 15 / 16 / 17 | IA and its twin W1 / W2 / W3 / W4 | each other |
| X | `feat/i18n-pseudo-strict` | 18 | W1–W4, AP1–AP4 | — |
| RW / RA | `feat/i18n-rtl-web` / `-app` | 19 / 20 | X | T1–T5, each other |
| T1 … T5 | `feat/i18n-<langs>` | 21 … 25 | X, S | each other, RW, RA |
| T6 | `feat/i18n-ar-he` | 26 | X, S, RW, RA | — |
| D | `feat/i18n-demo` | 27 | T1–T6 | ST, SI |
| ST | `docs/store-listings-i18n` | 28 | T1–T6 (glossary) | D, SI |
| SC | `docs/store-screenshots-i18n` | 29 | D, ST | SI |
| SI | k8s `feat/taldro-site-i18n` | 30 | T1–T6 | D, ST, SC |
| G | `docs/i18n-checklist` | 31 | all | — |

Graph: `{A ∥ I} → {IW ∥ IA ∥ S} → {W1 ∥ W2 ∥ W3 ∥ W4} → APn after Wn → X → {RW ∥ RA ∥ T1 ∥ T2 ∥ T3 ∥ T4 ∥ T5} → T6 → {D ∥ ST ∥ SI} → SC → G`. **Task count: 31.**

---

## File structure

**Created (taldro):**
- `ui/web/src/i18n/{locales.json,en.json,index.ts,negotiate.ts,I18nProvider.tsx,LanguageSetting.tsx,testing.ts}` (3–5), `<tag>.json` per language (21–26), generated `en-XA.json`, `ar-XB.json`.
- `ui/web/scripts/i18n/{icu.mjs,gen.mjs,check.mjs,pseudo.mjs,plural.mjs}`; `ui/web/test/i18n/{gen,check,guard,logical-css}.test.ts` and fixtures; `ui/web/i18n-pending.txt` (4, deleted in 18); `scripts/i18n-check.sh` (3).
- `docs/i18n/{glossary.md,negotiation-cases.json}` (3).
- `app/shared/src/commonMain/kotlin/com/taldro/app/i18n/{UiText.kt,Formats.kt,LocaleTag.kt,SupportedLocales.kt(gen)}`, `.../platform/LocalePreference.kt` + `androidMain`/`iosMain` actuals, `.../i18n/PlatformFormat.kt` + actuals, `.../net/ErrorMessages.kt` (6, 15); `app/shared/src/androidUnitTest/kotlin/com/taldro/app/i18n/{NoLiteralStringsTest,CatalogueResolvesTest,FormatsTest,NegotiationTest,NoAbsoluteDirectionTest}.kt`; `app/shared/i18n-pending.txt` (6, deleted in 18); generated `composeResources/values*/strings.xml`, `app/androidApp/src/main/res/xml/locales_config.xml`, `app/iosApp/taldro/*.lproj/InfoPlist.strings`.
- `api/migrations/0027_user_locale.sql` (1), `api/src/i18n.rs` (2), `api/src/mail/plural.rs` (8), `api/src/mail/templates/<tag>/{verify.txt,reset.txt,email_change.txt,strings.json}` (en in 8, the rest in 21–26), `api/tests/{me_locale.rs,mail_locale.rs}`, migration `NNNN_demo_languages.sql` (27), `api/assets/demo/inventory.<tag>.json` ×13 (27).
- `docs/store/{play,appstore}/<store-code>/…` (28), `docs/store/screenshots/{play,appstore}/<store-code>/` (29).

**Changed (taldro):** `api/src/{error.rs,validate.rs,auth/dto.rs,auth/handlers.rs,mail/{mod.rs,template.rs},ai/{draft.rs,handlers.rs,prompt.rs},bin/ai_eval.rs,demo/{mod.rs,session.rs,template.rs},lib.rs}`, `api/.sqlx/`, `api/openapi.json`, both generated clients, `ui/web/{package.json,package-lock.json,eslint.config.js,index.html,src/main.tsx,src/App.tsx,src/lib/format.ts,src/routes/receipts/money.ts,src/api/errors.ts,test/setup.ts}` and every page/copy module of the extraction lanes; `app/shared/build.gradle.kts`, `app/androidApp/{build.gradle.kts,src/main/AndroidManifest.xml,src/main/kotlin/com/taldro/app/android/MainActivity.kt}`, `app/iosApp/{project.yml,taldro/Info.plist}`, every screen of the app lanes; `.github/workflows/ci.yml` (the `changes` filter and one `ui` step); `CLAUDE.md` (one bullet); `docs/superpowers/specs/2026-09-16-localisation-design.md` (3), `docs/superpowers/specs/2026-10-13-demo-instance-design.md` (27); `docs/store/{check-lengths.sh,README.md,capture/lang.sh,capture/capture-android.sh,capture/capture-ios.sh,demo/seed-demo.sh}`.

**k8s repo (30):** `clusters/main-ha/apps/taldro-site/{nginx.conf,kustomization.yaml,taldro-site.yaml}`, `site/{index,faq,404}.<tag>.html` ×14, `site/{index.html,faq.html,404.html,sitemap.xml,site.css}`.

---

## Conventions for every task

- Failing test first, then the implementation, then the passing run, then the named mutation, then the commit with explicit paths.
- Gates (each one `w0-build` call): API `mise run api:lint && cargo sqlx prepare --check -- --all-targets && mise run api:openapi:check && cargo nextest run`. Web `cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build && npm run i18n:check`. App `mise run app:check && mise run app:client:check`. I18n alone `scripts/i18n-check.sh`. Store `docs/store/check-lengths.sh`.
- Unit runs: API `cd api && cargo nextest run --test <name>`; web `cd ui/web && npm ci && npm run test -- <path>`; app `cd app && ./gradlew :shared:testDebugUnitTest --tests '<class>'`.
- Web tests use English through `ui/web/src/i18n/testing.ts` (`t` bound to `en.json`); a test asserting a translated string imports `de.json` explicitly. App tests assert `UiText` values (key + args); `CatalogueResolvesTest` (Robolectric) is where resolution to characters is proved.

---

## Decided questions

### 1. The locale table (exact; `ui/web/src/i18n/locales.json`)

```json
[
  {"tag":"en","name":"English","english":"English","dir":"ltr","android":["values"],"ios":["en"],"play":["en-US"],"appstore":["en-US"]},
  {"tag":"de","name":"Deutsch","english":"German","dir":"ltr","android":["values-de"],"ios":["de"],"play":["de-DE"],"appstore":["de-DE"]},
  {"tag":"fr","name":"Français","english":"French","dir":"ltr","android":["values-fr"],"ios":["fr"],"play":["fr-FR"],"appstore":["fr-FR"]},
  {"tag":"es","name":"Español","english":"Spanish","dir":"ltr","android":["values-es"],"ios":["es"],"play":["es-ES","es-419"],"appstore":["es-ES","es-MX"]},
  {"tag":"it","name":"Italiano","english":"Italian","dir":"ltr","android":["values-it"],"ios":["it"],"play":["it-IT"],"appstore":["it"]},
  {"tag":"pt","name":"Português","english":"Brazilian Portuguese","dir":"ltr","android":["values-pt"],"ios":["pt-BR","pt-PT"],"play":["pt-BR","pt-PT"],"appstore":["pt-BR","pt-PT"]},
  {"tag":"nl","name":"Nederlands","english":"Dutch","dir":"ltr","android":["values-nl"],"ios":["nl"],"play":["nl-NL"],"appstore":["nl-NL"]},
  {"tag":"pl","name":"Polski","english":"Polish","dir":"ltr","android":["values-pl"],"ios":["pl"],"play":["pl-PL"],"appstore":["pl"]},
  {"tag":"ru","name":"Русский","english":"Russian","dir":"ltr","android":["values-ru"],"ios":["ru"],"play":["ru-RU"],"appstore":["ru"]},
  {"tag":"tr","name":"Türkçe","english":"Turkish","dir":"ltr","android":["values-tr"],"ios":["tr"],"play":["tr-TR"],"appstore":["tr"]},
  {"tag":"ja","name":"日本語","english":"Japanese","dir":"ltr","android":["values-ja"],"ios":["ja"],"play":["ja-JP"],"appstore":["ja"]},
  {"tag":"zh-Hans","name":"简体中文","english":"Simplified Chinese","dir":"ltr","android":["values-zh"],"ios":["zh-Hans"],"play":["zh-CN"],"appstore":["zh-Hans"]},
  {"tag":"ko","name":"한국어","english":"Korean","dir":"ltr","android":["values-ko"],"ios":["ko"],"play":["ko-KR"],"appstore":["ko"]},
  {"tag":"ar","name":"العربية","english":"Arabic","dir":"rtl","format":"ar-u-nu-latn","android":["values-ar"],"ios":["ar"],"play":["ar"],"appstore":["ar-SA"]},
  {"tag":"he","name":"עברית","english":"Hebrew","dir":"rtl","android":["values-he","values-iw"],"ios":["he"],"play":["iw-IL"],"appstore":["he"]},
  {"tag":"en-XA","name":"[Ēñğļîšħ]","english":"Pseudo long","dir":"ltr","dev":true,"android":["values-en-rXA"],"ios":[],"play":[],"appstore":[]},
  {"tag":"ar-XB","name":"‮English‬","english":"Pseudo RTL","dir":"rtl","dev":true,"android":["values-ar-rXB"],"ios":[],"play":[],"appstore":[]}
]
```
A row whose `<tag>.json` does not exist yet is skipped by every generator and picker (the language is "not shipped"); `check.mjs` fails when a shipped catalogue has no row. `format` (default: the tag) is the formatting locale for `Intl`/ICU when the device's own tag is not the same language. `values-iw` exists because Android's `Locale.getLanguage()` still reports `iw` for Hebrew on some versions (Task 20 verifies which one CMP resolves; both are emitted).

### 2. Negotiation (one algorithm, three implementations)
`negotiate(candidates: string[]): Tag | null` over the shipped, non-dev tags. For each candidate in order (browser `navigator.languages`, the parsed `Accept-Language` sorted by q descending, stable, q=0 dropped; Android/iOS do their own resource resolution and use this only for the API header): lowercase-compare; `zh*` → `zh-Hans` (all Chinese, Traditional included — one Simplified catalogue beats English for a Traditional reader, decided); `iw*` → `he`; `pt*` → `pt`; exact tag match; else primary-subtag match; else next candidate. No match → `null` (callers use `en`). The vectors live in `docs/i18n/negotiation-cases.json` (`[{"in":["de-AT","en"],"out":"de"}, {"in":["zh-TW"],"out":"zh-Hans"}, {"in":["iw-IL"],"out":"he"}, {"in":["pt-PT"],"out":"pt"}, {"in":["nb-NO","sv"],"out":null}, {"in":["sv","fr-CA"],"out":"fr"}, {"in":[],"out":null}, {"in":["EN-gb"],"out":"en"}]`) and the web (`negotiate.test.ts`), the app (`NegotiationTest`) and the API (`i18n::tests`) each run every vector. Before a language ships, its vectors resolve as if it did not exist; the API's list is all fifteen from Task 2 (mail falls back to English per Decided question 9 until a template exists).

### 3. Catalogue format and keys
- File: one flat JSON object, keys sorted (the generator rewrites order; a lane never hand-sorts), two-space indent, one key per line, UTF-8, final newline. Keys match `^_?[a-z][a-z0-9_]*$`; keys starting with `_` are metadata (`_machine_translated: boolean`, `_review: string`) and excluded from every comparison.
- Key = `[prefix_]<area>_<what>`: `web_` used only by the web, `app_` only by the app (Android and iOS), `ios_` only by the generator's `InfoPlist.strings`; no prefix = used by both clients. Areas: `common`, `nav`, `error`, `field`, `settings`, `auth`, `account`, `ai`, `plan`, `item`, `place`, `dup`, `lookup`, `scan`, `label`, `print`, `receipt`, `import`, `trash`, `member`, `invite`, `inventory`, `demo`, `legal`, `time`.
- A key a lane needs is added with the lane's own area so parallel lanes touch different regions of the sorted file. `common_*` keys (Save, Cancel, Delete, Close, Back, Retry, Loading…) are seeded by Task 3 and only extended, never renamed, by later lanes.
- **ICU subset** (anything else fails `gen.mjs`): literal text; `{name}` arguments (`[a-z][a-zA-Z0-9]*`); `{count, number}`; and a plural that is the WHOLE message, `{count, plural, one {…} other {…}}` with `#` and other `{args}` inside, categories from `zero one two few many other`, no `=N`, no `offset`, no nested plural or `select`, no rich-text tags. A sentence that needs a count in the middle is written as a whole-message plural. An ASCII `'` adjacent to `{` or `}` is refused (ICU quoting); translations use `’` (U+2019) for apostrophes.
- **Required categories** for a plural (`plural.mjs`, the integer categories reachable below one million): en, de, nl, it, es, tr, fr, pt — `one other`; pl, ru — `one few many other`; ar — `zero one two few many other`; he — `one two other`; ja, zh-Hans, ko — `other`. A category not required for the language is refused (catches copy-paste from English into Japanese).
- Placeholders of every message in every language equal English's by name; plural-ness equals English's.

### 4. What `gen.mjs` writes (`npm run i18n:gen`; `--check` exits 1 listing stale paths)
- For each shipped row: `<android-qualifier>/strings.xml` from that catalogue merged over English (an incomplete catalogue still renders; the check fails it separately). Non-plural message → `<string name="key">`; arguments numbered in English's order of first appearance → `%1$s` (a `{x, number}` or the plural count → `%N$d`); whole-message plural → `<plurals name="key">` with one `<item quantity="…">` per category, `#` → `%N$d` for the count's index. Escaping: `&`→`&amp;`, `<`→`&lt;`, `>`→`&gt;`, `\`→`\\`, `"`→`\"`, `'`/`’` unchanged for `’`, ASCII `'`→`\'`, newline → `\n`, leading/trailing space preserved with ` `. The header comment `<!-- generated by ui/web/scripts/i18n/gen.mjs from ui/web/src/i18n/<tag>.json; do not edit -->`.
- `en-XA.json` (pseudo: every literal run accented by a fixed map `a→á e→é i→í o→ó u→ú A→Á c→ç n→ñ s→š y→ý`, padded with `·` to 140 % of its length (ceil), wrapped in `[` `]`; arguments, `#` and plural syntax untouched) and `ar-XB.json` (every literal run wrapped in U+202E … U+202C).
- `app/androidApp/src/main/res/xml/locales_config.xml` listing the shipped non-dev tags; `SupportedLocales.kt` (`val SUPPORTED_LOCALES: List<SupportedLocale>` with `tag`, `name`, `rtl`, in table order, dev rows only `if (BuildFlags.debug)` — Task 6 names the flag); for each `ios` lproj of a shipped row `app/iosApp/taldro/<lproj>.lproj/InfoPlist.strings` from the `ios_*` keys (`"NSCameraUsageDescription" = "…";`, the mapping is a constant table in `gen.mjs`: `ios_camera_usage`, `ios_nfc_usage`, `ios_photo_library_add_usage`, plus `CFBundleDisplayName` = `taldro` literal).

### 5. What `check.mjs` enforces (`npm run i18n:check`, wrapped by `scripts/i18n-check.sh`)
Always: key shape; every shipped catalogue has exactly English's keys (missing and extra both fail, metadata excepted); placeholders and plural categories per Decided question 3; ICU subset; `gen.mjs --check`; every `<tag>.json` has a `locales.json` row; `api/src/i18n.rs`'s `TAGS` array equals the non-dev tags of `locales.json`; every `api/src/mail/templates/<tag>/` has the four files and `strings.json` has English's keys and placeholders (`{{link}}`, `{{ttl}}`, `{{display_name}}` exactly once each in every body). **Strict mode** — on when `ui/web/i18n-pending.txt` and `app/shared/i18n-pending.txt` are both absent (from Task 18 on): every key is used (web: the key appears as a quoted string in `ui/web/src/**/*.{ts,tsx}` outside tests; app: `Res.string.<key>` / `Res.plurals.<key>` in `app/shared/src/*Main`; `ios_*` by the generator); an unprefixed key is used by both clients; a `web_` key is not used by the app and vice versa. Dynamic key construction (`` `error_${code}` ``) is forbidden by review and invisible to the check, so mapping tables list literal keys.

### 6. The web runtime (exact interface; `ui/web/src/i18n/index.ts`)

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

/** The current language's message, English where the catalogue lacks the key. */
export function t(m: Msg | MessageId, values?: Values): string
export function currentTag(): Tag
/** The locale `Intl` formats with: the browser's own tag when its language is the UI language, else the row's `format` or tag. */
export function formatLocale(): string
/** Loads `<tag>.json` (dynamic import via `import.meta.glob('./*.json')`), swaps the instance, sets `<html lang dir>`, notifies. */
export function setLanguage(tag: Tag): Promise<void>
export function useLanguage(): Tag // useSyncExternalStore over the module state
/** `localStorage['taldro.lang']`, read/write in try/catch; null = automatic. */
export function storedChoice(): Tag | null
export function storeChoice(tag: Tag | null): void
```
`I18nProvider` (inside `QueryClientProvider`) renders children with `key={useLanguage()}` so a switch re-renders the tree (the query cache survives) and wraps react-intl's `IntlProvider` for any `Formatted*`. Boot order in `main.tsx`: `storedChoice()` ?? `negotiate(navigator.languages)` ?? `en`, awaited before the first render (English is bundled; others are one chunk each). `adoptAccountLocale(me)`: when `me.locale` is a shipped tag and differs from `currentTag()`, `storeChoice` + `setLanguage`. Choosing in Settings: `storeChoice(tag)`, `setLanguage(tag)`, `PATCH /me {locale: tag}` (Automatic → `storeChoice(null)`, negotiate, `PATCH {locale: null}`); a failed PATCH keeps the local choice and shows the existing error banner. The ESLint guard: `formatjs/no-literal-string-in-jsx` as `error` (props `label|title|placeholder|description|aria-label|alt|confirmLabel|cancelLabel|message` included) plus `no-restricted-syntax` for string and template literals containing a word of two letters followed by a space in `src/**/*copy.ts`/`*Copy.ts` and in `t()`-free `.tsx` (`className`, `data-testid`, `href`, `type`, `name`, `id`, `key`, `to`, `rel`, `target` attributes excepted); files listed in `ui/web/i18n-pending.txt` are excluded through the config's `ignores` for these two rules only.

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
suspend fun UiText.load(): String // getString / getPluralString, for notifications, share sheets, speech

// LocaleTag.kt
/** The resolved UI locale as a BCP 47 tag (Android: LocalConfiguration.locales[0]; iOS: NSLocale.preferredLanguages[0]). */
@Composable expect fun currentLocaleTag(): String

// platform/LocalePreference.kt — shaped like ThemePreference
expect class LocalePreference {
    /** The explicit choice, or null for "Automatic". */
    fun get(): String?
    /** Persists, applies (Android 33+: LocaleManager.applicationLocales; below: the stored tag, applied by MainActivity.attachBaseContext and a recreate(); iOS: AppleLanguages, effective on next launch). */
    fun set(tag: String?)
}

// Formats.kt — pure over a tag, so tests pin output without a device
object Formats {
    fun date(instant: Instant, localeTag: String, now: Instant, zone: TimeZone): String   // "4 Mar" / "4 Mar 2025": skeleton dMMM / dMMMy
    fun relative(instant: Instant, localeTag: String, now: Instant, zone: TimeZone): String // CLDR relative units, same thresholds as today's Dates.kt
    fun count(n: Long, localeTag: String): String
    fun money(minor: Long, currency: String, localeTag: String): String
}
```
`PlatformFormat` actuals: Android `android.icu.text.DateTimePatternGenerator.getBestPattern("dMMM"/"dMMMy")` + `SimpleDateFormat`, `android.icu.text.RelativeDateTimeFormatter`, `android.icu.text.NumberFormat` (currency instance, fraction digits from the existing currency table); iOS `NSDateFormatter.dateFormatFromTemplate`, `NSRelativeDateTimeFormatter`, `NSNumberFormatter`. `TaldroClient`'s `defaultRequest` sets `Accept-Language` to the current UI tag (read per request from a provider, so a switch applies without a new client). On boot after `/me`, a non-null `me.locale` different from `LocalePreference.get()` is adopted (`set`), the web's rule. The Settings row lists "Automatic" plus `SUPPORTED_LOCALES` names; choosing calls `set` and `PATCH /me {locale}`; iOS shows `app_settings_language_restart` under the row after a change.

### 8. Formatting rules (both clients)
Dates `dMMM` this year, `dMMMy` otherwise, in `formatLocale`; relative times keep today's thresholds (just now < 45 s, minutes, hours, yesterday/tomorrow by calendar day, days < 7, then the date) and take the words from CLDR (`Intl.RelativeTimeFormat` with `numeric: 'auto'`; `RelativeDateTimeFormatter`) — "just now" is the catalogue key `time_just_now`. Counts `Intl.NumberFormat` / ICU (English output changes from `18 432` to `18,432`; the plan copy tests change with it). Money: currency style, fraction digits from `minorDigits(currency)`; parsing (`textToMinor`) accepts both `,` and `.` as the decimal mark when exactly one of them is present after the last group, as today plus `,`. Item numbers (`#42`), tag codes and serials are never localised. Turkish: no `uppercase()`/`toUpperCase()` on any text; CSS `text-transform` follows `<html lang>`. CJK: `letter-spacing: normal` under `:lang(ja), :lang(zh), :lang(ko)`.

### 9. The API (exact)
Migration `api/migrations/0027_user_locale.sql`:
```sql
-- Per-account language (docs/superpowers/specs/2026-09-16-localisation-design.md). Additive: a nullable
-- column; null means "follow the device or browser". Any well-formed tag is stored, so a new language
-- never needs a migration; the API only reads the languages it has words for.
alter table users add column locale text
  constraint users_locale_shape check (
    locale is null or (char_length(locale) <= 35
      and locale ~ '^[a-z]{2,3}(-[A-Z][a-z]{3})?(-([A-Z]{2}|[0-9]{3}))?$'));
```
`UserDto` gains `pub locale: Option<String>` (every `UserDto` construction and query that builds one selects `u.locale`). `UpdateMeRequest`:
```rust
#[derive(Debug, Default, Deserialize, utoipa::ToSchema)]
pub struct UpdateMeRequest {
    /// Trimmed; no control characters. Absent leaves the name alone.
    #[serde(default)]
    #[schema(min_length = 1, max_length = 100)]
    pub display_name: Option<String>,
    /// BCP 47 tag for mails and AI drafts; null = follow the device. Absent leaves it alone.
    #[serde(default)]
    #[schema(value_type = Option<String>, max_length = 35, example = "de")]
    pub locale: crate::items::model::Patch<String>,
}
```
An empty object is a 200 no-op. A tag failing the same regex → `422`, field `locale`, code `invalid`. `FieldError` gains `code: FieldCode` (`required | too_short | too_long | out_of_range | control_characters | invalid`, snake_case) and `min`/`max: Option<i64>` (omitted when null); `Validator::text` → `required` (empty with `min ≥ 1`) / `too_short` (`min`) / `too_long` (`max`); `long_text` → `too_long`; `range_i32` → `out_of_range` (both); `no_nul`/`no_control` → `control_characters`; `fail` and every direct construction → `invalid`. `message` stays English.

`api/src/i18n.rs`: `pub enum Locale { En, De, Fr, Es, It, Pt, Nl, Pl, Ru, Tr, Ja, ZhHans, Ko, Ar, He }` (`Serialize/Deserialize/ToSchema`, `#[serde(rename_all = "lowercase")]` with `#[serde(rename = "zh-Hans")]` on `ZhHans`), `pub const TAGS: [&str; 15]`, `Locale::ALL`, `as_tag()`, `english_name()` (the `english` column of Decided question 1), `negotiate(...)`, `parse_accept_language(&str) -> Vec<&str>`, and the extractor `RequestLocale(pub Locale)`: authenticated → the account's `locale` if it negotiates, else `Accept-Language`, else `En`; anonymous → `Accept-Language`, else `En`. The UI proxy forwards `Accept-Language` already (its strip list does not name it; Task 2 adds a test that proves it).

Mail: `Outgoing` gains `pub fallback: Locale` (the caller's `RequestLocale`); `send_link` reads the recipient's `users.locale` and uses it when it negotiates, else `fallback`. Texts: `api/src/mail/templates/<tag>/{verify,reset,email_change}.txt` (bodies with `{{display_name}}`, `{{link}}`, `{{ttl}}`) and `strings.json` `{"subject_verify","subject_reset","subject_email_change","ttl_second","ttl_minute","ttl_hour","ttl_day"}` where each `ttl_*` is an object category → text with `{n}`. `SUBJECT_PREFIX` stays `[taldro] `. `template::texts(locale)` `include_str!`s the languages that exist and returns English for the rest. Plural categories for `format_ttl` (`api/src/mail/plural.rs`, exact):
```rust
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Category { Zero, One, Two, Few, Many, Other }

/// CLDR cardinal category of a non-negative integer, for the fifteen languages taldro ships.
pub fn category(locale: Locale, n: u64) -> Category {
    use Category::*;
    let (m10, m100) = (n % 10, n % 100);
    match locale {
        Locale::Ja | Locale::ZhHans | Locale::Ko => Other,
        Locale::Fr | Locale::Pt => if n <= 1 { One } else { Other },
        Locale::Pl => if n == 1 { One }
            else if (2..=4).contains(&m10) && !(12..=14).contains(&m100) { Few } else { Many },
        Locale::Ru => if m10 == 1 && m100 != 11 { One }
            else if (2..=4).contains(&m10) && !(12..=14).contains(&m100) { Few } else { Many },
        Locale::Ar => match n { 0 => Zero, 1 => One, 2 => Two, _ if (3..=10).contains(&m100) => Few,
            _ if (11..=99).contains(&m100) => Many, _ => Other },
        Locale::He => match n { 1 => One, 2 => Two, _ => Other },
        _ => if n == 1 { One } else { Other },
    }
}
```
A missing category in a `strings.json` falls back to `other` (the check prevents it).

### 10. The AI draft language (exact)
`draft::request(photo: &Photo, locale: Locale) -> Completion<'_>`; `prompt::SYSTEM` unchanged; `user` is `prompt::USER` for `En` (byte-identical, so the eval baseline holds) and otherwise `prompt::user_in(locale)`, a `LazyLock<[String; 15]>` of:
`Draft the inventory item in this photograph. Write the name, the description, the property values and the tags in {english_name}. Property keys stay lowercase English words; the brand property is spelled as it is on the thing.`
The draft handler takes `RequestLocale`; `ai_eval` gains `--lang <tag>` (default `en`). `NO_BRAND` and `LOCATION_KEYS` gain each language's words (whole-value, lowercase; at least: fr `inconnu`, `inconnue`, `aucune`, `sans marque`, `générique`; es `desconocida`, `desconocido`, `ninguna`, `sin marca`, `genérica`; it `sconosciuto`, `nessuna`, `senza marca`, `generico`; pt `desconhecida`, `nenhuma`, `sem marca`, `genérica`; nl `onbekend`, `geen`, `geen merk`, `merkloos`; pl `nieznana`, `brak`, `bez marki`; ru `неизвестно`, `нет`, `без бренда`; tr `bilinmiyor`, `yok`, `markasız`; ja `不明`, `なし`, `ノーブランド`; zh-Hans `未知`, `无`, `无品牌`; ko `알 수 없음`, `없음`, `노브랜드`; ar `غير معروف`, `لا يوجد`, `بدون علامة`; he `לא ידוע`, `אין`, `ללא מותג`), grouped by language with one comment line each. Ask is untouched (it answers in the question's language); find-by-photo keeps naming in the inventory's wording.

### 11. Translation rules (all batches)
Claude translates from `en.json` and the glossary. Address: de `du` (as the store listing), fr `vous`, es `tú` (neutral, no voseo), it `tu`, pt Brazilian `você`, nl `je`, pl informal `ty`, ru `вы`, tr `siz`, ja polite `です/ます`, zh-Hans `你`, ko `해요체`, ar and he gender-neutral constructions where possible, else the plural imperative. Kept untranslated: `taldro` (always lowercase), plan names `Free`, `Home`, `Teams`, `Enterprise`, `NFC`, `QR`, `AI` (ja/zh/ko may write `AI` as is), units in item data. Every non-German catalogue carries `"_machine_translated": true`. German: `"_machine_translated": false` and `"_review"` set after a second agent's full read (Task 21). Labels on buttons and tabs stay within 1.6× the English length where the language allows; a longer one is a layout fix (Task 18's rule), not a shorter translation. Glossary: `docs/i18n/glossary.md` has an English section (term, meaning, never-translate list) from Task 3 and one `## <tag>` section per language, term → translation → why, appended by its batch.

### 12. Demo, store, site
Demo (Task 27): the request's `lang` becomes `Locale` (fifteen values); a guest row gets `users.locale = lang` and `display_name` from the template's new `guest_name`; every language has `api/assets/demo/inventory.<tag>.json` (same tree, same photos and the English tag codes, so the review QR codes in `docs/store/review/` open the box in every language; only `de` keeps its own codes); the landing's picker lists every shipped language by endonym, defaulting to the current UI language, and choosing it switches the UI at once; the ended screen's restart keeps the language (the stored choice survives the logout). Store (Task 28): every `play`/`appstore` code of Decided question 1 gets the listing files the English one has, within `check-lengths.sh` limits; pt-BR/pt-PT and es-ES/es-419(es-MX) share one text. Screenshots (Task 29): Android for every play code; iOS for every appstore code when the Mac job is available, else App Store's fallback to en-US (stated in `docs/store/README.md`). Site (Task 30): `/` stays English (`x-default`); `/<tag>/`, `/<tag>/faq` and a per-language 404 for the fourteen others; hreflang alternates on every page and in `sitemap.xml`; a footer language list (links, no script — the CSP allows none); the "More languages" promise removed; legal pages (`impressum`, `privacy`, `delete-account`) stay DE + EN and every language links to them; page images stay the English ones with translated `alt` (per-language images are a follow-up issue Task 30 files).

---

## Task 1: A — `users.locale`, `PATCH /me`, field codes

**Files:** create `api/migrations/0027_user_locale.sql`, `api/tests/me_locale.rs`; modify `api/src/{error.rs,validate.rs,auth/dto.rs,auth/handlers.rs}` and every query building a `UserDto` (login, register, `fetch_user`, demo session), `api/.sqlx/`.

**Interfaces:** Decided question 9 (migration, `UserDto.locale`, `UpdateMeRequest`, `FieldError`, `FieldCode`, the `Validator` mapping).

**Tests:** `me_locale.rs`: `a_new_account_has_no_locale` (register → `locale: null`); `set_and_clear` (PATCH `{locale:"de"}` → `"de"`; `{locale:null}` → `null`); **`a_name_change_keeps_the_locale`** (MA2); **`a_malformed_tag_is_422_with_code_invalid`** (MA1; `"DE"`, `"german"`, 36 chars, `"de-"` each → 422 `field=locale code=invalid`); `zh_hans_and_es_419_are_accepted`; `an_empty_patch_is_a_no_op`; `the_display_name_rules_still_hold` (`""` → `code=required`, 101 chars → `too_long max=100`). `validate::tests::too_long_carries_code_and_max` (MA4), one test per other code.

**Commit:** `feat(api): users.locale, PATCH /me locale, field error codes` — the paths above.

---

## Task 2: A — `i18n.rs`, `RequestLocale`, the contract; gate; merge

**Files:** create `api/src/i18n.rs`, `docs/i18n/negotiation-cases.json`, `scripts/mut-i18n-a.sh`; modify `api/src/lib.rs` (module), `api/src/openapi.rs` (the `Locale` schema), `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, the web and app call sites of `PATCH /me` that the now-optional `display_name` changes (pass it as before), `ui/server/tests/proxy.rs` (or the proxy test file that covers forwarding).

**Interfaces:** Decided questions 2 and 9 (`Locale`, `TAGS`, `ALL`, `negotiate`, `parse_accept_language`, `RequestLocale`).

**Tests:** `i18n::tests`: every vector of `negotiation-cases.json` (`include_str!("../../docs/i18n/negotiation-cases.json")` in the test module); `accept_language_orders_by_q` (`"fr;q=0.5, de, en;q=0"` → `["de","fr"]`); **`account_beats_accept_language`** (MA3: account `de`, header `fr` → `De`); `anonymous_uses_the_header`; `garbage_is_english`. Proxy: `accept_language_reaches_the_api` (a stub upstream echoes the header).

**Steps:** `mise run api:openapi`, `mise run ui:client`, `mise run app:client` on w0, apply; MA1–MA3 in one call (red); API gate; web gate; app gate; `gh pr diff --name-only` = Tasks 1–2's paths. Merge.

**Commit:** `feat(api): the Locale contract and RequestLocale` — the paths above.

---

## Task 3: I — locales, the English seed, generator, check, CI, glossary, spec, CLAUDE.md

**Files:** create `ui/web/src/i18n/{locales.json,en.json}`, `ui/web/scripts/i18n/{icu.mjs,gen.mjs,check.mjs,pseudo.mjs,plural.mjs}`, `ui/web/test/i18n/{gen.test.ts,check.test.ts}` + `ui/web/test/i18n/fixtures/**`, `scripts/i18n-check.sh`, `docs/i18n/glossary.md`, `scripts/mut-i18n-i.sh`; generated `ui/web/src/i18n/{en-XA,ar-XB}.json`, `app/shared/src/commonMain/composeResources/{values,values-en-rXA,values-ar-rXB}/strings.xml`, `app/androidApp/src/main/res/xml/locales_config.xml`, `app/shared/src/commonMain/kotlin/com/taldro/app/i18n/SupportedLocales.kt`, `app/iosApp/taldro/en.lproj/InfoPlist.strings`; modify `ui/web/package.json` (`"i18n:gen": "node scripts/i18n/gen.mjs"`, `"i18n:check": "node scripts/i18n/gen.mjs --check && node scripts/i18n/check.mjs"`, the parser dependency), `ui/web/package-lock.json`, `.github/workflows/ci.yml`, `CLAUDE.md`, `docs/superpowers/specs/2026-09-16-localisation-design.md`.

**Behaviour:** Decided questions 1, 3, 4, 5. `en.json` seed: `_machine_translated: false`; `common_save` "Save", `common_cancel` "Cancel", `common_delete` "Delete", `common_close` "Close", `common_back` "Back", `common_retry` "Try again", `common_loading` "Loading…", `common_done` "Done", `settings_language` "Language", `settings_language_automatic` "Automatic", `settings_language_help` "taldro’s mails and AI drafts use this language too.", `app_settings_language_restart` "Restart taldro to see the new language.", `time_just_now` "just now", `ios_camera_usage`, `ios_nfc_usage`, `ios_photo_library_add_usage` (the three strings copied verbatim from `app/iosApp/taldro/Info.plist`). CI: the `changes` filter's `ui` line also matches `^app/shared/src/commonMain/composeResources/|^app/iosApp/taldro/[^/]*\.lproj/|^app/androidApp/src/main/res/xml/locales_config\.xml$|^api/src/mail/templates/|^api/src/i18n\.rs$|^docs/i18n/|^scripts/i18n-check\.sh$`; the `ui` job runs `scripts/i18n-check.sh` after `npm ci`. `scripts/i18n-check.sh`: `cd "$(dirname "$0")/../ui/web" && npm run --silent i18n:check`. `CLAUDE.md` "Working here" gains: "Every user-facing string is a key in `ui/web/src/i18n/en.json` (the one wording table of both clients, `docs/superpowers/plans/2026-10-17-localisation.md` Decided question 3); a PR that adds or changes a message changes it in every catalogue present and runs `npm run i18n:gen`; `scripts/i18n-check.sh` is the gate." The spec gets a section `## Revision 2026-10-17` stating: wave 2 (ar, he) is in scope with RTL; the JSON catalogue is the single source and `strings.xml` is generated; German is reviewed by a second agent, not the owner (owner delegated); mail language = `users.locale` → `Accept-Language` → en; `FieldError.code`; Chinese = Simplified for every `zh*`; Portuguese = Brazilian; demo, store and site are localised; and a pointer to this plan's Decided questions for the rest.

**Tests:** `gen.test.ts`: a fixture catalogue with a plain string, two arguments, a plural, an apostrophe, `&`, a newline → the exact XML lines; **`a changed value is stale`** (MI3); `select is refused` (MI5); `=0 is refused`; `pseudo keeps placeholders` (`{count, plural, one {# item} other {# items}}` keeps `{count, plural,` and `#`); `the argument order follows English` (a German message with `{b}` before `{a}` → `%2$s … %1$s`). `check.test.ts`: **`a missing key fails`** (MI1), `an extra key fails`, `a renamed placeholder fails` (MI4), **`polish without few fails`** (MI2), `japanese with one fails`, `metadata is ignored`, `a catalogue without a locales row fails`, `api TAGS must equal locales.json`.

**Steps:** MI1–MI3 in one call (red); web gate; `scripts/i18n-check.sh`; app gate (the generated `values/strings.xml` compiles into `Res`; Task 6 wires it, so here `mise run app:check` only proves nothing broke); `gh pr diff --name-only` = this task's paths. Merge.

**Commit:** `feat(i18n): one catalogue, its generator and its check` — the paths above.

---

## Task 4: IW — the web runtime, negotiation, formatting, the guard

**Files:** create `ui/web/src/i18n/{index.ts,negotiate.ts,I18nProvider.tsx,testing.ts}` + `negotiate.test.ts`, `I18nProvider.test.tsx`, `ui/web/test/i18n/guard.test.ts` + fixture, `ui/web/i18n-pending.txt`; modify `ui/web/{package.json,package-lock.json,eslint.config.js,index.html,src/main.tsx,src/App.tsx,test/setup.ts}`, `ui/web/src/lib/format.ts` (+ test), `ui/web/src/routes/receipts/money.ts` (+ test), `ui/web/src/plan/copy.ts` (`formatCount` only, + its test lines).

**Interfaces:** Decided questions 2, 6, 8. `formatDate(iso, now?)`, `formatRelative(iso, now?)`, `formatDateTime(iso, fallback?)`, `formatCount(n)`, `formatMoney(minor, currency)` keep their signatures and read `formatLocale()`.

**Behaviour:** `i18n-pending.txt` lists, one path per line, every non-test `.ts`/`.tsx` under `ui/web/src` that the two guard rules flag on this commit (generated by running ESLint once with the rules on; committed sorted). `index.html` keeps `lang="en"`; `setLanguage` updates it.

**Tests:** `negotiate.test.ts`: every vector (MW1). `I18nProvider.test.tsx`: `switching re-renders in German` (a fixture `de` catalogue), `html lang follows`, `a missing key falls back to English`. `format.test.ts`: `date in en-GB` `"4 Mar"`, `en-US` `"Mar 4"`, `de` `"4. März"`; `relative` `"2 days ago"` / `"vor 2 Tagen"`; `JPY has no decimals` (MW4: `formatMoney(1234, 'JPY')` in `en` → `"¥1,234"`); `EUR in de` → `"12,34 €"`. `money.test.ts`: `"12,34"` and `"12.34"` both parse to 1234 for EUR. `guard.test.ts`: **`the guard flags a literal`** (MW3: ESLint API over a fixture `<Button>Save now</Button>` reports `formatjs/no-literal-string-in-jsx`; decisive: the fixture is not in pending and no other rule reports it), `className is not flagged`, `a pending file is not flagged`.

**Commit:** `feat(ui): i18n runtime, Intl formatting, the literal guard` — the paths above.

---

## Task 5: IW — the language setting; gate; merge

**Files:** create `ui/web/src/i18n/LanguageSetting.tsx` + test, `scripts/mut-i18n-iw.sh`; modify `ui/web/src/routes/account/AccountPage.tsx` (+ test), `ui/web/src/routes/account/useAccount.ts` (the PATCH), the `me` query's success path (where `qk.me()` is fetched) for `adoptAccountLocale`, `ui/web/src/test/{handlers.ts,fixtures.ts}` (`locale: null` on the fixture user).

**Behaviour:** Decided question 6's choosing and adopting rules. The row sits on the account page above the AI card: label `settings_language`, a Mantine `Select` with "Automatic" first and every shipped, non-dev language by endonym (dev rows only when `import.meta.env.DEV`), help `settings_language_help`.

**Tests:** `LanguageSetting.test.tsx`: `choosing German patches and switches` (MSW sees `{locale:"de"}`; the page shows the German fixture text; storage holds `de`); `Automatic clears` (`{locale:null}`, storage cleared); **`a fresh browser takes the account's language`** (MW2); `a failed patch keeps the choice and says so`; `dev rows hidden in production`.

**Steps:** MW1–MW3 in one call (red); web gate; `gh pr diff --name-only` = Tasks 4–5's paths. Merge.

**Commit:** `feat(ui): language setting, synced with the account` — the paths above.

---

## Task 6: IA — the app runtime, formatting, the guard, the header

**Files:** create `app/shared/src/commonMain/kotlin/com/taldro/app/i18n/{UiText.kt,Formats.kt,LocaleTag.kt,PlatformFormat.kt,Negotiate.kt}`, their `androidMain`/`iosMain` actuals, `app/shared/src/androidUnitTest/kotlin/com/taldro/app/i18n/{NoLiteralStringsTest,CatalogueResolvesTest,FormatsTest,NegotiationTest}.kt`, `app/shared/i18n-pending.txt`; modify `app/shared/build.gradle.kts` (`compose.resources { publicResClass = true; packageOfResClass = "com.taldro.app.resources"; generateResClass = always }`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/Dates.kt` (delegates to `Formats`, keeps its call signatures with an added `localeTag` parameter; composable wrappers read `currentLocaleTag()`), `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt` (+ `TaldroClientTest`), the existing `Dates` tests (move the exact-wording ones into `FormatsTest` with explicit tags).

**Interfaces:** Decided question 7 (`UiText`, `currentLocaleTag`, `Formats`, `PlatformFormat`); `fun negotiate(candidates: List<String>): String?` (Decided question 2, used for the header when no override). `BuildFlags.debug` (an `expect val` if none exists) gates dev rows.

**Behaviour:** `NoLiteralStringsTest` scans `app/shared/src/commonMain/kotlin/**.kt` except `api/generated/**`, `ui/TestTags.kt`, `ui/theme/**` and paths in `i18n-pending.txt`; it fails on a line matching `(Text|text|label|title|placeholder|contentDescription|message|confirmLabel|dismissLabel|heading|body|subtitle)\s*[=(]\s*"[^"]*\p{L}{2}` or, in any `*Copy.kt`, any string literal containing `\p{L}{2,}\s\p{L}`; a line ending in `// i18n: not copy` is skipped (the reason is in the comment). `i18n-pending.txt` lists every file the guard flags on this commit.

**Tests:** **`NoLiteralStringsTest.flags_a_text_literal`** (MAp1: the scanner on an in-memory sample `Text("Save now")` under `ui/screens/X.kt` reports it; decisive: the real-tree assertion is a separate test, so a skipping guard cannot pass the sample) and `the_tree_is_clean`. `CatalogueResolvesTest` (Robolectric, `values` + `values-en-rXA`): `common_save` → `"Save"`, under `en-XA` → `"[Sávé··]"` (4 letters padded to ceil(5.6) = 6); a plural with 1 and 5. `FormatsTest`: **`date_in_german`** (MAp4) `"4. März"`, `en-GB` `"4 Mar"`, `relative_in_russian` (`"2 дня назад"`), `money_jpy`, `count_de` (`"18.432"`). `NegotiationTest`: every vector. **`TaldroClientTest.sends_accept_language`** (MAp2: MockEngine sees `Accept-Language: de` when the provider returns `de`).

**Commit:** `feat(app): i18n runtime, ICU formatting, the literal guard, Accept-Language` — the paths above.

---

## Task 7: IA — the language row, Android and iOS locale plumbing; emulator; gate; merge

**Files:** create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/LocalePreference.kt` + `androidMain`/`iosMain` actuals, `app/shared/src/androidUnitTest/kotlin/com/taldro/app/i18n/LocaleSettingTest.kt`, `scripts/mut-i18n-ia.sh`; modify `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt` (the row only), its view model, the DI module that builds preferences, the `/me` load path (adopt rule), `app/androidApp/src/main/AndroidManifest.xml` (`android:localeConfig="@xml/locales_config"`), `app/androidApp/src/main/kotlin/com/taldro/app/android/MainActivity.kt` (`attachBaseContext` for API < 33), `app/iosApp/taldro/Info.plist` (`CFBundleLocalizations` = the shipped ios lprojs, written by `gen.mjs` from now on — extend `gen.mjs` to rewrite that array between two marker comments, with its test), `app/iosApp/project.yml` (the `*.lproj` resources), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (`SETTINGS_LANGUAGE`, `SETTINGS_LANGUAGE_OPTION_PREFIX`, appended to `all` per the file's header).

**Behaviour:** Decided question 7. The row sits in Settings above Theme; a bottom sheet lists Automatic + languages (endonyms); choosing applies immediately on Android (33+: `LocaleManager`; below: store, `recreate()`), stores, and PATCHes; on iOS stores, sets `AppleLanguages`, PATCHes and shows the restart line.

**Tests:** **`LocaleSettingTest.choice_is_persisted_and_patched`** (MAp3: a fake `LocalePreference` backed by a map that survives a new view model, and a MockEngine that sees `PATCH /me {"locale":"de"}`; decisive: the second view model reads `de` only from the store); `automatic_patches_null`; `account_locale_is_adopted_on_load`; `a_failed_patch_keeps_the_choice`.

**Steps:** MAp1–MAp3 in one call (red); app gate; emulator once: Settings → Language → Deutsch → the row reads "Deutsch" after the recreate and `/me` shows `locale: "de"` (only `settings_*` keys exist in German at this point — use the `en-XA` row in the debug build to see every string change); `gh pr diff --name-only` = Tasks 6–7's paths. Merge.

**Commit:** `feat(app): language row, per-app language on Android, iOS localisations` — the paths above.

---

## Task 8: S — mails in the recipient's language

**Files:** create `api/src/mail/plural.rs`, `api/src/mail/templates/en/{verify.txt,reset.txt,email_change.txt,strings.json}` (moved from `api/src/mail/templates/*.txt`, subjects and ttl units from `template.rs` verbatim), `api/tests/mail_locale.rs`; delete `api/src/mail/templates/{verify,reset,email_change}.txt`; modify `api/src/mail/{mod.rs,template.rs}`, the four `send_link` callers (add `RequestLocale` to their handlers).

**Interfaces:** Decided question 9 (`Outgoing.fallback`, `texts(locale)`, `plural::category`), `pub fn render(kind: Kind, locale: Locale, display_name: &str, link: &str, ttl: Duration) -> (String, String)`, `pub fn format_ttl(ttl: Duration, locale: Locale) -> String`.

**Tests:** existing `template` tests with `Locale::En` unchanged in output. `plural::tests`: **`russian`** (MS2: 1 one, 2 few, 5 many, 11 many, 21 one, 22 few, 112 many), `polish` (1 one, 2 few, 5 many, 22 few, 25 many), `arabic` (0 zero … 100 other, 103 few, 111 many), `hebrew`, `french` (0 one, 1 one, 2 other), `japanese` (1 other). `mail_locale.rs` (Mailpit): **`the_account_language_beats_the_header`** (MS1, with a test-only `de` texts fixture registered through `#[cfg(test)]` — decisive because German exists nowhere else at this point), `an_anonymous_reset_uses_the_header_language` (account without locale), `an_unknown_language_is_english`.

**Commit:** `feat(api): mails in the recipient's language` — the paths above.

---

## Task 9: S — the AI draft in the user's language; gate; merge

**Files:** modify `api/src/ai/{draft.rs,prompt.rs,handlers.rs}`, `api/src/bin/ai_eval.rs`; create `scripts/mut-i18n-s.sh`.

**Interfaces:** Decided question 10.

**Tests:** `draft::tests`: **`the_user_turn_names_the_language`** (MS3: `request(&photo, Locale::De).user == "Draft the inventory item in this photograph. Write the name, the description, the property values and the tags in German. Property keys stay lowercase English words; the brand property is spelled as it is on the thing."`), `english_is_unchanged` (`== prompt::USER`); **`no_brand_in_every_language`** (MS4: one value per language row, each dropped; decisive: each row is asserted separately with its language in the message); `location_keys_in_every_language`. Handler test (the existing draft route test with the fake provider): a `de` account's draft request reaches the fake with the German user turn.

**Steps:** MS1–MS4 in one call (red); API gate; `gh pr diff --name-only` = Tasks 8–9's paths. Merge. (One real draft on staging in German after merge is part of Task 31.)

**Commit:** `feat(api): AI drafts in the user's language` — the paths above.

---

## Extraction lanes (Tasks 10–17): the common recipe

Each lane owns a list of files. For each file: every user-visible string (JSX text, the guarded props, toast and banner text, `document.title`, ARIA names, alt text, error sentences, confirm dialogs) becomes a catalogue key (Decided question 3); copy-module constants become `msg('…')` (web) / `Res.string.…` (app) and copy functions return `t(…)` (web) / `UiText` (app); plural-shaped English (`n === 1 ? … : …`, `"${n} items"`) becomes one whole-message plural; dates/numbers/money go through Task 4/6's formatters; then the file leaves `i18n-pending.txt`. Web tests keep asserting English through `testing.ts`'s `t`; app tests assert `UiText`. **App lanes reuse the keys their web twin created** for every string the deleted mapping test paired; a string only the app shows gets `app_`; a `web_` key whose English the app also needs is renamed to the unprefixed key in every catalogue and every web use, in the app PR. A lane adds keys only in its areas plus `common_*` additions. Each lane: MX1 (and MX2 where named) in one call; its gate (web or app); app lanes run their screens' Maestro flows once on the emulator in English; `gh pr diff --name-only` = its files + `ui/web/src/i18n/en.json` + generated files + its pending list + its `scripts/mut-i18n-<lane>.sh`. Commit title `refactor(ui|app): <area> strings into the catalogue`.

## Task 10: W1 — ai and plan (web)

**Files:** `ui/web/src/ai/**` (all non-test files, `copy.ts` first), `ui/web/src/plan/**`, `ui/web/src/routes/ask/**`; their tests. Areas `ai`, `plan`.
**Keys shared with the app:** every constant `AiCopyMappingTest` and `PlanCopyMappingTest` pin (read both files; those keys are unprefixed); the rest of `ai/copy.ts`, `plan/copy.ts` that no Kotlin test pins gets `web_`.
**Tests:** existing suites green with `t(...)`; `copy.test.ts`/`plan/copy.test.ts` assert plural outputs for 0, 1, 2 (`actionsLeft`), and one German line through the fixture.
**MX1:** re-add `'AI draft from photo'` as a literal in `AiAction.tsx` → lint red.

## Task 11: W2 — shell, auth, account, members, invites, demo, errors (web)

**Files:** `ui/web/src/{App.tsx,router.tsx,components/**,auth/**,demo/**,api/errors.ts}`, `ui/web/src/routes/{auth,account,members,invites}/**`; their tests. Areas `common`, `nav`, `error`, `field`, `auth`, `account`, `member`, `invite`, `demo`, `legal`.
**Behaviour:** `api/errors.ts` maps every `ERROR_CODES` entry to `error_<code>` and every known `details.reason` (`demo_disabled`, `demo_full`, `demo_busy`, `ai_allowance_used`, `email_unverified`, `token_expired`, `token_used`, `plan_key_*`, …: read the file and `auth/copy.ts`) to `error_reason_<reason>` through literal `Record` tables; an unknown code shows the server's English `message`. `FieldErrors.tsx` maps `code` (+`min`/`max`) to `field_<code>` with the field's own label; `invalid` shows the server message. `demoCopy.ts` becomes keys (`web_demo_*`; `banner()` → two whole-message keys), `LANG_EN`/`LANG_DE` are removed (Task 27 replaces the picker). `inviteCopy.ts`/`auth/copy.ts` keys pinned by `InviteCopyMappingTest`/`AuthCopyTest` are unprefixed.
**Tests:** existing suites; `errors.test.ts`: **`email_taken in German`** (MX2: with the fixture `de` catalogue the banner reads the German `error_email_taken`; decisive: the server message in the fixture response is English and different), `an unknown code shows the server message`; `FieldErrors.test.tsx`: `too_long names the max`.
**MX1:** re-add `'Try taldro'` in `DemoLanding.tsx`.

## Task 12: W3 — items, place, duplicates, lookup, labels, trash (web)

**Files:** `ui/web/src/routes/{items,lookup,labels,trash}/**`, `ui/web/src/lib/{itemNumber.ts,feedback.ts}` (strings only); their tests. Areas `item`, `place`, `dup`, `lookup`, `label`, `trash`, `time`.
**Keys shared with the app:** those `PlaceCopyMappingTest`, `DuplicateCopyMappingTest`, `TrashCopyMappingTest`, `SheetCopyTest`, `NumberCopyTest` pin.
**MX1:** re-add a literal in `ListPage.tsx`.

## Task 13: W4 — receipts, inventories and import, printers (web)

**Files:** `ui/web/src/routes/{receipts,inventories,printers}/**`; their tests. Areas `receipt`, `import`, `inventory`, `print`.
**Keys shared with the app:** those `ReceiptCopyMappingTest`, `PrintCopyMappingTest`, `ImportCopyTest` pin.
**MX1:** re-add a literal in `ReceiptPage.tsx`.

## Task 14: AP1 — ai, voice, plan (app) — after W1

**Files:** `app/shared/src/commonMain/kotlin/com/taldro/app/{ai/AiCopy.kt,ai/VoiceCopy.kt,plan/PlanCopy.kt}`, `ui/screens/{AskScreen,ThreadsScreen,DraftScreen,FindPanel,PlanScreen,PlanBlock}.kt`, `ui/components/{AiConsentDialog,DraftedChip,DraftedMark,MeaningRow,ProposalCard}.kt`, the AI and plan view models under `vm/`; delete `commonTest/.../ai/AiCopyMappingTest.kt`, `commonTest/.../plan/PlanCopyMappingTest.kt`; rewrite `AiCopyTest`, `VoiceCopyTest`, `PlanCopyTest` to assert `UiText`. Speech output (`Speaker`) uses `UiText.load()`.
**MX1:** re-add `Text("Ask AI")` in `AskScreen.kt` → `NoLiteralStringsTest.the_tree_is_clean` red.

## Task 15: AP2 — shell, auth, settings, members, errors (app) — after W2

**Files:** `auth/AuthCopy.kt`, `vm/InviteCopy.kt`, create `net/ErrorMessages.kt` (`fun TaldroError.toUiText(): UiText`, the web's tables as Kotlin `when`s over the same keys), `ui/screens/{SignInScreen,SettingsScreen,EmailBlock,TokensBlock,MembersScreen,InventoriesScreen,InventoryPickSheet}.kt`, `ui/components/{Breadcrumb,EmptyState,ErrorBanner,ErrorLine,HoldToConfirm,LegalLinks,QueuedChip,ScreenHeader,ToggleRow,VerificationBanner,DashedPanel,ProgressHairline}.kt`, `ui/nav/**`, `ui/TaldroApp.kt`, the matching view models; delete `InviteCopyMappingTest.kt`; rewrite `AuthCopyTest`.
**Tests:** **`ErrorMessagesTest.email_taken_is_a_key`** (MX2: `UiText.Str(Res.string.error_email_taken)`, not `Raw(message)`), `unknown_code_is_raw_server_message`, `field_too_long_carries_max`.
**MX1:** re-add a literal in `SignInScreen.kt`.

## Task 16: AP3 — items, browse, scan, lookup, labels, trash (app) — after W3

**Files:** `ui/screens/{SheetCopy,HomeScreen,BrowseScreen,HubScreen,ItemScreen,PhotoScreen,CameraPanel,LookupPanel,StowPanel,ResolveSheet,ScanScreen,LabelsScreen,TrashScreen,DuplicateSurfaces}.kt`, `ui/text/{ItemNumber,TrashCopy,TokenLine,ExportFileName}.kt` (strings only; `NUMBER_SIGN` stays), `ui/components/{ItemCard,ItemRow,ItemNumberBadge,LocateRow,QuantityStepper,TagBadge,ThumbBar,TapeStrip,TapeRowView,ScanStateBloom,TaldroMark}.kt`, `scan/**`, `tape/**`, the matching view models; delete `TrashCopyMappingTest.kt`, `PlaceCopyMappingTest.kt`, `DuplicateCopyMappingTest.kt`; rewrite `SheetCopyTest`, `NumberCopyTest`.
**MX1:** re-add a literal in `ItemScreen.kt`.

## Task 17: AP4 — receipts, import, printing, purchase (app) — after W4

**Files:** `ui/text/ImportCopy.kt`, `print/PrintCopy.kt`, `ui/screens/{ReceiptScreen,PurchaseSection}.kt`, `ui/labels/**`, `print/**`, `job/**`, the matching view models; delete `ReceiptCopyMappingTest.kt`, `PrintCopyMappingTest.kt`; rewrite `ImportCopyTest`.
**MX1:** re-add a literal in `ReceiptScreen.kt`.

---

## Task 18: X — strict mode, the pseudo-locale pass, layout fixes; emulator; gate; merge

**Files:** delete `ui/web/i18n-pending.txt`, `app/shared/i18n-pending.txt`; modify `ui/web/eslint.config.js` (drop the pending `ignores`), `ui/web/scripts/i18n/check.mjs` (+ test) only if strict mode needs a fix, `ui/web/src/styles/*.css` and the screens the pass shows clipped; create `scripts/mut-i18n-x.sh`.

**Behaviour:** both pending lists are empty when this starts (every extraction lane merged); deleting them turns strict mode on (Decided question 5). Fix every key strict mode reports (unused keys deleted; one-client keys renamed with their prefix in every catalogue and use). Run the web screenshot set (`ui/web/src/screenshots`) and the store capture (`docs/store/capture/capture-android.sh en <inv> <out>` with the app's debug build switched to `en-XA` through `adb shell cmd locale set-app-locales com.taldro.app --locales en-XA`) once each; every clipped, overflowing or truncated label is fixed by layout (wrap, `minLines`, flexible widths, `Tooltip` on icon-only buttons), never by shortening copy. CJK `letter-spacing` and the Turkish `uppercase` rule of Decided question 8 are applied here (grep `toUpperCase\|uppercase()` in both clients; replace with display-only CSS `text-transform` or remove).

**Tests:** **`check.test.ts`: `a shared key used by one client fails in strict mode`** (MX3); the full web and app suites.

**Steps:** MX3 (red); web gate; app gate; emulator pass (above), screenshots attached to the PR (before/after for each fix); `gh pr diff --name-only`. Merge.

**Commit:** `feat(i18n): strict catalogue, pseudo-locale layout fixes` — the paths above.

---

## Task 19: RW — right-to-left on the web

**Files:** modify `ui/web/src/i18n/{index.ts,I18nProvider.tsx}` (+ test), `ui/web/src/theme.ts` (Mantine `DirectionProvider`), `ui/web/src/styles/*.css`, components with inline `style` using physical sides, directional icons; create `ui/web/test/i18n/logical-css.test.ts`, `scripts/mut-i18n-rw.sh`; modify `ui/web/eslint.config.js` (`no-restricted-syntax` for `marginLeft|marginRight|paddingLeft|paddingRight|left|right|textAlign: 'left'|'right'` object keys in `.tsx`).

**Behaviour:** `setLanguage` sets `<html dir>` from the row; `DirectionProvider` follows `useLanguage()`. CSS uses logical properties (`margin-inline-start`, `inset-inline-end`, `text-align: start`, `border-inline-start`); chevrons, arrows and "back" icons get class `flip-rtl` (`[dir=rtl] .flip-rtl { transform: scaleX(-1) }`); item numbers, tag codes, URLs and emails render in `<bdi>` / `dir="ltr"`.

**Tests:** **`arabic sets dir rtl`** (MR1, with the `ar-XB` catalogue); **`logical-css.test.ts`** (MR2: scans `src/styles/*.css` for `margin-left|margin-right|padding-left|padding-right|border-left|border-right|(^|[^-])left:|(^|[^-])right:|text-align:\s*(left|right)|float:\s*(left|right)`; fails listing file:line; a `/* rtl: physical */` comment on the line allows it); `an item number stays ltr inside rtl`.

**Steps:** MR1, MR2 (red); web gate; the web screenshot set in `ar-XB`, attached; merge.

**Commit:** `feat(ui): right-to-left layout` — the paths above.

---

## Task 20: RA — right-to-left in the app

**Files:** modify app screens/components using absolute directions; create `app/shared/src/androidUnitTest/kotlin/com/taldro/app/i18n/NoAbsoluteDirectionTest.kt`, `scripts/mut-i18n-ra.sh`.

**Behaviour:** Compose mirrors `start`/`end` by itself (`android:supportsRtl="true"` is set). Replace `Alignment.(Top|Center|Bottom)?(Left|Right)`, `Arrangement.Absolute.*`, `TextAlign.Left/Right`, `Modifier.absolutePadding/absoluteOffset`, and non-mirrored directional icons (`Icons.Default.ArrowBack`, `ArrowForward`, `KeyboardArrowLeft/Right`, `Send`) with `Start`/`End` and `Icons.AutoMirrored.*`; item numbers, tags and URLs wrapped with `BidiFormatter`-equivalent LTR isolation (`⁦…⁩`) via one helper `ltr(text: String)`. Verify on the emulator which of `values-he` / `values-iw` CMP picks for Hebrew and note it in the PR (both stay generated).

**Tests:** **`NoAbsoluteDirectionTest.flags_alignment_left`** (MR3: the scanner on a sample line reports it; separate `the_tree_is_clean`).

**Steps:** MR3 (red); app gate; emulator once in `ar-XB` through the store capture flows, screenshots attached; merge.

**Commit:** `feat(app): right-to-left layout` — the paths above.

---

## Translation batches (Tasks 21–26): the common recipe

For each language of the batch: create `ui/web/src/i18n/<tag>.json` with every key of `en.json` (Decided question 11; metadata first); run `npm run i18n:gen` on w0 and apply (it writes `values-<q>/strings.xml`, `locales_config.xml`, `SupportedLocales.kt`, the `InfoPlist.strings` and `CFBundleLocalizations`); create `api/src/mail/templates/<tag>/` (three bodies + `strings.json`, every `ttl_*` with exactly the language's required categories) and add the language's arm to `template::texts`; append `## <tag>` to `docs/i18n/glossary.md` (every term of the English section). If `main` gained keys since the batch began, rebase and translate the delta before the gate. Steps: MT1 (red) in `scripts/mut-i18n-<batch>.sh`; `scripts/i18n-check.sh`; web gate; app gate; API gate (the mail templates compile); the web screenshot set in each language of the batch and the store capture on the emulator in the batch's first language, attached to the PR; every clipping fixed by layout (Task 18's rule). `gh pr diff --name-only` = the batch's catalogues, generated files, mail directories, `template.rs`, glossary, the mutation script. Commit `feat(i18n): <languages>`.

## Task 21: T1 — German
`de`. Then a second agent (the coordinator dispatches a reviewer) reads `de.json`, the mail texts and the glossary in full against English for correctness, tone (`du`), consistency and truncation risk; its corrections land in the same PR; then `"_review": "full second-agent review, <date>"` and `"_machine_translated": false`.

## Task 22: T2 — French, Spanish, Italian
`fr`, `es`, `it`.

## Task 23: T3 — Portuguese, Dutch, Polish
`pt`, `nl`, `pl` (Polish plurals: one/few/many/other in every plural message).

## Task 24: T4 — Russian, Turkish
`ru`, `tr` (Turkish: check no screen upper-cases text; Task 18 removed it).

## Task 25: T5 — Japanese, Simplified Chinese, Korean
`ja`, `zh-Hans`, `ko` (only `other` in plurals; no spaces inserted around Latin words by rule, follow each language's convention for `AI`/`QR`/`NFC`).

## Task 26: T6 — Arabic, Hebrew (after RW and RA)
`ar` (six categories; Latin digits by the `format` column), `he` (one/two/other). Screenshots: the web set and the emulator capture in both, checked for mirroring, not only text.

---

## Task 27: D — the demo in every language; gate; merge

**Files:** create `api/migrations/NNNN_demo_languages.sql`, `api/assets/demo/inventory.<tag>.json` for fr, es, it, pt, nl, pl, ru, tr, ja, zh-Hans, ko, ar, he, `scripts/mut-i18n-d.sh`; modify `api/assets/demo/inventory.{en,de}.json` (add `"guest_name": "Demo guest"` / `"Demo-Gast"`), `api/src/demo/{mod.rs,session.rs,template.rs}`, `api/tests/{demo_session.rs,demo_template.rs}`, `api/.sqlx/`, `api/openapi.json`, both generated clients, `ui/web/src/api/schema.d.ts`, `ui/web/src/demo/{DemoLanding.tsx,DemoEnded.tsx}` (+ tests), `docs/store/capture/lang.sh`, `docs/store/demo/seed-demo.sh`, `docs/superpowers/specs/2026-10-13-demo-instance-design.md`.

**Behaviour:** Decided question 12. Migration (additive: the old binary inserts `en`/`de`, still allowed):
```sql
-- The demo in every language taldro ships (docs/superpowers/plans/2026-10-17-localisation.md, Task 27).
alter table demo_templates drop constraint demo_templates_lang_check;
alter table demo_templates add constraint demo_templates_lang_check check (lang in
  ('en','de','fr','es','it','pt','nl','pl','ru','tr','ja','zh-Hans','ko','ar','he'));
alter table demo_guests drop constraint demo_guests_lang_check;
alter table demo_guests add constraint demo_guests_lang_check check (lang in
  ('en','de','fr','es','it','pt','nl','pl','ru','tr','ja','zh-Hans','ko','ar','he'));
```
(confirm both constraint names with `\d demo_templates` on w0 first; if they differ, use the real names.) `DemoLang` is replaced by `crate::i18n::Locale` in `DemoSessionRequest.lang` and throughout `template.rs` (one `include_str!`/`LazyLock` per language via a `match`, `ensure_all` over `Locale::ALL`); `TemplateSource` gains `guest_name: String`; the guest insert writes `locale = lang.as_tag()` and `display_name = source(lang).guest_name`; `GUEST_DISPLAY_NAME` is deleted. Each new asset: the English tree translated (names, descriptions, property keys and values, `name` of the inventory, `guest_name`), same `photo` keys, the English tag codes. Web: the landing's picker is a `Select` labelled `web_demo_language` ("Language") over the shipped languages by endonym, default `currentTag()`; choosing calls `setLanguage` + `storeChoice`; Start posts `{lang}`; after 201 `adoptAccountLocale(user)`. `DemoEnded`'s restart keeps `storedChoice()`. `lang.sh`: `lang_vars <tag>` for all fifteen (`BOX_TAG` = `tt-campinggearbox22` except `de`; `ASK_Q` = "Where are the string lights?" translated to match that language's asset name for the lights); `seed-demo.sh` usage names every tag. Demo spec: D3 — `{ "lang": <any shipped language tag> }`, the guest's `users.locale` is that language, so the whole UI and the inventory speak it; D5 — `display_name` is the template's `guest_name` and `locale` is set; Non-goals — strike "a German web UI (…)"; add one line "Languages: every language taldro ships, from `docs/superpowers/plans/2026-10-17-localisation.md`".

**Tests:** `demo_template`: **`every_language_has_a_template`** (MD2: after `ensure_all` there is one row per `Locale::ALL` and each copy has the same item count as English; decisive: the count is compared per language); `every_asset_parses_and_matches_the_english_shape` (same node count and photo keys). `demo_session`: **`the_guest_speaks_the_picked_language`** (MD1: start `ja` → `select locale, display_name from users` = `ja`, the Japanese `guest_name`); `an_unknown_lang_is_422` (MD3, `"xx"`). Web: `DemoLanding.test.tsx` `lists every language`, `picking switches the UI` (German fixture text appears), `starts in Japanese`; `DemoEnded.test.tsx` `restart keeps the language`.

**Steps:** `mise run api:openapi`, both clients on w0; MD1, MD2 (red); API gate; web gate; app gate (client compile); after merge and the next prod release, the coordinator runs `scripts/demo-smoke.sh https://demo.taldro.com` and one Japanese start by hand (Task 31 checklist).

**Commit:** `feat(demo): every language, and the guest speaks it` — the paths above.

---

## Task 28: ST — store listings in every language

**Files:** create `docs/store/play/<code>/{title.txt,short_description.txt,full_description.txt,changelogs/default.txt}` and `docs/store/appstore/<code>/{name.txt,subtitle.txt,promotional_text.txt,description.txt,keywords.txt,release_notes.txt}` for every code of Decided question 1 not yet present; `scripts/mut-i18n-st.sh`, `docs/store/check-lengths.test.sh`; modify `docs/store/README.md` (the code table, the shared-text pairs, the screenshot fallback), `docs/store/check-lengths.sh` only if a new file kind needs a limit.

**Behaviour:** translate `en-US` (de-DE exists: re-read it against the glossary, fix only glossary mismatches); `title`/`name` stay `taldro` plus the translated tagline within 30; `keywords.txt` is comma-separated without spaces, in the language, ≤ 100; CJK counts characters as the stores do (`wc -m`). Same-text pairs are byte-identical copies.

**Tests:** `docs/store/check-lengths.test.sh` (create; add to Files): copies the tree to a temp dir, adds `appstore/xx/subtitle.txt` of 31 characters, and asserts `check-lengths.sh` there exits 1 and prints `TOO LONG 31/30`; then asserts the real tree exits 0. **MST1:** with the subtitle limit raised to 31 the script exits 0 on the fixture, so the test fails (red); nothing else limits subtitles.

**Commit:** `docs(store): listings in every language` — the paths above.

---

## Task 29: SC — screenshots per locale

**Files:** modify `docs/store/capture/{capture-android.sh,capture-ios.sh}` (a `--locale <tag>` that sets the app language — Android `adb shell cmd locale set-app-locales com.taldro.app --locales <tag>`, iOS `simctl launch … -AppleLanguages "(<tag>)" -AppleLocale <tag>` — and seeds through `seed-demo.sh <tag>`), `docs/store/README.md`; create `docs/store/screenshots/{play,appstore}/<code>/` sets.

**Behaviour:** on w0's emulator: for each shipped language, seed its inventory, capture the five shots into each of its play codes (pairs copied). iOS: run on the Mac when available; otherwise leave App Store codes without screenshots (App Store shows en-US) and say so in the README. Look at every set before committing (clipping = a layout bug filed as an issue with the screenshot, not fixed here).

**Commit:** `docs(store): screenshots in every language` — the paths above.

---

## Task 30: SI — the marketing site in every language (k8s repo)

**Precondition:** T1–T6 merged (glossary complete); the coordinator relays the go for the k8s repo.

**Files (k8s, worktree off `origin/main`):** create `clusters/main-ha/apps/taldro-site/site/{index,faq,404}.<tag>.html` for the fourteen non-English tags; modify `site/{index.html,faq.html,404.html,sitemap.xml,site.css}`, `nginx.conf`, `kustomization.yaml` (the new files in a new ConfigMap `taldro-site-pages-i18n`, so `taldro-site-pages` stays under the 1 MiB limit), `taldro-site.yaml` (the new ConfigMap in the projected volume).

**Behaviour:** Decided question 12. Each page: `<html lang="<tag>" dir="<dir>">`, translated `<title>`, meta description, `og:locale`, every visible string and `alt`; `<link rel="alternate" hreflang="<tag>" href="https://taldro.com/<tag>/">` for all fifteen plus `hreflang="x-default"` → `/`, the same set on `faq` pages; the "More languages" `<li>` is removed from every index; a footer `<nav aria-label>` with the fifteen endonyms (`lang` attribute on each link). nginx: `location ~ ^/(de|fr|es|it|pt|nl|pl|ru|tr|ja|zh-Hans|ko|ar|he)/$ { limit_except GET { deny all; } try_files /index.$1.html =404; }`, the same for `/<tag>/faq` → `/faq.$1.html`, `location ~ ^/(…)/ { error_page 404 /404.$1.html; … }`, `/<tag>` → 301 `/<tag>/`. `sitemap.xml` lists every page with `xhtml:link` alternates. RTL pages use the logical CSS already in `site.css` (convert physical properties there). File the follow-up issue `docs(site): localised screenshots on taldro.com`.

**Verification:** `kustomize build clusters/main-ha/apps` renders; after merge and ArgoCD sync, read-only: `curl -s https://taldro.com/de/ | grep -c 'hreflang'` = 16, `curl -sI https://taldro.com/ja/faq` 200, `https://taldro.com/fr/nope` returns the French 404, CSP header unchanged.

**Commit (k8s):** `feat(taldro-site): the site in fifteen languages` — the paths above.

---

## Task 31: G — the whole gate and the checklist

**Files:** none in the tree unless a doc correction is needed (then that file only).

**Steps:** on `main`: API gate, web gate, UI proxy gate, app gate, `scripts/i18n-check.sh`, `docs/store/check-lengths.sh` (one `w0-build` call each, foreground). The Android e2e suite once with the app language German (`mise run app:e2e` after `set-app-locales … de`). On staging: register a test account with the browser in French → the verification mail is French; set German in Settings → a reset mail is German; one AI draft in German names the thing in German. Close #142 with a comment linking this plan and the PRs. PR body checklist:
- [ ] Every must-run mutation of A, I, IW, IA, S, W1–W4, AP1–AP4, X, RW, RA, T1–T6, D, ST recorded red in its PR; the "not run" lists present.
- [ ] `gh pr diff --name-only` (GitLab equivalent for SI) of every PR listed only its paths.
- [ ] `i18n-pending.txt` files gone; strict mode on; all eight `*CopyMappingTest.kt` files deleted.
- [ ] Screenshots in every language attached across T1–T6; no open clipping issue without a link.
- [ ] Staging: French mail, German mail, German draft (above).
- [ ] demo.taldro.com: a Japanese demo shows a Japanese UI and inventory; restart keeps Japanese.
- [ ] taldro.com: `/de/` … `/he/` live with hreflang; the promise gone.
- [ ] Store: listings and Android screenshots in every code; iOS screenshot status stated.

`gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"`, then merge.

---

## Spec coverage

Goals → Tasks 3–7 (infra), 10–17 (every string), 21–26 (languages). First/second wave → Decided question 1; RTL → Tasks 19–20, 26. Translations by Claude, German reviewed, `machine_translated` → Decided question 11, Task 21. Per-user language → Decided question 9, Tasks 1, 5, 7. Shared catalogue, glossary, check script → Decided questions 3–5, Task 3. Literal guards → Tasks 4, 6, 18. Settings → Tasks 5, 7. Pseudo-locale → Task 18. CJK/Turkish → Decided question 8, Task 18. Mail templates per language → Task 8, 21–26. Formatting → Decided question 8, Tasks 4, 6. API errors by code → Tasks 1, 11, 15. AI draft language → Task 9. Demo → Task 27. Store → Tasks 28–29. Site → Task 30. Done-when (every screen, override survives reinstall, hard-coded string fails CI, glossary, e2e in German) → Tasks 18, 21–26, 7, 31.
