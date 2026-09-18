# taldro Android — AI slice 2: ask taldro, and search by meaning — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the Android app its second AI capability — **ask taldro**, a question about one inventory, typed or **spoken on the device**, answered from the things in it, with the items the answer rests on rendered as chips that open them; conversations kept on the server, listed, continued and deleted, with one plain sentence saying what is kept; an optional **Speak answers**, off by default, that reads an answer aloud with the phone's own text-to-speech; and **search by meaning**, a second labelled section under Home's word matches, marked in words rather than in colour. Nothing about asking exists on a server whose `ai.ask` is false; nothing about meaning exists where `ai.smart_search` is false; a test proves each. **The microphone turns speech into text on the device and the API never sees audio** — where the phone cannot promise that, there is no microphone at all. The shared code compiles for the Apple targets; iOS gets stub actuals and no simulator run.

**Architecture:** Slice 1's package `app/shared/src/commonMain/kotlin/com/taldro/app/ai/` grows this slice's whole surface. `AiCapability` gains two booleans; `AiCopy` gains every new word **mapped one-for-one onto the web's `ui/web/src/ai/copy.ts`** and renames three of slice 1's; `VoiceCopy` is a second, deliberately separate object holding only the words that have no web counterpart, so `AiCopy` can still be read side by side with the web file line for line. `AiRepository` grows the five ask and thread calls beside slice 1's `draft` and `allowance`; `ItemRepository` grows `searchByMeaning`, because `GET /inventories/{inv}/search` is tagged `items` and is not an AI route. `Turns.kt` is the single adapter between the contract's two turn shapes (`AskAnswer` for the turn just made, `ThreadMessage` for one read back), so a contract change costs one function. `AskViewModel` owns the question, the pending turn, the failure and the counter, and decides which of the API's answers becomes which sentence; `AskScreen` and its pure child `Conversation` render it and decide nothing. `ThreadsViewModel`/`ThreadsScreen` are the list, the two deletes and the retention sentence. Two new typed routes, `AskRoute(threadId)` and `ThreadsRoute`, hang off the existing `MainNavHost` and fall through `scanContextOf` to `ScanHost.Inert`. Voice is two `expect`/`actual` seams in `com.taldro.app.platform` — `SpeechRecogniser` and `Speaker` — each with an Android actual over the platform engine, an iOS stub that reports "not available", and a fake that every test uses. Home is not restructured: `HomeViewModel` gains one debounced `GET /search` beside the word listing it already runs, and `HomeList` gains one headed section under the grid.

**Tech Stack:** Kotlin 2.x Multiplatform, Compose Multiplatform 1.9 (`androidx.navigation` typed routes, `androidx.lifecycle` ViewModels, `collectAsStateWithLifecycle`), Ktor client + kotlinx.serialization, the committed OpenAPI-generated client under `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`, `kotlinx.datetime`, `android.speech.SpeechRecognizer` + `android.speech.RecognizerIntent` + `android.speech.RecognitionSupport` (API 33) and `android.speech.tts.TextToSpeech` + `android.media.AudioManager` on the Android side, SharedPreferences on Android and `NSUserDefaults` on iOS for the preference actuals; ktlint + detekt (`app/config/detekt/detekt.yml`, max line length 120); `androidx.compose.ui.test` with JUnit4 for the instrumented tests; Maestro for the e2e flow. **No new Gradle dependency and no version change**: every platform class named above is in the Android SDK (`compileSdk = 36`, `minSdk = 28`).

**Spec:** `docs/superpowers/specs/2026-09-17-ai-first-release-design.md`, sections *Goals*, *Smart search (the foundation of "ask")*, *Ask taldro*, *Privacy copy*, *Testing* (flow `21-ask-taldro`). The API contract consumed here is `docs/superpowers/plans/2026-09-18-ai-slice2-api.md`, Tasks 3 and 4 — its PR 1 — plus the one coordinator change recorded in *Decided questions* 3. **The wording reference for this plan is `docs/superpowers/plans/2026-09-18-ai-slice2-web.md`, its *Decided questions* 1 "The exact copy".** Foundation and format: `docs/superpowers/plans/2026-09-18-ai-slice1-android.md` and `docs/superpowers/plans/2026-09-18-auth-screens-android.md`, and the code on `main` they have produced.

## Coordinator rulings

*(left empty for the coordinator)*

---

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **This lane starts only when the API lane's contract PR is on `main`.** The Kotlin client is generated from `api/openapi.json` by `scripts/app-client.sh` (`mise run app:client`) and committed; `mise run app:client:check` fails the build when it has drifted. **No task of this plan runs `mise run app:client` and no task edits a generated file.** Before Task 1 begins, every one of these must print something:

  ```bash
  git fetch origin main
  git show origin/main:app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/apis/AiApi.kt \
    | grep -n "suspend fun ask\|suspend fun listThreads\|suspend fun getThread\|suspend fun deleteThread"
  git show origin/main:app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/apis/ItemsApi.kt \
    | grep -n "suspend fun search"
  git show origin/main:app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/AiInfo.kt \
    | grep -n "smartSearch"
  git ls-tree --name-only origin/main app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/ \
    | grep -E "Ask|Thread|Search"
  ```

  At the time this plan was written they printed nothing (`origin/main` was `ea5bc46`), so the lane waits. No task of this plan touches anything under `api/` or `ui/`.
- **The generated shapes this plan consumes**, as the API lane's Tasks 3 and 4 produce them. Class names are the generator's; where the generator differs, the generator is right and only `Turns.kt` and `AiRepository` change:
  - `ItemsApi.search(inv: kotlin.String, q: kotlin.String, limit: kotlin.Long? = null): HttpResponse<SearchResults>` — operationId `search`, Viewer, **not an AI route**: no provider, no billing, no allowance. `SearchResults(hits: List<SearchHit>)`; `SearchHit` is an `ItemDto` flattened plus `path: List<PathEntry>`, `score: Float` and `matched: SearchMatch`. `SearchMatch.WORD` / `SearchMatch.MEANING`, wire values `word` / `meaning`; an item found both ways is `WORD`. `limit` is at most 50, 20 by default.
  - `AiApi.ask(inv: kotlin.String, askRequest: AskRequest): HttpResponse<AskAnswer>` — `AskRequest(threadId: String? = null, question: String)`, question at most 2000 characters; `AskAnswer(threadId: String, answer: String, items: List<AskItem>)`; `AskItem(id: String, name: String, path: List<PathEntry>)`.
  - `AiApi.listThreads(inv): HttpResponse<Threads>` → `Threads(threads: List<ThreadSummary>)`; `ThreadSummary(id, title, messageCount: Long, createdAt: Instant, updatedAt: Instant)`.
  - `AiApi.getThread(inv, id): HttpResponse<Thread>` → `Thread(id, title, createdAt, updatedAt, messages: List<ThreadMessage>)`; `ThreadMessage(id, role: String, body: String, items: List<AskItem>, createdAt: Instant)` — see *Decided questions* 3 for the one field the coordinator changed and what to do if it landed the other way.
  - `AiApi.deleteThread(inv, id)` and `AiApi.deleteThreads(inv)` → `204`.
  - `ServerInfo.ai: AiInfo(ask: Boolean, drafts: Boolean, generic: Boolean, smartSearch: Boolean)`.
  - **`com.taldro.app.api.generated.models.Thread` shadows `java.lang.Thread`**, which Kotlin/JVM imports by default. An explicit import beats a default import, so the generated class wins wherever it is imported by name — but a file that uses both would be unreadable. Every file in this plan that touches it imports it aliased: `import com.taldro.app.api.generated.models.Thread as WireThread`, the same device `Role.kt` already uses for `WireRole`.
  - Errors reuse slice 1's vocabulary and add none: `403 forbidden` with `details.reason` `ai_allowance_used` | `email_unverified`; `429 rate_limited` with `details.retry_after_seconds`; `502 bad_gateway` with `details.reason` `ai_provider`; `503 unavailable` with `details.reason` `ai_disabled` | `ai_busy`; plus `404 not_found` (no such inventory, not a member, or a thread that is not the caller's) and `422 validation_failed`. `501 not_implemented` exists between the contract PR and the implementation PRs and is added to `TaldroError.Server.code` in Task 1.
  - **One question is ONE AI action**, against the same ledger and the same counter a draft spends: `GET /me/ai`'s `taste_remaining` counts down by one for either.
  - **Answers cite items by id**, and the server has already dropped every id that was not a candidate. Every id in `AskAnswer.items` and in a thread message's items is an item of this inventory that this caller may read.
  - **The chat performs no actions.** The API's prompt refuses "move it to the shelf" and the answer schema has no field that could carry an instruction. A refusal arrives as an ordinary `answer` string.
- **The flags on `/server` flip to true only when the routes are real.** `ai.ask` stays `false` until the API lane's PR 5; `ai.smart_search` is `TALDRO_EMBEDDINGS` and is `true` from the contract PR on, while `GET …/search` still answers `501` until the API lane's PR 4. So this lane is built and tested entirely against the fake server, and a staging run of flow 21 waits for the API lane's PR 5 (Task 12 says so and what to do meanwhile).
- **Nothing about a capability the server does not have is ever drawn, and the two flags are read separately.** `ServerCapabilities.ai` holds `AiCapability.NONE` while `GET /server` has not been asked **and** after it fails, and that is the honest rendering of not knowing. `ask == false` means no control on Home, no destination content, no request to `/ai/*`; `smartSearch == false` means no "by meaning" heading, no mark and no `GET …/search`. Must-run mutations MA1 and MA2.
- **Android says the words the web says.** Every user-visible string of this slice lives in `com.taldro.app.ai.AiCopy` (shared with the web, character for character) or in `com.taldro.app.ai.VoiceCopy` (Android only). **No task of this plan invents a wording the web has already written**; Task 2's table is the mapping and the gate task greps for stray literals.
- **Three of slice 1's strings change here**, because the counter now counts questions as well as drafts. They are renamed **by grep** rather than by a fixed file list, because slice 1's Android PRs may land either side of this lane: Task 2 runs `git grep -n "free AI draft\|Your free AI drafts\|to use AI drafts\|AiCopy.counter\|SettingsGroup(\"AI\"" -- app` and renames every hit there is on the day.
- **Slice 1's Android PR 1 may not have merged.** Four files this plan extends are slice 1's: `ai/AiCapability.kt`, `ai/AiCopy.kt`, `ai/AiRepository.kt` and `platform/AiPreference.kt`. The rule is the one `net/ServerCapabilities.kt` already states in its own KDoc and that the auth lane and slice 1 already share: **whichever lane lands first owns the file and the second extends it in place.** Every task that touches one of the four gives the file WHOLE, for the case where it does not exist, and names exactly the lines to add for the case where it does. Check with `git show origin/main:app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` before starting the task.
- **Voice is on-device or it is not offered.** The microphone is composed only where `SpeechRecogniser.available` is true, and that is true only where the phone can do the recognition itself (*Decided questions* 5). The API never sees audio: the seam's only output is a `String`, the ask body carries exactly `question` and, for a follow-up, `thread_id`, and nothing anywhere records that a question was spoken. Must-run mutation MA5.
- **Speaking is off until somebody turns it on, and stops when the screen goes away.** `Speak answers` defaults to off, is stored per device beside the other local preferences, and the speaker is stopped on leaving the ask screen, on sending a new question and on a tap of the answer. Must-run mutation MA6.
- **Nothing of a conversation is kept on the device beyond the session.** Threads are server state. This plan writes **no** new preference key except `ai_speak_answers`, which is a switch position and not content; no question, no answer and no thread id reaches SharedPreferences, `NSUserDefaults` or a file. The gate task greps for it.
- **Nothing heavy runs on the workstation.** Every Gradle gate runs on the build host: `git push`, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`, and read the `EXIT=` line. Never pipe a gate into `tail` or `head` — a pipe exits 0 even when the build died. Formatting is `w0-fmt <git-ref> app | git apply`. Only `git`, `gh` and editors run locally.
- **The emulator runs once per PR, for that PR's surfaces, never per task.** `app/e2e/run.sh` takes `/tmp/taldro-e2e.lock` itself — **never wrap it in `flock`**, that deadlocks silently for the whole timeout (the block comment at the top of `app/e2e/run.sh`). Every instrumented step goes through `run.sh`, which boots the AVD, installs and runs the whole instrumented suite as its step 2. A bare `connectedDebugAndroidTest` is not run in this plan at all.
- **The real recogniser and the real speaker are never used in a test.** Every unit and instrumented test takes `FakeSpeechRecogniser` / `FakeSpeaker`. The AVD has no on-device recogniser and no speech service, which is exactly the branch Task 8's instrumented test asserts: no microphone.
- **iOS is parked.** The shared code must compile for the Apple targets — `:shared:compileKotlinIosArm64` and `:shared:compileKotlinIosSimulatorArm64`, which CI's `app` job runs and `mise run app:check` does not, so every gate step in this plan names them explicitly. Every new `expect` gets its `iosMain` actual; the two voice actuals report "not available" and do nothing. No simulator is booted; `21` joins `IOS_SKIP_FLOWS`.
- **Test tags** follow `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`: `<screen>.<element>[.<qualifier>]`, lower camel after the dot, every plain constant appended to `Tags.all` (`TagsTest.everyConstantFollowsTheConvention` and `noConstantIsDuplicated` are the gate), qualified tags built by functions and left out of `all`.
- **Design tokens and components only**: `ui/theme/Color.kt`, `ExtendedColors.kt`, `Type.kt`, and the components in `ui/components/` — `ErrorBanner`, `EmptyState`, `HoldToConfirm`, `LocateRow`, `ProgressHairline`, `ScreenHeader`, `ThumbBar`, `PRIMARY_TARGET_DP` (56) / `SECONDARY_TARGET_DP` (48) / `COMPACT_TARGET_DP` (34). No new colour is invented, state is never carried by colour alone, and **there are no confirmation dialogs anywhere in this app** (`HoldToConfirm`'s KDoc) — which is what the web's confirm dialog maps onto here.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Never copy a tree back from the build host — the only binaries that come back are the six named PNGs of Task 11, base64 through `w0-build`'s stdout. Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only paths under `app/` and `docs/`; anything else means the branch picked something up and the merge stops.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and quotes the assertion text it must break; run the mutation once, see red, revert. Per PR the lane RUNS the ones marked **MUST-RUN**, batched into ONE script and ONE build-host call, and lists the rest in the PR body as "not run".

  | # | Rule | Task | Mutation | Test it must break |
  |---|---|---|---|---|
  | **MA1** | Nothing about asking exists without `ai.ask` | 4 | drop `canAsk &&` from `AskUiState.canSend` | `shows_nothing_about_asking_and_asks_nothing_on_a_server_without_it` |
  | **MA2** | Nothing about meaning exists without `ai.smart_search` | 10 | delete `if (!capability.smartSearch) return` from `HomeViewModel.searchByMeaning` | `draws_no_by_meaning_section_and_makes_no_search_request_on_a_server_without_it` |
  | **MA3** | Only the items the server cited are chipped | 7 | make `Conversation` scan the answer body for uuids and chip them | `chips_only_the_items_the_api_cited_and_renders_a_bare_id_as_text` |
  | **MA4** | The question survives a failure | 4 | add `typed = ""` to `send`'s `ApiResult.Err` branch | `keeps_the_question_in_the_box_when_the_answer_fails` |
  | **MA5** | Audio never leaves through the API | 8 | add a third key (`put("source", "voice")`) to the ask body in `AiRepository.ask` | `a_spoken_question_reaches_the_api_as_text_and_nothing_else` |
  | **MA6** | Speaking is off by default and silent after leaving | 3, 9 | default `SpeakPreference.InMemory`'s `stored` to `true`; drop `onDispose { speaker.stop() }` | `speaking_is_off_until_somebody_turns_it_on`; `speaking_is_off_until_it_is_turned_on_and_stops_when_the_screen_goes_away` |

- PRs against `main` with conventional titles, squash merge. `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` runs in the **foreground** and is the merge gate (CLAUDE.md). Never push to `main`. Five PRs, each leaving `main` green.

---

## File structure

Every path is relative to the repository root. The number is the task that creates or changes it.

**Created**

- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceCopy.kt` — the Android-only words: the microphone, and speaking an answer (2).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/Turns.kt` — `TurnRole`, `AskTurn`, `turnOfAnswer`, `turnsOfThread`, `questionTurn` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/MeaningHit.kt` — `MeaningHit`, `meaningHitsOf` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SpeakPreference.kt` — the stored switch, `expect fun speakPreference()` (3).
- `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SpeakPreference.android.kt` — SharedPreferences actual (3).
- `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SpeakPreference.ios.kt` — `NSUserDefaults` actual (3).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/AskViewModel.kt` — the question, the pending turn, the failure, the counter (4).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ThreadsViewModel.kt` — the list and the two deletes (5).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt` — the screen and its `Conversation` child (6).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ThreadsScreen.kt` — the list, the retention sentence, both deletes (6).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/MeaningRow.kt` — a hit plus its "matched by meaning" mark (10).
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SpeechRecogniser.kt` — the seam, `SpeechResult`, `expect fun rememberSpeechRecogniser()` (8).
- `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SpeechRecogniser.android.kt` — on-device `SpeechRecognizer` (8).
- `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SpeechRecogniser.ios.kt` — the stub that reports "not available" (8).
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/Speaker.kt` — the seam, `expect fun rememberSpeaker()` (9).
- `app/shared/src/androidMain/kotlin/com/taldro/app/platform/Speaker.android.kt` — `TextToSpeech` over the media stream (9).
- `app/shared/src/iosMain/kotlin/com/taldro/app/platform/Speaker.ios.kt` — the stub (9).
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt` — the JSON bodies every AI test cans (1).
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeSpeechRecogniser.kt`, `FakeSpeaker.kt` (8, 9).
- `app/shared/src/commonTest/kotlin/com/taldro/app/ai/TurnsTest.kt` (1), `AiCopyMappingTest.kt` (2), `VoiceCopyTest.kt` (2).
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskViewModelTest.kt` (4), `AskVoiceTest.kt` (8), `AskSpeakTest.kt` (9), `ThreadsViewModelTest.kt` (5), `HomeMeaningTest.kt` (10), `SettingsSpeakTest.kt` (3).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskSurfacesTest.kt` (7), `AskVoiceSurfacesTest.kt` (9), `MeaningSectionTest.kt` (10), `AskShotsTest.kt` (11).
- `app/e2e/flows/21-ask-taldro.yaml` (12); `app/e2e/flows/subflows/sign-in-owner.yaml` **only if slice 1 has not created it** (12).
- `docs/brand/screenshots/android-ask-{light,dark}.png`, `android-threads-{light,dark}.png`, `android-meaning-{light,dark}.png` (11).

**Modified**

- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt` — `ask`, `smartSearch` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt` — `ask`, `threads`, `thread`, `deleteThread`, `deleteThreads` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` — the three renames and every new word (2).
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt` — `ai: StateFlow<AiCapability>` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt` — `GeneratedApis.ai` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt` — `501 -> "not_implemented"` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt` — `searchByMeaning` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt` — `speakAnswers`, `setSpeakAnswers` (3).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt` — `speakAnswers` on the state, `setSpeakAnswers` (3).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt` — the AI group's heading and the second switch (3).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/HomeViewModel.kt` — the capability, the meaning search (10).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt` — the place-bar control, the meaning section, the empty state (6, 10).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`, `ui/nav/Navigator.kt`, `ui/nav/TaldroNavHost.kt`, `ui/TaldroApp.kt` — the two routes, `openAsk`/`openThreads`, the destinations, `scanContextOf` (6).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` — the new tags (6, 10).
- `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` — `askViewModel`, `threadsViewModel`, `speakPreference` (1, 3, 4, 5).
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt` — the `speakPreference` seam (3).
- `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`, `ui/TagsTest.kt`, `ui/nav/ScanContextOfTest.kt` — appended (1, 6).
- `app/androidApp/src/main/AndroidManifest.xml` — `RECORD_AUDIO` and the `RecognitionService` `<queries>` entry (8).
- `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt` — pass `speakPreference()` (3).
- `app/e2e/run.sh`, `app/e2e/seed.sh`, `app/e2e/lib.ios.sh`, `app/e2e/test-lib.sh` — flow 21's owner credentials, the usage text, the iOS skip list (12).
- `docs/brand/validation.md` — the six new captures (11).

## Conventions for every task

- **Branch and PR split.** Tasks 1–3 share branch `feat/app-ai-ask-wire` and Task 3 opens **PR 1**. Tasks 4–7 share `feat/app-ask-taldro` and Task 7 opens **PR 2**. Tasks 8–9 share `feat/app-ask-voice` and Task 9 opens **PR 3**. Task 10 is `feat/app-search-by-meaning` and opens **PR 4**. Tasks 11–12 share `test/app-ask-taldro-e2e` and Task 12 opens **PR 5**. Task 13 is the gate. Start a PR's first task with `git switch main && git pull && git switch -c <branch>`; a continuing task stays on the branch.
- **TDD exactly as written:** the failing test first, push, run it on the build host and see it fail for the stated reason, implement, push, run it again and see it pass, run the mutation and see red, revert the mutation, format, commit. Test code here is complete; adjust only what does not compile.
- **Unit tests:** `git push` then `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'`.
- **Instrumented tests and flows:** `w0-build <branch> 'app/e2e/run.sh --flows <n>; echo "EXIT=$?"'` — `run.sh` boots the AVD, installs, runs the whole instrumented suite, then the named flow. One at a time on the host; never under `flock`.
- **Lint and the Apple compile:** `w0-build <branch> 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'`.
- **Commits** use conventional messages with scope `app`: `feat(app): …`, `test(app): …`, `fix(app): …`, `docs(app): …`. Every commit names its paths.
- Doc comments in this codebase explain *why*, at length, and name the defect they prevent. Keep that voice.

---

## Decided questions

Every one of these was open when the plan was written and is closed by it. Do not reopen one in a task; raise it with the coordinator if the code says otherwise.

### 1. The copy is the web's, mapped — not written again

`docs/superpowers/plans/2026-09-18-ai-slice2-web.md` *Decided questions* 1 holds the one table for both clients. Task 2's job is a **mapping**: each Android constant named beside the web constant it copies, asserted character for character by `AiCopyMappingTest`. Nothing in this plan words anything the web has worded. The two places where Android cannot copy the web are named in the mapping table and nowhere else:

- `threadWhen` takes the **already-formatted relative phrase**, not an ISO string: the app's `ui/text/Dates.kt` owns every relative phrase this product prints and takes a clock parameter so a test can pin a date without one. `AiCopy.threadWhen(relative)` returns `"Last used $relative"` and the screen passes `formatRelative(summary.updatedAt)`. The rendered sentences are identical to the web's.
- `THREADS_DELETE_ALL_TITLE` and `THREADS_DELETE_ALL_CONFIRM` are **deliberately unused on Android**. `HoldToConfirm`'s own KDoc states the rule: "There are no confirmation dialogs anywhere in this app." The web's dialog becomes a press-and-hold whose label is `THREADS_DELETE_ALL` and whose warning is `THREADS_DELETE_ALL_BODY`, composed as the dimmed sentence beside it. Both constants still exist in `AiCopy` so the two files stay diffable, and `AiCopyMappingTest` pins them; a `@Suppress("unused")` says why in one line.

The Android-only words live in `VoiceCopy`, a **separate object in a separate file**. That is the whole point: `AiCopy.kt` can be read side by side with `ui/web/src/ai/copy.ts` and every difference is a defect. Mixing seven microphone strings into it would make the two files permanently different and the comparison worthless.

### 2. Where "ask taldro" lives: a second control in Home's place bar, and two destinations of its own

Against the real navigation. `MainNavHost` is a star around `ScanRoute` — which is named Scan and renders **Home** — with one two-level spoke through `HubRoute`. Four places were considered:

- **The hub.** Rejected. `HubScreen`'s own KDoc calls it "a list of doors" and every tile behind it is administration: trash, people, invite codes, inventory settings, switch inventory, your account. A question a person asks several times a day is not administration, and it would be the one tile on that screen that is not a management screen.
- **The thumb bar.** Rejected. `HomeBar`'s KDoc fixes the rule: "ONE 56 dp filled primary, **New item**". A second primary beside it is the thing the redesign removed.
- **Inside the search field.** Rejected. `SearchField` is `browse.search`, shared by Home and Place, hard-codes its own tag and already carries a leading icon and a conditional trailing clear control. A third control in it would crowd the one field this app has and would put a chat behind a widget that filters a list.
- **The place bar, chosen.** `PlaceBar` already ends in the app's only persistent "go somewhere else" control — a 48 dp `IconButton` carrying the taldro mark and `contentDescription = "Inventory hub"`, tagged `home.hub`. **Ask taldro** is a second 48 dp `IconButton` immediately before it, tagged `home.ask`, `contentDescription = AiCopy.ASK_NAV`, composed only when `ai.ask`. It costs no vertical space on a screen whose fold is already tight, it is one tap from the never-popped base, and Back from the ask screen always lands on Home. An icon with no word is the exception this row already makes twice (the hub mark, the inventory chip), and the icon is `TaldroIcons.Question`, which exists and is unused on this screen.

The destinations are two, mirroring the web's two routes: `AskRoute(threadId: String? = null)` is one conversation — fresh when the argument is null — and `ThreadsRoute` is the list. The web puts the list *beside* the fresh conversation because it has the width; a phone does not, so the list is its own screen reached from a word in the ask screen's header (`THREADS_HEADING`, "Earlier conversations"), and tapping a row pushes `AskRoute(threadId = id)`. Back walks Home ‹ Ask ‹ Earlier conversations ‹ Ask, which is the trail the person actually made. Both routes are `object`/`data class` with no pick arguments, so both fall through `scanContextOf`'s `else` to `ScanHost.Inert`: a tag waved at the phone while a chat is open is dropped with NEUTRAL, like Settings and the hub. `ScanContextOfTest` gets a case for each, because that fall-through is silent.

**"New conversation" does not navigate.** `NEW_CONVERSATION` clears the view model in place (`AskViewModel.newConversation()`), rather than pushing a second `AskRoute`. Pushing would stack Ask on Ask and make Back walk out through conversations the person thought they had left; the route argument is a *seed* for a view model that then owns the thread id it learns from the first answer.

Ask needs **Viewer**, so there is no role gate: `if (!capability.ask)` is the only guard, exactly as slice 1 guards the Settings block on `drafts`.

### 3. A thread message read back carries its items, and the adapter is the only place that knows

The coordinator's one change to the API contract: `ThreadMessage` carries `items: Vec<AskItem>` — the same shape an answer carries, hydrated at read time — and not bare ids. So a reopened conversation renders exactly like a fresh one: the chips are there, they carry names, and `Turns.kt` maps one field.

`app/shared/src/commonMain/kotlin/com/taldro/app/ai/Turns.kt` is the single seam for that, and it is written that way whatever landed. **Task 1, Step 1 reads the generated `ThreadMessage` and takes one of two branches**: with `items`, `turnsOfThread` maps them; with `itemIds` (if the contract merged before the coordinator's change reached the API lane), `turnsOfThread` returns `emptyList()` for a read-back turn and a one-line follow-up PR maps the field when it lands. Every test in Tasks 5 and 7 already covers the rendering of a turn that has chips, so that follow-up needs no new test. Nothing else in the app ever touches either field.

A **question** turn carries no items whatever the server sends, and `questionTurn`/`turnsOfThread` drop them: an item chip under somebody's own question is a claim about their words that nobody made.

### 4. The question is a pending turn, and it stays in the box until it is answered

Three states were considered for the question while a provider call is in flight. Clearing the box and restoring it on failure loses the text to any navigation that races the answer. Leaving the box alone and drawing nothing in the log leaves a 25 s silence with no sign that anything is happening. What this plan does, and what the web does: `AskUiState.pending: String?` holds the question, `Conversation` draws it as a question turn followed by `ASK_THINKING` ("Looking through this inventory…"), and `typed` is cleared **only** when an answer lands. The price is that the question is visible in two places for the length of the wait; the gain is that a failure leaves the person exactly where they were, with their words, one tap from trying again. Must-run mutation MA4.

A failure therefore leaves **nothing** in the log: `pending` is cleared, no half-turn is committed, and the one sentence appears as a notice under the conversation. An unanswered question in a transcript is a transcript that lies about what was asked and answered.

### 5. The microphone is offered only where the phone does the recognition itself

The honest behaviour, decided from what the platform can actually guarantee:

- `SpeechRecognizer.createOnDeviceSpeechRecognizer` and `SpeechRecognizer.isOnDeviceRecognitionAvailable(context)` are **API 33**. `minSdk` here is 28, so on Android 9 to 12 there is **no microphone at all**.
- On API 33 and above, availability is three things and all of them must hold: `isOnDeviceRecognitionAvailable(context)`; `checkRecognitionSupport` reporting the resolved language in `RecognitionSupport.installedOnDeviceLanguages`; and no on-device attempt having returned a *network* error (see below). A language that is merely in `supportedOnDeviceLanguages` is **not** enough and this plan does **not** call `triggerModelDownload`: downloading a speech model onto somebody's phone because they tapped a microphone is a surprise, and a silent one.
- `RecognizerIntent.EXTRA_PREFER_OFFLINE` is set as well, because it costs nothing and is the documented request; it is a *preference*, not a guarantee, which is exactly why it is not what the decision rests on.

**Where that does not hold, the microphone is not composed and no screen says the word.** The alternative the brief allows — offering it with a sentence saying the phone's speech service processes the audio — is rejected for the reason the web plan rejects voice outright: this product's one privacy paragraph says photos and questions go to the configured AI provider and nothing else leaves, and a control that ships somebody's voice to a third party under that paragraph is the paragraph being false. A second sentence explaining that this one control is different is a sentence nobody reads before they talk. Android keeps voice only where the promise holds; the web keeps none, because it can make the promise nowhere.

One consequence is worth stating because it is a rule and not an accident: if an on-device recogniser answers `ERROR_NETWORK`, `ERROR_NETWORK_TIMEOUT`, `ERROR_SERVER` or `ERROR_SERVER_DISCONNECTED`, then it was not doing the recognition on the device. The seam maps all four to `SpeechResult.Unavailable` **and sets `available` to false for the rest of the process**, so the microphone disappears rather than trying again. Task 8 tests that branch.

The person always sees and can correct the words before anything is sent: the recogniser writes into the question box, never into a request. There is no "hold to talk and send".

### 6. "Speak answers" respects the ringer, and does not ask for notification-policy access to learn about Do Not Disturb

`TextToSpeech.speak` goes out on `AudioManager.STREAM_MUSIC`, which is the media volume, which is what the brief asks for; the Android actual sets `TextToSpeech.Engine.KEY_PARAM_STREAM` explicitly rather than relying on the default. Two cheap checks are made before every utterance and both are free: `AudioManager.getRingerMode() == RINGER_MODE_NORMAL`, and `getStreamVolume(STREAM_MUSIC) > 0`. A phone on silent or vibrate is a person who has asked for no sound, and this app does not argue with that.

**Do Not Disturb is deliberately not read.** `NotificationManager.getCurrentInterruptionFilter()` returns a useful value only to an app that has been granted notification-policy access — a permission with its own system screen. Asking a person for notification-policy access so that the app can decide whether to be quiet is absurd, and the brief's condition was "if the platform exposes that cheaply". It does not. The ringer mode covers the case a person actually means, costs nothing and needs no permission.

Speaking stops on three events, each tested: the screen leaving composition (`DisposableEffect`'s `onDispose`), a new question being sent (`AskViewModel.send` raises the stop before the request), and a tap on the answer. The tap carries a **word**: while an answer is being spoken its turn is clickable and shows `VoiceCopy.SPEAK_TAP_TO_STOP` beneath it, because this app's rule is that every affordance carries a word and a clickable with no visible effect is a lie. `Speak answers` is off by default — unlike slice 1's auto-draft, which defaults *on* where the server has AI, because drafting is what the person asked for by taking the photograph, while a phone that starts talking is not.

**No new privacy sentence.** The answer text has already been to the server and back and is already on the screen; handing it to the phone's own speech engine says nothing new about where anything goes. The privacy paragraph slice 1 wrote is unchanged, and `THREAD_PRIVACY` covers what is kept.

### 7. Where "search by meaning" lives: one section under Home's rows, and not in a Place

`GET /inventories/{inv}/search` takes `q` and `limit` and **nothing else** — no `parent`, no `cursor`, no `sort`, at most 50 hits. Home's word listing takes all of those (`ItemRepository.search` / `searchIn`, keyset paging, `PAGE_SIZE = 50`, a **Load more** button and a sort). So the word list is **not touched**: `HomeViewModel` keeps the listing it runs today and gains one debounced call beside it, on the same 250 ms `SEARCH_DEBOUNCE_MS`.

**Home only.** `BrowseScreen` (a Place) searches with a scope of `ThisLevel` or `Everywhere` and sends `parent` for the first; `GET /search` cannot express that, so a "by meaning" section under a level-scoped list would be the section contradicting the control above it, with no way to fix it short of an API change. Home is where a person searches the whole inventory, and it is where this belongs. A Place is unchanged in this slice.

Home's own `Everything | This level` control is a smaller version of the same question, and there the answer is different: the section **is** drawn under both, because every meaning row carries a locate line built from the hit's own `path` — root › box › … — so a hit from four levels down says so on its face. That locate line is also why the section is always drawn as **rows**, even when Home is in cards layout: an `ItemCard` has no locate line, and where a meaning hit is, is the whole point of it.

Three consequences the task implements rather than discovers:

- **The empty state changes.** `HomeList` returns its empty state when `state.rows.isEmpty()`; with meaning on, the most valuable search there is — "something to make holes in a wall" — has an empty word list and a full meaning list. The guard becomes `state.rows.isEmpty() && state.meaningRows.isEmpty()`, and `HomeEmptyState`'s searching arm gets `AiCopy.NOTHING_BY_MEANING` as its body on a server that searches by meaning.
- **The existing sentence becomes false.** `Search looks at names and descriptions — not tags, and not property values.` is true only where `smartSearch` is false. It stays exactly as it is there, and is replaced on a server that has embeddings.
- **An item is never in both lists.** Every id already in `rows` is dropped from `meaningRows`, and only `SearchMatch.MEANING` hits are kept at all (the server labels an item found both ways `WORD`). Without that, a row would carry `Tags.browseRow(id)` twice and every Maestro `tapOn` on it would be ambiguous.

### 8. The conversation is one polite live region, and the errors are this app's errors

Compose's equivalent of the web's `role="log"` is `Modifier.semantics { liveRegion = LiveRegionMode.Polite }`, which `ScanStrip` already uses on Home. Ask is a different destination, so there is no second live region on one screen. The pending line lives **inside** that region as a turn rather than in a second one, so nothing interleaves: "Looking through this inventory…" is replaced in place by the answer it becomes.

Failures are **not** `ErrorBanner`s. Slice 1's draft surface established the shape and the API spec fixes the reason: a plain sentence from `AiCopy.noticeForAsk`, tagged `ask.notice`, with a sibling node `ask.noticeCode` carrying the API `code` so flows assert on codes and never on copy (app spec 6.7, 9.3). An `ErrorBanner` would offer **Retry**, and the retry here is the person's own **Ask** button with their question still in it.

The answer is rendered as **text**. Compose draws a `String` as characters, so an answer containing `<script>` is those characters and there is nothing to escape; a test pins it anyway, because the day somebody reaches for an `AnnotatedString` parser to make item names bold is the day that stops being true.

### 9. `GET /me/ai` is refreshed on settle, and `GET /server` on `ai_disabled`

Slice 1's convention, for its reasons. `AskViewModel` refreshes the allowance after **every** ask, succeeded or failed, because a question that failed may still have been charged for and a counter that is too high beside a button that just failed is the worst of both answers. On a `503` whose `details.reason` is `ai_disabled` it also calls `capabilities.refresh(force = true)`, because that answer is the proof the capability document is stale and is what makes the place-bar control disappear on the next frame instead of going on offering a 503.

### 10. `AiRepository` is one class, and whichever lane lands first owns it

Slice 1's plan creates `ai/AiRepository.kt` with `draft` and `allowance`; this slice needs `allowance` too (the counter beside **Ask**) and five more calls. A second class would have meant two three-line wrappers over one generated client and a follow-up to merge them. Instead this lane follows the rule `net/ServerCapabilities.kt` already states in its own KDoc and that the auth lane and slice 1 already share: the file is written whole by whichever lane gets there first, and the second adds its methods in place. Task 1 gives both the whole file and the exact methods to append.

### 11. The retention sentence carries no number

`TALDRO_AI_THREAD_RETENTION_DAYS` is 30 by default, `0` means for ever, and **no endpoint publishes it** — `GET /server` carries `version`, `registration`, `email` and the four AI booleans and nothing else. A screen printing "kept for 30 days" would be stating a server setting it cannot read, and would be wrong on the first self-hosted instance that changed it. `THREAD_PRIVACY` says what is true everywhere, and the two actions it names are real controls on the same screen. This is the web's decision and Android copies the sentence, not the reasoning.

### 12. The captures are instrumented, like every other capture in this app

`docs/brand/screenshots/` is filled by an instrumented test that composes the stateless half of a screen under `TaldroTheme(darkTheme = …)`, captures `onRoot()` and writes into the debug app's `files/brand-screenshots`, which is pulled with `adb exec-out run-as … base64`. `BrandMarkTest` is the template and slice 1's Task 7 made the same choice. Task 11 composes `AskScreen`, `ThreadsScreen` and Home's meaning section from fixed state with no view model and no server, which is why it is also the one place that proves each of those three screens has a stateless half.

---

## Task 1: The generated shapes, the two flags, the six calls and the turn adapter

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/Turns.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ai/MeaningHit.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/TurnsTest.kt`
- Create or extend (see Global Constraints, "Slice 1's Android PR 1 may not have merged"): `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`
- Branch: `feat/app-ai-ask-wire` — **opens PR 1**

**Interfaces:**
- Produces `com.taldro.app.ai.AiCapability(val drafts: Boolean, val ask: Boolean, val generic: Boolean, val smartSearch: Boolean)` with `AiCapability.NONE` and `fun AiInfo.toCapability(): AiCapability`.
- Produces `ServerCapabilities.ai: StateFlow<AiCapability>`, published by the existing `refresh`.
- Produces `com.taldro.app.ai.TurnRole { YOU, TALDRO }`, `AskTurn(id: String, role: TurnRole, body: String, items: List<AskItem>)`, `fun questionTurn(id: String, question: String): AskTurn`, `fun turnOfAnswer(id: String, answer: AskAnswer): AskTurn`, `fun turnsOfThread(thread: WireThread): List<AskTurn>`.
- Produces `com.taldro.app.ai.MeaningHit(item: ItemDto, path: List<PathEntry>)` and `fun meaningHitsOf(results: SearchResults, exclude: Set<String>): List<MeaningHit>`.
- Produces on `AiRepository`: `suspend fun ask(threadId: String?, question: String): ApiResult<AskAnswer>`, `suspend fun threads(): ApiResult<List<ThreadSummary>>`, `suspend fun thread(id: String): ApiResult<WireThread>`, `suspend fun deleteThread(id: String): ApiResult<Unit>`, `suspend fun deleteThreads(): ApiResult<Unit>`, `suspend fun allowance(): ApiResult<MyAi>`.
- Produces `ItemRepository.searchByMeaning(q: String, limit: Long = 20): ApiResult<SearchResults>`.
- Produces `GeneratedApis.ai: AiApi` and `TaldroError.Server.code == "not_implemented"` for 501.
- Produces `AppGraph.aiRepo: AiRepository` (if slice 1 has not created it).
- Consumes the generated `AiApi`, `ItemsApi.search`, `AiInfo`, `AskRequest`, `AskAnswer`, `AskItem`, `Threads`, `ThreadSummary`, `Thread`, `ThreadMessage`, `SearchResults`, `SearchHit`, `SearchMatch`.

- [ ] **Step 1: Read the generated `ThreadMessage` and record which branch this lane is on**

Run, locally:

```bash
sed -n '20,70p' app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/ThreadMessage.kt
sed -n '20,70p' app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/SearchHit.kt
```

Two things to write down before any code is typed, because each decides one function and nothing else:

1. **`ThreadMessage`** carries either `items: List<AskItem>` (the coordinator's change, the expected case) or `itemIds: List<String>` (the contract as first drafted). With `items`, `turnsOfThread` maps them. With `itemIds`, `turnsOfThread` returns `emptyList()` for the answer turn's items and the task's own test for that case asserts the empty list; a one-line follow-up maps the field when the API lane ships it. Nothing else in this plan reads either field.
2. **`SearchHit`** is `#[serde(flatten)] item: ItemDto` plus three fields, and the generator either flattens that into one data class (every `ItemDto` property inline) or keeps a nested `item`. `MeaningHit.kt`'s `meaningHitsOf` is the only place that knows; if the properties are inline, build the `ItemDto` there from them, and if there is a nested `item`, read it. Nothing else in this plan reads `SearchHit`.

Record which of the four combinations this lane is on in the PR body. This step writes no file.

- [ ] **Step 2: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt` — the bodies every AI test in this plan cans, in one place so no test spells `smart_search` by hand:

```kotlin
package com.taldro.app.fake

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The `GET /api/v1/server` body, with all four AI booleans. There is one of these in the suite and not one per
 * test file: `ai.smart_search` was added by slice 2's contract and a test that spelled the object by hand would
 * go on asserting against a three-field server the API no longer has.
 */
fun serverBody(
    drafts: Boolean = false,
    ask: Boolean = false,
    generic: Boolean = false,
    smartSearch: Boolean = false,
): JsonObject =
    buildJsonObject {
        put("version", JsonPrimitive("0.9.0"))
        put("registration", JsonPrimitive("open"))
        put("email", JsonPrimitive(true))
        putJsonObject("ai") {
            put("drafts", JsonPrimitive(drafts))
            put("ask", JsonPrimitive(ask))
            put("generic", JsonPrimitive(generic))
            put("smart_search", JsonPrimitive(smartSearch))
        }
    }

/** One `AskItem`: the shape an answer cites and, since the coordinator's change, the shape a stored turn does. */
fun askItemBody(
    id: String,
    name: String,
    path: List<Pair<String, String>> = emptyList(),
): JsonObject =
    buildJsonObject {
        put("id", JsonPrimitive(id))
        put("name", JsonPrimitive(name))
        putJsonArray("path") {
            path.forEach { (pid, pname) ->
                add(buildJsonObject { put("id", JsonPrimitive(pid)); put("name", JsonPrimitive(pname)) })
            }
        }
    }

fun askAnswerBody(
    threadId: String,
    answer: String,
    items: List<JsonObject> = emptyList(),
): JsonObject =
    buildJsonObject {
        put("thread_id", JsonPrimitive(threadId))
        put("answer", JsonPrimitive(answer))
        putJsonArray("items") { items.forEach { add(it) } }
    }

fun threadsBody(vararg rows: JsonObject): JsonObject =
    buildJsonObject { putJsonArray("threads") { rows.forEach { add(it) } } }

fun threadSummaryBody(
    id: String,
    title: String,
    messageCount: Int = 2,
    at: String = "2026-09-18T10:00:00Z",
): JsonObject =
    buildJsonObject {
        put("id", JsonPrimitive(id))
        put("title", JsonPrimitive(title))
        put("message_count", JsonPrimitive(messageCount))
        put("created_at", JsonPrimitive(at))
        put("updated_at", JsonPrimitive(at))
    }

/** [messages] are `messageBody` values, in the order the conversation happened. */
fun threadBody(
    id: String,
    title: String,
    messages: List<JsonObject>,
    at: String = "2026-09-18T10:00:00Z",
): JsonObject =
    buildJsonObject {
        put("id", JsonPrimitive(id))
        put("title", JsonPrimitive(title))
        put("created_at", JsonPrimitive(at))
        put("updated_at", JsonPrimitive(at))
        putJsonArray("messages") { messages.forEach { add(it) } }
    }

/**
 * `role` is the wire string the API stores: `user` for what somebody typed, `assistant` for what came back.
 * The `items` key is the coordinator's change; on a server that still sends `item_ids` this writes that key
 * instead and `turnsOfThread` answers an empty list, which is the branch Task 1 Step 1 recorded.
 */
fun messageBody(
    id: String,
    role: String,
    body: String,
    items: List<JsonObject> = emptyList(),
    at: String = "2026-09-18T10:00:00Z",
): JsonObject =
    buildJsonObject {
        put("id", JsonPrimitive(id))
        put("role", JsonPrimitive(role))
        put("body", JsonPrimitive(body))
        putJsonArray("items") { items.forEach { add(it) } }
        put("created_at", JsonPrimitive(at))
    }
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/ai/TurnsTest.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.api.generated.models.AskAnswer
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Thread as WireThread
import com.taldro.app.api.generated.models.ThreadMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The one adapter between the two shapes the contract gives a turn. It exists so that the day the API changes
 * how a stored turn carries its items, one function changes and no screen does.
 */
class TurnsTest {
    private val drill = AskItem(id = "i-1", name = "Cordless drill", path = listOf(PathEntry("p-1", "Cellar")))
    private val at = Instant.parse("2026-09-18T10:00:00Z")

    /**
     * An answer becomes one turn labelled taldro, carrying the items the server cited, in the server's order.
     * Mutation: sort `items` by name in `turnOfAnswer` -> the id assertion fails once a second item is added.
     */
    @Test
    fun an_answer_is_one_turn_that_carries_the_items_the_server_cited() {
        val turn =
            turnOfAnswer(id = "local-1", answer = AskAnswer(threadId = "t-1", answer = "In the cellar.", items = listOf(drill)))
        assertEquals("local-1", turn.id)
        assertEquals(TurnRole.TALDRO, turn.role)
        assertEquals("In the cellar.", turn.body)
        assertEquals(listOf("i-1"), turn.items.map { it.id })
    }

    /**
     * A question turn carries NO items, whatever arrives beside it. An item chip under somebody's own words is
     * a claim about what they said that nobody made -- and the API stores a `user` row with an items array
     * exactly as it stores an `assistant` one, so this is a real shape and not a hypothetical.
     * Mutation: map `message.items` for every role in `turnsOfThread` -> the `assertTrue` below fails.
     */
    @Test
    fun a_question_turn_never_carries_items() {
        assertTrue(questionTurn(id = "q-1", question = "Where is the drill?").items.isEmpty())
        val thread =
            WireThread(
                id = "t-1",
                title = "Where is the drill?",
                createdAt = at,
                updatedAt = at,
                messages =
                    listOf(
                        ThreadMessage(id = "m-1", role = "user", body = "Where is the drill?", items = listOf(drill), createdAt = at),
                        ThreadMessage(id = "m-2", role = "assistant", body = "In the cellar.", items = listOf(drill), createdAt = at),
                    ),
            )
        val turns = turnsOfThread(thread)
        assertEquals(listOf(TurnRole.YOU, TurnRole.TALDRO), turns.map { it.role })
        assertTrue(turns[0].items.isEmpty())
        assertEquals(listOf("i-1"), turns[1].items.map { it.id })
    }

    /**
     * A role the client does not know is somebody, not taldro: a future `system` or `tool` row rendered as an
     * ANSWER would put words in the product's mouth, and rendered as a question puts them in the person's --
     * of which the second is the smaller lie and the visibly odd one.
     * Mutation: make the `else` branch TALDRO -> this fails.
     */
    @Test
    fun an_unknown_role_is_not_taldro() {
        val thread =
            WireThread(
                id = "t-1",
                title = "x",
                createdAt = at,
                updatedAt = at,
                messages = listOf(ThreadMessage(id = "m-1", role = "tool", body = "…", items = emptyList(), createdAt = at)),
            )
        assertEquals(TurnRole.YOU, turnsOfThread(thread).single().role)
    }
}
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`:

```kotlin
    /**
     * Between the contract PR and the implementation PRs every new route answers 501, and `server` is not a
     * name a person or a flow can act on. It is named for the same reason slice 1 named 502 `bad_gateway`:
     * `*.errorCode` nodes are what the Maestro flows assert, and an unnamed status is an unassertable one.
     * Mutation: drop the `501` arm from `Server.code` -> this fails with `server`.
     */
    @Test
    fun a_501_is_named_not_implemented() {
        val published = ErrorParser.parse(501, envelope("not_implemented", "not yet"), null)
        assertEquals("not_implemented", published.code)
    }
```

- [ ] **Step 3: Run them, see them fail**

Run: `git push -u origin feat/app-ai-ask-wire`, then

`w0-build feat/app-ai-ask-wire 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.TurnsTest" --tests "com.taldro.app.net.ErrorParserTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: turnOfAnswer`, `Unresolved reference: TurnRole`, `Unresolved reference: questionTurn`, `Unresolved reference: turnsOfThread` — and `a_501_is_named_not_implemented` red on `expected:<not_implemented> but was:<server>` once the file compiles. `EXIT=1`.

- [ ] **Step 4: The capability**

`app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt` — if slice 1 has not created it, this is the whole file:

```kotlin
package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiInfo

/**
 * What `GET /api/v1/server` said this instance can do, and the only thing any AI surface is allowed to ask.
 *
 * Four independent booleans, read independently. [drafts] and [ask] each need a configured provider; [generic]
 * says the provider is not Anthropic and changes one sentence; [smartSearch] needs NO provider at all -- it is
 * the server's `TALDRO_EMBEDDINGS`, computed in the API process -- so an instance with no AI whatsoever can
 * still answer true to it. Anything that guessed one from another would be wrong on a real server.
 *
 * [NONE] is what the app holds before the server has been asked AND after the ask failed. That is not a
 * placeholder: the honest rendering of not knowing whether a feature exists is the rendering of no.
 */
data class AiCapability(
    val drafts: Boolean,
    val ask: Boolean,
    val generic: Boolean,
    val smartSearch: Boolean,
) {
    companion object {
        val NONE: AiCapability = AiCapability(drafts = false, ask = false, generic = false, smartSearch = false)
    }
}

fun AiInfo.toCapability(): AiCapability =
    AiCapability(drafts = drafts, ask = ask, generic = generic, smartSearch = smartSearch)
```

If slice 1 HAS created it, it holds `AiCapability(drafts, generic)`: add `val ask: Boolean,` after `drafts` and `val smartSearch: Boolean,` after `generic`, add both to `NONE`, and extend `toCapability()` with the two fields. Named arguments everywhere mean no call site changes except `NONE`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt`, add the flow the file's own KDoc already promises ("adds `ai: StateFlow<AiCapability>` beside [auth] and one line to [refresh]"):

```kotlin
    private val mutableAi = MutableStateFlow(AiCapability.NONE)

    /** What this instance's AI can do. [AiCapability.NONE] until asked, and again whenever the ask fails. */
    val ai: StateFlow<AiCapability> = mutableAi.asStateFlow()
```

one line in `refresh`'s `Ok` arm, beside `mutableAuth.value = …`:

```kotlin
                mutableAi.value = result.value.ai.toCapability()
```

and one in the `Err` arm, beside `mutableAuth.value = AuthCapability.UNKNOWN`:

```kotlin
                mutableAi.value = AiCapability.NONE
```

- [ ] **Step 5: The 501, the `ai` api and the six calls**

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`, in `Server.code`'s `when`, above `else`:

```kotlin
                    501 -> "not_implemented"
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, on `GeneratedApis` beside `items` (slice 1 may already have added it; if it is there, leave it):

```kotlin
    /** `POST …/ai/draft`, `POST …/ai/ask`, the three thread routes and `GET /me/ai`. */
    val ai: AiApi get() = AiApi(baseUrl(), http)
```

`app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt` — whole file if slice 1 has not created it; otherwise add only the five `ask`/thread methods and leave `draft` and `allowance` exactly as they are:

```kotlin
package com.taldro.app.ai

import com.taldro.app.api.generated.models.AskAnswer
import com.taldro.app.api.generated.models.AskRequest
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.Thread as WireThread
import com.taldro.app.api.generated.models.ThreadSummary
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.map

/**
 * The AI operations, over the generated client. It caches nothing and invalidates nothing: a draft and an
 * answer are reads of a model, not writes to this inventory, and the one thing here that changes server state
 * -- a thread -- is re-read by its own screen rather than mirrored on the device.
 *
 * `Thread` is imported ALIASED because the generated model of that name shadows `java.lang.Thread`, which
 * Kotlin/JVM imports by default. The explicit import wins, but a file that used both names would be unreadable;
 * `Role.kt` aliases `WireRole` for the same reason.
 */
class AiRepository(
    private val client: TaldroClient,
    private val active: ActiveInventory,
) {
    /** `GET /me/ai`: the caller's own allowance. One question and one draft each spend one action of it. */
    suspend fun allowance(): ApiResult<MyAi> = client.call { ai.myAi() }

    /**
     * `POST …/ai/ask`. [threadId] null starts a conversation and the answer says which one it started.
     *
     * The body carries EXACTLY the question and, for a follow-up, the thread -- nothing about how the question
     * was produced. A question somebody spoke into the phone is indistinguishable here from one they typed,
     * which is the whole of this app's claim that the API never sees audio (`AskVoiceTest`).
     */
    suspend fun ask(
        threadId: String?,
        question: String,
    ): ApiResult<AskAnswer> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.ask(inv, AskRequest(threadId = threadId, question = question)) }
    }

    suspend fun threads(): ApiResult<List<ThreadSummary>> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.listThreads(inv) }.map { it.threads }
    }

    suspend fun thread(id: String): ApiResult<WireThread> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.getThread(inv, id) }
    }

    suspend fun deleteThread(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.deleteThread(inv, id) }
    }

    suspend fun deleteThreads(): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.deleteThreads(inv) }
    }

    /**
     * No active inventory: answered locally rather than sent. The repositories all do this (`ItemRepository`
     * has the same guard) because a request to `/inventories/null/...` is a 400 the server has to parse, and
     * the screen that would show it is a screen that already says "Pick an inventory".
     */
    private fun noInventory(): ApiResult.Err =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))
}
```

Use whatever `ItemRepository`'s own no-inventory guard constructs — read it and copy it exactly rather than inventing a second spelling.

In `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt`, beside `search`:

```kotlin
    /**
     * `GET …/search`: the word match AND, on a server that computes embeddings, the matches by meaning under
     * it. NOT an AI route -- no provider is dialled, nothing leaves the server and nobody is billed -- which is
     * why it lives here beside [search] and not on `AiRepository`. It takes no `parent` and no cursor: it is a
     * ranked top-N over the whole inventory, which is why only Home draws its results (plan, decided question 7).
     */
    suspend fun searchByMeaning(
        q: String,
        limit: Long = MEANING_LIMIT,
    ): ApiResult<SearchResults> {
        val inv = active.id ?: return noInventory()
        return client.call { items.search(inv, q, limit) }
    }
```

with `private const val MEANING_LIMIT = 20L` in the file's companion, beside the other limits.

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, after `val trash` (skip if slice 1 has already added it):

```kotlin
    /** The AI operations: slice 1's draft and allowance, slice 2's ask and threads. */
    val aiRepo: AiRepository = AiRepository(client, activeInventory)
```

- [ ] **Step 6: The turn adapter and the meaning hits**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/Turns.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.api.generated.models.AskAnswer
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.Thread as WireThread

/** Who said a turn. The wire calls them `user` and `assistant`; a person reads "You" and "taldro". */
enum class TurnRole { YOU, TALDRO }

/**
 * One turn of a conversation, in the one shape the screen renders.
 *
 * The contract gives a turn two ways -- `AskAnswer` for the turn just made, `ThreadMessage` for one read back
 * -- and this type is why no screen knows which it was given. [id] is stable so a `LazyColumn` can key on it;
 * a turn made in this session has no server id yet, so [questionTurn] and [turnOfAnswer] take one from the
 * caller's own counter.
 */
data class AskTurn(
    val id: String,
    val role: TurnRole,
    val body: String,
    val items: List<AskItem>,
)

/**
 * The person's own words. Never carries items: an item chip under somebody's question is a claim about what
 * they said that nobody made, and the API stores a `user` row with an items array exactly as it stores an
 * `assistant` one, so dropping them here is a rule and not a no-op ([turnsOfThread] drops them too).
 */
fun questionTurn(
    id: String,
    question: String,
): AskTurn = AskTurn(id = id, role = TurnRole.YOU, body = question, items = emptyList())

/**
 * The answer just received, with the items the server cited, in the order the server cited them.
 *
 * [id] comes from the caller, because an answer read off the wire has no id of its own -- only the thread it
 * belongs to. Deriving one from the text would collide the day the same answer is given twice in one thread,
 * which is a `LazyColumn` drawing one of the two turns.
 */
fun turnOfAnswer(
    id: String,
    answer: AskAnswer,
): AskTurn = AskTurn(id = id, role = TurnRole.TALDRO, body = answer.answer, items = answer.items)

/**
 * A conversation read back. Since the coordinator's change to the contract a stored answer carries the same
 * `items` an answer does, hydrated by the API at read time, so a reopened conversation renders exactly like a
 * fresh one and this function is a map.
 *
 * A role this client does not know is rendered as the PERSON's, not taldro's: a future `system` or `tool` row
 * shown as an answer would put words in the product's mouth, which is the larger of the two possible lies.
 */
fun turnsOfThread(thread: WireThread): List<AskTurn> =
    thread.messages.map { message ->
        val role = if (message.role == ASSISTANT) TurnRole.TALDRO else TurnRole.YOU
        AskTurn(
            id = message.id,
            role = role,
            body = message.body,
            items = if (role == TurnRole.TALDRO) message.items else emptyList(),
        )
    }

private const val ASSISTANT = "assistant"
```

If Step 1 found `itemIds` instead of `items`, the one line becomes `items = emptyList()` with a comment naming the contract field that will replace it, and `TurnsTest.a_question_turn_never_carries_items` asserts `turns[1].items.isEmpty()` instead. That is the only difference.

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/MeaningHit.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.SearchMatch
import com.taldro.app.api.generated.models.SearchResults

/**
 * One hit the word search did not find. [path] is the server's own ancestry, root first, which is why a
 * meaning row can say where the thing is without waiting for the tag index to page (`LocateLine.Building`
 * never happens in this section).
 */
data class MeaningHit(
    val item: ItemDto,
    val path: List<PathEntry>,
)

/**
 * The hits worth drawing under the word matches: the ones the server labelled `meaning`, minus anything the
 * list above is already showing.
 *
 * Both filters are load-bearing. The server labels an item found BOTH ways `word`, because that is the
 * stronger statement to a person -- so a `word` hit here is one the grid above either has or will have on its
 * next page, and drawing it twice would be the same thing under two headings. [exclude] is the ids on screen
 * right now: without it the same item would carry `Tags.browseRow(id)` twice, and every Maestro `tapOn` on
 * that row would be ambiguous rather than merely ugly.
 */
fun meaningHitsOf(
    results: SearchResults,
    exclude: Set<String>,
): List<MeaningHit> =
    results.hits
        .filter { it.matched == SearchMatch.MEANING && it.id !in exclude }
        .map { MeaningHit(item = it.toItemDto(), path = it.path) }
```

`toItemDto()` is the one private function that depends on Step 1's second finding: with a flattened `SearchHit` it constructs an `ItemDto` from the inline properties; with a nested one it is `it.item`. Write it as a `private fun SearchHit.toItemDto(): ItemDto` in this file and nowhere else.

- [ ] **Step 7: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ai-ask-wire 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*" --tests "com.taldro.app.net.*"; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 8: The mutations**

1. Make `turnsOfThread` map `message.items` for every role → `a_question_turn_never_carries_items` fails on `assertTrue(turns[0].items.isEmpty())`.
2. Make the unknown-role `else` branch `TurnRole.TALDRO` → `an_unknown_role_is_not_taldro` fails on `assertEquals(TurnRole.YOU, turnsOfThread(thread).single().role)`.
3. Drop the `501` arm from `Server.code` → `a_501_is_named_not_implemented` fails on `assertEquals("not_implemented", published.code)`.

Revert all three.

- [ ] **Step 9: Format and commit**

Run `w0-fmt feat/app-ai-ask-wire app | git apply` if anything needs it, then:

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/Turns.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/MeaningHit.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/TurnsTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt
git commit -m "feat(app): the ask, threads and search wire, and the two new capability flags"
```

---

## Task 2: The copy — the mapping onto the web, the three renames, and the words only Android says

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/VoiceCopyTest.kt`
- Create or extend: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`
- Modify: whatever `git grep` finds in Step 1
- Branch: `feat/app-ai-ask-wire` (continues Task 1)

**Interfaces:**
- Produces on `AiCopy`: `AI_CARD_TITLE`, `ASK_NAV`, `ASK_LABEL`, `ASK_PLACEHOLDER`, `ASK_SEND`, `ASK_SENDING`, `ASK_THINKING`, `ASK_EMPTY`, `ASK_FAILED`, `TURN_YOU`, `TURN_TALDRO`, `ANSWER_ITEMS_LABEL`, `NEW_CONVERSATION`, `THREADS_HEADING`, `THREADS_EMPTY`, `THREAD_DELETE`, `THREADS_DELETE_ALL`, `THREADS_DELETE_ALL_TITLE`, `THREADS_DELETE_ALL_BODY`, `THREADS_DELETE_ALL_CONFIRM`, `THREAD_PRIVACY`, `MEANING_HEADING`, `MEANING_MARK`, `MEANING_FAILED`, `NOTHING_BY_MEANING`, `fun threadWhen(relative: String): String`, `fun aiActionsLeft(left: Long): String`, `fun noticeForAsk(error: TaldroError): String`.
- Renames on `AiCopy`: `counter(left)` → `aiActionsLeft(left)`; `EXHAUSTED` and `UNVERIFIED` keep their names and change their text.
- Produces `object VoiceCopy` with `MIC_ACTION`, `MIC_CANCEL`, `MIC_LISTENING`, `MIC_NO_SPEECH`, `MIC_DENIED`, `MIC_FAILED`, `SPEAK_SWITCH`, `SPEAK_TAP_TO_STOP`.

**The mapping.** Every Android constant below carries the web constant it copies and the string is identical character for character, ellipsis and full stop included. The reference is `docs/superpowers/plans/2026-09-18-ai-slice2-web.md`, *Decided questions* 1; the file is `ui/web/src/ai/copy.ts`.

| Android (`AiCopy`) | Web (`copy.ts`) | Note |
|---|---|---|
| `aiActionsLeft(n)` | `aiActionsLeft(n)` | renamed from slice 1's `counter(n)`; `1 free AI action left` / `{n} free AI actions left` |
| `EXHAUSTED` | `ALLOWANCE_USED` | text changed: `Your free AI actions are used up.` |
| `UNVERIFIED` | `EMAIL_UNVERIFIED` | text changed: `Confirm your email address to use AI.` |
| `AI_CARD_TITLE` | `AI_CARD_TITLE` | new; the Settings group heading, was an inline `"AI"` |
| `ASK_NAV` | `ASK_NAV` | the place-bar control's accessible name and the ask screen's title |
| `ASK_LABEL` | `ASK_LABEL` | the question field's label |
| `ASK_PLACEHOLDER` | `ASK_PLACEHOLDER` | the question field's placeholder |
| `ASK_SEND` | `ASK_SEND` | the primary |
| `ASK_SENDING` | `ASK_SENDING` | the primary while a question is in flight |
| `ASK_THINKING` | `ASK_THINKING` | the pending turn |
| `ASK_EMPTY` | `ASK_EMPTY` | an empty conversation |
| `ASK_FAILED` | `ASK_FAILED` | every failure that is not one of the two refusals |
| `TURN_YOU` | `TURN_YOU` | the label on a question turn |
| `TURN_TALDRO` | `TURN_TALDRO` | the label on an answer turn |
| `ANSWER_ITEMS_LABEL` | `ANSWER_ITEMS_LABEL` | the chip group's accessible name; not drawn as a heading |
| `NEW_CONVERSATION` | `NEW_CONVERSATION` | clears the conversation in place (decided question 2) |
| `THREADS_HEADING` | `THREADS_HEADING` | the list screen's title AND the word that opens it |
| `THREADS_EMPTY` | `THREADS_EMPTY` | instead of the list |
| `THREAD_DELETE` | `THREAD_DELETE` | the dense hold-to-confirm on a row |
| `THREADS_DELETE_ALL` | `THREADS_DELETE_ALL` | the hold-to-confirm under the list |
| `THREADS_DELETE_ALL_BODY` | `THREADS_DELETE_ALL_BODY` | the dimmed sentence beside that control |
| `THREADS_DELETE_ALL_TITLE` | `THREADS_DELETE_ALL_TITLE` | **unused on Android**: no dialogs (decided question 1) |
| `THREADS_DELETE_ALL_CONFIRM` | `THREADS_DELETE_ALL_CONFIRM` | **unused on Android**, same reason |
| `THREAD_PRIVACY` | `THREAD_PRIVACY` | one paragraph on the list screen |
| `threadWhen(relative)` | `threadWhen(iso)` | Android takes the already-formatted phrase from `Dates.kt` (decided question 1) |
| `MEANING_HEADING` | `MEANING_HEADING` | above the second section of Home's list |
| `MEANING_MARK` | `MEANING_MARK` | on every row of that section |
| `MEANING_FAILED` | `MEANING_FAILED` | in the section's place when the search fails |
| `NOTHING_BY_MEANING` | `NOTHING_BY_MEANING` | Home's empty state on a server that searches by meaning |

**Unchanged from slice 1**, kept character for character: `SWITCH`, `ACTION`, `PROGRESS`, `MARK`, `FAILED`, `GENERIC_MODEL`, `REASON_ALLOWANCE_USED`, `REASON_EMAIL_UNVERIFIED`, `privacy(generic)`. The privacy paragraph already says "and answer questions" and needs no change for this slice.

**Android only** — no web counterpart exists and none is invented for one:

| Constant | English | Where it appears |
|---|---|---|
| `MIC_ACTION` | `Speak your question` | The microphone's accessible name, in the question field |
| `MIC_CANCEL` | `Stop listening` | The same control while it is listening |
| `MIC_LISTENING` | `Listening…` | The question field's supporting line while the recogniser runs |
| `MIC_NO_SPEECH` | `No speech heard` | The recogniser heard nothing, or timed out |
| `MIC_DENIED` | `Without the microphone taldro cannot hear you. You can turn it on in the phone's settings, or type your question.` | The permission was refused |
| `MIC_FAILED` | `Could not turn that into words` | Every other recogniser failure |
| `SPEAK_SWITCH` | `Speak answers` | The Settings switch, beside **Draft items from photos automatically** |
| `SPEAK_TAP_TO_STOP` | `Tap to stop` | Under an answer while it is being spoken |

- [ ] **Step 1: Find every hit of the three renames**

Run, locally:

```bash
git grep -n "free AI draft\|Your free AI drafts\|to use AI drafts\|AiCopy.counter\|SettingsGroup(\"AI\"" -- app
```

Write the hit list into the PR body. On the day this plan was written slice 1's Android PR 1 had not merged and the list was empty; if it has merged, the hits are in `ai/AiCopy.kt`, `ai/AiCopyTest.kt`, `ui/screens/SettingsScreen.kt` and possibly `vm/DraftViewModel.kt` and `ui/screens/DraftScreen.kt`. Rename **every** hit to this table's strings, whatever the file list is on the day. If slice 1's PR 2 lands afterwards carrying the old names, that is a rebase conflict in one module and is resolved towards this table.

Run the same sweep over the test bodies, because Task 1 added a fourth AI boolean:

```bash
git grep -n 'putJsonObject("ai")' -- app/shared/src/commonTest
```

Every hit becomes a call to `serverBody(...)` from `AiBodies.kt`; a test file that spells the object by hand goes on asserting against a server the API no longer has.

- [ ] **Step 2: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every word of AI slice 2, pinned character for character against the web's `ui/web/src/ai/copy.ts`.
 *
 * This file is the reason the two clients are one product. The strings are written once in the web lane's plan
 * and copied here; a test that merely asserted "some message appears" would let the two drift into two
 * products, and the drift would be invisible on either one alone. If a string here has to change, it changes
 * in `ui/web/src/ai/copy.ts` in the same week or it does not change.
 */
class AiCopyMappingTest {
    /**
     * The three slice-1 strings this slice renames, because the counter now counts questions as well as
     * drafts: one question is one AI action against the same ledger, and somebody who has just asked something
     * and watched "free AI drafts" drop has been told a falsehood.
     * Mutation: leave `counter` named and worded as slice 1 had it -> the first assertion fails to compile,
     * and once renamed, the singular assertion fails.
     */
    @Test
    fun the_counter_and_the_two_refusals_count_actions_now() {
        assertEquals("1 free AI action left", AiCopy.aiActionsLeft(1))
        assertEquals("0 free AI actions left", AiCopy.aiActionsLeft(0))
        assertEquals("12 free AI actions left", AiCopy.aiActionsLeft(12))
        assertEquals("Your free AI actions are used up.", AiCopy.EXHAUSTED)
        assertEquals("Confirm your email address to use AI.", AiCopy.UNVERIFIED)
        assertEquals("AI", AiCopy.AI_CARD_TITLE)
    }

    @Test
    fun every_word_of_asking_is_the_web_s_word() {
        assertEquals("Ask taldro", AiCopy.ASK_NAV)
        assertEquals("Your question", AiCopy.ASK_LABEL)
        assertEquals("Where is the cordless drill?", AiCopy.ASK_PLACEHOLDER)
        assertEquals("Ask", AiCopy.ASK_SEND)
        assertEquals("Asking…", AiCopy.ASK_SENDING)
        assertEquals("Looking through this inventory…", AiCopy.ASK_THINKING)
        assertEquals(
            "Ask about anything in this inventory — where something is, what is in a box, how many you have.",
            AiCopy.ASK_EMPTY,
        )
        assertEquals("No answer this time", AiCopy.ASK_FAILED)
        assertEquals("You", AiCopy.TURN_YOU)
        assertEquals("taldro", AiCopy.TURN_TALDRO)
        assertEquals("Items this answer is about", AiCopy.ANSWER_ITEMS_LABEL)
        assertEquals("New conversation", AiCopy.NEW_CONVERSATION)
    }

    @Test
    fun every_word_of_the_conversations_list_is_the_web_s_word() {
        assertEquals("Earlier conversations", AiCopy.THREADS_HEADING)
        assertEquals("No conversations yet.", AiCopy.THREADS_EMPTY)
        assertEquals("Delete this conversation", AiCopy.THREAD_DELETE)
        assertEquals("Delete all conversations", AiCopy.THREADS_DELETE_ALL)
        assertEquals("Delete all conversations?", AiCopy.THREADS_DELETE_ALL_TITLE)
        assertEquals(
            "Every conversation you have had about this inventory is removed from the server. " +
                "This cannot be undone.",
            AiCopy.THREADS_DELETE_ALL_BODY,
        )
        assertEquals("Delete them all", AiCopy.THREADS_DELETE_ALL_CONFIRM)
        assertEquals(
            "Only you can see these conversations. Your questions and taldro's answers are kept on this " +
                "server so you can pick one up again, and are deleted after a while without use. You can " +
                "delete one, or all of them, at any time.",
            AiCopy.THREAD_PRIVACY,
        )
    }

    /**
     * Android takes the already-formatted phrase rather than an ISO string, because `ui/text/Dates.kt` owns
     * every relative phrase this product prints and takes a clock so a test can pin one without a clock. The
     * SENTENCE is the web's; only the argument differs.
     * Mutation: return the phrase without the prefix -> both assertions fail.
     */
    @Test
    fun a_row_says_when_it_was_last_used() {
        assertEquals("Last used 2 days ago", AiCopy.threadWhen("2 days ago"))
        assertEquals("Last used just now", AiCopy.threadWhen("just now"))
    }

    @Test
    fun every_word_of_searching_by_meaning_is_the_web_s_word() {
        assertEquals("Also matching by meaning", AiCopy.MEANING_HEADING)
        assertEquals("matched by meaning", AiCopy.MEANING_MARK)
        assertEquals("Could not look by meaning this time", AiCopy.MEANING_FAILED)
        assertEquals(
            "Nothing matches those words, and nothing in here is close in meaning either.",
            AiCopy.NOTHING_BY_MEANING,
        )
    }

    /**
     * The same rule slice 1 wrote for drafts, with the ask's own fallback sentence. Only the two 403 reasons
     * get a line of their own, because only they tell somebody something they can do; the provider being down,
     * the instance being busy, the limiter, a timeout and a phone with no signal are one fact from where the
     * person is standing, and five sentences for it would be five guesses about what to try next.
     * Mutation: return `AiCopy.FAILED` (the draft's words) as the fallback -> the last assertion fails.
     */
    @Test
    fun every_failure_of_an_ask_gets_its_line() {
        val used = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_ALLOWANCE_USED)
        val unverified = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_EMAIL_UNVERIFIED)
        assertEquals(AiCopy.EXHAUSTED, AiCopy.noticeForAsk(used))
        assertEquals(AiCopy.UNVERIFIED, AiCopy.noticeForAsk(unverified))
        listOf(
            TaldroError.Server(502, "upstream", null),
            TaldroError.Server(503, "busy", null, reason = "ai_busy"),
            TaldroError.Server(501, "not yet", null),
            TaldroError.RateLimited(41, 429, "slow down", null),
            TaldroError.Timeout(null, "took too long", null),
            TaldroError.Network(IllegalStateException("no route")),
            TaldroError.Forbidden(403, "viewer", null),
        ).forEach { assertEquals(AiCopy.ASK_FAILED, AiCopy.noticeForAsk(it), it.code) }
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/ai/VoiceCopyTest.kt`:

```kotlin
package com.taldro.app.ai

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The words that exist only on Android, in their own object and their own test, so that `AiCopy.kt` can be
 * read line for line against `ui/web/src/ai/copy.ts` and every difference between the two files is a defect.
 * Mixing seven microphone strings into `AiCopy` would have made that comparison permanently useless.
 */
class VoiceCopyTest {
    @Test
    fun the_microphone_says_exactly_these_things() {
        assertEquals("Speak your question", VoiceCopy.MIC_ACTION)
        assertEquals("Stop listening", VoiceCopy.MIC_CANCEL)
        assertEquals("Listening…", VoiceCopy.MIC_LISTENING)
        assertEquals("No speech heard", VoiceCopy.MIC_NO_SPEECH)
        assertEquals(
            "Without the microphone taldro cannot hear you. You can turn it on in the phone's settings, " +
                "or type your question.",
            VoiceCopy.MIC_DENIED,
        )
        assertEquals("Could not turn that into words", VoiceCopy.MIC_FAILED)
    }

    @Test
    fun speaking_an_answer_says_exactly_these_things() {
        assertEquals("Speak answers", VoiceCopy.SPEAK_SWITCH)
        assertEquals("Tap to stop", VoiceCopy.SPEAK_TAP_TO_STOP)
    }
}
```

- [ ] **Step 3: Run them, see them fail**

Run: `git push`, then

`w0-build feat/app-ai-ask-wire 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*Copy*"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: VoiceCopy`, `Unresolved reference: aiActionsLeft`, `Unresolved reference: ASK_NAV`, `Unresolved reference: noticeForAsk`. `EXIT=1`.

- [ ] **Step 4: Implement**

Extend `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` (or create it with slice 1's constants plus these, per Global Constraints). Slice 1's `counter` becomes:

```kotlin
    /**
     * The allowance, counted in ACTIONS and not in drafts: one question and one draft each spend one, against
     * one ledger, and `GET /me/ai`'s `taste_remaining` counts down by one for either. Slice 1 called this
     * `counter` and said "drafts"; somebody who asked a question and watched "free AI drafts" drop had been
     * told a falsehood.
     */
    fun aiActionsLeft(left: Long): String = if (left == 1L) "1 free AI action left" else "$left free AI actions left"
```

and the two refusals and the card title:

```kotlin
    const val EXHAUSTED: String = "Your free AI actions are used up."
    const val UNVERIFIED: String = "Confirm your email address to use AI."

    /** The Settings group's heading, which slice 1 spelled inline. In here so the two clients share one word. */
    const val AI_CARD_TITLE: String = "AI"
```

then the new blocks, each with a one-line KDoc naming where it appears:

```kotlin
    // --- ask taldro ---

    /** The place-bar control's accessible name, and the ask screen's title. */
    const val ASK_NAV: String = "Ask taldro"
    const val ASK_LABEL: String = "Your question"
    const val ASK_PLACEHOLDER: String = "Where is the cordless drill?"
    const val ASK_SEND: String = "Ask"
    const val ASK_SENDING: String = "Asking…"

    /** The pending turn, INSIDE the conversation, replaced in place by the answer it becomes. */
    const val ASK_THINKING: String = "Looking through this inventory…"
    const val ASK_EMPTY: String =
        "Ask about anything in this inventory — where something is, what is in a box, how many you have."

    /** Every failure that is not one of the two 403 refusals. See [noticeForAsk]. */
    const val ASK_FAILED: String = "No answer this time"
    const val TURN_YOU: String = "You"
    const val TURN_TALDRO: String = "taldro"

    /** The chip group's accessible name. Never drawn as a heading: it is what a screen reader hears. */
    const val ANSWER_ITEMS_LABEL: String = "Items this answer is about"
    const val NEW_CONVERSATION: String = "New conversation"

    // --- conversations ---

    const val THREADS_HEADING: String = "Earlier conversations"
    const val THREADS_EMPTY: String = "No conversations yet."
    const val THREAD_DELETE: String = "Delete this conversation"
    const val THREADS_DELETE_ALL: String = "Delete all conversations"

    /**
     * The web's confirmation dialog. THIS APP HAS NO DIALOGS (`HoldToConfirm`'s KDoc), so the title and the
     * button below are deliberately unused here and the body is the dimmed sentence beside the press-and-hold.
     * They are kept so this file stays diffable against `ui/web/src/ai/copy.ts` line for line.
     */
    @Suppress("unused")
    const val THREADS_DELETE_ALL_TITLE: String = "Delete all conversations?"
    const val THREADS_DELETE_ALL_BODY: String =
        "Every conversation you have had about this inventory is removed from the server. This cannot be undone."

    @Suppress("unused")
    const val THREADS_DELETE_ALL_CONFIRM: String = "Delete them all"

    /**
     * No number of days, on purpose. Retention is `TALDRO_AI_THREAD_RETENTION_DAYS` -- 30 by default, `0`
     * meaning for ever -- and no endpoint publishes it, so "kept for 30 days" would be this screen stating a
     * server setting it cannot read and being wrong on the first self-hosted instance that changed it.
     */
    const val THREAD_PRIVACY: String =
        "Only you can see these conversations. Your questions and taldro's answers are kept on this server " +
            "so you can pick one up again, and are deleted after a while without use. You can delete one, " +
            "or all of them, at any time."

    /** [relative] comes from `ui/text/Dates.kt`, which owns every relative phrase this product prints. */
    fun threadWhen(relative: String): String = "Last used $relative"

    // --- search by meaning ---

    const val MEANING_HEADING: String = "Also matching by meaning"

    /** On every row of that section. A WORD, never a tint: state is never carried by colour alone. */
    const val MEANING_MARK: String = "matched by meaning"
    const val MEANING_FAILED: String = "Could not look by meaning this time"
    const val NOTHING_BY_MEANING: String =
        "Nothing matches those words, and nothing in here is close in meaning either."

    /**
     * One line for every way an ask can fail. [noticeFor]'s twin, and separate from it for one word: a draft
     * that fails says "No draft this time" and a question that fails says "No answer this time". Collapsing
     * the two into one function with a parameter would have put the decision at every call site.
     */
    fun noticeForAsk(error: TaldroError): String =
        when {
            error is TaldroError.Forbidden && error.reason == REASON_ALLOWANCE_USED -> EXHAUSTED
            error is TaldroError.Forbidden && error.reason == REASON_EMAIL_UNVERIFIED -> UNVERIFIED
            else -> ASK_FAILED
        }
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceCopy.kt`:

```kotlin
package com.taldro.app.ai

/**
 * The words that exist only on Android: the microphone, and reading an answer aloud.
 *
 * A SEPARATE object from [AiCopy], deliberately. `AiCopy` is the file a reader compares line for line with the
 * web's `ui/web/src/ai/copy.ts`, and every difference between those two files is a defect. Android has voice
 * because `SpeechRecognizer` can be made to run on the device and the audio genuinely stays there; the browser
 * cannot make that promise, so the web makes none and says nothing (the web plan's decided question 11). Seven
 * strings with no counterpart, mixed into the shared file, would make that comparison permanently useless.
 */
object VoiceCopy {
    /** The microphone's accessible name. There is no visible word: it is an icon in a text field. */
    const val MIC_ACTION: String = "Speak your question"
    const val MIC_CANCEL: String = "Stop listening"
    const val MIC_LISTENING: String = "Listening…"

    /** The recogniser heard nothing, or gave up waiting. Not a failure: a plain fact, and try again. */
    const val MIC_NO_SPEECH: String = "No speech heard"

    /**
     * The runtime permission was refused. It names the way back AND the way around, because a person who
     * refused by accident wants the first and a person who meant it wants the second.
     */
    const val MIC_DENIED: String =
        "Without the microphone taldro cannot hear you. You can turn it on in the phone's settings, " +
            "or type your question."

    /** Every other recogniser failure. One sentence, for the reason `AiCopy.noticeForAsk` gives. */
    const val MIC_FAILED: String = "Could not turn that into words"

    /** The Settings switch, beside slice 1's. Off by default: a phone that starts talking was not asked to. */
    const val SPEAK_SWITCH: String = "Speak answers"

    /** Under an answer while it is being spoken. The word is the affordance; a silent tap target is a lie. */
    const val SPEAK_TAP_TO_STOP: String = "Tap to stop"
}
```

- [ ] **Step 5: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ai-ask-wire 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*"; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 6: The mutations**

1. Drop the `left == 1L` branch of `aiActionsLeft` → `the_counter_and_the_two_refusals_count_actions_now` fails on `assertEquals("1 free AI action left", AiCopy.aiActionsLeft(1))`.
2. Make `noticeForAsk` fall back to `FAILED` (slice 1's draft words) → `every_failure_of_an_ask_gets_its_line` fails on `assertEquals(AiCopy.ASK_FAILED, AiCopy.noticeForAsk(it), it.code)`.
3. Return `relative` unprefixed from `threadWhen` → `a_row_says_when_it_was_last_used` fails on `assertEquals("Last used 2 days ago", AiCopy.threadWhen("2 days ago"))`.

Revert all three.

- [ ] **Step 7: Format and commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceCopy.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/VoiceCopyTest.kt
# plus every path Step 1's grep found, named individually
git commit -m "feat(app): the words of ask taldro, mapped onto the web's, and the counter that counts actions"
```

---

## Task 3: "Speak answers" — the stored switch and the second row in the Settings AI block

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SpeakPreference.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SpeakPreference.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SpeakPreference.ios.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsSpeakTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt`
- Branch: `feat/app-ai-ask-wire` (continues Task 2) — **closes PR 1**

**Interfaces:**
- Produces `interface SpeakPreference { fun read(): Boolean; fun write(on: Boolean); class InMemory(stored: Boolean = false) }` with `companion object { const val KEY = "ai_speak_answers"; const val ON = "on"; const val OFF = "off"; fun fromWire(wire: String?): Boolean; fun toWire(on: Boolean): String }` and `expect fun speakPreference(): SpeakPreference`.
- Produces `ScannerPreferences.speakAnswers: StateFlow<Boolean>` and `ScannerPreferences.setSpeakAnswers(on: Boolean)`.
- Produces `AppGraph(..., speakPreference: SpeakPreference = SpeakPreference.InMemory())` and the same parameter on `TestGraph`.
- Produces `SettingsUiState.speakAnswers: Boolean` and `SettingsViewModel.setSpeakAnswers(on: Boolean)`.
- Produces `Tags.SETTINGS_AI_SPEAK = "settings.aiSpeak"`.

- [ ] **Step 1: The failing test**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsSpeakTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.FakeHaptics
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.SpeakPreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "Speak answers": what it stores, what it answers before anybody has touched it, and how a value from a
 * future version degrades.
 *
 * It is a plain Boolean and not slice 1's tri-state. The auto-draft switch needs a third value because it
 * defaults ON where the server has AI and OFF where it does not, so "never chosen" and "chosen false" are
 * different facts. This one defaults off everywhere, so they are the same fact and a third value would be a
 * distinction with nothing behind it.
 */
class SettingsSpeakTest {
    /**
     * OFF until somebody says otherwise -- unlike the draft switch, which defaults on where the server has AI
     * because drafting is what the person asked for by taking the photograph. A phone that starts talking was
     * not asked to.
     * Mutation (MUST-RUN, MA6 first half): default `SpeakPreference.InMemory`'s `stored` to `true` -> the
     * first two assertions fail.
     */
    @Test
    fun speaking_is_off_until_somebody_turns_it_on() {
        val store = SpeakPreference.InMemory()
        assertFalse(store.read())
        val preferences = ScannerPreferences(FakeHaptics(), speakStore = store)
        assertFalse(preferences.speakAnswers.value)
    }

    /**
     * A tap writes through to the store and publishes at once: the flow is what Settings renders AND what the
     * ask screen reads on the way in, and a write that only reached the store would leave the switch showing
     * the old position until the screen was rebuilt.
     * Mutation: drop `speakState.value = on` from `setSpeakAnswers` -> the second assertion reads `false`.
     */
    @Test
    fun a_tap_is_stored_and_published() {
        val store = SpeakPreference.InMemory()
        val preferences = ScannerPreferences(FakeHaptics(), speakStore = store)
        preferences.setSpeakAnswers(true)
        assertTrue(store.read())
        assertTrue(preferences.speakAnswers.value)
        preferences.setSpeakAnswers(false)
        assertFalse(store.read())
        assertFalse(preferences.speakAnswers.value)
    }

    /**
     * The value is a WIRE STRING, like `ThemeChoice.wire` and `HomeScope.wire`, so a value a future version
     * writes degrades to the default instead of throwing on somebody's phone at launch.
     * Mutation: make `fromWire` return `true` for an unknown string -> the third assertion fails.
     */
    @Test
    fun an_unknown_stored_value_degrades_to_off() {
        assertEquals(true, SpeakPreference.fromWire(SpeakPreference.ON))
        assertEquals(false, SpeakPreference.fromWire(SpeakPreference.OFF))
        assertEquals(false, SpeakPreference.fromWire("loudly"))
        assertEquals(false, SpeakPreference.fromWire(null))
    }
}
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, inside the existing catalogue case:

```kotlin
        assertEquals("settings.aiSpeak", Tags.SETTINGS_AI_SPEAK)
```

- [ ] **Step 2: Run it, see it fail**

Run: `git push`, then

`w0-build feat/app-ai-ask-wire 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.SettingsSpeakTest" --tests "com.taldro.app.ui.TagsTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: SpeakPreference`, `Unresolved reference: speakStore`, `Unresolved reference: SETTINGS_AI_SPEAK`. `EXIT=1`.

- [ ] **Step 3: The stored switch, on both platforms**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SpeakPreference.kt`:

```kotlin
package com.taldro.app.platform

/**
 * Whether an answer is read aloud, remembered per device.
 *
 * Shaped like [ThemePreference] and [HomePreference]: one synchronous read at construction, one synchronous
 * write per tap, its own store that no sign-out wipe reaches. How somebody likes to be told an answer is not a
 * credential and has nothing to do with the session record spec 6.2 pins.
 *
 * A plain Boolean, not slice 1's tri-state [AiPreference]: that one defaults ON where the server has AI and
 * OFF where it does not, so "never chosen" is a third fact. This one is off everywhere until it is turned on.
 */
interface SpeakPreference {
    fun read(): Boolean

    fun write(on: Boolean)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk, which is what a test wants. */
    class InMemory(
        private var stored: Boolean = false,
    ) : SpeakPreference {
        override fun read(): Boolean = stored

        override fun write(on: Boolean) {
            stored = on
        }
    }

    companion object {
        const val KEY: String = "ai_speak_answers"
        const val ON: String = "on"
        const val OFF: String = "off"

        /** Anything this version does not recognise -- including a value a later one wrote -- is off. */
        fun fromWire(wire: String?): Boolean = wire == ON

        fun toWire(on: Boolean): String = if (on) ON else OFF
    }
}

expect fun speakPreference(): SpeakPreference
```

Create the two actuals beside the existing preference actuals, copying their shape exactly — `SpeakPreference.android.kt` over the same `SharedPreferences` file `ThemePreference.android.kt` uses, and `SpeakPreference.ios.kt` over `NSUserDefaults.standardUserDefaults`. Both store `SpeakPreference.toWire(on)` under `SpeakPreference.KEY` and read through `SpeakPreference.fromWire`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt`, one constructor parameter after the existing stores and one pair beside `theme`:

```kotlin
    private val speakStore: SpeakPreference = SpeakPreference.InMemory(),
```

```kotlin
    /** Read once, at construction, like [theme]: the ask screen reads it on its first frame. */
    private val speakState = MutableStateFlow(speakStore.read())

    /** Whether an answer is read aloud (slice 2). Off until somebody turns it on. */
    val speakAnswers: StateFlow<Boolean> = speakState.asStateFlow()

    fun setSpeakAnswers(on: Boolean) {
        speakStore.write(on)
        speakState.value = on
    }
```

Thread `speakPreference: SpeakPreference = SpeakPreference.InMemory()` through `AppGraph`'s constructor beside `themePreference`, into the `ScannerPreferences` it builds, and through `TestGraph` the same way. `TaldroApplication.kt` and `IosAppHost.kt` pass `speakPreference()` where they already pass `themePreference()`.

- [ ] **Step 4: The Settings row**

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, on `SettingsUiState`:

```kotlin
    /** `Speak answers` (slice 2). Off until turned on, independent of every capability: the phone speaks. */
    val speakAnswers: Boolean = false,
```

in the existing AI collector (slice 1's `work.launch { combine(capabilities.ai, preferences.autoDraftChoice) … }`), fold the third flow in; if slice 1 has not landed, this is its own collector:

```kotlin
        work.launch {
            preferences.speakAnswers.collect { on -> mutable.update { it.copy(speakAnswers = on) } }
        }
```

and beside `setAutoDraft`:

```kotlin
    fun setSpeakAnswers(on: Boolean) = preferences.setSpeakAnswers(on)
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`, the AI group's heading comes from the copy object and the block gains its second switch. The group condition becomes `state.aiDrafts || state.aiAsk` — a server with ask and no drafts must still have the block, and a server with neither must have nothing at all:

```kotlin
            if (state.aiDrafts || state.aiAsk) {
                SettingsGroup(AiCopy.AI_CARD_TITLE, modifier = Modifier.testTag(Tags.SETTINGS_AI_BLOCK)) {
                    AiBlock(state, vm)
                }
            }
```

and inside `AiBlock`, immediately after slice 1's `SwitchRow(AiCopy.SWITCH, …)`:

```kotlin
    // Beside the draft switch and not in a group of its own: both are "what should AI do without being asked
    // each time", and the privacy paragraph below covers the pair. Composed wherever the block is, including on
    // a server with ask and no drafts -- speaking is the PHONE's, not the server's, so it is never gated on a
    // capability; what is gated is the screen that has anything to speak.
    SwitchRow(VoiceCopy.SPEAK_SWITCH, state.speakAnswers, Tags.SETTINGS_AI_SPEAK, vm::setSpeakAnswers)
```

If slice 1 has not landed, this task writes `AiBlock`, `state.aiDrafts`, `state.aiAsk` and the `SwitchRow` for the draft switch too, exactly as slice 1's Task 4 specifies them, and slice 1 then finds them there.

Add `SETTINGS_AI_SPEAK` to `Tags` with a one-line KDoc and append it to `Tags.all`.

- [ ] **Step 5: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ai-ask-wire 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.*" --tests "com.taldro.app.ui.TagsTest" --tests "com.taldro.app.ai.*"; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 6: The mutations**

1. **MUST-RUN (MA6, first half).** Default `SpeakPreference.InMemory`'s `stored` to `true` → `speaking_is_off_until_somebody_turns_it_on` fails on `assertFalse(store.read())`. Revert.
2. Drop `speakState.value = on` from `setSpeakAnswers` → `a_tap_is_stored_and_published` fails on `assertTrue(preferences.speakAnswers.value)`. Revert.
3. Make `SpeakPreference.fromWire` return `true` for an unknown string → `an_unknown_stored_value_degrades_to_off` fails on `assertEquals(false, SpeakPreference.fromWire("loudly"))`. Revert.

- [ ] **Step 7: The gate, and PR 1**

Run: `git push`, then

`w0-build feat/app-ai-ask-wire 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 && cd .. && mise run app:check && mise run app:client:check; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/platform/SpeakPreference.kt \
        app/shared/src/androidMain/kotlin/com/taldro/app/platform/SpeakPreference.android.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/platform/SpeakPreference.ios.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsSpeakTest.kt \
        app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt
git commit -m "feat(app): Speak answers, off by default, beside the other AI switches"
git push
gh pr create --title "feat(app): the ask and search wire, the slice 2 words, and Speak answers" --body "..."
gh pr diff <n> --name-only      # only app/ paths
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body says: this is the wire and the words, no screen changes except one Settings row; the four AI booleans are read separately; the counter now counts actions and slice 1's three strings were renamed by grep (list the hits Task 2 Step 1 found); which branch of Task 1 Step 1 this lane is on. Mutations run: **MA6 first half**, plus the six non-must-run ones of Tasks 1–3, all listed.

---

## Task 4: `AskViewModel` — the question, the pending turn, the failure that keeps it

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/AskViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskViewModelTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt`
- Branch: `feat/app-ask-taldro` — **opens PR 2** (`git switch main && git pull && git switch -c feat/app-ask-taldro`)

**Interfaces:**
- Produces `const val QUESTION_MAX = 2000` in `com.taldro.app.vm`.
- Produces `data class AskUiState(canAsk, generic, threadId, turns, pending, typed, notice, noticeCode, tasteRemaining, loading)` with the derived `sending`, `canSend`, `sendLabel`, `counter`, `empty`, `canStartNew`.
- Produces `sealed interface AskEvent { data class Speak(turnId: String, text: String); data object StopSpeaking }`.
- Produces `class AskViewModel(seedThreadId: String?, ai: AiRepository, capabilities: ServerCapabilities, preferences: ScannerPreferences)` with `state`, `events`, `setTyped(String)`, `send()`, `newConversation()`.
- Produces `AppGraph.askViewModel(threadId: String?): AskViewModel`.
- Consumes `AiRepository.ask`/`thread`/`allowance`, `ServerCapabilities.ai`, `AiCopy.noticeForAsk`, `Turns.kt`.

- [ ] **Step 1: The failing tests**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt` (slice 1 may already carry its own `myAiBody`; if it does, use that one and skip this):

```kotlin
/** `GET /me/ai`. `taste_remaining` absent is "no counter applies to you", never "none left". */
fun myAiBody(
    access: String = "taste",
    tasteRemaining: Int? = null,
): JsonObject =
    buildJsonObject {
        put("access", JsonPrimitive(access))
        tasteRemaining?.let { put("taste_remaining", JsonPrimitive(it)) }
    }
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskViewModelTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.TurnRole
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.askAnswerBody
import com.taldro.app.fake.askItemBody
import com.taldro.app.fake.messageBody
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.fake.threadBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Ask taldro" as the app meets it: what it draws before the server has said whether the feature exists, what
 * one question does to the screen, and what every way of failing leaves behind.
 *
 * Every test runs against the fake server with canned AI routes. There is no provider anywhere near this file
 * and there never will be: the answers are fixtures, the failures are envelopes, and what is under test is the
 * decision about which of the API's answers becomes which sentence.
 */
class AskViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private val drill = askItemBody("i-1", "Cordless drill", listOf("p-1" to "Cellar"))

    /** A signed-in graph whose `/server` says whether this instance has ask, with the AI routes ready to can. */
    private suspend fun rig(
        ask: Boolean = true,
        scheduler: TestCoroutineScheduler,
    ): Pair<TestGraph, String> {
        val g = TestGraph(scheduler = scheduler)
        val user = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(user, "Home")
        g.server.respond("GET", "/server", 200, serverBody(ask = ask, smartSearch = ask))
        g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 12))
        g.signedIn(user, seeded.inventory.id)
        return g to seeded.inventory.id
    }

    private fun TestGraph.askPaths(): List<String> = server.requests.filter { "/ai/" in it.path }.map { it.path }

    /**
     * MUST-RUN MUTATION MA1. A server without `ai.ask` gets no chat: `canAsk` is what composes the place-bar
     * control AND the screen's content, and `canSend` reads it, so a view model that was somehow reached still
     * sends nothing. Both halves are here because either alone would let the other regress silently.
     * Mutation: drop `canAsk &&` from `canSend`, or hard-code `canAsk = true` in the capability collector ->
     * this fails.
     */
    @Test
    fun shows_nothing_about_asking_and_asks_nothing_on_a_server_without_it() =
        runTest {
            val (g, _) = rig(ask = false, scheduler = testScheduler)
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            assertFalse(vm.state.value.canAsk)
            vm.setTyped("where is the drill?")
            assertFalse(vm.state.value.canSend)
            vm.send()
            advanceUntilIdle()
            assertEquals(emptyList(), g.askPaths())
            g.close()
        }

    /**
     * The shape of one question: the words go into `pending` -- which is what draws the question turn and the
     * "Looking through this inventory…" line inside the conversation -- and come out as two committed turns
     * with the thread the answer named. The box is cleared only here, on success.
     */
    @Test
    fun a_question_becomes_a_pending_turn_and_then_two_turns() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.respond(
                "POST",
                "/inventories/$inv/ai/ask",
                200,
                askAnswerBody("t-1", "It is in the cellar, in the red box.", listOf(drill)),
            )
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            // Before the answer lands: the question is pending and the conversation is not empty.
            assertEquals("where is the drill?", vm.state.value.pending)
            assertTrue(vm.state.value.sending)
            assertFalse(vm.state.value.empty)
            advanceUntilIdle()
            val st = vm.state.value
            assertNull(st.pending)
            assertEquals("", st.typed)
            assertEquals("t-1", st.threadId)
            assertEquals(listOf(TurnRole.YOU, TurnRole.TALDRO), st.turns.map { it.role })
            assertEquals("where is the drill?", st.turns[0].body)
            assertEquals("It is in the cellar, in the red box.", st.turns[1].body)
            assertEquals(listOf("i-1"), st.turns[1].items.map { it.id })
            g.close()
        }

    /**
     * MUST-RUN MUTATION MA4. A failure leaves the words exactly where they were. Clearing the box on send and
     * restoring it on failure loses them to any navigation that races the answer; clearing them on failure
     * loses them outright. They are cleared on success and at no other moment.
     * Mutation: clear `typed` in `send`'s `ApiResult.Err` branch -> this fails.
     */
    @Test
    fun keeps_the_question_in_the_box_when_the_answer_fails() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail("POST", "/inventories/$inv/ai/ask", 502, "bad_gateway", "upstream said no")
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            val st = vm.state.value
            assertEquals("where is the drill?", st.typed)
            assertEquals(AiCopy.ASK_FAILED, st.notice)
            assertEquals("bad_gateway", st.noticeCode)
            g.close()
        }

    /**
     * And it leaves NOTHING in the conversation. A question committed without its answer is a transcript that
     * says something was asked and never answered, which is not what happened: nothing was asked successfully
     * at all, and the words are still in the box.
     * Mutation: commit the question turn in `send` before the request rather than on success -> this fails.
     */
    @Test
    fun a_failure_leaves_no_half_turn_in_the_conversation() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail("POST", "/inventories/$inv/ai/ask", 503, "unavailable", "busy")
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertEquals(emptyList(), vm.state.value.turns)
            assertNull(vm.state.value.pending)
            assertTrue(vm.state.value.empty)
            g.close()
        }

    /**
     * The two 403s are the only failures with a sentence of their own, because only they say something the
     * person can do. Every other one says the same thing and carries its code in the sibling node, which is
     * this app's rule (spec 6.7) and is what the Maestro flows assert on.
     * Mutation: use `AiCopy.noticeFor` (the draft's words) -> the first assertion reads "No draft this time".
     */
    @Test
    fun every_refusal_gets_its_own_sentence_and_its_code() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/inventories/$inv/ai/ask",
                403,
                "forbidden",
                "used up",
                details = mapOf("reason" to AiCopy.REASON_ALLOWANCE_USED),
            )
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertEquals(AiCopy.EXHAUSTED, vm.state.value.notice)
            assertEquals("forbidden", vm.state.value.noticeCode)
            g.close()
        }

    /**
     * A follow-up is the same endpoint with the thread the first answer named. Asserted on the RECORDED body
     * rather than on state, because the thread id reaching the request is the whole of "a follow-up works".
     */
    @Test
    fun a_follow_up_carries_the_thread_the_first_answer_named() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.respond("POST", "/inventories/$inv/ai/ask", 200, askAnswerBody("t-1", "In the cellar."))
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            vm.setTyped("and the bits?")
            vm.send()
            advanceUntilIdle()
            val bodies = g.server.requests.filter { it.path.endsWith("/ai/ask") }.map { it.body!!.jsonObject }
            assertEquals(2, bodies.size)
            assertNull(bodies[0]["thread_id"])
            assertEquals("t-1", bodies[1]["thread_id"]!!.jsonPrimitive.content)
            assertEquals(4, vm.state.value.turns.size)
            g.close()
        }

    /**
     * The counter is re-read whether the ask worked or not: a question that failed may still have been charged
     * for, and a number that is too high beside a control that has just failed is the worst of both answers.
     * Mutation: move `refreshAllowance()` into the `Ok` branch -> the second count is 1.
     */
    @Test
    fun the_counter_is_refreshed_whether_the_ask_worked_or_not() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail("POST", "/inventories/$inv/ai/ask", 502, "bad_gateway", "no")
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            assertEquals(AiCopy.aiActionsLeft(12), vm.state.value.counter)
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertEquals(2, g.server.requests.count { it.path == "/me/ai" })
            g.close()
        }

    /**
     * `503 ai_disabled` is the proof the capability document is stale -- the operator has turned AI off since
     * this app last asked -- so it re-asks `GET /server`, and the control disappears on the next frame instead
     * of going on offering a 503.
     * Mutation: drop the `capabilities.refresh(force = true)` call -> `canAsk` is still true at the end.
     */
    @Test
    fun an_ai_disabled_answer_re_asks_the_server_and_the_control_goes() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/inventories/$inv/ai/ask",
                503,
                "unavailable",
                "off",
                details = mapOf("reason" to "ai_disabled"),
            )
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            assertTrue(vm.state.value.canAsk)
            g.server.respond("GET", "/server", 200, serverBody(ask = false))
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertFalse(vm.state.value.canAsk)
            g.close()
        }

    /**
     * A conversation opened from the list is read back WITH its chips. That is the coordinator's change to the
     * contract: a stored answer carries the same items an answer does, hydrated at read time, so a reopened
     * conversation renders exactly like a fresh one and `Turns.kt` is a map.
     * Mutation: return `emptyList()` from `turnsOfThread` -> the chip assertion fails.
     */
    @Test
    fun a_seeded_thread_is_read_back_with_its_chips() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.respond(
                "GET",
                "/inventories/$inv/ai/threads/t-9",
                200,
                threadBody(
                    "t-9",
                    "Where is the drill?",
                    listOf(
                        messageBody("m-1", "user", "Where is the drill?"),
                        messageBody("m-2", "assistant", "In the cellar.", listOf(drill)),
                    ),
                ),
            )
            val vm = g.graph.askViewModel("t-9")
            advanceUntilIdle()
            val st = vm.state.value
            assertEquals("t-9", st.threadId)
            assertEquals(listOf(TurnRole.YOU, TurnRole.TALDRO), st.turns.map { it.role })
            assertEquals(listOf("i-1"), st.turns[1].items.map { it.id })
            assertTrue(st.canStartNew)
            g.close()
        }

    /**
     * **New conversation** forgets the thread and the turns, and KEEPS whatever is half-typed: those are the
     * person's words, and the control they tapped was about the conversation, not about their sentence.
     * Mutation: clear `typed` in `newConversation` -> the last assertion fails.
     */
    @Test
    fun new_conversation_forgets_the_thread_and_keeps_what_was_typed() =
        runTest {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.respond("POST", "/inventories/$inv/ai/ask", 200, askAnswerBody("t-1", "In the cellar."))
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            vm.setTyped("half a thought")
            vm.newConversation()
            val st = vm.state.value
            assertNull(st.threadId)
            assertEquals(emptyList(), st.turns)
            assertFalse(st.canStartNew)
            assertEquals("half a thought", st.typed)
            g.close()
        }

    /**
     * The contract caps a question at 2000 characters and answers `422` above it. The client refuses to send
     * rather than spending a round trip to be told: the limit is in the document, it cannot drift without the
     * generated client changing, and `422` here would be a validation error with no field to attach it to.
     * Mutation: drop the length check from `canSend` -> a request is recorded.
     */
    @Test
    fun a_question_longer_than_the_contract_allows_is_not_sent() =
        runTest {
            val (g, _) = rig(scheduler = testScheduler)
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("x".repeat(QUESTION_MAX + 1))
            assertFalse(vm.state.value.canSend)
            vm.send()
            advanceUntilIdle()
            assertEquals(emptyList(), g.askPaths())
            g.close()
        }
}
```

Use whatever signature `FakeTaldroServer.fail` actually has for the details map — read it and adjust every call above to it rather than adding an overload.

- [ ] **Step 2: Run them, see them fail**

Run: `git push -u origin feat/app-ask-taldro`, then

`w0-build feat/app-ask-taldro 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.AskViewModelTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: askViewModel`, `Unresolved reference: QUESTION_MAX`, `Unresolved reference: AskUiState`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/AskViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiRepository
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.questionTurn
import com.taldro.app.ai.turnOfAnswer
import com.taldro.app.ai.turnsOfThread
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ScannerPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The contract's own cap (`ai::ask::QUESTION_MAX`). Above it the API answers `422`; this app never sends one. */
const val QUESTION_MAX: Int = 2000

data class AskUiState(
    /** `GET /server`'s `ai.ask`. False draws NOTHING about asking and sends nothing (must-run MA1). */
    val canAsk: Boolean = false,
    /** `ai.generic`: the operator configured something other than Anthropic, and one label says so. */
    val generic: Boolean = false,
    /** The thread this conversation belongs to: null until the first answer names one. */
    val threadId: String? = null,
    val turns: List<AskTurn> = emptyList(),
    /**
     * The question that has been sent and not yet answered. It is NOT a committed turn: a failure clears it
     * and leaves the conversation as it was, because a transcript holding a question that was never answered
     * says something that did not happen. The screen draws it as a question turn plus [AiCopy.ASK_THINKING].
     */
    val pending: String? = null,
    val typed: String = "",
    /** One plain sentence from [AiCopy.noticeForAsk]. Never an `ErrorBanner`: the retry is the Ask control. */
    val notice: String? = null,
    /** The API `code` beside it, so flows assert on codes and never on copy (spec 6.7, 9.3). */
    val noticeCode: String? = null,
    /** `GET /me/ai`'s `taste_remaining`; null is "no counter applies to you", never "none left". */
    val tasteRemaining: Long? = null,
    /** A conversation opened from the list is being read back. */
    val loading: Boolean = false,
) {
    val sending: Boolean get() = pending != null

    val canSend: Boolean
        get() = canAsk && !sending && typed.isNotBlank() && typed.trim().length <= QUESTION_MAX

    val sendLabel: String get() = if (sending) AiCopy.ASK_SENDING else AiCopy.ASK_SEND

    /** Null renders no line at all: see [tasteRemaining]. */
    val counter: String? get() = tasteRemaining?.let { AiCopy.aiActionsLeft(it) }

    val empty: Boolean get() = turns.isEmpty() && pending == null

    /** **New conversation** is offered only when there is one to leave. */
    val canStartNew: Boolean get() = turns.isNotEmpty() || threadId != null
}

/**
 * What this screen asks the PLATFORM to do, as opposed to what it draws. Speaking is the phone's, not the
 * server's, and it needs a `TextToSpeech` that only a composition can `remember`, so the view model says what
 * should be spoken and the screen owns the engine. That also keeps this class free of every platform type,
 * which is what lets the whole of the behaviour above be tested in `commonTest` with no phone at all.
 */
sealed interface AskEvent {
    data class Speak(
        val turnId: String,
        val text: String,
    ) : AskEvent

    data object StopSpeaking : AskEvent
}

/**
 * "Ask taldro" (spec "Ask taldro"): one conversation about one inventory.
 *
 * [seedThreadId] is a SEED, not a binding. It is the route argument that opened this screen -- a conversation
 * picked from the list -- and once read the view model owns the thread id, learning a new one from the first
 * answer of a fresh conversation. That is why **New conversation** clears this object instead of navigating:
 * pushing a second `AskRoute` would stack Ask on Ask and make Back walk out through conversations the person
 * thought they had left.
 */
class AskViewModel(
    private val seedThreadId: String?,
    private val ai: AiRepository,
    private val capabilities: ServerCapabilities,
    private val preferences: ScannerPreferences,
) : ViewModel() {
    private val mutable = MutableStateFlow(AskUiState())
    val state: StateFlow<AskUiState> = mutable.asStateFlow()

    private val mutableEvents = MutableSharedFlow<AskEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<AskEvent> = mutableEvents.asSharedFlow()

    /** Turns made in this session have no server id yet; this counter gives them a stable `LazyColumn` key. */
    private var localTurns = 0

    init {
        viewModelScope.launch {
            capabilities.ai.collect { capability ->
                mutable.update { it.copy(canAsk = capability.ask, generic = capability.generic) }
            }
        }
        viewModelScope.launch {
            // Not `force`: this screen is reached from Home, which asked on the way in. A stale "no AI" here
            // would be a screen that cannot be reached at all, so there is nothing to correct.
            capabilities.refresh()
            if (!capabilities.ai.value.ask) return@launch
            refreshAllowance()
            seedThreadId?.let { loadThread(it) }
        }
    }

    fun setTyped(question: String) = mutable.update { it.copy(typed = question) }

    fun send() {
        if (!mutable.value.canSend) return
        val question = mutable.value.typed.trim()
        // Before the request, not after the answer: a new question replaces whatever is being read aloud, and
        // the person should not have to listen to the last answer while waiting for the next one.
        mutableEvents.tryEmit(AskEvent.StopSpeaking)
        mutable.update { it.copy(pending = question, notice = null, noticeCode = null) }
        viewModelScope.launch {
            when (val result = ai.ask(threadId = mutable.value.threadId, question = question)) {
                is ApiResult.Ok -> {
                    val answer = turnOfAnswer(id = "local-${localTurns++}", answer = result.value)
                    mutable.update {
                        it.copy(
                            turns = it.turns + questionTurn("local-${localTurns++}", question) + answer,
                            threadId = result.value.threadId,
                            typed = "",
                            pending = null,
                        )
                    }
                    if (preferences.speakAnswers.value) {
                        mutableEvents.tryEmit(AskEvent.Speak(answer.id, answer.body))
                    }
                }
                is ApiResult.Err -> {
                    mutable.update {
                        it.copy(
                            pending = null,
                            notice = AiCopy.noticeForAsk(result.error),
                            noticeCode = result.error.code,
                        )
                    }
                    if (aiDisabled(result.error)) capabilities.refresh(force = true)
                }
            }
            // On settle, both ways: a question that failed may still have been charged for.
            refreshAllowance()
        }
    }

    /** Keeps [AskUiState.typed]: those are the person's words, and this control was about the conversation. */
    fun newConversation() {
        mutableEvents.tryEmit(AskEvent.StopSpeaking)
        mutable.update {
            it.copy(threadId = null, turns = emptyList(), pending = null, notice = null, noticeCode = null)
        }
    }

    private suspend fun loadThread(id: String) {
        mutable.update { it.copy(loading = true, notice = null, noticeCode = null) }
        when (val result = ai.thread(id)) {
            is ApiResult.Ok ->
                mutable.update {
                    it.copy(loading = false, threadId = result.value.id, turns = turnsOfThread(result.value))
                }
            // The same sentence every failure gets. What separates a thread that is not there from a provider
            // that is down is the CODE beside it, which is this app's convention and what a flow asserts on.
            is ApiResult.Err ->
                mutable.update {
                    it.copy(
                        loading = false,
                        notice = AiCopy.noticeForAsk(result.error),
                        noticeCode = result.error.code,
                    )
                }
        }
    }

    /** A failed read leaves the last number alone: it is decoration beside a control that works without it. */
    private suspend fun refreshAllowance() {
        when (val result = ai.allowance()) {
            is ApiResult.Ok -> mutable.update { it.copy(tasteRemaining = result.value.tasteRemaining) }
            is ApiResult.Err -> Unit
        }
    }

    private fun aiDisabled(error: TaldroError): Boolean =
        error is TaldroError.Server && error.status == SERVICE_UNAVAILABLE && error.reason == AI_DISABLED

    private companion object {
        const val SERVICE_UNAVAILABLE = 503
        const val AI_DISABLED = "ai_disabled"
    }
}
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, beside the other view-model factories:

```kotlin
    /** [threadId] is `AskRoute`'s argument: a conversation to open, or null for a fresh one. */
    fun askViewModel(threadId: String?): AskViewModel = AskViewModel(threadId, aiRepo, capabilities, preferences)
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ask-taldro 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.AskViewModelTest"; echo "EXIT=$?"'` → `EXIT=0`, eleven tests green.

- [ ] **Step 5: The mutations**

1. **MUST-RUN (MA1).** Drop `canAsk &&` from `canSend` → `shows_nothing_about_asking_and_asks_nothing_on_a_server_without_it` fails on `assertEquals(emptyList(), g.askPaths())`. Revert.
2. **MUST-RUN (MA4).** Add `typed = ""` to the `copy` in `send`'s `ApiResult.Err` branch → `keeps_the_question_in_the_box_when_the_answer_fails` fails on `assertEquals("where is the drill?", st.typed)`. Revert.
3. Commit the question turn before the request instead of on success → `a_failure_leaves_no_half_turn_in_the_conversation` fails on `assertEquals(emptyList(), vm.state.value.turns)`. Revert.
4. Move `refreshAllowance()` into the `Ok` branch → `the_counter_is_refreshed_whether_the_ask_worked_or_not` fails on `assertEquals(2, g.server.requests.count { it.path == "/me/ai" })`. Revert.
5. Drop `capabilities.refresh(force = true)` → `an_ai_disabled_answer_re_asks_the_server_and_the_control_goes` fails on `assertFalse(vm.state.value.canAsk)`. Revert.

- [ ] **Step 6: Format and commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/AskViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskViewModelTest.kt
git commit -m "feat(app): one question, one answer, and a failure that keeps the question"
```

---

## Task 5: `ThreadsViewModel` — list, open, continue, delete

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ThreadsViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/ThreadsViewModelTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`
- Branch: `feat/app-ask-taldro` (continues Task 4)

**Interfaces:**
- Produces `data class ThreadRow(id: String, title: String, lastUsed: String)`.
- Produces `data class ThreadsUiState(loading, rows, error, busy)` with the derived `empty`.
- Produces `class ThreadsViewModel(ai: AiRepository, clock: AppClock)` with `state`, `refresh()`, `delete(id: String)`, `deleteAll()`.
- Produces `AppGraph.threadsViewModel(): ThreadsViewModel`.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/ThreadsViewModelTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.fake.threadSummaryBody
import com.taldro.app.fake.threadsBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The conversations a person has had about one inventory: what the list says, what each row says about when it
 * was last used, and what the two deletes actually delete.
 */
class ThreadsViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private suspend fun rig(scheduler: TestCoroutineScheduler): Pair<TestGraph, String> {
        val g = TestGraph(scheduler = scheduler)
        val user = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(user, "Home")
        g.server.respond("GET", "/server", 200, serverBody(ask = true))
        g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 12))
        g.signedIn(user, seeded.inventory.id)
        return g to seeded.inventory.id
    }

    /**
     * A row is the person's first question, cut by the API, and one line saying when it was last used. The
     * phrase comes from `ui/text/Dates.kt`, which every other date on every other screen already uses, with the
     * fake clock deciding "now" -- so the wording is pinned without a real clock anywhere near it.
     * Mutation: format the instant with `formatDate` instead of `formatRelative` -> the second row reads a date.
     */
    @Test
    fun a_row_is_the_question_and_when_it_was_last_used() =
        runTest {
            val (g, inv) = rig(testScheduler)
            val now = g.clock.now()
            g.server.respond(
                "GET",
                "/inventories/$inv/ai/threads",
                200,
                threadsBody(
                    threadSummaryBody("t-1", "Where is the drill?", at = now.toString()),
                    threadSummaryBody("t-2", "How many extension leads?", at = (now - kotlin.time.Duration.parse("48h")).toString()),
                ),
            )
            val vm = g.graph.threadsViewModel()
            advanceUntilIdle()
            val rows = vm.state.value.rows
            assertEquals(listOf("t-1", "t-2"), rows.map { it.id })
            assertEquals("Where is the drill?", rows[0].title)
            assertEquals("Last used just now", rows[0].lastUsed)
            assertEquals("Last used 2 days ago", rows[1].lastUsed)
            g.close()
        }

    /**
     * An empty list is an empty state, not a blank screen and not an error.
     * Mutation: make `empty` `rows.isEmpty()` without the `!loading` half -> the first assertion fails, because
     * a list that has not arrived is not a list that is empty.
     */
    @Test
    fun an_empty_list_is_an_empty_state_and_a_first_load_is_not() =
        runTest {
            val (g, inv) = rig(testScheduler)
            g.server.respond("GET", "/inventories/$inv/ai/threads", 200, threadsBody())
            val vm = g.graph.threadsViewModel()
            assertTrue(!vm.state.value.empty)
            advanceUntilIdle()
            assertTrue(vm.state.value.empty)
            g.close()
        }

    /**
     * Delete one: the row goes from the screen only because the server said it went. An optimistic removal
     * would leave somebody looking at a list that disagrees with the one their other device is showing.
     * Mutation: remove the row before the call rather than on its answer -> the failing half fails.
     */
    @Test
    fun delete_one_removes_it_when_the_server_says_so_and_not_before() =
        runTest {
            val (g, inv) = rig(testScheduler)
            g.server.respond(
                "GET",
                "/inventories/$inv/ai/threads",
                200,
                threadsBody(threadSummaryBody("t-1", "Where is the drill?"), threadSummaryBody("t-2", "Leads?")),
            )
            g.server.respond("DELETE", "/inventories/$inv/ai/threads/t-1", 204, null)
            g.server.fail("DELETE", "/inventories/$inv/ai/threads/t-2", 502, "bad_gateway", "no")
            val vm = g.graph.threadsViewModel()
            advanceUntilIdle()
            vm.delete("t-1")
            advanceUntilIdle()
            assertEquals(listOf("t-2"), vm.state.value.rows.map { it.id })
            vm.delete("t-2")
            advanceUntilIdle()
            assertEquals(listOf("t-2"), vm.state.value.rows.map { it.id })
            assertEquals("bad_gateway", vm.state.value.error?.code)
            g.close()
        }

    /**
     * Delete all: one request to the collection, not one per row. The API's `DELETE …/ai/threads` removes every
     * thread the caller has in this inventory in one statement; N deletes would be N round trips and a list
     * that empties in pieces if one of them failed.
     * Mutation: loop `delete(id)` over the rows -> the recorded path count fails.
     */
    @Test
    fun delete_all_is_one_request_to_the_collection() =
        runTest {
            val (g, inv) = rig(testScheduler)
            g.server.respond(
                "GET",
                "/inventories/$inv/ai/threads",
                200,
                threadsBody(threadSummaryBody("t-1", "a"), threadSummaryBody("t-2", "b")),
            )
            g.server.respond("DELETE", "/inventories/$inv/ai/threads", 204, null)
            val vm = g.graph.threadsViewModel()
            advanceUntilIdle()
            vm.deleteAll()
            advanceUntilIdle()
            val deletes = g.server.requests.filter { it.method == "DELETE" }.map { it.path }
            assertEquals(listOf("/inventories/$inv/ai/threads"), deletes)
            assertEquals(emptyList(), vm.state.value.rows)
            assertTrue(vm.state.value.empty)
            g.close()
        }

    /**
     * A listing that failed is not an empty one: the screen says what happened and offers the retry, rather
     * than inviting somebody to start their first conversation over a banner saying the list did not load.
     * Mutation: swallow the error and leave `rows` empty -> `empty` is true and the error assertion fails.
     */
    @Test
    fun a_listing_that_failed_is_not_an_empty_one() =
        runTest {
            val (g, inv) = rig(testScheduler)
            g.server.fail("GET", "/inventories/$inv/ai/threads", 503, "unavailable", "busy")
            val vm = g.graph.threadsViewModel()
            advanceUntilIdle()
            assertEquals("unavailable", vm.state.value.error?.code)
            assertTrue(!vm.state.value.empty)
            g.close()
        }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push`, then

`w0-build feat/app-ask-taldro 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.ThreadsViewModelTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: threadsViewModel`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ThreadsViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiRepository
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.ui.text.formatRelative
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One conversation in the list: the API's own title -- the first question, cut -- and one line under it. */
data class ThreadRow(
    val id: String,
    val title: String,
    val lastUsed: String,
)

data class ThreadsUiState(
    val loading: Boolean = true,
    val rows: List<ThreadRow> = emptyList(),
    val error: TaldroError? = null,
    /** A delete is in flight; both controls are held so two taps in one frame cannot both write. */
    val busy: Boolean = false,
) {
    /**
     * Empty, as opposed to not yet arrived and as opposed to failed. All three drew the same blank screen in
     * the first sketch of this list, and one of them is an invitation while the other two are apologies.
     */
    val empty: Boolean get() = !loading && error == null && rows.isEmpty()
}

/**
 * The conversations this person has had about this inventory (spec "Ask taldro"; threads are per user AND per
 * inventory, so another member's are invisible and answer `404` rather than `403`).
 *
 * Nothing here is cached and nothing is optimistic: a row leaves the screen when the server says it left. The
 * alternative -- removing it on the tap -- leaves somebody looking at a list that disagrees with the one their
 * other device is showing, which is exactly the failure a server-side thread store exists to avoid.
 */
class ThreadsViewModel(
    private val ai: AiRepository,
    private val clock: AppClock,
) : ViewModel() {
    private val mutable = MutableStateFlow(ThreadsUiState())
    val state: StateFlow<ThreadsUiState> = mutable.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val result = ai.threads()) {
                is ApiResult.Ok ->
                    mutable.update { state ->
                        state.copy(
                            loading = false,
                            rows =
                                result.value.map { summary ->
                                    ThreadRow(
                                        id = summary.id,
                                        title = summary.title,
                                        lastUsed = AiCopy.threadWhen(formatRelative(summary.updatedAt, clock.now())),
                                    )
                                },
                        )
                    }
                is ApiResult.Err -> mutable.update { it.copy(loading = false, error = result.error) }
            }
        }
    }

    fun delete(id: String) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = ai.deleteThread(id)) {
                is ApiResult.Ok -> mutable.update { it.copy(busy = false, rows = it.rows.filterNot { row -> row.id == id }) }
                is ApiResult.Err -> mutable.update { it.copy(busy = false, error = result.error) }
            }
        }
    }

    /**
     * ONE request to the collection. `DELETE …/ai/threads` removes every thread this caller has in this
     * inventory in one statement; a loop of single deletes would be N round trips and a list that empties in
     * pieces when one of them fails.
     */
    fun deleteAll() {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = ai.deleteThreads()) {
                is ApiResult.Ok -> mutable.update { it.copy(busy = false, rows = emptyList()) }
                is ApiResult.Err -> mutable.update { it.copy(busy = false, error = result.error) }
            }
        }
    }
}
```

In `AppGraph`:

```kotlin
    fun threadsViewModel(): ThreadsViewModel = ThreadsViewModel(aiRepo, clock)
```

Use whatever `AppClock`'s "now" member is actually called — read `platform/Clock.kt` and match it rather than adding a second spelling.

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ask-taldro 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.*"; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. Remove the row before the call in `delete` → `delete_one_removes_it_when_the_server_says_so_and_not_before` fails on the second `assertEquals(listOf("t-2"), vm.state.value.rows.map { it.id })`.
2. Replace `deleteAll`'s body with a loop of `delete(id)` → `delete_all_is_one_request_to_the_collection` fails on `assertEquals(listOf("/inventories/$inv/ai/threads"), deletes)`.
3. Drop `error == null` from `empty` → `a_listing_that_failed_is_not_an_empty_one` fails on `assertTrue(!vm.state.value.empty)`.

Revert all three.

- [ ] **Step 6: Format and commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/ThreadsViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/ThreadsViewModelTest.kt
git commit -m "feat(app): the conversations list, and the two deletes"
```

---

## Task 6: `AskScreen`, `ThreadsScreen`, the two routes and the way in

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ThreadsScreen.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`, `ui/nav/Navigator.kt`, `ui/nav/TaldroNavHost.kt`, `ui/TaldroApp.kt`, `ui/TestTags.kt`, `ui/screens/HomeScreen.kt`, `vm/HomeViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, `app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/HomeViewModelTest.kt`
- Branch: `feat/app-ask-taldro` (continues Task 5)

**Interfaces:**
- Produces `@Serializable data class AskRoute(val threadId: String? = null)` and `@Serializable object ThreadsRoute`.
- Produces `Navigator.openAsk(threadId: String? = null)` and `Navigator.openThreads()`.
- Produces `AskScreen(vm, onBack, onOpenItem, onThreads, modifier)` and its stateless twin `AskScreen(state, actions, voice = VoiceState(), modifier)`; `AskActions` — the six lambdas the screen needs; `VoiceState` — everything about the microphone and the spoken answer, inert by default and filled by Tasks 8 and 9; `fun Conversation(turns, pending, empty, speakingTurnId, onOpenItem, onStopSpeaking, modifier)`.
- Produces `ThreadsScreen(vm, onBack, onOpen, modifier)` and its stateless twin `ThreadsScreen(state, onBack, onOpen, onDelete, onDeleteAll, modifier)`.
- Produces `HomeUiState.canAsk: Boolean` and `HomeViewModel(items, index, active, preferences, capabilities)`.
- Produces the tags listed in Step 3.

- [ ] **Step 1: The failing tests**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, in the existing catalogue case:

```kotlin
        assertEquals("home.ask", Tags.HOME_ASK)
        assertEquals("ask.root", Tags.ASK_ROOT)
        assertEquals("ask.log", Tags.ASK_LOG)
        assertEquals("ask.field", Tags.ASK_FIELD)
        assertEquals("ask.send", Tags.ASK_SEND)
        assertEquals("ask.pending", Tags.ASK_PENDING)
        assertEquals("ask.notice", Tags.ASK_NOTICE)
        assertEquals("ask.noticeCode", Tags.ASK_NOTICE_CODE)
        assertEquals("ask.counter", Tags.ASK_COUNTER)
        assertEquals("ask.new", Tags.ASK_NEW)
        assertEquals("ask.threads", Tags.ASK_THREADS)
        assertEquals("ask.empty", Tags.ASK_EMPTY)
        assertEquals("threads.root", Tags.THREADS_ROOT)
        assertEquals("threads.empty", Tags.THREADS_EMPTY)
        assertEquals("threads.privacy", Tags.THREADS_PRIVACY)
        assertEquals("threads.deleteAll", Tags.THREADS_DELETE_ALL)
        assertEquals("ask.item.i-1", Tags.askItem("i-1"))
        assertEquals("threads.row.t-1", Tags.threadRow("t-1"))
        assertEquals("threads.delete.t-1", Tags.threadDelete("t-1"))
```

Append to `app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt`, in the shape the existing cases use:

```kotlin
    /**
     * Both of slice 2's destinations are scan-inert, by FALLING THROUGH `scanContextOf`'s `else` -- which is
     * silent, which is why it is pinned here beside the hub's and the trash's. A tag waved at the phone while
     * a conversation is open is dropped with NEUTRAL: there is nothing on a chat screen for a tag to mean.
     * Mutation: give `AskRoute` a branch of its own returning `ScanHost.Browse` -> this fails.
     */
    @Test
    fun the_ask_screens_are_scan_inert() {
        nav.navigate(AskRoute())
        assertEquals(ScanHost.Inert, contextOnTop().host)
        nav.navigate(ThreadsRoute)
        assertEquals(ScanHost.Inert, contextOnTop().host)
    }
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/vm/HomeViewModelTest.kt`:

```kotlin
    /**
     * Home draws the way in to the chat only where the server has one. `canAsk` is the single flag both the
     * control and the destination read, so there is one guard and not two that can disagree.
     * Mutation: hard-code `canAsk = true` in the capability collector -> the first assertion fails.
     */
    @Test
    fun the_way_in_to_asking_is_drawn_only_where_the_server_has_it() =
        runTest {
            val off = homeRigWithServer(ask = false, scheduler = testScheduler)
            advanceUntilIdle()
            assertFalse(off.second.state.value.canAsk)
            off.first.close()
            val on = homeRigWithServer(ask = true, scheduler = testScheduler)
            advanceUntilIdle()
            assertTrue(on.second.state.value.canAsk)
            on.first.close()
        }
```

with a `homeRigWithServer(ask, scheduler)` helper beside the file's existing rig, canning `GET /server` with `serverBody(ask = ask)` and calling `graph.capabilities.refresh()`.

- [ ] **Step 2: Run them, see them fail**

Run: `git push`, then

`w0-build feat/app-ask-taldro 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.TagsTest" --tests "com.taldro.app.ui.ScanContextOfTest" --tests "com.taldro.app.vm.HomeViewModelTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: HOME_ASK`, `Unresolved reference: AskRoute`, `Unresolved reference: canAsk`. `EXIT=1`.

- [ ] **Step 3: The tags**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, add each constant with a one-line KDoc and append every one of them to `Tags.all`:

```kotlin
    // Ask taldro (slice 2)

    /** Home's second place-bar control, beside `home.hub`. Composed only where `GET /server` said `ai.ask`. */
    const val HOME_ASK = "home.ask"
    const val ASK_ROOT = "ask.root"
    const val ASK_BACK = "ask.back"

    /** The conversation: one polite live region, with the pending turn inside it (plan, decided question 8). */
    const val ASK_LOG = "ask.log"
    const val ASK_EMPTY = "ask.empty"

    /** The "Looking through this inventory…" turn. Its presence IS "a question is in flight". */
    const val ASK_PENDING = "ask.pending"
    const val ASK_FIELD = "ask.field"
    const val ASK_SEND = "ask.send"
    const val ASK_COUNTER = "ask.counter"

    /** The one plain sentence a failure gets, and the API `code` beside it (spec 6.7, 9.3). */
    const val ASK_NOTICE = "ask.notice"
    const val ASK_NOTICE_CODE = "ask.noticeCode"
    const val ASK_NEW = "ask.new"
    const val ASK_THREADS = "ask.threads"

    const val THREADS_ROOT = "threads.root"
    const val THREADS_BACK = "threads.back"
    const val THREADS_EMPTY = "threads.empty"
    const val THREADS_PRIVACY = "threads.privacy"
    const val THREADS_DELETE_ALL = "threads.deleteAll"
    const val THREADS_ERROR = "threads.error"
    const val THREADS_ERROR_CODE = "threads.errorCode"
```

and the qualified builders beside the existing ones, **not** in `all`:

```kotlin
    /** One chip under an answer. The qualifier is the item's server id, as `browseRow`'s is. */
    fun askItem(id: String): String = "ask.item.$id"

    fun threadRow(id: String): String = "threads.row.$id"

    fun threadDelete(id: String): String = "threads.delete.$id"
```

- [ ] **Step 4: The routes, the navigator and the host**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`:

```kotlin
/**
 * One conversation (spec "Ask taldro"). [threadId] is a SEED and not a binding: null opens a fresh
 * conversation, and once `AskViewModel` has read it the view model owns the thread — learning a new id from
 * the first answer, and forgetting it on **New conversation** without navigating anywhere. Pushing a second
 * `AskRoute` for a new conversation would stack Ask on Ask and make Back walk out through conversations the
 * person thought they had left.
 *
 * Scan-inert, by falling through `scanContextOf`'s `else` like `HubRoute` and `TrashRoute` (2.3): there is
 * nothing on a chat screen for a scanned tag to mean.
 */
@Serializable
data class AskRoute(
    val threadId: String? = null,
)

/**
 * The conversations list. Its own destination rather than a panel beside the chat: the web puts the two side
 * by side because it has the width, and a phone does not. Reached from a word in the ask screen's header, and
 * a row opens `AskRoute(threadId)` over it, so Back walks the trail the person actually made.
 */
@Serializable
object ThreadsRoute
```

In `Navigator`:

```kotlin
    /** From Home's place bar, or from a row of the conversations list. */
    fun openAsk(threadId: String? = null) {
        nav.navigate(AskRoute(threadId))
    }

    fun openThreads() {
        nav.navigate(ThreadsRoute)
    }
```

In `MainNavHost`, two destinations beside `composable<HubRoute>`:

```kotlin
            composable<AskRoute> { entry ->
                val route: AskRoute = entry.toRoute()
                // Keyed on the thread, so opening a second conversation from the list is a second view model
                // and not the first one re-seeded — the same rule `BrowseRoute` and `ItemRoute` follow.
                val ask = viewModel(key = "ask:${route.threadId.orEmpty()}") { graph.askViewModel(route.threadId) }
                AskScreen(
                    vm = ask,
                    onBack = { navigator.back() },
                    onOpenItem = navigator::pushItem,
                    onThreads = { navigator.openThreads() },
                )
            }
            composable<ThreadsRoute> {
                val threads = viewModel { graph.threadsViewModel() }
                ThreadsScreen(
                    vm = threads,
                    onBack = { navigator.back() },
                    onOpen = { id -> navigator.openAsk(id) },
                )
            }
```

`scanContextOf` in `ui/TaldroApp.kt` is **not** changed: both routes fall through its `else`, which is what `ScanContextOfTest` now pins. Extend the `else` branch's comment to name them.

- [ ] **Step 5: The way in, on Home**

`HomeViewModel` takes the capability and publishes one flag:

```kotlin
class HomeViewModel(
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
    private val preferences: ScannerPreferences,
    private val capabilities: ServerCapabilities,
) : ViewModel() {
```

in `init`:

```kotlin
        // `GET /server` is asked once by `MainNavHost` on the way in; this collects what it published. No
        // request is made here: a screen that asked for itself would ask on every inventory switch as well.
        viewModelScope.launch {
            capabilities.ai.collect { capability -> _state.update { it.copy(canAsk = capability.ask) } }
        }
```

on `HomeUiState`:

```kotlin
    /** `GET /server`'s `ai.ask`. False composes no way in to the chat at all (must-run MA1). */
    val canAsk: Boolean = false,
```

and `AppGraph.homeViewModel()` passes `capabilities = capabilities`.

In `PlaceBar` in `ui/screens/HomeScreen.kt`, immediately **before** the existing hub `IconButton`:

```kotlin
                // The way in to "ask taldro" (plan, decided question 2). It is here and not on the hub, which
                // is a list of administration doors, and not in the thumb bar, which has exactly ONE primary by
                // design. An icon with no word is the exception this row already makes twice — the inventory
                // chip and the hub mark — and the accessible name is the words themselves.
                if (state.canAsk) {
                    IconButton(
                        onClick = onAsk,
                        modifier = Modifier.size(SECONDARY_TARGET_DP.dp).testTag(Tags.HOME_ASK),
                    ) {
                        Icon(TaldroIcons.Question, contentDescription = AiCopy.ASK_NAV)
                    }
                }
```

with `onAsk: () -> Unit` threaded through `PlaceBar`'s parameters and `HomeScreen`'s call site as `navigator::openAsk` — spelled `{ navigator.openAsk() }`, because `openAsk` has a defaulted parameter and a method reference to it would not match `() -> Unit`.

- [ ] **Step 6: `AskScreen` and `Conversation`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt`. The stateful half collects and delegates; the stateless half is what every test and every capture composes:

```kotlin
/**
 * "Ask taldro" (spec "Ask taldro"): one conversation about one inventory.
 *
 * The layout is the one this app uses for every screen with a primary: a header with a 48 dp back target, the
 * conversation filling the middle, and the question and its control in the thumb zone above the keyboard.
 *
 * `canAsk` false composes NOTHING but the header -- not the field, not the control, not the empty state --
 * because a screen that invited somebody to ask a server that cannot answer would be the whole feature lying
 * about itself. It is reachable in that state only by a deep link or by the capability going false while the
 * screen is open, and both of those are exactly when it matters.
 */
@Composable
fun AskScreen(
    vm: AskViewModel,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onThreads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    AskScreen(
        state = state,
        actions =
            AskActions(
                onBack = onBack,
                onTyped = vm::setTyped,
                onSend = vm::send,
                onNewConversation = vm::newConversation,
                onThreads = onThreads,
                onOpenItem = onOpenItem,
            ),
        modifier = modifier,
    )
}

/** The lambdas the screen needs, as one parameter, so a test composes the screen without a view model. */
data class AskActions(
    val onBack: () -> Unit,
    val onTyped: (String) -> Unit,
    val onSend: () -> Unit,
    val onNewConversation: () -> Unit,
    val onThreads: () -> Unit,
    val onOpenItem: (String) -> Unit,
)

/**
 * Everything about the microphone and the spoken answer, in one parameter with inert defaults.
 *
 * It exists in this task, empty, so that Tasks 8 and 9 fill it without changing a signature and without
 * touching a single test written here. Every field off is exactly what a phone with no on-device recogniser
 * and the Speak-answers switch off renders, which is also what this task ships.
 */
data class VoiceState(
    /** False composes no microphone at all — not a disabled one, not one with a warning (decided question 5). */
    val micAvailable: Boolean = false,
    val listening: Boolean = false,
    /** One plain sentence from `VoiceCopy.micNoticeFor`, in the question field's supporting line. */
    val micNotice: String? = null,
    /** The turn being read aloud, or null. The "Tap to stop" line is drawn on exactly that turn. */
    val speakingTurnId: String? = null,
    val onMic: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
)

@Composable
fun AskScreen(
    state: AskUiState,
    actions: AskActions,
    voice: VoiceState = VoiceState(),
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.ASK_ROOT),
    ) {
        ScreenHeader(title = AiCopy.ASK_NAV, backTag = Tags.ASK_BACK, onBack = actions.onBack)
        if (!state.canAsk) return@Column
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.canStartNew) {
                TextButton(
                    onClick = actions.onNewConversation,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.ASK_NEW),
                ) {
                    Text(AiCopy.NEW_CONVERSATION)
                }
            }
            TextButton(
                onClick = actions.onThreads,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.ASK_THREADS),
            ) {
                Text(AiCopy.THREADS_HEADING)
            }
        }
        Conversation(
            turns = state.turns,
            pending = state.pending,
            empty = state.empty,
            speakingTurnId = voice.speakingTurnId,
            onOpenItem = actions.onOpenItem,
            onStopSpeaking = voice.onStopSpeaking,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        QuestionBar(state, actions, voice)
    }
}
```

`Conversation` is the pure child. It is `internal` only in the sense that nothing outside this file composes it; it is `fun` and not `private fun` so the instrumented tests of Task 7 can drive it directly:

```kotlin
/**
 * The transcript. ONE polite live region and not a second status region: `Modifier.semantics { liveRegion =
 * LiveRegionMode.Polite }` is Compose's `role="log"`, the pending line lives INSIDE it as a turn rather than
 * in a region of its own -- so "Looking through this inventory…" is replaced in place by the answer it becomes
 * and nothing interleaves -- and `ScanStrip`'s live region is on a different destination, so there is never
 * more than one on a screen.
 *
 * THE ONLY ITEMS IT EVER CHIPS ARE `turn.items` (must-run MA3). It does not read the answer text, it does not
 * look for ids in it, and it has no way to reach an item the API did not cite: every id in that list is one
 * the server hydrated from its own candidate set, which is one this caller may read. A chip built from a
 * string found in prose would be a link to an item this person may not be allowed to open, with a raw uuid
 * for a label.
 *
 * The body is a plain `Text`. Compose draws a `String` as characters, so an answer containing markup is those
 * characters and there is nothing to escape; `AskSurfacesTest` pins it anyway, because the day somebody
 * reaches for an `AnnotatedString` parser to make item names bold is the day that stops being true.
 */
@Composable
fun Conversation(
    turns: List<AskTurn>,
    pending: String?,
    empty: Boolean,
    speakingTurnId: String?,
    onOpenItem: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (empty) {
        Box(modifier.padding(GUTTER_DP.dp), contentAlignment = Alignment.TopCenter) {
            EmptyState(
                title = AiCopy.ASK_NAV,
                body = AiCopy.ASK_EMPTY,
                modifier = Modifier.testTag(Tags.ASK_EMPTY),
            )
        }
        return
    }
    LazyColumn(
        modifier =
            modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(Tags.ASK_LOG),
        contentPadding = PaddingValues(GUTTER_DP.dp),
        verticalArrangement = Arrangement.spacedBy(GUTTER_DP.dp),
    ) {
        items(turns, key = { it.id }) { turn ->
            TurnView(
                turn = turn,
                speaking = turn.id == speakingTurnId,
                onOpenItem = onOpenItem,
                onStopSpeaking = onStopSpeaking,
            )
        }
        pending?.let { question ->
            item(key = PENDING_KEY) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TurnLabel(AiCopy.TURN_YOU)
                    Text(question, style = MaterialTheme.typography.body)
                    TurnLabel(AiCopy.TURN_TALDRO)
                    Text(
                        AiCopy.ASK_THINKING,
                        Modifier.testTag(Tags.ASK_PENDING),
                        style = MaterialTheme.typography.body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
```

`TurnView` draws the label, the body, the chip row and — from Task 9 — the stop line; `TurnLabel` is the 12/600 dimmed word. The chip row carries the group's accessible name and nothing visible:

```kotlin
        if (turn.items.isNotEmpty()) {
            FlowRow(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = AiCopy.ANSWER_ITEMS_LABEL },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                turn.items.forEach { item ->
                    // A chip is a real control with a word on it: the item's NAME, which the API sends
                    // precisely so that no client ever has to render an id to a person.
                    OutlinedButton(
                        onClick = { onOpenItem(item.id) },
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(Tags.askItem(item.id)),
                    ) {
                        Text(item.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
```

`QuestionBar` is the thumb-zone half — notice, counter, field, primary:

```kotlin
@Composable
private fun QuestionBar(
    state: AskUiState,
    actions: AskActions,
    voice: VoiceState,
) {
    ThumbBar {
        state.notice?.let { line ->
            Text(line, Modifier.testTag(Tags.ASK_NOTICE), style = MaterialTheme.typography.body)
            Text(
                state.noticeCode.orEmpty(),
                Modifier.testTag(Tags.ASK_NOTICE_CODE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.counter?.let { counter ->
            Text(
                counter,
                Modifier.testTag(Tags.ASK_COUNTER),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = state.typed,
            onValueChange = actions.onTyped,
            label = { Text(AiCopy.ASK_LABEL) },
            placeholder = { Text(AiCopy.ASK_PLACEHOLDER) },
            textStyle = MaterialTheme.typography.body,
            shape = MaterialTheme.shapes.medium,
            // Task 8 adds the microphone as this field's trailing icon and its supporting line.
            modifier = Modifier.fillMaxWidth().testTag(Tags.ASK_FIELD),
        )
        Button(
            onClick = actions.onSend,
            enabled = state.canSend,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.ASK_SEND),
        ) {
            Text(state.sendLabel)
        }
    }
}
```

- [ ] **Step 7: `ThreadsScreen`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ThreadsScreen.kt`, same two halves. The shape:

```kotlin
/**
 * The conversations list (spec "Ask taldro"). A header, one paragraph saying what is kept, the rows, and one
 * press-and-hold under them that removes every one.
 *
 * THERE IS NO CONFIRMATION DIALOG, here or anywhere in this app (`HoldToConfirm`'s KDoc). The web's dialog
 * becomes a hold whose label is the web's own `THREADS_DELETE_ALL` and whose warning is the web's own
 * `THREADS_DELETE_ALL_BODY`, sitting beside it rather than behind a tap; the web's title and button strings
 * are kept in `AiCopy` unused, so the two copy files stay diffable line for line.
 */
@Composable
fun ThreadsScreen(
    state: ThreadsUiState,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDeleteAll: () -> Unit,
    modifier: Modifier = Modifier,
)
```

with, in order: `ScreenHeader(AiCopy.THREADS_HEADING, Tags.THREADS_BACK, onBack)`; the `THREAD_PRIVACY` paragraph at `bodySmall`/`onSurfaceVariant` tagged `Tags.THREADS_PRIVACY`; the error, if any, as `ErrorBanner(error, Tags.THREADS_ERROR, Tags.THREADS_ERROR_CODE, retryTag = …, onRetry = …)` — a listing CAN be retried, unlike an ask, so this one is a banner; `ProgressHairline` while loading; an `EmptyState(title = AiCopy.THREADS_EMPTY, …)` tagged `Tags.THREADS_EMPTY` when `state.empty`; and otherwise a `LazyColumn` of rows, each an `ItemRow`-shaped `Row` with the title at `titleMedium`, `row.lastUsed` at `bodyMedium`/`onSurfaceVariant`, `Modifier.clickable { onOpen(row.id) }.testTag(Tags.threadRow(row.id))`, and a trailing `HoldToConfirm(label = AiCopy.THREAD_DELETE, onConfirm = { onDelete(row.id) }, destructive = true, dense = true, modifier = Modifier.testTag(Tags.threadDelete(row.id)))`. Under the list, when there is one: the `AiCopy.THREADS_DELETE_ALL_BODY` sentence, then `HoldToConfirm(label = AiCopy.THREADS_DELETE_ALL, onConfirm = onDeleteAll, destructive = true, modifier = Modifier.fillMaxWidth().testTag(Tags.THREADS_DELETE_ALL))`.

- [ ] **Step 8: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ask-taldro 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.*"; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 9: The mutations**

1. Give `AskRoute` a branch of its own in `scanContextOf` returning `ScanHost.Browse` → `the_ask_screens_are_scan_inert` fails on `assertEquals(ScanHost.Inert, contextOnTop().host)`. Revert.
2. Hard-code `canAsk = true` in `HomeViewModel`'s capability collector → `the_way_in_to_asking_is_drawn_only_where_the_server_has_it` fails on `assertFalse(off.second.state.value.canAsk)`. Revert.
3. Leave `HOME_ASK` out of `Tags.all` → `TagsTest.everyConstantFollowsTheConvention` (or its catalogue case) fails on the `home.ask` assertion. Revert.

- [ ] **Step 10: Format and commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ThreadsScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/vm/HomeViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/HomeViewModelTest.kt \
        app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt
git commit -m "feat(app): the ask and conversations screens, and the way in from Home"
```

---

## Task 7: The ask surfaces as a person and a screen reader meet them

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskSurfacesTest.kt`
- Branch: `feat/app-ask-taldro` (continues Task 6) — **closes PR 2**

**Interfaces:**
- Consumes `AskScreen(state, actions, modifier)`, `Conversation(...)`, `ThreadsScreen(state, …)`, `AskUiState`, `AskActions`, `ThreadsUiState`, `ThreadRow`, `AskTurn`.

**This task runs the emulator ONCE**, for the whole instrumented suite, at Step 3. No other task in this PR boots it.

- [ ] **Step 1: The failing tests**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskSurfacesTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.TurnRole
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.AskActions
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.ThreadsScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AskUiState
import com.taldro.app.vm.ThreadRow
import com.taldro.app.vm.ThreadsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The ask surfaces as a person and a screen reader meet them. Every case composes the stateless half from
 * fixed state: no view model, no server, no provider.
 */
@RunWith(AndroidJUnit4::class)
class AskSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val drill = AskItem(id = "i-1", name = "Cordless drill", path = listOf(PathEntry("p-1", "Cellar")))

    private fun actions(
        onOpenItem: (String) -> Unit = {},
        onSend: () -> Unit = {},
    ) = AskActions(
        onBack = {},
        onTyped = {},
        onSend = onSend,
        onNewConversation = {},
        onThreads = {},
        onOpenItem = onOpenItem,
    )

    private fun show(state: AskUiState, actions: AskActions = actions()) {
        compose.setContent { TaldroTheme(darkTheme = false) { AskScreen(state = state, actions = actions) } }
    }

    /**
     * MUST-RUN MUTATION MA3. The chips are `turn.items` and nothing else. The answer here NAMES a uuid in its
     * prose and that uuid is not a chip: an item the API did not cite may be one this person cannot open, and
     * a control whose label is `0199…-7a3f` is unreadable to a reader and unpronounceable to a screen reader.
     * Mutation: make `Conversation` scan the body for uuids and chip them -> the second assertion fails.
     */
    @Test
    fun chips_only_the_items_the_api_cited_and_renders_a_bare_id_as_text() {
        var opened: String? = null
        val uncited = "0199aaaa-bbbb-cccc-dddd-eeeeffff0000"
        show(
            AskUiState(
                canAsk = true,
                turns =
                    listOf(
                        AskTurn("t-1", TurnRole.YOU, "where is the drill?", emptyList()),
                        AskTurn("t-2", TurnRole.TALDRO, "It is in the cellar. See also $uncited.", listOf(drill)),
                    ),
            ),
            actions(onOpenItem = { opened = it }),
        )
        compose.onNodeWithTag(Tags.askItem("i-1")).assertIsDisplayed()
        compose.onNodeWithTag(Tags.askItem(uncited)).assertDoesNotExist()
        compose.onNodeWithText("It is in the cellar. See also $uncited.").assertIsDisplayed()
        compose.onNodeWithTag(Tags.askItem("i-1")).performClick()
        assertEquals("i-1", opened)
    }

    /**
     * The chip group has one accessible name, and it is not a heading anybody sees: `Items this answer is
     * about` is what a screen reader says on entering the group, and a visible heading over two chips would be
     * a line of chrome per answer.
     * Mutation: move `ANSWER_ITEMS_LABEL` into a visible `Text` -> the `assertDoesNotExist` fails.
     */
    @Test
    fun the_chip_group_is_named_for_a_screen_reader_and_not_drawn_as_a_heading() {
        show(
            AskUiState(
                canAsk = true,
                turns = listOf(AskTurn("t-2", TurnRole.TALDRO, "In the cellar.", listOf(drill))),
            ),
        )
        compose.onNodeWithText(AiCopy.ANSWER_ITEMS_LABEL).assertDoesNotExist()
        val node = compose.onNodeWithContentDescription(AiCopy.ANSWER_ITEMS_LABEL).fetchSemanticsNode()
        assertTrue(node.children.isNotEmpty())
    }

    /**
     * An answer is TEXT. Compose renders a `String` as characters, so markup in an answer is markup on the
     * screen and there is nothing to escape -- which stops being true the moment somebody reaches for an
     * `AnnotatedString` parser to make item names bold.
     * Mutation: parse the body as HTML or markdown -> this fails.
     */
    @Test
    fun an_answer_containing_markup_is_rendered_as_those_characters() {
        val body = "It is in <script>alert(1)</script> the cellar."
        show(AskUiState(canAsk = true, turns = listOf(AskTurn("t-2", TurnRole.TALDRO, body, emptyList()))))
        compose.onNodeWithText(body).assertIsDisplayed()
    }

    /**
     * The wait is a turn INSIDE the conversation, not a second region and not a spinner beside the control:
     * the question is on screen with "Looking through this inventory…" under it, and the answer replaces that
     * line in place.
     * Mutation: draw the pending line outside the log -> `ask.pending` is no longer a descendant of `ask.log`.
     */
    @Test
    fun the_wait_is_a_turn_inside_the_conversation() {
        show(AskUiState(canAsk = true, pending = "where is the drill?"))
        compose.onNodeWithTag(Tags.ASK_LOG).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_PENDING).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.ASK_THINKING).assertIsDisplayed()
        compose.onNodeWithText("where is the drill?").assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_SEND).assertIsNotEnabled()
        compose.onNodeWithText(AiCopy.ASK_SENDING).assertIsDisplayed()
    }

    /**
     * The conversation is one POLITE live region. Not `Assertive`, which interrupts whatever a screen reader
     * is saying; an answer that took twenty seconds can wait for the end of a sentence.
     * Mutation: use `LiveRegionMode.Assertive` -> this fails.
     */
    @Test
    fun the_conversation_is_a_polite_live_region() {
        show(AskUiState(canAsk = true, turns = listOf(AskTurn("t-2", TurnRole.TALDRO, "In the cellar.", emptyList()))))
        val node = compose.onNodeWithTag(Tags.ASK_LOG).fetchSemanticsNode()
        assertEquals(
            androidx.compose.ui.semantics.LiveRegionMode.Polite,
            node.config[SemanticsProperties.LiveRegion],
        )
    }

    /**
     * An empty conversation says what can be asked, rather than showing an empty box over a text field.
     * Mutation: compose the log unconditionally -> `ask.empty` does not exist.
     */
    @Test
    fun an_empty_conversation_says_what_it_is_for() {
        show(AskUiState(canAsk = true))
        compose.onNodeWithTag(Tags.ASK_EMPTY).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.ASK_EMPTY).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_LOG).assertDoesNotExist()
    }

    /**
     * A failure is a plain sentence with its code beside it, and NOT an `ErrorBanner`: a banner offers
     * **Retry**, and the retry here is the person's own Ask control with their question still in it.
     * Mutation: render the notice through `ErrorBanner` -> the `ask.notice` tag is gone and this fails.
     */
    @Test
    fun a_failure_is_one_sentence_and_its_code_and_the_question_is_still_there() {
        show(
            AskUiState(
                canAsk = true,
                typed = "where is the drill?",
                notice = AiCopy.ASK_FAILED,
                noticeCode = "bad_gateway",
            ),
        )
        compose.onNodeWithTag(Tags.ASK_NOTICE).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.ASK_FAILED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_NOTICE_CODE).assertIsDisplayed()
        compose.onNodeWithText("where is the drill?").assertIsDisplayed()
    }

    /**
     * `canAsk` false composes the header and nothing else -- no field, no control, no empty state inviting
     * somebody to ask a server that cannot answer. Reachable by a deep link, and by the capability going false
     * while the screen is open, which is exactly when it matters.
     * Mutation: drop the `if (!state.canAsk) return@Column` guard -> every assertion here fails.
     */
    @Test
    fun a_server_without_asking_composes_nothing_but_the_header() {
        show(AskUiState(canAsk = false))
        compose.onNodeWithTag(Tags.ASK_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_FIELD).assertDoesNotExist()
        compose.onNodeWithTag(Tags.ASK_SEND).assertDoesNotExist()
        compose.onNodeWithTag(Tags.ASK_EMPTY).assertDoesNotExist()
        compose.onNodeWithTag(Tags.ASK_THREADS).assertDoesNotExist()
    }

    /**
     * The conversations list: the retention sentence is always there, a row opens its conversation, and
     * **Delete all conversations** is a press-and-hold with its warning BESIDE it. A single tap must not fire
     * it -- `HoldToConfirm` owns that gesture, and this asserts the app's rule from the caller's side.
     * Mutation: use a `Button` for delete-all -> the click fires and `deletedAll` is true.
     */
    @Test
    fun the_conversations_list_says_what_is_kept_and_does_not_delete_on_a_tap() {
        var opened: String? = null
        var deletedAll = false
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ThreadsScreen(
                    state =
                        ThreadsUiState(
                            loading = false,
                            rows = listOf(ThreadRow("t-1", "Where is the drill?", "Last used 2 days ago")),
                        ),
                    onBack = {},
                    onOpen = { opened = it },
                    onDelete = {},
                    onDeleteAll = { deletedAll = true },
                )
            }
        }
        compose.onNodeWithTag(Tags.THREADS_PRIVACY).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.THREAD_PRIVACY).assertIsDisplayed()
        compose.onNodeWithText("Last used 2 days ago").assertIsDisplayed()
        compose.onNodeWithText(AiCopy.THREADS_DELETE_ALL_BODY).assertIsDisplayed()
        compose.onNodeWithTag(Tags.THREADS_DELETE_ALL).performClick()
        assertTrue(!deletedAll)
        compose.onNodeWithTag(Tags.threadRow("t-1")).performClick()
        assertEquals("t-1", opened)
    }

    /**
     * An empty list is an invitation, not a blank screen; a list that has not arrived is neither.
     * Mutation: draw the empty state whenever `rows.isEmpty()` -> the loading case fails.
     */
    @Test
    fun an_empty_list_and_a_loading_one_are_different_screens() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ThreadsScreen(ThreadsUiState(loading = true), {}, {}, {}, {})
            }
        }
        compose.onNodeWithTag(Tags.THREADS_EMPTY).assertDoesNotExist()
    }
}
```

Add the `onNodeWithContentDescription` and `assertDoesNotExist` imports the cases above need.

- [ ] **Step 2: Compile them and see them fail**

Run: `git push`, then

`w0-build feat/app-ask-taldro 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: green if Task 6's seams exist, red naming any that do not. Fix the seams — not the tests — until it compiles.

- [ ] **Step 3: Run the instrumented suite — the one emulator run of this PR**

Run: `w0-build feat/app-ask-taldro 'app/e2e/run.sh --flows 01; echo "EXIT=$?"'`

`run.sh` boots the AVD, installs and runs the **whole** instrumented suite as its step 2, then flow 01 — the cheapest flow there is, named only because the script wants one. Expected: `EXIT=0` with `AskSurfacesTest`'s ten cases green.

- [ ] **Step 4: The mutation**

**MUST-RUN (MA3).** In `Conversation`'s `TurnView`, add a regex scan of `turn.body` for uuids and chip each hit beside `turn.items`.

Run: `w0-build feat/app-ask-taldro 'app/e2e/run.sh --flows 01; echo "EXIT=$?"'`

Expected: red on `compose.onNodeWithTag(Tags.askItem(uncited)).assertDoesNotExist()` in `chips_only_the_items_the_api_cited_and_renders_a_bare_id_as_text`. Revert.

- [ ] **Step 5: The gate, and PR 2**

Run: `git push`, then

`w0-build feat/app-ask-taldro 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 && cd .. && mise run app:check && mise run app:client:check; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskSurfacesTest.kt
git commit -m "test(app): the ask surfaces, and the only items an answer may chip"
git push
gh pr create --title "feat(app): ask taldro — the conversation, the threads and the way in from Home" --body "..."
gh pr diff <n> --name-only      # only app/ paths
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body says: two destinations, the entry point on Home's place bar and why it is not the hub (link the plan's decided question 2); no voice yet; the emulator ran once. Mutations run: **MA1, MA3, MA4**; the eleven non-must-run ones of Tasks 4–7 listed.

---

## Task 8: Voice in — the recogniser seam, both actuals, and the microphone

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SpeechRecogniser.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SpeechRecogniser.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SpeechRecogniser.ios.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceInput.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeSpeechRecogniser.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskVoiceTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceCopy.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, `app/androidApp/src/main/AndroidManifest.xml`
- Branch: `feat/app-ask-voice` — **opens PR 3** (`git switch main && git pull && git switch -c feat/app-ask-voice`)

**Interfaces:**
- Produces `sealed interface SpeechResult { data class Text(val text: String); data object NoSpeech; data object Cancelled; data object PermissionDenied; data object Unavailable; data object Failed }`.
- Produces `interface SpeechRecogniser { val available: StateFlow<Boolean>; suspend fun listen(): SpeechResult; fun cancel() }` and `@Composable expect fun rememberSpeechRecogniser(): SpeechRecogniser`.
- Produces `data class VoiceInputState(listening: Boolean = false, notice: String? = null)` and `class VoiceInput(recogniser: SpeechRecogniser, scope: CoroutineScope, onText: (String) -> Unit)` with `available`, `state`, `tap()`.
- Produces `VoiceCopy.micNoticeFor(result: SpeechResult): String?`.
- Produces `Tags.ASK_MIC = "ask.mic"`, `Tags.ASK_LISTENING = "ask.listening"`.
- Fills `VoiceState.micAvailable`, `.listening`, `.micNotice`, `.onMic` (Task 6 created the type with inert defaults).

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeSpeechRecogniser.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.platform.SpeechRecogniser
import com.taldro.app.platform.SpeechResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The recogniser every test uses. The real engines are never started in a test: a `SpeechRecognizer` needs a
 * recognition service, an AVD has none, and a test that depended on one would be a test of the emulator image.
 *
 * [gate] makes a listen hang until the test releases it, which is how the "listening" state is observed at
 * all; [answer] is what it then returns.
 */
class FakeSpeechRecogniser(
    available: Boolean = true,
    var answer: SpeechResult = SpeechResult.Text("where is the drill?"),
) : SpeechRecogniser {
    private val mutable = MutableStateFlow(available)
    override val available: StateFlow<Boolean> = mutable.asStateFlow()

    /** Set by a test that wants to observe the listening state before the answer lands. */
    var gate: CompletableDeferred<Unit>? = null

    var listens: Int = 0
        private set

    var cancels: Int = 0
        private set

    fun setAvailable(value: Boolean) {
        mutable.value = value
    }

    override suspend fun listen(): SpeechResult {
        listens += 1
        gate?.await()
        return answer
    }

    override fun cancel() {
        cancels += 1
        gate?.complete(Unit)
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskVoiceTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.ai.VoiceCopy
import com.taldro.app.ai.VoiceInput
import com.taldro.app.fake.FakeSpeechRecogniser
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.askAnswerBody
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.platform.SpeechResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The microphone: what it does to the question box, what each way of failing says, and -- the point of the
 * whole seam -- what the API is told about it, which is nothing.
 */
class AskVoiceTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /**
     * MUST-RUN MUTATION MA5. A spoken question reaches the API as a question and NOTHING else: the recogniser's
     * only output is a `String`, it lands in the box the person can correct, and the request body carries
     * exactly `question` -- no audio, no transcript metadata, no flag saying the words were spoken. The API
     * cannot tell a spoken question from a typed one, which is the whole of this app's claim that it never
     * sees any audio.
     * Mutation: add any third key to the ask body in `AiRepository.ask` -> the key-set assertion fails.
     */
    @Test
    fun a_spoken_question_reaches_the_api_as_text_and_nothing_else() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val user = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(user, "Home")
            val inv = seeded.inventory.id
            g.server.respond("GET", "/server", 200, serverBody(ask = true))
            g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 12))
            g.server.respond("POST", "/inventories/$inv/ai/ask", 200, askAnswerBody("t-1", "In the cellar."))
            g.signedIn(user, inv)
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()

            val recogniser = FakeSpeechRecogniser(answer = SpeechResult.Text("where is the drill?"))
            val voice = VoiceInput(recogniser, g.scope, vm::setTyped)
            voice.tap()
            advanceUntilIdle()
            assertEquals("where is the drill?", vm.state.value.typed)
            vm.send()
            advanceUntilIdle()

            val asks = g.server.requests.filter { it.path.endsWith("/ai/ask") }
            assertEquals(1, asks.size)
            assertEquals(setOf("question"), asks.single().body!!.jsonObject.keys)
            assertEquals("where is the drill?", asks.single().body!!.jsonObject["question"]!!.jsonPrimitive.content)
            // And nothing about an utterance reached any other route either.
            assertTrue(g.server.requests.none { it.path.contains("audio") || it.path.contains("speech") })
            g.close()
        }

    /**
     * The words go into the BOX, never into a request. The person sees them, corrects them and sends them
     * themselves; there is no hold-to-talk-and-send anywhere in this app.
     * Mutation: have `VoiceInput` call `send` instead of `onText` -> a request is recorded before any send.
     */
    @Test
    fun the_recognised_words_land_in_the_box_and_nothing_is_sent() =
        runTest {
            var written: String? = null
            val recogniser = FakeSpeechRecogniser(answer = SpeechResult.Text("how many extension leads?"))
            val voice = VoiceInput(recogniser, backgroundScope) { written = it }
            assertFalse(voice.state.value.listening)
            voice.tap()
            advanceUntilIdle()
            assertEquals("how many extension leads?", written)
            assertFalse(voice.state.value.listening)
            assertNull(voice.state.value.notice)
        }

    /**
     * While it listens the state says so, and a second tap CANCELS rather than starting a second recogniser.
     * Two live recognisers on one microphone is `ERROR_RECOGNIZER_BUSY` and a control that does nothing.
     * Mutation: make `tap` always start -> `listens` is 2 and `cancels` is 0.
     */
    @Test
    fun a_second_tap_cancels_the_one_that_is_listening() =
        runTest {
            val recogniser = FakeSpeechRecogniser()
            recogniser.gate = CompletableDeferred()
            recogniser.answer = SpeechResult.Cancelled
            val voice = VoiceInput(recogniser, backgroundScope) {}
            voice.tap()
            advanceUntilIdle()
            assertTrue(voice.state.value.listening)
            voice.tap()
            advanceUntilIdle()
            assertEquals(1, recogniser.listens)
            assertEquals(1, recogniser.cancels)
            assertFalse(voice.state.value.listening)
            // Cancelling says NOTHING: the person stopped it, and a sentence about it would be the app
            // commenting on a decision they had just made.
            assertNull(voice.state.value.notice)
        }

    /**
     * Every other way it can end gets one plain sentence -- and "no speech heard" is separated from a failure,
     * because saying nothing into a microphone is a thing that happens and is not a fault.
     * Mutation: collapse `micNoticeFor` to `MIC_FAILED` -> the first two assertions fail.
     */
    @Test
    fun every_way_of_not_getting_words_gets_its_sentence() {
        assertEquals(VoiceCopy.MIC_NO_SPEECH, VoiceCopy.micNoticeFor(SpeechResult.NoSpeech))
        assertEquals(VoiceCopy.MIC_DENIED, VoiceCopy.micNoticeFor(SpeechResult.PermissionDenied))
        assertEquals(VoiceCopy.MIC_FAILED, VoiceCopy.micNoticeFor(SpeechResult.Failed))
        assertEquals(VoiceCopy.MIC_FAILED, VoiceCopy.micNoticeFor(SpeechResult.Unavailable))
        assertNull(VoiceCopy.micNoticeFor(SpeechResult.Cancelled))
        assertNull(VoiceCopy.micNoticeFor(SpeechResult.Text("anything")))
    }

    /**
     * A recogniser that says it is unavailable is never asked. That is what makes "the microphone is not
     * offered" a rule rather than a rendering: the control is not composed, and even a stray tap does nothing.
     * Mutation: drop the `available` guard from `VoiceInput.tap` -> `listens` is 1.
     */
    @Test
    fun an_unavailable_recogniser_is_never_asked() =
        runTest {
            val recogniser = FakeSpeechRecogniser(available = false)
            val voice = VoiceInput(recogniser, backgroundScope) {}
            voice.tap()
            advanceUntilIdle()
            assertEquals(0, recogniser.listens)
        }
}
```

Append the two tag assertions to `TagsTest`:

```kotlin
        assertEquals("ask.mic", Tags.ASK_MIC)
        assertEquals("ask.listening", Tags.ASK_LISTENING)
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push -u origin feat/app-ask-voice`, then

`w0-build feat/app-ask-voice 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.AskVoiceTest" --tests "com.taldro.app.ui.TagsTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: SpeechRecogniser`, `Unresolved reference: SpeechResult`, `Unresolved reference: VoiceInput`, `Unresolved reference: micNoticeFor`, `Unresolved reference: ASK_MIC`. `EXIT=1`.

- [ ] **Step 3: The seam**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SpeechRecogniser.kt`:

```kotlin
package com.taldro.app.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

/**
 * What one attempt at turning speech into text produced.
 *
 * **There is no member of this type that carries audio, and there never may be.** The whole promise of the
 * microphone in this app is that the recording happens on the device and only WORDS leave this seam: the text
 * goes into the question box, the person reads it and corrects it, and what reaches the API is a question
 * indistinguishable from a typed one (`AskVoiceTest`). A variant carrying samples, a file or a URI would make
 * that promise unverifiable, and the privacy paragraph in Settings false.
 */
sealed interface SpeechResult {
    data class Text(
        val text: String,
    ) : SpeechResult

    /** The recogniser ran and heard nothing, or gave up waiting. Not a fault. */
    data object NoSpeech : SpeechResult

    /** The person stopped it. Says nothing on screen: they had just decided. */
    data object Cancelled : SpeechResult

    data object PermissionDenied : SpeechResult

    /** No on-device recogniser here, or it stopped being one. See the Android actual. */
    data object Unavailable : SpeechResult

    data object Failed : SpeechResult
}

/**
 * Speech to text, ON THE DEVICE.
 *
 * [available] is false wherever the phone cannot do the recognition itself, and where it is false the
 * microphone is not composed at all -- there is no "offered with a warning" state. This product's privacy
 * paragraph says photographs and questions go to the configured AI provider and nothing else leaves; a control
 * that shipped somebody's voice to a third party under that paragraph would make it false, and a second
 * sentence explaining that this one control is different is a sentence nobody reads before they talk. The web
 * client drops voice entirely for the same reason, because the browser can make the promise nowhere.
 */
interface SpeechRecogniser {
    val available: StateFlow<Boolean>

    /** One utterance. Suspends until the recogniser finishes, fails, or [cancel] is called. */
    suspend fun listen(): SpeechResult

    fun cancel()
}

/** Android: an on-device `SpeechRecognizer` where there is one. iOS: a stub that reports "not available". */
@Composable
expect fun rememberSpeechRecogniser(): SpeechRecogniser
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceInput.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.platform.SpeechRecogniser
import com.taldro.app.platform.SpeechResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VoiceInputState(
    val listening: Boolean = false,
    /** One plain sentence, or null when there is nothing to say. See [VoiceCopy.micNoticeFor]. */
    val notice: String? = null,
)

/**
 * The microphone control's whole behaviour, as plain Kotlin rather than as composition, so that every branch
 * -- listening, cancelling, a refusal, silence, a failure -- is driven in `commonTest` against a fake and the
 * real engine is never started in a test.
 *
 * [onText] is `AskViewModel::setTyped`. It writes into the BOX and never sends: the person reads what the
 * phone heard, corrects it and asks for it themselves. There is no hold-to-talk-and-send in this app.
 */
class VoiceInput(
    private val recogniser: SpeechRecogniser,
    private val scope: CoroutineScope,
    private val onText: (String) -> Unit,
) {
    val available: StateFlow<Boolean> = recogniser.available

    private val mutable = MutableStateFlow(VoiceInputState())
    val state: StateFlow<VoiceInputState> = mutable.asStateFlow()

    /**
     * The one control. While it is listening a tap CANCELS rather than starting a second recogniser: two live
     * recognisers on one microphone is `ERROR_RECOGNIZER_BUSY` and a control that appears to do nothing.
     */
    fun tap() {
        if (!recogniser.available.value) return
        if (mutable.value.listening) {
            recogniser.cancel()
            return
        }
        mutable.update { it.copy(listening = true, notice = null) }
        scope.launch {
            val result = recogniser.listen()
            mutable.update { it.copy(listening = false, notice = VoiceCopy.micNoticeFor(result)) }
            if (result is SpeechResult.Text) onText(result.text)
        }
    }
}
```

Add to `VoiceCopy`:

```kotlin
    /**
     * One line for every way an attempt at speech can end, or null for the two that say nothing: words (they
     * are in the box, which is the answer) and a cancel (the person had just decided; a sentence about it
     * would be the app commenting on their decision).
     *
     * [SpeechResult.Unavailable] shares [MIC_FAILED] with an ordinary failure on purpose. From where somebody
     * is standing, "this phone turns out not to be able to do that" and "that did not work" are one fact, and
     * the control is about to disappear anyway.
     */
    fun micNoticeFor(result: SpeechResult): String? =
        when (result) {
            is SpeechResult.Text, SpeechResult.Cancelled -> null
            SpeechResult.NoSpeech -> MIC_NO_SPEECH
            SpeechResult.PermissionDenied -> MIC_DENIED
            SpeechResult.Unavailable, SpeechResult.Failed -> MIC_FAILED
        }
```

- [ ] **Step 4: The Android actual**

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SpeechRecogniser.android.kt`. The shape, complete:

```kotlin
package com.taldro.app.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/**
 * On-device speech to text, or nothing.
 *
 * WHAT DECIDES [available], and why each part of it is required:
 *  - **API 33.** `createOnDeviceSpeechRecognizer` and `isOnDeviceRecognitionAvailable` arrived in Android 13.
 *    `minSdk` here is 28, so on Android 9 to 12 this app has no microphone at all. There is no fallback: the
 *    fallback would be `createSpeechRecognizer`, which on most phones is Google's service and sends the audio
 *    away.
 *  - **An on-device recogniser exists**, which `isOnDeviceRecognitionAvailable` answers.
 *  - **This phone's language is INSTALLED on it.** `checkRecognitionSupport` distinguishes
 *    `installedOnDeviceLanguages` from `supportedOnDeviceLanguages`, and only the first is usable now. This
 *    class deliberately does NOT call `triggerModelDownload`: fetching a speech model onto somebody's phone
 *    because they tapped a microphone is a surprise, and a silent one. Matching is on the LANGUAGE subtag, not
 *    the full tag: a device with `en-US` installed hears English spoken by somebody whose phone is `en-GB`.
 *  - **No network error has come back.** `EXTRA_PREFER_OFFLINE` is set as well, and it is a request rather
 *    than a guarantee -- which is exactly why the decision does not rest on it. If an on-device recogniser
 *    answers `ERROR_NETWORK`, `ERROR_NETWORK_TIMEOUT`, `ERROR_SERVER` or `ERROR_SERVER_DISCONNECTED`, then it
 *    was not doing the recognition on the device, and [available] goes false for the rest of the process
 *    rather than trying again.
 *
 * The permission request lives in [rememberSpeechRecogniser], not here, for the reason `CameraPreview`'s
 * Android actual gives: a launcher needs a composition, and this object outlives any one call.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class AndroidSpeechRecogniser(
    private val context: Context,
) : SpeechRecogniser {
    private val mutable = MutableStateFlow(false)
    override val available: StateFlow<Boolean> = mutable.asStateFlow()

    /** The composition holds the launcher; this is how a `listen` asks it to run (`CameraPreview` does this). */
    internal val permissionRequests = Channel<Unit>(Channel.CONFLATED)
    private var permission: CompletableDeferred<Boolean>? = null

    /** Set by [cancel] so the `ERROR_CLIENT` a cancel produces is not reported as a failure. */
    @Volatile
    private var cancelling = false

    private var active: SpeechRecognizer? = null

    internal fun onPermissionResult(granted: Boolean) {
        permission?.complete(granted)
    }

    /** Called once from the composition. Asynchronous, so the control is absent until this has answered. */
    internal suspend fun resolveAvailability() {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            mutable.value = false
            return
        }
        mutable.value = withContext(Dispatchers.Main) { languageIsInstalled() }
    }

    override suspend fun listen(): SpeechResult {
        if (!mutable.value) return SpeechResult.Unavailable
        if (!granted() && !requestPermission()) return SpeechResult.PermissionDenied
        cancelling = false
        return withContext(Dispatchers.Main) { listenOnMain() }
    }

    override fun cancel() {
        cancelling = true
        Handler(Looper.getMainLooper()).post { active?.cancel() }
    }

    private fun granted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private suspend fun requestPermission(): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        permission = deferred
        permissionRequests.trySend(Unit)
        return deferred.await()
    }

    private suspend fun languageIsInstalled(): Boolean {
        val recogniser = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        return try {
            val language = Locale.getDefault().language
            suspendCancellableCoroutine { continuation ->
                recogniser.checkRecognitionSupport(
                    intent(),
                    context.mainExecutor,
                    object : RecognitionSupportCallback {
                        override fun onSupportResult(support: RecognitionSupport) {
                            val installed =
                                support.installedOnDeviceLanguages.any {
                                    Locale.forLanguageTag(it).language == language
                                }
                            continuation.resume(installed)
                        }

                        override fun onError(error: Int) = continuation.resume(false)
                    },
                )
            }
        } finally {
            recogniser.destroy()
        }
    }

    private suspend fun listenOnMain(): SpeechResult {
        val recogniser = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        active = recogniser
        return try {
            suspendCancellableCoroutine { continuation ->
                recogniser.setRecognitionListener(
                    object : RecognitionListener {
                        override fun onResults(results: Bundle) {
                            val words =
                                results
                                    .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                    .orEmpty()
                            continuation.resume(
                                if (words.isBlank()) SpeechResult.NoSpeech else SpeechResult.Text(words),
                            )
                        }

                        override fun onError(error: Int) = continuation.resume(resultOf(error))

                        override fun onReadyForSpeech(params: Bundle?) = Unit

                        override fun onBeginningOfSpeech() = Unit

                        override fun onRmsChanged(rmsdB: Float) = Unit

                        override fun onBufferReceived(buffer: ByteArray?) = Unit

                        override fun onEndOfSpeech() = Unit

                        override fun onPartialResults(partialResults: Bundle) = Unit

                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    },
                )
                continuation.invokeOnCancellation { recogniser.cancel() }
                recogniser.startListening(intent())
            }
        } finally {
            active = null
            recogniser.destroy()
        }
    }

    private fun resultOf(error: Int): SpeechResult =
        when {
            cancelling -> SpeechResult.Cancelled
            error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                SpeechResult.NoSpeech
            error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechResult.PermissionDenied
            error in OFF_DEVICE -> {
                // An ON-DEVICE recogniser cannot have a network problem. If it reports one it was not doing
                // the recognition here, and the honest answer is to stop offering the control.
                mutable.value = false
                SpeechResult.Unavailable
            }
            error in NOT_ON_DEVICE -> {
                mutable.value = false
                SpeechResult.Unavailable
            }
            else -> SpeechResult.Failed
        }

    private fun intent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            // A request, not a guarantee -- see the class KDoc. Set anyway, because it costs nothing and is
            // the documented way to ask.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

    private companion object {
        val OFF_DEVICE =
            setOf(
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_SERVER,
                SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            )
        val NOT_ON_DEVICE =
            setOf(
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
            )
    }
}

/** Below API 33 there is no on-device recogniser to ask for, so this app has no microphone there at all. */
private object NoSpeechRecogniser : SpeechRecogniser {
    override val available: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    override suspend fun listen(): SpeechResult = SpeechResult.Unavailable

    override fun cancel() = Unit
}

@Composable
actual fun rememberSpeechRecogniser(): SpeechRecogniser {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return NoSpeechRecogniser
    val context = LocalContext.current
    val recogniser = remember(context) { AndroidSpeechRecogniser(context) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            recogniser.onPermissionResult(granted)
        }
    LaunchedEffect(recogniser) {
        recogniser.resolveAvailability()
        recogniser.permissionRequests.receiveAsFlow().collect {
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    return recogniser
}
```

Adjust `context.mainExecutor` to whatever the module's minimum compiles against (it is API 28, so it is available).

Create `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SpeechRecogniser.ios.kt`:

```kotlin
package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iOS is parked (plan Global Constraints). This actual exists so the shared code compiles for the Apple
 * targets and so the ask screen composes there with no microphone at all -- which is the same rendering an
 * Android 12 phone gets, and is honest on both.
 *
 * What it would be: `SFSpeechRecognizer` with `requiresOnDeviceRecognition = true` and
 * `supportsOnDeviceRecognition` as the availability check, plus `NSSpeechRecognitionUsageDescription` and
 * `NSMicrophoneUsageDescription` in `Info.plist`. A follow-up when iOS is unparked; not a stub to fill in
 * absent-mindedly, because the on-device flag is the whole promise.
 */
private object UnavailableSpeechRecogniser : SpeechRecogniser {
    override val available: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    override suspend fun listen(): SpeechResult = SpeechResult.Unavailable

    override fun cancel() = Unit
}

@Composable
actual fun rememberSpeechRecogniser(): SpeechRecogniser = remember { UnavailableSpeechRecogniser }
```

In `app/androidApp/src/main/AndroidManifest.xml`, beside the existing permissions:

```xml
    <!--
        The microphone for "ask taldro". The recognition is ON-DEVICE (SpeechRecogniser.android.kt decides
        whether this phone can do it, and the control is absent where it cannot), so the audio never leaves
        the handset and the API never sees any.
    -->
    <uses-permission android:name="android.permission.RECORD_AUDIO" />
```

and, before `<application>`, the package-visibility entry every `SpeechRecognizer` caller has needed since Android 11 — without it `isOnDeviceRecognitionAvailable` answers false on a phone that has one:

```xml
    <queries>
        <intent>
            <action android:name="android.speech.RecognitionService" />
        </intent>
    </queries>
```

- [ ] **Step 5: The microphone in the question box**

In `AskScreen.kt`'s stateful half:

```kotlin
    val recogniser = rememberSpeechRecogniser()
    val scope = rememberCoroutineScope()
    val voiceInput = remember(recogniser, vm) { VoiceInput(recogniser, scope, vm::setTyped) }
    val micAvailable by voiceInput.available.collectAsStateWithLifecycle()
    val voiceState by voiceInput.state.collectAsStateWithLifecycle()
```

and the `VoiceState` handed to the stateless half gains `micAvailable = micAvailable`, `listening = voiceState.listening`, `micNotice = voiceState.notice`, `onMic = voiceInput::tap`.

In `QuestionBar`, the field gains a trailing icon and a supporting line, both composed only where there is a microphone:

```kotlin
            trailingIcon =
                if (voice.micAvailable) {
                    {
                        IconButton(onClick = voice.onMic, modifier = Modifier.testTag(Tags.ASK_MIC)) {
                            Icon(
                                if (voice.listening) TaldroIcons.Close else TaldroIcons.Nfc,
                                contentDescription =
                                    if (voice.listening) VoiceCopy.MIC_CANCEL else VoiceCopy.MIC_ACTION,
                            )
                        }
                    }
                } else {
                    null
                },
            supportingText =
                when {
                    voice.listening -> ({ Text(VoiceCopy.MIC_LISTENING, Modifier.testTag(Tags.ASK_LISTENING)) })
                    voice.micNotice != null -> ({ Text(voice.micNotice) })
                    else -> null
                },
```

`TaldroIcons` has no microphone glyph. **Add one** to `ui/icons/TaldroIcons.kt` in the shape every other icon in that file is built (`icon(name, pathData)`), named `Microphone`, with the standard Material "mic" path; `TaldroIconsTest` asserts the catalogue, so append it there too. Do not reach for a Material icon dependency: this file exists because the app ships its own set.

Add `ASK_MIC` and `ASK_LISTENING` to `Tags` and to `Tags.all`.

- [ ] **Step 6: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ask-voice 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.*" && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 7: The mutations**

1. **MUST-RUN (MA5).** In `AiRepository.ask`, send the body through `TaldroClient.raw` with a third key (`put("source", "voice")`) → `a_spoken_question_reaches_the_api_as_text_and_nothing_else` fails on `assertEquals(setOf("question"), asks.single().body!!.jsonObject.keys)`. Revert.
2. Make `VoiceInput.tap` always start → `a_second_tap_cancels_the_one_that_is_listening` fails on `assertEquals(1, recogniser.listens)`. Revert.
3. Drop the `available` guard from `tap` → `an_unavailable_recogniser_is_never_asked` fails on `assertEquals(0, recogniser.listens)`. Revert.
4. Collapse `micNoticeFor` to `MIC_FAILED` → `every_way_of_not_getting_words_gets_its_sentence` fails on `assertEquals(VoiceCopy.MIC_NO_SPEECH, VoiceCopy.micNoticeFor(SpeechResult.NoSpeech))`. Revert.

- [ ] **Step 8: Format and commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/platform/SpeechRecogniser.kt \
        app/shared/src/androidMain/kotlin/com/taldro/app/platform/SpeechRecogniser.android.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/platform/SpeechRecogniser.ios.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceInput.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/VoiceCopy.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/icons/TaldroIcons.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeSpeechRecogniser.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskVoiceTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/icons/TaldroIconsTest.kt \
        app/androidApp/src/main/AndroidManifest.xml
git commit -m "feat(app): speak your question, on the device, or not at all"
```

---

## Task 9: Voice out — the speaker seam, both actuals, and when it stops

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/Speaker.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/Speaker.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/Speaker.ios.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeSpeaker.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskSpeakTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskVoiceSurfacesTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`
- Branch: `feat/app-ask-voice` (continues Task 8) — **closes PR 3**

**Interfaces:**
- Produces `interface Speaker { val available: StateFlow<Boolean>; val speaking: StateFlow<String?>; fun speak(turnId: String, text: String); fun stop() }` and `@Composable expect fun rememberSpeaker(): Speaker`.
- Produces `Tags.ASK_SPEAK_STOP = "ask.speakStop"`.
- Fills `VoiceState.speakingTurnId` and `.onStopSpeaking`.

**This task runs the emulator ONCE**, for the whole instrumented suite, at Step 5. Task 8 ran it not at all.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeSpeaker.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.platform.Speaker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The speaker every test uses. A real `TextToSpeech` in a test would be an audible test suite. */
class FakeSpeaker(
    available: Boolean = true,
) : Speaker {
    private val mutableAvailable = MutableStateFlow(available)
    override val available: StateFlow<Boolean> = mutableAvailable.asStateFlow()

    private val mutableSpeaking = MutableStateFlow<String?>(null)
    override val speaking: StateFlow<String?> = mutableSpeaking.asStateFlow()

    /** Everything it was ever asked to say, in order. */
    val spoken: MutableList<String> = mutableListOf()

    var stops: Int = 0
        private set

    override fun speak(turnId: String, text: String) {
        spoken += text
        mutableSpeaking.value = turnId
    }

    override fun stop() {
        stops += 1
        mutableSpeaking.value = null
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskSpeakTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.askAnswerBody
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the view model asks the phone to SAY, and when it asks it to stop. The engine itself is never here:
 * this class emits events, the screen owns the `TextToSpeech`, and that split is what lets every branch below
 * run in `commonTest` with no phone.
 */
class AskSpeakTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private suspend fun rig(scheduler: TestCoroutineScheduler): Pair<TestGraph, String> {
        val g = TestGraph(scheduler = scheduler)
        val user = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(user, "Home")
        g.server.respond("GET", "/server", 200, serverBody(ask = true))
        g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 12))
        g.server.respond(
            "POST",
            "/inventories/${seeded.inventory.id}/ai/ask",
            200,
            askAnswerBody("t-1", "It is in the cellar, in the red box."),
        )
        g.signedIn(user, seeded.inventory.id)
        return g to seeded.inventory.id
    }

    /**
     * MUST-RUN MUTATION MA6 (first half, from the view model's side). With the switch off, an answer is never
     * handed to the phone's speech engine at all -- not spoken quietly, not queued, not asked for.
     * Mutation: drop the `if (preferences.speakAnswers.value)` guard -> a `Speak` event is emitted.
     */
    @Test
    fun an_answer_is_not_spoken_unless_the_switch_is_on() =
        runTest {
            val (g, _) = rig(testScheduler)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            backgroundScope.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertTrue(events.none { it is AskEvent.Speak })
            g.close()
        }

    /**
     * With it on, the answer's own text is what is spoken -- the words on the screen, not a summary and not
     * the item names. There is nothing to compose: `AskEvent.Speak` carries the turn and the text.
     * Mutation: speak `turn.items.joinToString { it.name }` -> the text assertion fails.
     */
    @Test
    fun with_the_switch_on_the_answer_text_is_what_is_spoken() =
        runTest {
            val (g, _) = rig(testScheduler)
            g.graph.preferences.setSpeakAnswers(true)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            backgroundScope.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            val spoken = events.filterIsInstance<AskEvent.Speak>().single()
            assertEquals("It is in the cellar, in the red box.", spoken.text)
            assertEquals(vm.state.value.turns.last().id, spoken.turnId)
            g.close()
        }

    /**
     * A new question silences the last answer BEFORE the request goes out, not after it comes back: otherwise
     * the phone reads the previous answer for the whole of the wait, over a question the person has just asked.
     * Mutation: emit `StopSpeaking` in the `Ok` branch -> the first event is `Speak`, not `StopSpeaking`.
     */
    @Test
    fun a_new_question_silences_the_last_answer_before_it_is_sent() =
        runTest {
            val (g, _) = rig(testScheduler)
            g.graph.preferences.setSpeakAnswers(true)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            backgroundScope.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            vm.setTyped("and the bits?")
            vm.send()
            assertEquals(AskEvent.StopSpeaking, events.last())
            advanceUntilIdle()
            g.close()
        }

    /**
     * And so does leaving the conversation for a new one.
     * Mutation: drop the `StopSpeaking` from `newConversation` -> this fails.
     */
    @Test
    fun a_new_conversation_silences_it_too() =
        runTest {
            val (g, _) = rig(testScheduler)
            g.graph.preferences.setSpeakAnswers(true)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            backgroundScope.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            vm.newConversation()
            advanceUntilIdle()
            assertTrue(events.contains(AskEvent.StopSpeaking))
            g.close()
        }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskVoiceSurfacesTest.kt` — the half that only a composition can answer:

```kotlin
package com.taldro.app.android

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.TurnRole
import com.taldro.app.ai.VoiceCopy
import com.taldro.app.fake.FakeSpeaker
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.AskActions
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.VoiceState
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AskUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The microphone and the spoken answer as they are drawn, and the one rule only a composition can prove: what
 * happens when the screen goes away.
 *
 * Neither real engine is started. `SpeechRecognizer` needs a recognition service and this AVD has none, which
 * is also why `a_phone_that_cannot_listen_on_device_shows_no_microphone` is the branch the emulator actually
 * exercises end to end.
 */
@RunWith(AndroidJUnit4::class)
class AskVoiceSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions =
        AskActions(onBack = {}, onTyped = {}, onSend = {}, onNewConversation = {}, onThreads = {}, onOpenItem = {})

    /**
     * MUST-RUN MUTATION MA6 (second half). Leaving the screen stops the speaking. Not pausing it, not letting
     * it finish the sentence: a phone that goes on reading an answer after somebody has walked out of the
     * screen is a phone talking to a room.
     * Mutation: drop `DisposableEffect(speaker) { onDispose { speaker.stop() } }` -> `stops` is 0.
     */
    @Test
    fun speaking_is_off_until_it_is_turned_on_and_stops_when_the_screen_goes_away() {
        val speaker = FakeSpeaker()
        val shown = mutableStateOf(true)
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                if (shown.value) {
                    SpeakingAskScreen(
                        state = AskUiState(canAsk = true, turns = listOf(ANSWER)),
                        speaker = speaker,
                    )
                }
            }
        }
        compose.runOnIdle { speaker.speak(ANSWER.id, ANSWER.body) }
        compose.runOnIdle { shown.value = false }
        compose.waitForIdle()
        assertEquals(1, speaker.stops)
    }

    /**
     * While an answer is being spoken its turn is tappable AND says so. A clickable with no visible effect is
     * a lie, and this app's rule is that every affordance carries a word.
     * Mutation: make the turn clickable without the line -> `ask.speakStop` does not exist.
     */
    @Test
    fun an_answer_being_spoken_says_how_to_stop_it_and_stops_on_a_tap() {
        val speaker = FakeSpeaker()
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(
                    state = AskUiState(canAsk = true, turns = listOf(ANSWER)),
                    actions = actions,
                    voice = VoiceState(speakingTurnId = ANSWER.id, onStopSpeaking = { speaker.stop() }),
                )
            }
        }
        compose.onNodeWithTag(Tags.ASK_SPEAK_STOP).assertIsDisplayed()
        compose.onNodeWithText(VoiceCopy.SPEAK_TAP_TO_STOP).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_SPEAK_STOP).performClick()
        assertEquals(1, speaker.stops)
    }

    /** Nothing is being spoken: no line, and the answer is not a tap target. */
    @Test
    fun a_silent_answer_carries_no_stop_line() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(AskUiState(canAsk = true, turns = listOf(ANSWER)), actions, VoiceState())
            }
        }
        compose.onNodeWithTag(Tags.ASK_SPEAK_STOP).assertDoesNotExist()
    }

    /**
     * A phone that cannot recognise speech on the device has NO microphone -- not a disabled one, not one with
     * a warning. This AVD is such a phone, so this case is also the emulator proving the real branch.
     * Mutation: compose the trailing icon unconditionally -> `ask.mic` exists.
     */
    @Test
    fun a_phone_that_cannot_listen_on_device_shows_no_microphone() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(AskUiState(canAsk = true), actions, VoiceState(micAvailable = false))
            }
        }
        compose.onNodeWithTag(Tags.ASK_MIC).assertDoesNotExist()
        compose.onNodeWithText(VoiceCopy.MIC_ACTION).assertDoesNotExist()
    }

    /** With one, it is a named control, and while it listens the field says so and the control cancels. */
    @Test
    fun the_microphone_is_named_and_says_when_it_is_listening() {
        var taps = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(
                    AskUiState(canAsk = true),
                    actions,
                    VoiceState(micAvailable = true, listening = true, onMic = { taps += 1 }),
                )
            }
        }
        compose.onNodeWithTag(Tags.ASK_LISTENING).assertIsDisplayed()
        compose.onNodeWithText(VoiceCopy.MIC_LISTENING).assertIsDisplayed()
        compose.onNodeWithContentDescription(VoiceCopy.MIC_CANCEL).performClick()
        assertEquals(1, taps)
    }

    /** A refusal is one plain sentence in the field's supporting line, and the field still works. */
    @Test
    fun a_refused_microphone_says_so_and_leaves_the_field_alone() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(
                    AskUiState(canAsk = true),
                    actions,
                    VoiceState(micAvailable = true, micNotice = VoiceCopy.MIC_DENIED),
                )
            }
        }
        compose.onNodeWithText(VoiceCopy.MIC_DENIED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_FIELD).assertIsDisplayed()
    }

    private companion object {
        val ANSWER = AskTurn("t-2", TurnRole.TALDRO, "It is in the cellar.", emptyList())
    }
}
```

`SpeakingAskScreen` is a three-line private composable in this file that composes `AskScreen` and adds the `DisposableEffect(speaker) { onDispose { speaker.stop() } }` the stateful half owns, so the test drives that effect with a fake rather than with `rememberSpeaker()`. Write it as such and say so in a comment.

Append to `TagsTest`: `assertEquals("ask.speakStop", Tags.ASK_SPEAK_STOP)`.

- [ ] **Step 2: Run the unit half, see it fail**

Run: `git push`, then

`w0-build feat/app-ask-voice 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.AskSpeakTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: Speaker`, `Unresolved reference: FakeSpeaker`. `EXIT=1`.

- [ ] **Step 3: The seam and both actuals**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/Speaker.kt`:

```kotlin
package com.taldro.app.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

/**
 * Reading an answer aloud, on the device.
 *
 * [speaking] carries the id of the turn being spoken, or null. The screen uses it to draw the "Tap to stop"
 * line on exactly that turn -- an affordance that appears where the sound is coming from.
 *
 * No privacy sentence goes with this. The answer has already been to the server and back and is already on
 * the screen; handing it to the phone's own speech engine says nothing new about where anything goes. What
 * needed a promise was the microphone, and [SpeechRecogniser] makes it.
 */
interface Speaker {
    val available: StateFlow<Boolean>

    val speaking: StateFlow<String?>

    /** Replaces whatever is being spoken. Silent where the phone has been asked to be quiet -- see the actual. */
    fun speak(
        turnId: String,
        text: String,
    )

    fun stop()
}

/** Android: `TextToSpeech` on the media stream. iOS: a stub that says nothing. */
@Composable
expect fun rememberSpeaker(): Speaker
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/Speaker.android.kt`. The decisions, each in the code and in the KDoc:

```kotlin
/**
 * `TextToSpeech` on the MEDIA stream, which is the volume the brief asks this to respect.
 * `KEY_PARAM_STREAM` is set explicitly rather than relied on: the default is already `STREAM_MUSIC`, and a
 * default that changes under the app is a default this app would not notice changing.
 *
 * TWO CHEAP CHECKS BEFORE EVERY UTTERANCE, and no permission for either:
 *  - `AudioManager.getRingerMode() == RINGER_MODE_NORMAL`. A phone on silent or vibrate is somebody who has
 *    asked for no sound, and this app does not argue with that.
 *  - `getStreamVolume(STREAM_MUSIC) > 0`. Speaking into a muted stream is a battery cost with no output.
 *
 * DO NOT DISTURB IS DELIBERATELY NOT READ. `NotificationManager.getCurrentInterruptionFilter()` returns a
 * useful value only to an app granted notification-policy access, which has its own system screen; asking
 * somebody for notification-policy access so the app can decide whether to be quiet is absurd. The ringer mode
 * covers the case people actually mean.
 *
 * A NON-NETWORK VOICE IS PREFERRED where the engine has one for this language. Not as a privacy claim -- the
 * text is the answer the person is already reading -- but so that speaking works on a phone with no signal,
 * which is a plausible place to be looking for a drill.
 */
```

with `TextToSpeech(context) { status -> … }`, `setLanguage(Locale.getDefault())` (false on `LANG_MISSING_DATA` / `LANG_NOT_SUPPORTED`), the voice preference (`voices.firstOrNull { it.locale.language == locale.language && !it.isNetworkConnectionRequired }?.let { voice = it }`), an `UtteranceProgressListener` clearing `speaking` on `onDone`, `onStop` and `onError`, `speak(text, TextToSpeech.QUEUE_FLUSH, params, turnId)`, `stop()` clearing it, and `shutdown()`. `rememberSpeaker()` returns a `remember(context)`ed instance inside a `DisposableEffect(speaker) { onDispose { speaker.shutdown() } }`.

Create `app/shared/src/iosMain/kotlin/com/taldro/app/platform/Speaker.ios.kt` — the mirror of the recogniser stub: `available` false, `speaking` null, `speak` and `stop` no-ops, with a KDoc naming `AVSpeechSynthesizer` as what it would be and iOS being parked as why it is not.

- [ ] **Step 4: Wire it, and the stop line**

In `AskScreen.kt`'s stateful half:

```kotlin
    val speaker = rememberSpeaker()
    val speakingTurnId by speaker.speaking.collectAsStateWithLifecycle()
    LaunchedEffect(vm, speaker) {
        vm.events.collect { event ->
            when (event) {
                is AskEvent.Speak -> speaker.speak(event.turnId, event.text)
                AskEvent.StopSpeaking -> speaker.stop()
            }
        }
    }
    // Leaving the screen silences it. Not pausing, not letting the sentence finish: a phone that goes on
    // reading an answer after somebody has walked out of the screen is a phone talking to a room.
    DisposableEffect(speaker) { onDispose { speaker.stop() } }
```

and `VoiceState` gains `speakingTurnId = speakingTurnId`, `onStopSpeaking = speaker::stop`.

In `TurnView`, when `speaking` is true:

```kotlin
        if (speaking) {
            Text(
                VoiceCopy.SPEAK_TAP_TO_STOP,
                Modifier
                    .clickable(onClick = onStopSpeaking)
                    .heightIn(min = COMPACT_TARGET_DP.dp)
                    .testTag(Tags.ASK_SPEAK_STOP),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
```

and the turn's body carries `Modifier.clickable(onClick = onStopSpeaking)` **only** when `speaking` is true, so a silent answer is not a tap target. Add `Tags.ASK_SPEAK_STOP` and append it to `Tags.all`.

- [ ] **Step 5: Run everything — the one emulator run of this PR**

Run: `git push`, then

`w0-build feat/app-ask-voice 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest; echo "EXIT=$?"'` → `EXIT=0`, then

`w0-build feat/app-ask-voice 'app/e2e/run.sh --flows 01; echo "EXIT=$?"'` → `EXIT=0`, with `AskVoiceSurfacesTest`'s six cases and `AskSurfacesTest`'s ten green.

- [ ] **Step 6: The mutations**

1. **MUST-RUN (MA6).** Two halves, both in one batch: drop the `if (preferences.speakAnswers.value)` guard in `AskViewModel.send` → `an_answer_is_not_spoken_unless_the_switch_is_on` red; and drop `DisposableEffect(speaker) { onDispose { speaker.stop() } }` → `speaking_is_off_until_it_is_turned_on_and_stops_when_the_screen_goes_away` red on `assertEquals(1, speaker.stops)`. Revert both.
2. Emit `StopSpeaking` in `send`'s `Ok` branch instead of before the request → `a_new_question_silences_the_last_answer_before_it_is_sent` fails on `assertEquals(AskEvent.StopSpeaking, events.last())`. Revert.
3. Compose the trailing icon unconditionally → `a_phone_that_cannot_listen_on_device_shows_no_microphone` fails on `compose.onNodeWithTag(Tags.ASK_MIC).assertDoesNotExist()`. Revert.
4. Make the answer clickable without the `SPEAK_TAP_TO_STOP` line → `an_answer_being_spoken_says_how_to_stop_it_and_stops_on_a_tap` fails on `compose.onNodeWithTag(Tags.ASK_SPEAK_STOP).assertIsDisplayed()`. Revert.

- [ ] **Step 7: The gate, and PR 3**

Run: `git push`, then

`w0-build feat/app-ask-voice 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 && cd .. && mise run app:check && mise run app:client:check; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/platform/Speaker.kt \
        app/shared/src/androidMain/kotlin/com/taldro/app/platform/Speaker.android.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/platform/Speaker.ios.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeSpeaker.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/AskSpeakTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskVoiceSurfacesTest.kt
git commit -m "feat(app): Speak answers, on the media stream, silent when the phone is"
git push
gh pr create --title "feat(app): voice in and voice out for ask taldro, on the device" --body "..."
gh pr diff <n> --name-only      # only app/ paths
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body says: on-device recognition or no microphone, and exactly what decides that (API 33, `isOnDeviceRecognitionAvailable`, an installed language, no network error); the API sees text and never audio; Do Not Disturb is not read and why; the iOS actuals are stubs; the emulator ran once. Mutations run: **MA5, MA6**; the seven non-must-run ones of Tasks 8–9 listed.

---

## Task 10: Search by meaning, under Home's word matches

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/MeaningRow.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/HomeMeaningTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/MeaningSectionTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/HomeViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/LocateRow.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`
- Branch: `feat/app-search-by-meaning` — **opens and closes PR 4** (`git switch main && git pull && git switch -c feat/app-search-by-meaning`)

**Interfaces:**
- Produces `fun locateLineOfPath(path: List<PathEntry>): LocateLine` in `ui/components/LocateRow.kt`.
- Produces `HomeUiState.smartSearch: Boolean`, `.meaningRows: List<HomeRow>`, `.meaningFailed: Boolean`, and the derived `.showsMeaning: Boolean`.
- Produces `MeaningRow(item, locate, rowTag, markTag, enterTag, onOpen, onEnter, modifier)`.
- Produces `Tags.HOME_MEANING = "home.meaning"`, `Tags.HOME_MEANING_FAILED = "home.meaningFailed"`, `Tags.meaningMark(id)`.
- Consumes `ItemRepository.searchByMeaning`, `meaningHitsOf`, `AiCopy.MEANING_*`, `AiCopy.NOTHING_BY_MEANING`.

**This task runs the emulator ONCE**, at Step 6.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/HomeMeaningTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.ui.components.LocateLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "Also matching by meaning": the second section under Home's word matches.
 *
 * `GET …/search` is NOT an AI route -- no provider, no billing, no allowance -- but it exists only on a server
 * that computes embeddings, which is what `ai.smart_search` says and what every case here turns on.
 */
class HomeMeaningTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /** A `SearchHit`: an `ItemDto` flattened, plus the three fields the contract adds. */
    private fun hit(
        id: String,
        name: String,
        inv: String,
        matched: String,
        path: List<Pair<String, String>> = emptyList(),
    ) = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("inventory_id", JsonPrimitive(inv))
        put("name", JsonPrimitive(name))
        put("description", JsonPrimitive(""))
        put("child_count", JsonPrimitive(0))
        put("quantity", JsonPrimitive(1))
        put("properties", buildJsonObject { })
        putJsonArray("tags") { }
        put("created_at", JsonPrimitive("2026-09-18T10:00:00Z"))
        put("updated_at", JsonPrimitive("2026-09-18T10:00:00Z"))
        putJsonArray("path") {
            path.forEach { (pid, pname) ->
                add(buildJsonObject { put("id", JsonPrimitive(pid)); put("name", JsonPrimitive(pname)) })
            }
        }
        put("score", JsonPrimitive(0.9))
        put("matched", JsonPrimitive(matched))
    }

    private fun results(vararg hits: kotlinx.serialization.json.JsonObject) =
        buildJsonObject { putJsonArray("hits") { hits.forEach { add(it) } } }

    private suspend fun rig(
        smartSearch: Boolean,
        scheduler: TestCoroutineScheduler,
    ): Triple<TestGraph, String, HomeViewModel> {
        val g = TestGraph(scheduler = scheduler)
        val user = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(user, "Home")
        g.server.respond("GET", "/server", 200, serverBody(smartSearch = smartSearch))
        g.signedIn(user, seeded.inventory.id)
        g.graph.capabilities.refresh(force = true)
        return Triple(g, seeded.inventory.id, g.graph.homeViewModel())
    }

    /**
     * MUST-RUN MUTATION MA2. No `ai.smart_search`, no section AND no request. The request half matters as much
     * as the drawing half: a server without embeddings answers `501 not_implemented` here, and a client that
     * asked anyway would fire one per settled search term for ever.
     * Mutation: drop `if (!capability.smartSearch) return` from `searchByMeaning` -> the path assertion fails.
     */
    @Test
    fun draws_no_by_meaning_section_and_makes_no_search_request_on_a_server_without_it() =
        runTest {
            val (g, inv, vm) = rig(smartSearch = false, scheduler = testScheduler)
            advanceUntilIdle()
            vm.setQuery("drill")
            advanceUntilIdle()
            assertFalse(vm.state.value.smartSearch)
            assertFalse(vm.state.value.showsMeaning)
            assertEquals(emptyList(), vm.state.value.meaningRows)
            assertTrue(g.server.requests.none { it.path == "/inventories/$inv/search" })
            g.close()
        }

    /**
     * With it, a settled term fetches one page of hits and the section holds the ones the words did not find.
     * The locate line comes from the HIT's own path -- root first -- so a meaning row says where the thing is
     * without waiting for the tag index to page, and is never a skeleton.
     * Mutation: build the locate line from the index instead -> the `Chain` assertion fails under
     * `forceNoIndex`, which every test here runs with.
     */
    @Test
    fun a_settled_term_draws_the_hits_the_words_did_not_find_with_their_places() =
        runTest {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            g.server.respond(
                "GET",
                "/inventories/$inv/search",
                200,
                results(hit("i-9", "Cordless drill", inv, "meaning", listOf("p-1" to "Cellar", "p-2" to "Red box"))),
            )
            vm.setQuery("something to make holes in a wall")
            advanceUntilIdle()
            val rows = vm.state.value.meaningRows
            assertEquals(listOf("i-9"), rows.map { it.item.id })
            assertEquals(LocateLine.Chain("Cellar › Red box"), rows.single().locate)
            assertTrue(vm.state.value.showsMeaning)
            g.close()
        }

    /**
     * An item is never in both lists. The server labels an item found BOTH ways `word`, so a `word` hit here
     * is one the grid above has or will have; and anything already on screen is dropped by id. Without either
     * filter the same item would carry `Tags.browseRow(id)` twice and every Maestro tap on it would be
     * ambiguous rather than merely ugly.
     * Mutation: keep every hit -> the row count is 3.
     */
    @Test
    fun an_item_is_never_in_both_lists() =
        runTest {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            // The word listing finds one item; the search answers with that one, a `word` one, and a new one.
            val existing = g.server.addItem(inv, name = "drill bits")
            g.server.respond(
                "GET",
                "/inventories/$inv/search",
                200,
                results(
                    hit(existing.id, "drill bits", inv, "meaning"),
                    hit("i-8", "Hammer", inv, "word"),
                    hit("i-9", "Cordless drill", inv, "meaning"),
                ),
            )
            vm.setQuery("drill")
            advanceUntilIdle()
            assertEquals(listOf("i-9"), vm.state.value.meaningRows.map { it.item.id })
            g.close()
        }

    /**
     * A blank term is not a search. Clearing the box takes the section with it and asks nothing.
     * Mutation: drop the blank guard -> a request is recorded for the empty term.
     */
    @Test
    fun clearing_the_box_takes_the_section_with_it() =
        runTest {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            g.server.respond("GET", "/inventories/$inv/search", 200, results(hit("i-9", "Drill", inv, "meaning")))
            vm.setQuery("drill")
            advanceUntilIdle()
            assertTrue(vm.state.value.meaningRows.isNotEmpty())
            val before = g.server.requests.count { it.path == "/inventories/$inv/search" }
            vm.setQuery("")
            advanceUntilIdle()
            assertEquals(emptyList(), vm.state.value.meaningRows)
            assertFalse(vm.state.value.showsMeaning)
            assertEquals(before, g.server.requests.count { it.path == "/inventories/$inv/search" })
            g.close()
        }

    /**
     * A search that failed says ONE line where the section would be, and does not touch the word matches: the
     * list above is a different request that worked, and blanking it because a second one failed would be the
     * feature taking the screen down with it. `501 not_implemented` is the case that actually happens -- between
     * the API lane's contract PR and its implementation PR, `smart_search` is already true here.
     * Mutation: put the failure in `HomeUiState.error` -> the word rows are replaced by an error banner.
     */
    @Test
    fun a_failed_search_by_meaning_says_one_line_and_leaves_the_word_matches_alone() =
        runTest {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            g.server.addItem(inv, name = "drill bits")
            g.server.fail("GET", "/inventories/$inv/search", 501, "not_implemented", "not yet")
            vm.setQuery("drill")
            advanceUntilIdle()
            val st = vm.state.value
            assertTrue(st.meaningFailed)
            assertEquals(emptyList(), st.meaningRows)
            assertEquals(null, st.error)
            assertTrue(st.rows.isNotEmpty())
            g.close()
        }

    /**
     * A page from a term the person has moved on from never lands. Home already bumps a generation on every
     * query and scope change; the meaning search reads the same one, or a slow answer for "dri" would appear
     * under a list for "drill".
     * Mutation: drop the generation guard from the meaning branch -> the stale row is on screen.
     */
    @Test
    fun a_result_for_a_term_that_has_been_left_behind_never_lands() =
        runTest {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            val gate = g.server.gate("GET", "/inventories/$inv/search", exact = true)
            g.server.respond("GET", "/inventories/$inv/search", 200, results(hit("stale", "Stale", inv, "meaning")))
            vm.setQuery("dri")
            advanceUntilIdle()
            vm.setQuery("drill")
            g.server.respond("GET", "/inventories/$inv/search", 200, results(hit("fresh", "Fresh", inv, "meaning")))
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf("fresh"), vm.state.value.meaningRows.map { it.item.id })
            g.close()
        }
}
```

Adjust `g.server.addItem` and `g.server.gate` to the fake's real signatures.

Append to `TagsTest`:

```kotlin
        assertEquals("home.meaning", Tags.HOME_MEANING)
        assertEquals("home.meaningFailed", Tags.HOME_MEANING_FAILED)
        assertEquals("home.meaningMark.i-9", Tags.meaningMark("i-9"))
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push -u origin feat/app-search-by-meaning`, then

`w0-build feat/app-search-by-meaning 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.HomeMeaningTest" --tests "com.taldro.app.ui.TagsTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: smartSearch`, `Unresolved reference: meaningRows`, `Unresolved reference: HOME_MEANING`. `EXIT=1`.

- [ ] **Step 3: The state and the search**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/LocateRow.kt`, beside `locateLineOf`:

```kotlin
/**
 * The locate line of an item whose ancestry the SERVER sent -- a search hit's `path`, root first. It is never
 * [LocateLine.Building] and never [LocateLine.Unknown]: there is nothing to wait for and nothing to guess, so
 * the "by meaning" section is readable the moment it is drawn, while the tag index is still paging.
 */
fun locateLineOfPath(path: List<PathEntry>): LocateLine =
    if (path.isEmpty()) LocateLine.TopLevel else LocateLine.Chain(path.joinToString(PATH_SEPARATOR) { it.name })
```

On `HomeUiState`:

```kotlin
    /** `GET /server`'s `ai.smart_search`. False draws no section and makes no request (must-run MA2). */
    val smartSearch: Boolean = false,
    /** The hits the words did not find, already de-duplicated against [rows]. */
    val meaningRows: List<HomeRow> = emptyList(),
    /** `GET …/search` failed. One line where the section would be; the word matches are untouched. */
    val meaningFailed: Boolean = false,
```

and, beside `searching`:

```kotlin
    /**
     * Whether the second section exists at all. It is drawn under BOTH scopes: `GET …/search` takes no
     * `parent`, so its hits can come from anywhere in the inventory -- and every row of the section carries a
     * locate line saying exactly where, which is what makes that honest rather than confusing.
     */
    val showsMeaning: Boolean get() = smartSearch && searching && (meaningRows.isNotEmpty() || meaningFailed)
```

In `HomeViewModel`, collect the second flag beside `canAsk`:

```kotlin
        viewModelScope.launch {
            capabilities.ai.collect { capability ->
                _state.update { it.copy(canAsk = capability.ask, smartSearch = capability.smartSearch) }
            }
        }
```

and, at the end of `load`'s coroutine — after `render()`, inside the `builtFor == generation` guard — one call:

```kotlin
            if (builtFor == generation) {
                _state.update { it.copy(loading = false, loadingMore = false) }
                render()
                if (reset) searchByMeaning(builtFor)
            }
```

with:

```kotlin
    /**
     * The second half of a search: `GET …/search`, kept to the hits the word listing did not find.
     *
     * Fired only on a RESET -- a new term or a new scope -- and never on **Load more**: the route has no cursor
     * and answers the same ranked top twenty however many pages of word matches are on screen, so a second call
     * would cost a round trip to replace a list with itself.
     *
     * [builtFor] is Home's own generation. A slow answer for "dri" must not land under a list for "drill", and
     * this reads exactly the counter the word listing reads.
     */
    private suspend fun searchByMeaning(builtFor: Int) {
        val capability = capabilities.ai.value
        if (!capability.smartSearch) return
        val q = _state.value.query.trim()
        if (q.isEmpty()) {
            _state.update { it.copy(meaningRows = emptyList(), meaningFailed = false) }
            return
        }
        when (val result = items.searchByMeaning(q)) {
            is ApiResult.Ok -> {
                if (builtFor != generation) return
                val shown = loaded.map { it.id }.toSet()
                _state.update { state ->
                    state.copy(
                        meaningFailed = false,
                        meaningRows =
                            meaningHitsOf(result.value, shown).map { h ->
                                HomeRow(item = h.item, locate = locateLineOfPath(h.path))
                            },
                    )
                }
            }
            // NOT `HomeUiState.error`: that is the word listing's, and a banner over the rows would take the
            // screen down for a second request that failed. One line where the section would be.
            is ApiResult.Err ->
                if (builtFor == generation) {
                    _state.update { it.copy(meaningRows = emptyList(), meaningFailed = true) }
                }
        }
    }
```

A `setQuery("")` reaches this through `load(reset = true)`, which is what the debounce already calls, so clearing the box clears the section with no extra path.

- [ ] **Step 4: The section on screen**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/MeaningRow.kt`:

```kotlin
package com.taldro.app.ui.components

/**
 * One row of the "Also matching by meaning" section: a [LocateRow], and under it the WORD
 * `AiCopy.MEANING_MARK`.
 *
 * The mark is a word and never a tint. This app's rule is that state is never carried by colour alone, and
 * "this row is here because a model thought it was close in meaning" is exactly the kind of claim somebody has
 * to be able to read rather than infer from a shade of the background.
 */
@Composable
@Suppress("LongParameterList")
fun MeaningRow(
    item: ItemDto,
    locate: LocateLine,
    rowTag: String,
    markTag: String,
    enterTag: String,
    onOpen: () -> Unit,
    onEnter: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        LocateRow(
            item = item,
            locate = locate,
            rowTag = rowTag,
            enterTag = enterTag,
            onOpen = onOpen,
            onEnter = onEnter,
        )
        Text(
            AiCopy.MEANING_MARK,
            Modifier.padding(start = MARK_INSET_DP.dp).testTag(markTag),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Lines the mark up under the name rather than under the photograph: `LocateRow`'s 72 dp square plus its gap. */
private const val MARK_INSET_DP = 84
```

In `HomeList` (`ui/screens/HomeScreen.kt`), three changes:

```kotlin
    // An empty WORD list is not an empty screen when the meaning section has hits: the most valuable search
    // there is -- "something to make holes in a wall" -- has exactly that shape.
    if (state.rows.isEmpty() && state.meaningRows.isEmpty() && !state.meaningFailed) {
```

then, in the `ROWS` branch, between the item rows and `ListFooter`:

```kotlin
                if (state.showsMeaning) {
                    item(key = MEANING_HEADER_KEY) { MeaningHeader(state) }
                    items(state.meaningRows, key = { "meaning:" + it.item.id }) { row ->
                        MeaningRow(
                            item = row.item,
                            locate = row.locate,
                            rowTag = Tags.browseRow(row.item.id),
                            markTag = Tags.meaningMark(row.item.id),
                            enterTag = Tags.browseEnter(row.item.id),
                            onOpen = { onOpen(row.item.id) },
                            onEnter = if (row.item.childCount > 0) ({ onEnter(row.item.id) }) else null,
                            modifier = Modifier.padding(horizontal = GUTTER_DP.dp),
                        )
                    }
                }
```

and, in the `CARDS` branch, the same two blocks with `span = { GridItemSpan(2) }` on both — **the section is rows in either layout**, because an `ItemCard` has no locate line and where a meaning hit is, is the whole point of it. Say that in a comment.

`MeaningHeader` is the heading, or the one failure line in its place:

```kotlin
@Composable
private fun MeaningHeader(state: HomeUiState) {
    if (state.meaningFailed) {
        Text(
            AiCopy.MEANING_FAILED,
            Modifier.padding(GUTTER_DP.dp).testTag(Tags.HOME_MEANING_FAILED),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Text(
        AiCopy.MEANING_HEADING,
        Modifier.padding(horizontal = GUTTER_DP.dp, vertical = 8.dp).testTag(Tags.HOME_MEANING),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
```

In `HomeEmptyState`, the searching arm's body becomes the one that is true on this server:

```kotlin
        state.searching ->
            EmptyState(
                title = "Nothing matches “$query”",
                // The old sentence -- "Search looks at names and descriptions — not tags, and not property
                // values." -- is true only where this server does NOT search by meaning. Where it does, it is
                // a statement about the search that is no longer the search being run.
                body =
                    if (state.smartSearch) {
                        AiCopy.NOTHING_BY_MEANING
                    } else {
                        "Search looks at names and descriptions — not tags, and not property values."
                    },
                action = lookupOfferFor(query)?.let { label -> EmptyStateAction(label, Tags.HOME_EMPTY_LOOKUP, onLookup) },
                modifier = Modifier.testTag(Tags.HOME_EMPTY),
            )
```

Add `HOME_MEANING` and `HOME_MEANING_FAILED` to `Tags` and to `Tags.all`, and `fun meaningMark(id: String): String = "home.meaningMark.$id"` beside the other builders, **not** in `all`.

- [ ] **Step 5: The instrumented half**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/MeaningSectionTest.kt`, composing `HomeList` from fixed state:

```kotlin
/**
 * The section as a person meets it: a heading in words, a mark in words on every row, and an empty word list
 * that is not an empty screen.
 */
@RunWith(AndroidJUnit4::class)
class MeaningSectionTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: HomeUiState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                HomeList(state = state, onOpen = {}, onEnter = {}, onLoadMore = {}, onLookup = {})
            }
        }
    }

    /**
     * The mark is a WORD on every row, not a tint. State is never carried by colour alone (design tokens,
     * Global Constraints), and this one is a claim somebody has to be able to read.
     * Mutation: drop the mark and tint the row instead -> both assertions fail.
     */
    @Test
    fun every_row_of_the_section_is_marked_in_words() {
        show(searchingState(words = listOf(item("i-1", "Drill bits")), meaning = listOf(item("i-9", "Cordless drill"))))
        compose.onNodeWithTag(Tags.HOME_MEANING).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.MEANING_HEADING).assertIsDisplayed()
        compose.onNodeWithTag(Tags.meaningMark("i-9")).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.MEANING_MARK).assertIsDisplayed()
    }

    /**
     * An empty WORD list with a full meaning list is the most valuable search there is, and it must not be an
     * empty state over a section full of answers.
     * Mutation: restore `if (state.rows.isEmpty())` as the only guard -> `home.empty` is drawn.
     */
    @Test
    fun an_empty_word_list_with_meaning_hits_is_not_an_empty_screen() {
        show(searchingState(words = emptyList(), meaning = listOf(item("i-9", "Cordless drill"))))
        compose.onNodeWithTag(Tags.HOME_EMPTY).assertDoesNotExist()
        compose.onNodeWithTag(Tags.meaningMark("i-9")).assertIsDisplayed()
    }

    /**
     * Both empty, on a server that searches by meaning: the empty state says the truth about THIS search,
     * rather than the sentence about names and descriptions that is now false.
     * Mutation: keep the old body unconditionally -> this fails.
     */
    @Test
    fun both_empty_says_nothing_is_close_in_meaning_either() {
        show(searchingState(words = emptyList(), meaning = emptyList()))
        compose.onNodeWithText(AiCopy.NOTHING_BY_MEANING).assertIsDisplayed()
    }

    /** A failed search says one line where the section would be, and the word rows are still there. */
    @Test
    fun a_failed_search_by_meaning_is_one_line_over_the_word_matches() {
        show(
            searchingState(words = listOf(item("i-1", "Drill bits")), meaning = emptyList())
                .copy(meaningFailed = true),
        )
        compose.onNodeWithTag(Tags.HOME_MEANING_FAILED).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.MEANING_FAILED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.browseRow("i-1")).assertIsDisplayed()
    }
}
```

with `item(id, name)` building an `ItemDto` and `searchingState(words, meaning)` building `HomeUiState(query = "drill", smartSearch = true, rows = …, meaningRows = …)`, both private helpers in the file, each `HomeRow`'s locate a `LocateLine.Chain("Cellar")`.

- [ ] **Step 6: Run everything — the one emulator run of this PR**

Run: `git push`, then

`w0-build feat/app-search-by-meaning 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest; echo "EXIT=$?"'` → `EXIT=0`, then

`w0-build feat/app-search-by-meaning 'app/e2e/run.sh --flows 01; echo "EXIT=$?"'` → `EXIT=0`, with `MeaningSectionTest`'s four cases green.

- [ ] **Step 7: The mutations**

1. **MUST-RUN (MA2).** Drop `if (!capability.smartSearch) return` from `searchByMeaning` → `draws_no_by_meaning_section_and_makes_no_search_request_on_a_server_without_it` fails on `assertTrue(g.server.requests.none { it.path == "/inventories/$inv/search" })`. Revert.
2. Keep every hit in `meaningHitsOf` (drop both filters) → `an_item_is_never_in_both_lists` fails on `assertEquals(listOf("i-9"), vm.state.value.meaningRows.map { it.item.id })`. Revert.
3. Put the failure in `HomeUiState.error` → `a_failed_search_by_meaning_says_one_line_and_leaves_the_word_matches_alone` fails on `assertEquals(null, st.error)`. Revert.
4. Drop the `builtFor != generation` guard → `a_result_for_a_term_that_has_been_left_behind_never_lands` fails on `assertEquals(listOf("fresh"), …)`. Revert.
5. Restore `if (state.rows.isEmpty())` as `HomeList`'s only guard → `an_empty_word_list_with_meaning_hits_is_not_an_empty_screen` fails on `compose.onNodeWithTag(Tags.HOME_EMPTY).assertDoesNotExist()`. Revert.

- [ ] **Step 8: The gate, and PR 4**

Run: `git push`, then

`w0-build feat/app-search-by-meaning 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 && cd .. && mise run app:check && mise run app:client:check; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/HomeViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/LocateRow.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/MeaningRow.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/HomeMeaningTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/MeaningSectionTest.kt
git commit -m "feat(app): also matching by meaning, under Home's word matches"
git push
gh pr create --title "feat(app): search by meaning, as a second section under Home's list" --body "..."
gh pr diff <n> --name-only      # only app/ paths
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body says: Home only and why a Place does not get it (`GET …/search` takes no `parent`); rows in both layouts and why; the old empty-state sentence is now conditional; the emulator ran once. Mutations run: **MA2**; the four non-must-run ones listed.

---

## Task 11: Light and dark captures of every new surface

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskShotsTest.kt`, `docs/brand/screenshots/android-ask-light.png`, `android-ask-dark.png`, `android-threads-light.png`, `android-threads-dark.png`, `android-meaning-light.png`, `android-meaning-dark.png`
- Modify: `docs/brand/validation.md`
- Branch: `test/app-ask-taldro-e2e` — **opens PR 5** (`git switch main && git pull && git switch -c test/app-ask-taldro-e2e`)

**Interfaces:**
- Consumes `AskScreen(state, actions, voice)`, `ThreadsScreen(state, …)`, `HomeList(state, …)`. No new production code.

- [ ] **Step 1: The capture test**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskShotsTest.kt`, shaped exactly like `BrandMarkTest`: a `createComposeRule`, a `mutableStateOf(false)` for the theme, and a `save(name)` that writes `compose.onRoot().captureToImage().asAndroidBitmap()` into `File(context.filesDir, "brand-screenshots")`.

Three cases, six files:

```kotlin
    /**
     * The ask screen with a conversation in it: a question, an answer, the items it is about, the counter and
     * the two header controls. Fixed state, no view model, no server -- which is also why this file is the one
     * place that proves each of these screens HAS a stateless half.
     */
    @Test
    fun the_ask_screen_renders_in_both_themes() { … save("android-ask-light") … save("android-ask-dark") }

    @Test
    fun the_conversations_list_renders_in_both_themes() { … save("android-threads-light") … save("android-threads-dark") }

    /**
     * Home mid-search: word matches, then "Also matching by meaning" with the mark on every row. It is the one
     * capture where the MARK has to be legible, because it is the whole of how that section says what it is.
     */
    @Test
    fun the_meaning_section_renders_in_both_themes() { … save("android-meaning-light") … save("android-meaning-dark") }
```

The ask state is `AskUiState(canAsk = true, tasteRemaining = 11, threadId = "t-1", turns = <a question and an answer with two items>, typed = "")` with `VoiceState(micAvailable = true)`, so the microphone is in the capture. The threads state is three rows with three different `lastUsed` phrases. The Home state is the `searchingState` shape `MeaningSectionTest` uses, with two word rows and two meaning rows.

- [ ] **Step 2: Compile it**

Run: `git push -u origin test/app-ask-taldro-e2e`, then

`w0-build test/app-ask-taldro-e2e 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 3: Run the suite — the one emulator run before Task 12's**

Run: `w0-build test/app-ask-taldro-e2e 'app/e2e/run.sh --flows 01; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 4: Pull the six files back**

The emulator is still up. Print them as base64, six named files and nothing else — no tree ever comes back from the build host:

```bash
w0-build test/app-ask-taldro-e2e 'for n in ask-light ask-dark threads-light threads-dark meaning-light meaning-dark; do echo "==== android-$n"; "$ANDROID_HOME"/platform-tools/adb -s emulator-5554 exec-out run-as com.taldro.app.debug cat files/brand-screenshots/android-$n.png | base64 -w0; echo; done; echo "EXIT=$?"'
```

Locally, decode each block into exactly `docs/brand/screenshots/android-ask-light.png`, `android-ask-dark.png`, `android-threads-light.png`, `android-threads-dark.png`, `android-meaning-light.png`, `android-meaning-dark.png`. Open all six and check by eye: the "matched by meaning" mark is legible in both themes, the retention paragraph is not clipped, the counter is on screen, and the microphone glyph is visible in the question field.

- [ ] **Step 5: Record them**

In `docs/brand/validation.md`, extend the `screenshots/` paragraph so it describes what is now in the directory — six new files from `AskShotsTest`, captured from fixed state with no server and no provider, requiring no production account and calling no AI.

- [ ] **Step 6: Commit**

```bash
git add app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AskShotsTest.kt \
        docs/brand/screenshots/android-ask-light.png \
        docs/brand/screenshots/android-ask-dark.png \
        docs/brand/screenshots/android-threads-light.png \
        docs/brand/screenshots/android-threads-dark.png \
        docs/brand/screenshots/android-meaning-light.png \
        docs/brand/screenshots/android-meaning-dark.png \
        docs/brand/validation.md
git commit -m "test(app): light and dark captures of the ask, threads and meaning surfaces"
```

---

## Task 12: The Maestro flow `21-ask-taldro`, and the iOS skip list

**Files:**
- Create: `app/e2e/flows/21-ask-taldro.yaml`; `app/e2e/flows/subflows/sign-in-owner.yaml` **only if slice 1 has not created it**
- Modify: `app/e2e/run.sh`, `app/e2e/seed.sh`, `app/e2e/lib.ios.sh`, `app/e2e/test-lib.sh`
- Branch: `test/app-ask-taldro-e2e` (continues Task 11) — **closes PR 5**

**Prerequisite, checked first.** Flow 21 needs the staging OWNER, for the reason slice 1's Task 8 writes out at length: the owner's address is in `TALDRO_AI_UNLIMITED_EMAILS`, so it is exempt from the lifetime taste allowance and from the instance-wide daily cap, while the throwaway user `seed.sh` registers never verifies its address and a `taste` instance answers an unverified account `403 forbidden` with `details.reason = "email_unverified"` — a refusal this flow would then be asserting instead of an answer. Run:

```bash
git show origin/main:app/e2e/flows/subflows/sign-in-owner.yaml | head -5
grep -n "TALDRO_E2E_OWNER_EMAIL" app/e2e/seed.sh app/e2e/run.sh app/e2e/test-lib.sh
```

If they are there, flow 21 **reuses** them and this task only adds `21` to the same optional-selection list and the same usage text. If they are not, this task creates them in exactly the shape slice 1's plan fixes — including the coordinator ruling that `TALDRO_E2E_OWNER_EMAIL` and `TALDRO_E2E_OWNER_PASSWORD` are **optional**, that the default selection leaves the owner flows out when either is unset with one loud line in the run summary (`flow 21 SKIPPED: no owner credentials in .env.e2e`), that an explicit `--flows 21` without them fails with the `:?` message, and that the rule is tested by a case in the device-free `app/e2e/test-lib.sh` harness — and slice 1 then finds them there. Write which branch this lane took into the PR body.

**Also checked first: `ai.ask` on staging.** This flow calls a real provider through staging, and `ai.ask` is `false` until the API lane's PR 5 has merged and deployed. Run `curl -s https://staging.api.taldro.com/api/v1/server | jq .ai`. If `ask` is false, commit the flow, add it to the skip logic and **say in the PR body that it has not been run against a live ask yet**, then run it — the same command, unchanged — once the API lane's PR 5 is on staging. Do not weaken an assertion to make it pass against a 503.

- [ ] **Step 1: The flow**

Create `app/e2e/flows/21-ask-taldro.yaml`:

```yaml
appId: ${APP_ID}
---
# "Ask taldro" end to end, against staging, with the REAL provider. A run costs about one cent.
#
# It TYPES the question and does not talk. The AVD has no on-device recognition service, so
# `SpeechRecogniser.android.kt` reports unavailable and the microphone is not composed at all -- which is a
# branch `AskVoiceSurfacesTest` asserts on the same emulator, and is exactly why there is nothing here to tap.
# Voice is verified by hand on a device before a release.
#
# IT ASSERTS STRUCTURE AND NEVER WORDING. An answer is a model's sentence and is different on every run;
# asserting one would make this flow fail for a reason that is not a defect. What it asserts instead:
#   - an answer turn arrives at all -- `ask.log` holds a node that is not the pending line;
#   - the pending line is GONE, which is what "the request came back" looks like;
#   - `ask.notice` does NOT exist, which is what "it came back as an answer and not as a refusal" looks like;
#   - at least one cited item is a real control, and tapping it opens that item.
#
# It signs in as the STAGING OWNER, whose address is in TALDRO_AI_UNLIMITED_EMAILS and is therefore exempt
# from the taste allowance and from the instance-wide daily cap -- see subflows/sign-in-owner.yaml for why the
# throwaway user cannot be used. Without the owner credentials the default selection leaves this flow out, and
# says so in one loud line.
#
# Android only (IOS_SKIP_FLOWS in app/e2e/lib.ios.sh): iOS is parked, its `SpeechRecogniser`/`Speaker` actuals
# are stubs and no simulator is booted in this lane at all.
- runFlow: subflows/sign-in-owner.yaml

# The way in: the second control in the place bar, composed only when `GET /server` said `ai.ask`. If this tap
# fails, staging has no AI configured or the API lane's PR 5 is not deployed -- which is the other thing this
# flow is a gate for.
- tapOn:
    id: "home.ask"
- extendedWaitUntil:
    visible:
      id: "ask.root"
    timeout: 15000
- assertVisible:
    id: "ask.empty"

- tapOn:
    id: "ask.field"
# A question about the seeded inventory that any retrieval can answer, phrased as a person would. The ANSWER
# is not asserted; that it came back, and cites something openable, is.
- inputText: "where is the e2e box?"
- hideKeyboard
- runFlow:
    when:
      platform: iOS
    commands:
      - pressKey: Enter
- tapOn:
    id: "ask.send"

# 90 s. `TALDRO_AI_TIMEOUT` is 25 s per provider call, retrieval and the embedding of the question are the
# server's own work either side of it, and a hierarchy dump on this AVD under load has measured 12-20 s.
- extendedWaitUntil:
    notVisible:
      id: "ask.pending"
    timeout: 90000
# It came back as an ANSWER, not as a refusal: `ask.notice` is the one node every failure composes.
- assertNotVisible:
    id: "ask.notice"
- assertVisible:
    id: "ask.log"
- takeScreenshot: ask-answer

# The question box is empty again, which only a successful answer does (a failure keeps the words).
- assertVisible:
    id: "ask.field"

# At least one cited item, and it opens. The id is the server's, so the flow cannot name the node: it taps the
# first `ask.item.*` there is, which is what `index` on a wildcard selector is for.
- tapOn:
    id: "ask\\.item\\..*"
    index: 0
- extendedWaitUntil:
    visible:
      id: "item.root"
    timeout: 15000
- takeScreenshot: ask-cited-item
```

If Maestro's regex selector cannot address the chip on this version, fall back to `tapOn: { id: "ask.log", childOf: … }` or add a single unqualified tag `ask.firstItem` to the first chip only — decide from the version in `app/e2e/lib.sh`, and write the reason in a comment beside whichever is used.

- [ ] **Step 2: The harness**

`app/e2e/lib.ios.sh`: `IOS_SKIP_FLOWS="${IOS_SKIP_FLOWS:-05,09,18,19,21,22}"` — 21 and 22 join the list (22 only if slice 1 has already added it), and the block comment above it gains one sentence: 21 and 22 call a real provider and iOS is parked, so the surfaces they stand in for are verified by hand on a device before a TestFlight build.

`app/e2e/run.sh`: extend the owner-credential selection rule to cover `21` as well as `22`, and the `--flows` usage text with `21`.

`app/e2e/seed.sh`: nothing new to seed — the owner owns every `e2e-<RUN_ID>` inventory that `seed.sh` creates with `SEED_TOKEN`, so the box this flow asks about is already there. Extend the environment comment with `21`.

`app/e2e/test-lib.sh`: extend the existing device-free case that runs the selection with and without `TALDRO_E2E_OWNER_EMAIL` so it asserts `21` is left out too, and that the summary line names it.

- [ ] **Step 3: Run the harness tests, then the flow**

Run: `git push`, then

`w0-build test/app-ask-taldro-e2e 'app/e2e/test-lib.sh; echo "EXIT=$?"'` → `EXIT=0` (device-free).

Then, with the owner credentials in `.env.e2e` on the build host:

`w0-build test/app-ask-taldro-e2e 'app/e2e/run.sh --flows 21; echo "EXIT=$?"'` → `EXIT=0`.

Read the run summary: it must name flow 21 as run, not skipped. Record the cost note (about one cent) and paste the two screenshot names into the PR body.

- [ ] **Step 4: The mutation**

Unset `TALDRO_E2E_OWNER_EMAIL` and run the default selection:

`w0-build test/app-ask-taldro-e2e 'env -u TALDRO_E2E_OWNER_EMAIL app/e2e/test-lib.sh; echo "EXIT=$?"'`

Expected: the harness case that asserts the loud skip line goes green for the skip and red if the selection silently included 21. Then delete the skip branch for `21` and rerun: the case fails on the missing `flow 21 SKIPPED` line. Revert.

- [ ] **Step 5: PR 5**

```bash
git add app/e2e/flows/21-ask-taldro.yaml \
        app/e2e/run.sh app/e2e/seed.sh app/e2e/lib.ios.sh app/e2e/test-lib.sh
# plus app/e2e/flows/subflows/sign-in-owner.yaml, if this lane created it
git commit -m "test(app): flow 21 asks taldro against staging, as the owner"
git push
gh pr create --title "test(app): captures and the ask taldro e2e flow" --body "..."
gh pr diff <n> --name-only      # only app/ and docs/ paths
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr merge --squash
```

The body says: six captures and the command that produced them; flow 21 costs about a cent, runs as the staging owner, is skipped loudly without the owner credentials and is Android-only; whether `sign-in-owner.yaml` was reused or created here; whether `ai.ask` was true on staging at the time and, if not, when the flow was run afterwards. Mutations run: the skip-line one above; no must-run mutation belongs to this PR — it changes no rule about money, data or privacy.

---

## Task 13: The whole gate, and the PR checklist

**Files:** none. This task changes nothing; it proves the five PRs left `main` green and that the rules this plan is about are still enforced.

- [ ] **Step 1: The whole gate, on `main`**

```bash
git switch main && git pull
w0-build main 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 && cd .. && mise run app:check && mise run app:client:check; echo "EXIT=$?"'
```

Expected: `EXIT=0`. Never pipe this into `tail` — a pipe exits 0 even when the build died.

- [ ] **Step 2: The emulator, once, for the affected flows**

```bash
w0-build main 'app/e2e/run.sh --flows 01,03,21; echo "EXIT=$?"'
```

01 and 03 are the sign-in and create-inventory flows this slice's screens sit on top of; 21 is this slice's own. `run.sh` runs the whole instrumented suite first, so `AskSurfacesTest`, `AskVoiceSurfacesTest`, `MeaningSectionTest` and `AskShotsTest` all run in this one boot. Expected: `EXIT=0`.

- [ ] **Step 3: The must-run mutations, batched into one build-host call**

Write one script that applies each mutation, runs only the test it must break, asserts a non-zero exit, and reverts — then run the whole thing in ONE `w0-build` call. The six:

| # | Rule | Mutation | Test it must break |
|---|---|---|---|
| MA1 | Nothing about asking exists without `ai.ask` | drop `canAsk &&` from `AskUiState.canSend` | `shows_nothing_about_asking_and_asks_nothing_on_a_server_without_it` |
| MA2 | Nothing about meaning exists without `ai.smart_search` | drop `if (!capability.smartSearch) return` from `HomeViewModel.searchByMeaning` | `draws_no_by_meaning_section_and_makes_no_search_request_on_a_server_without_it` |
| MA3 | Only the items the server cited are chipped | scan `turn.body` for uuids in `Conversation` and chip them | `chips_only_the_items_the_api_cited_and_renders_a_bare_id_as_text` |
| MA4 | The question survives a failure | add `typed = ""` to `send`'s `ApiResult.Err` branch | `keeps_the_question_in_the_box_when_the_answer_fails` |
| MA5 | Audio never leaves through the API | add a third key to the ask body in `AiRepository.ask` | `a_spoken_question_reaches_the_api_as_text_and_nothing_else` |
| MA6 | Speaking is off by default and silent after leaving | default `SpeakPreference.InMemory.stored` to `true`; drop `onDispose { speaker.stop() }` | `speaking_is_off_until_somebody_turns_it_on`; `speaking_is_off_until_it_is_turned_on_and_stops_when_the_screen_goes_away` |

MA1, MA2, MA4, MA5 and MA6's first half are unit tests and run with `:shared:testDebugUnitTest --tests …`; MA3 and MA6's second half are instrumented and run inside the single `app/e2e/run.sh` boot of Step 2, so the script applies both of those, runs `run.sh --flows 01` once, and reverts. Every other mutation this plan names is listed in the PR bodies as "not run".

- [ ] **Step 4: The greps that say the rules are still true**

```bash
# Every user-visible AI string comes from AiCopy or VoiceCopy. Expect no hit outside those two files and their tests.
git grep -n "Ask taldro\|Also matching by meaning\|matched by meaning\|free AI action\|Earlier conversations\|Speak answers" -- app/shared/src/commonMain | grep -v "ai/AiCopy.kt\|ai/VoiceCopy.kt"

# Nothing of a conversation reaches the device. Expect exactly the preference keys, and no question, answer or thread.
git grep -n "SharedPreferences\|NSUserDefaults" -- app/shared/src | sort
git grep -n "\"ai_speak_answers\"\|SpeakPreference.KEY" -- app/shared/src

# The API sees text. Expect no audio type anywhere near the ask path.
git grep -n "ByteArray\|AudioRecord\|\.wav\|\.pcm" -- app/shared/src/commonMain/kotlin/com/taldro/app/ai app/shared/src/commonMain/kotlin/com/taldro/app/vm/AskViewModel.kt

# The generated client was never hand-edited.
git diff origin/main --stat -- app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
```

The last one must print nothing at all.

- [ ] **Step 5: The words match the web's, line for line**

```bash
git show origin/main:ui/web/src/ai/copy.ts > /tmp/web-copy.ts
grep -n "Ask taldro\|Your question\|Where is the cordless drill\|Asking…\|Looking through this inventory\|No answer this time\|Items this answer is about\|New conversation\|Earlier conversations\|No conversations yet\|Delete this conversation\|Delete all conversations\|Only you can see these conversations\|Also matching by meaning\|matched by meaning\|Could not look by meaning\|Nothing matches those words\|free AI action" /tmp/web-copy.ts
grep -n "Ask taldro\|Your question\|Where is the cordless drill\|Asking…\|Looking through this inventory\|No answer this time\|Items this answer is about\|New conversation\|Earlier conversations\|No conversations yet\|Delete this conversation\|Delete all conversations\|Only you can see these conversations\|Also matching by meaning\|matched by meaning\|Could not look by meaning\|Nothing matches those words\|free AI action" app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt
```

Compare the two by eye. Any difference is a defect in one of them; `AiCopyMappingTest` already pins the Android side, so the fix is whichever file drifted from the web plan's table. If the web lane has not merged its copy file yet, say so in the checklist and re-run this when it has.

- [ ] **Step 6: The PR checklist**

Confirm, and record in the last PR's body:

- [ ] Five PRs merged, each green: PR 1 the wire and the words, PR 2 the ask screens, PR 3 voice in and out, PR 4 search by meaning, PR 5 the captures and flow 21.
- [ ] `gh pr diff --name-only` on each showed only `app/` and `docs/` paths; nothing under `api/` or `ui/` was touched by this lane.
- [ ] No generated file was edited by hand, and `mise run app:client:check` is green.
- [ ] The six must-run mutations were each run once, seen red, and reverted; every other mutation is listed as "not run" in the PR it belongs to.
- [ ] The emulator ran once per PR, and once more on `main` in Step 2 — never per task.
- [ ] `ai.ask` and `ai.smart_search` are read separately, and each has a test that fails when its guard is removed.
- [ ] The microphone is composed only where the recognition happens on the device; the branch where it is not is tested on the AVD, which is such a device.
- [ ] `Speak answers` is off by default, stops on leaving the screen, on a new question and on a tap of the answer, and is silent on a phone that is not in normal ringer mode.
- [ ] The only new stored key is `ai_speak_answers`; no question, answer or thread id is written to the device.
- [ ] Six captures are in `docs/brand/screenshots/` and named in `docs/brand/validation.md`.
- [ ] Flow 21 ran against staging with `ai.ask` true, cost about a cent, and is skipped loudly without the owner credentials. If it could not be run because the API lane's PR 5 was not deployed, say so and name the date it was run afterwards.
- [ ] The wording matches `ui/web/src/ai/copy.ts` character for character, or the difference is named and a fix is open on one of the two lanes.

---

### Critical Files for Implementation

- `docs/superpowers/plans/2026-09-18-ai-slice2-web.md` — *Decided questions* 1 is the wording reference for every string in this plan.
- `docs/superpowers/plans/2026-09-18-ai-slice2-api.md` — Tasks 3 and 4 are the contract; its *Global Constraints* fix the error vocabulary.
- `docs/superpowers/plans/2026-09-18-ai-slice1-android.md` — `AiCapability`, `AiCopy`, `AiRepository`, `AiPreference` and the Settings AI block; the "whichever lane lands first owns the file" rule applies to all four.
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt` — the seam this plan adds `ai` to; its KDoc already says so.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt` — `PlaceBar` (the way in), `HomeList` (the meaning section), `HomeEmptyState` (the sentence that becomes conditional).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt` and `ui/nav/Navigator.kt` — where the two destinations hang.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/HoldToConfirm.kt` — "There are no confirmation dialogs anywhere in this app", which is what the web's confirm dialog maps onto.
- `app/shared/src/commonMain/kotlin/com/taldro/app/scan/CameraPreview.kt` and its Android actual — the `expect`/`actual` + permission-launcher pattern both voice seams copy.
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/BrandMarkTest.kt` — the capture template.
- `app/e2e/run.sh`, `app/e2e/lib.ios.sh`, `app/e2e/flows/subflows/sign-in.yaml` — the harness flow 21 joins.
