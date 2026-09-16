# Localisation for all major languages (both clients)

Design, 2026-09-16. Roadmap issue #142. Architectural: infrastructure once, then languages in batches.

## Goals
Both clients follow the user's language; a first wave of thirteen languages ships together; adding a language is a
catalogue file, not a code change; a hard-coded user-facing string cannot merge.

## Decisions
- **First wave:** en (source), de, fr, es, it, pt, nl, pl, ru, tr, ja, zh-Hans, ko. **Second wave:** ar, he — they
  need right-to-left layout, which is layout work on both clients, not strings.
- **Translations by Claude** from the English source plus one glossary; German reviewed by the owner; every other
  language carries `machine_translated: true` in its catalogue header until a native speaker reviews it (the header
  is shown nowhere in the UI, it is a maintenance marker).
- **Per-user language on the account** (`users.locale`, BCP 47, nullable): set when the user overrides the language
  in Settings, read by the API to render mails (#140's templates get one file per language). Device/browser
  language wins for the UI when no override is stored; the override is stored locally too so the UI does not wait
  for the network.

## Infrastructure
**Shared module (Android, later iOS):** Compose Multiplatform resources — `app/shared/src/commonMain/composeResources/
values/strings.xml` (English) and `values-<lang>/strings.xml`, accessed with `stringResource(Res.string.…)` and
`pluralStringResource(...)` for quantities (Polish and Russian need the `few`/`many` forms). The existing copy tables
(`SheetCopy`, `ItemNumber`'s messages, `ERROR_CODES` counterparts) become lookups into the catalogue; keys are the
existing identifiers, snake_case, one key per string. Dates via `kotlinx-datetime` + platform formatters keyed by the
locale (`Dates.kt` gains a locale parameter).

**Web:** `react-intl` (formatjs) with ICU messages; catalogues `ui/web/src/i18n/<lang>.json`, ids identical to the
shared module's keys; extraction with `@formatjs/cli extract`; `Intl.DateTimeFormat`/`NumberFormat` in `format.ts`.

**Shared between both:** `docs/i18n/glossary.md` (every domain term, per language, with the reason for a choice) and a
script `scripts/i18n-check.sh` that fails when the key sets of `strings.xml` and `en.json` differ or when a language
catalogue is missing keys (missing keys fall back to English at runtime, but must not merge silently).

**Guard against literals:** shared module — a unit test scans `commonMain` composables for `Text("…")`/`text = "…"`
literals outside the catalogue (allow-list for test tags and format strings); web — `eslint-plugin-formatjs`
`no-literal-string-in-jsx` as an error.

**Settings:** *Language* — system default plus the thirteen; changing it re-composes immediately and stores the
override (device + account).

## Layout robustness
- A pseudo-locale (`en-XA`, ~40 % longer strings with accents) runs the screenshot flows once to find clipped and
  overflowing text before any real language ships; fixes are layout fixes, not shorter translations.
- CJK: no letter-spacing on labels, line breaking left to the platform; Turkish: no `.uppercase()` on user text.

## Process
1. Infra PR (English only): every string externalised on both clients, the guard tests on, the check script in CI,
   the Settings switch. Screenshots unchanged.
2. Language PRs in batches of three to four languages, each with the glossary rows for those languages and the
   screenshot set (every screen, both clients, light) in each language.
3. German reviewed by the owner in-app; corrections go into the catalogue and the glossary.
4. Mail templates for #140 follow the same catalogue keys in the API (`api/src/mail/templates/<lang>/`).

## Done when
Both clients render every screen in all thirteen languages without clipped or overflowing text (screenshot set per
language in the PRs); the override works and survives reinstall via the account; a hard-coded string fails CI; the
glossary covers every domain term; the e2e flows pass once in German.
