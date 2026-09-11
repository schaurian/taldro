# Whole-plan consistency pass — 2026-09-11-taldro-app

Scope: cross-task defects only. Names, signatures, packages, routes, testTags, env variables and file paths that
one task produces and another consumes differently; a task using something no earlier task creates; two tasks
creating the same file; gates referencing later tasks; global constraints violated; and task files whose names or
order do not match the README index. Per-task defects were left to the `critique-NN.md` files.

Source of truth, in this order: the README's Global Constraints, Shared interfaces and Test harness interface;
then the task that *creates* a file (it owns that file's shape); then the API plan's handlers for anything the
generator emits. Where the README was the odd one out, the README was corrected.

**34 fixes.** Each one below names the two or more task files that disagreed.

---

## 1. Task file names and order (8 files renamed)

The README index names `02-generated-client.md`, `06-index-cache-repos.md`, `07-scan-pipeline.md`,
`08-resolve-sheet.md`, `11-item.md`, `12-camera-photo.md`, `13-settings-members.md`, `14-e2e-audit.md`; the files
on disk carried doubled prefixes (`02-02-…`). Tasks 6, 7, 11 and 13 each recorded this as an open defect and each
proposed the opposite convention, so cross-references resolved for some readers and not others (three references
to `01-gradle-skeleton.md` were already dead).

- **Fix 1.** Renamed all eight files to the README's index names. Task count (14) and order now match the index
  exactly — verified by diffing the index column against `ls [0-9]*.md`.
- **Fix 2.** Normalised every cross-reference in the README and in all fourteen task files to the single-prefix
  names. Spec filenames (`2026-09-10-taldro-api-design.md`, …) were left alone.

## 2. `SessionParts` seams — two spellings for six types (tasks 3, 4, 5, 6, 7)

`03-session-signin.md` creates `auth/SessionParts.kt` and declares six **top-level** one-method seams:
`PipelinePart`, `ClearablePart`, `IndexPart`, `ListCachePart`, `ImageCachePart`, `ScannerPart`.
`04-inventories.md` and `05-scanner-seams.md` wrote them nested — `SessionPart.Lists`, `SessionPart.Scanner`,
`SessionPart.Pipeline`, `SessionPart.Clearable` — which names a type no task declares, and both files carried
`import com.taldro.app.auth.SessionPart`. Tasks 6 and 7 diagnosed it correctly and said "03 wins"; task 3's own
note claimed the nested files already agreed with it, which was the reason the split survived.

- **Fix 3.** `04-inventories.md`: all 8 occurrences rewritten to `ListCachePart`, including the import, the
  `RecLists` recorder in `SessionTest`, the `ListCache` supertype and the widening declaration (which is now a
  top-level `interface ListCachePart`, not a nested `interface Lists`).
- **Fix 4.** `05-scanner-seams.md`: all 12 occurrences rewritten to `ScannerPart` / `PipelinePart` /
  `ClearablePart`, including the import, the `interface TagScanner : ScannerPart` supertype and step 1's
  `grep 'interface Scanner'` guard, which would have passed against either spelling.
- **Fix 5.** README `auth` block: `SessionParts` is now typed with the six seams (it typed the fields with
  `ScanPipeline`, `Tape`, `ItemCache`, `ListCache`, `TagIndex`, `ImageLoader`, `TagScanner` — none of which
  exists when task 3 writes the file), with the seam declarations written out and a note that only
  `ListCachePart` is ever widened.
- **Fix 6.** Repaired the prose in tasks 4, 6 and 7 that described the historical nested spelling, so the
  "Plan defects found" entries still read correctly after the rename.

## 3. Generated model and api names (tasks 2, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13)

The plan had **three** competing sets of names. The README and task 2 wrote `Item`, `ItemWrite`, `ItemListPage`,
`LookupResult`, `Member`, `Invite`, `User`, `Token`, `LoginResponse`, `ErrorEnvelope`, `MeApi`; tasks 6, 10 and 11
wrote `ItemDto`, `ItemDetail`, `ItemsPage`, `CreateItem`, `UpdateItem`; tasks 3, 4 and 13 already consumed
`GeneratedApis.account`. The API plan's handlers settle it, and I read them rather than guessing:

| Pinned | Where read |
|---|---|
| `ItemDto`, `ItemDetail`, `ItemsPage`, `CreateItem`, `UpdateItem`, `PathEntry`, `ImageInfo`, `ImageWrite` | `06-items.md`, `07-items-update.md` |
| `TrashEntry` | `08-trash.md` |
| `LookupMatch`, `LookupResponse` | `09-lookup.md` |
| `UserDto`, `TokenDto`, `AuthResponse`, `RegisterResponse` | `03-auth.md` |
| `InventorySummary`, `InventoryWrite` | `04-inventories.md` |
| `MemberDto`, `InviteDto`, `InvitePreview` | `05-members-invites.md` |
| `ErrorBody` | `12-middleware.md` |
| `AccountApi` (no `MeApi`) | `03-auth.md` — every `/me` route is `tag = "account"` |

- **Fix 7.** README Global Constraints "Generated client": the type list and a pinned name table, plus the
  package rule (models in `…generated.models`, apis in `…generated.apis`, `HttpResponse`/`ApiClient` in
  `…generated.infrastructure`). The constraint now covers model *names*, not only field names.
- **Fix 8.** README Shared interfaces preamble: the same pinned list, with an explicit "where a block below still
  writes `Item`, read the pinned name".
- **Fix 9.** README `GeneratedApis`: `val me: MeApi` → `val account: AccountApi`, and the constructor parameter
  renamed `origin: () -> String` with the reason (the document's path keys already carry `/api/v1`, so a
  prefixed base requests `…/api/v1/api/v1/…`). Tasks 3, 4 and 13 already called `account.me()`.
- **Fix 10.** README `patchBody(json, write: ItemWrite, …)` → `write: UpdateItem`, with `CreateItem` named as the
  POST body. There is no `ItemWrite` schema.
- **Fix 11.** `02-generated-client.md` step 3's expected-model list — the list every later task is told to follow —
  rewritten from the API plan's names. It had claimed `Item.kt`, `ItemListPage.kt`, `LookupResult.kt`,
  `Member.kt`, `Invite.kt`, `User.kt`, `Token.kt`, `LoginResponse.kt`, `ErrorEnvelope.kt`.
- **Fix 12.** Package spelling pinned to `com.taldro.app.api.generated.models.X`: 25 import and reference lines in
  `04-inventories.md`, `06-index-cache-repos.md`, `10-browse.md` and `12-camera-photo.md` used the root package
  while tasks 2, 3, 8, 9, 11 and 13 used `.models`. Task 2's own client code imports `…generated.apis.AccountApi`
  and `…generated.models.UpdateItem`, so `.models` wins. The now-tautological substitution-table rows in tasks 10
  and 11 were replaced with the pinned statement.
- **Fix 13.** `ItemWrite` → `UpdateItem` (PATCH) / `CreateItem` (POST) at every code site: `07-scan-pipeline.md`
  (inline rename `PATCH`), `08-resolve-sheet.md` (`CreateController`), `09-stow.md` (quick-create and rename),
  `11-item.md` (name and description saves), plus the imports and the four Consumes lists.
- **Fix 14.** `13-settings-members.md`: `me: MeApi` → `account: AccountApi` in its Consumes list and its step-1
  grep, which hedged "`MeApi` if task 2 recorded otherwise".
- **Fix 15.** Added a "Generated model names are pinned, not guessed" note to tasks 7, 8, 9 and 12, pointing at
  the README table and stating the `ItemDto` / `ItemDetail` split explicitly. (Tasks 10 and 11 already had one.)

## 4. Task 9 re-declaring three of task 7's types

`09-stow.md` listed `tape/TapeRow.kt` (`SessionId.PENDING`), `scan/ScanEffect.kt` (`Rename` losing its `itemId`)
and `di/AppGraph.kt` (the pipeline's `ItemRepository`) under **Modify**, and step 4 declared
`val PENDING = SessionId(-1)`. Task 7 already ships all three: `SessionId(0)` in `tape/TapeRow.kt` (with
`beginSession()` counting from 1, so 0 is never a real session), `ScanEffect.Rename(row, name)`, and
`items: ItemRepository` as one of five trailing `ScanPipeline` parameters.

- **Fix 16.** Two declarations of one constant with two different values (`SessionId(0)` vs `SessionId(-1)`):
  task 9's step 4 now confirms task 7's constant with a grep instead of redeclaring it, and the step title lost
  `SessionId.PENDING`.
- **Fix 17.** Task 9's Files list: the three stale `Modify` entries removed and replaced with an explicit
  "not modified, though an earlier draft claimed them" line; Produces and Plan-defect 3 corrected to say the
  pipeline only *performs* the `Rename` effect.

## 5. `ScanPipeline`, `ScanEffect`, `ScanInput`, `ScanState` (tasks 7, 8, 9, 11 vs the README)

The README's reducer types could not express the transitions of 5.9, and three tasks amended them independently.

- **Fix 18.** README `scan` block now records task 7's shapes: `ScanEffect.Rename(row, name)` (no `itemId` — the
  reducer never sees one); `ScanState.Resolving(seq, tag, skeleton)`; `ScanInput.Confirmed(…, context)`;
  `ScanInput.ItemRefreshed(item: ItemDto, inventory: InventorySummary?)`; and `ScanPipeline`'s five trailing
  parameters (`index`, `items`, `undo`, `scanner`, `active`) with the effect each one serves, so no later task
  adds one twice.
- **Fix 19.** README `ScanInput` gains `SessionStarted(session)` (task 9) and `StowIntoItem(box: BoxRef)`
  (task 11) — both were produced by a task and named by no shared interface.
- **Fix 20.** README: `ScanPipeline.navigation` now lists `Arm` alongside the navigation effects (task 9 emits it
  there because the pipeline holds no scanner), and `PickedInBrowse` records that the pipeline owns the guard,
  the haptic and the `Idle` state — task 10 would otherwise have played a second `NEUTRAL` pulse.
- **Fix 21.** README `job` block: `class ControllerFactory` → `open class`, with the ownership rule task 8
  asked for ("the task that ships a file owns its shape; a later task amends named arms inside it").

## 6. `ui.components` — five composables three tasks each invented (tasks 7, 8, 9, 10, 11, 12, 13)

The README's Shared interfaces carried view-model members but not one composable signature, so `HoldToConfirm`
was spelled two incompatible ways (`(label, onConfirm, modifier, enabled)` in tasks 9 and 12;
`(onConfirmed, modifier, enabled, content)` in tasks 10 and 11), and `ThumbBar`, `ErrorBanner`,
`ProgressHairline`, `TapeRowView`, `ItemRow`, `Breadcrumb`, `ResolveSheet` and `ResolveSheetHost` had no fixed
shape at all.

- **Fix 22.** Added a `ui and ui.components` block to Shared interfaces with all of them, including **both**
  `HoldToConfirm` forms (task 8 ships both; the slot form is primary), `ResolveSheetHost` in `com.taldro.app.ui`
  as the only composable that touches `ScanViewModel`, and `ResolveSheet` as the body.
- **Fix 23.** The same block fixes the `ImageLoader` convention and the `ScanContext.dirty` reporting rule — task 9
  reports through a callback and task 11 writes `AppGraph.scanContext` directly, which the plan never decided.

## 7. `AppGraph.images` is nullable and two screens took it non-null (tasks 6, 8, 11)

Task 6 makes `AppGraph.images: ImageLoader?` (`commonTest` cannot build one) and installs the real loader as
Coil's singleton. `08-resolve-sheet.md` and `11-item.md` declared `images: ImageLoader` and passed `graph.images`
into it, which does not type-check; tasks 7 and 10 draw through the singleton with no parameter.

- **Fix 24.** Both files: 11 parameter declarations changed to `ImageLoader?`, and the three `AsyncImage`
  call sites now read `imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current)`, with the
  two `coil3` imports added.
- **Fix 25.** README `di` block: `val images: ImageLoader` → `ImageLoader?`, and `imageLoaderFactory` retyped to
  `((TaldroClient, StateFlow<String>) -> ImageLoader)?` — the shape task 6 actually builds.

## 8. `ktor-client-mock` is used by task 7 and added by task 14

`07-scan-pipeline.md` creates `androidTest/.../SmokeApi.kt` importing `io.ktor.client.engine.mock.MockEngine`,
but its Files list does not touch `app/androidApp/build.gradle.kts` and no earlier task puts that artifact on the
instrumented configuration. Task 14 adds it — four tasks later. Task 7's own gate
(`:androidApp:connectedDebugAndroidTest`) cannot compile as written.

- **Fix 26.** Task 7 now adds `androidTestImplementation(libs.ktor.client.mock)` (the alias is already in task 1's
  catalog, so no version moves) in its Files list and at the `SmokeApi` step, with a note that task 14 step 4(a)
  becomes a no-op for that line.

## 9. README index, dependencies and file structure

- **Fix 27.** Dependency line: "5 needs 1" → "5 needs 3" (task 5 consumes `AppClock`, `ScannedTag`, `ScanSource`,
  `ScannerPart`, `SessionParts`, `TestGraph` and the graph switch from task 3, and `httpEngine()` from task 2);
  "13 needs 7" → "13 needs 8" (`HoldToConfirm` is task 8's, and leave / remove member / revoke token are all
  hold-to-confirm); "13 beside 8–12" → "beside 9–12"; task 2 also needs `api/openapi.json` on `main`.
- **Fix 28.** `AppGraph.stateDispatcher` was annotated `(6)` in the `di` block and listed in the task-index row 6
  Delivers, while task 4's `ListCache(dispatcher, …)` needs it and task 4 declares it. Moved to task 4 in both
  places; task 6 consumes it.
- **Fix 29.** File-structure rows corrected against the task files that own them: `scan/ScannedTag.kt` and
  `ScanSource.kt` → `(3)` (task 3 creates them, task 5 only adds the companion); `platform/DeviceModel.kt` (3)
  added and `deviceModel()` removed from `SystemSettings.kt`, which gains `appVersion()` / `shareText()` (13);
  `platform/ScannerPreferences.kt` (13); `ui/ArmScannerWhileResumed.kt` (5); `scan/CameraPreview.kt` (12);
  `iosMain/` is no longer "empty in v1" (an `expect` with no `actual` does not compile, so tasks 2, 3, 5, 12 and
  13 each add theirs); `androidApp/src/release/` and the `Extras.kt` / `LaunchExtras.kt` split, with the reason a
  same-package `main` + `debug` pair is a redeclaration; `.env.e2e.example` is created by task 1, not inherited;
  `.mise.toml` gains `[env] ANDROID_HOME` and `app:lint`; the CI `app` job line gains the iOS compile, the
  release-variant unit tests and the root-relative freshness step; `e2e/run.sh` gains task 12's `set_scene_image`
  and the warning that task 14 replaces the file whole.
- **Fix 30.** Test-file rows: `NavigatorTest.kt` moved from `commonTest` to `androidUnitTest` (the README's
  `TestNavHostController` cannot be constructed in `commonMain` and no KMP `navigation-testing` artifact exists) —
  in both the file structure and the task-index gate for row 11; `vm/ScanViewModelTest.kt` (9),
  `scan/InjectedTagScannerTest.kt` (5), `scan/ScannedTagTest.kt` (5) and
  `androidUnitTest/platform/AndroidHapticsTest.kt` (5) added.
- **Fix 31.** testTag catalogue: added `scan.notice` and `scan.noticeDismiss` (produced by tasks 4 and 7,
  audited by task 14, listed by neither) and `item.goneBack` (task 11); recorded that `resolve.primary` is the
  *slot wrapping* the variant's primary button, not a second tag on one node; listed the client-side
  `*.errorCode` values (`network`, `timeout`, `overflow`, `capture_failed`); attributed `tape.row.rename.<n>` to
  task 9, which composes it, rather than to task 7, which does not.

## 10. Test harness, conventions and stale claims

- **Fix 32.** Test harness interface: `FakeTaldroServer.gate` now returns `Gate(arrived, release)` and takes
  `exact` (tasks 6 and 10 both ship that shape; the README promised a bare `CompletableDeferred<Unit>`);
  `TestGraph` gains `launchBaseUrl` and `close()` and its `scope` is `CoroutineScope(SupervisorJob() + dispatcher)`
  (task 3's shape, which tasks 4–14 all build); `FakeTaldroServer(clock)` annotated "(task 3)" since task 2 ships
  it without one; `seedInventory` recorded as collapsing spec 9.5's three trashed items into one (tasks 9 and 10
  both work around it); task 6 recorded as *replacing* `FakeTaldroServer.kt`, not extending it; task 14 recorded
  as the task that publishes the fakes to `androidTest`.

  Also in this fix: the "Conventions for every task" section gained the Android-SDK rule once, for every
  Gradle-running task (`[env] ANDROID_HOME` from task 1 plus a per-worktree `app/local.properties`, and SDK
  binaries addressed through the root) — tasks 2, 3, 9, 11, 12, 13 and 14 each rediscovered it separately;
  task 14's stale claim that `.mise.toml` has no `[env]` entry was corrected (task 1 step 11 adds it); and the
  user-b teardown, which task 3's gate and task 14's row both claimed, was split — task 3 *writes* it in
  `seed.sh`, task 14 *asserts* it.

  `MainNavHost` arity was settled in the same pass: tasks 3 and 4 ship `MainNavHost(graph)` and tasks 8, 10 and 11
  call `MainNavHost(graph, nav, navigator)`. Tasks 3 and 4 now mark the one-parameter form provisional and name
  task 7 as the hoist, and the README's `ui.nav` block records both signatures.

## 11. Two Global Constraints that contradicted a task

- **Fix 33.** Navigation said "the sheet is a `ModalBottomSheet` hosted in `TaldroApp`" while testTags said
  `testTagsAsResourceId` is set **once**, on one root semantics `Box`, with no `expect` seam. A `ModalBottomSheet`
  renders in its own window — a second Compose root that node cannot reach — so no `resolve.*` node would emit a
  `resource-id` and Maestro, which selects by `id:` only, could not address one: every assertion in flow 06 and
  every `resolve.*` row of the catalogue would fail. Task 8 resolved it by composing the sheet in the tree; the
  Navigation constraint now says so, and binds tasks 9–13 for every dialog-like surface.
- **Fix 34.** `previewInvite` exists on `AccountRepository` (task 3, because SignIn needs it before
  `InventoryRepository` exists) and on `InventoryRepository` (task 4). The duplication is deliberate but was
  recorded in neither shared interface, so task 13 had no rule against adding a third. The README now names the
  caller of each and forbids a third copy.

---

## Checked and found consistent

- **Gradle scripts and the 120-column rule.** No line inside any `.kts` code block in any task file exceeds 120
  characters (task 5 asserts it explicitly). The long lines a naive scan flags are prose and shell commands.
- **The Android SDK.** Task 1 writes `app/local.properties` in step 1 *and* `ANDROID_HOME` into `.mise.toml`'s
  `[env]` in step 11; `lib.sh:ensure_sdk` resolves and exports it for the runner; every `adb` / `aapt2` /
  `apksigner` / `emulator` call in every task file goes through that root, none bare. Task 9's second
  `app/local.properties` step is not a duplicate-file defect — the file is gitignored and per worktree.
- **No gate references a later task.** Every task-index gate names only tests and flows delivered by that task or
  an earlier one; task 7's `SmokeTest` v2, task 8's v3 and task 14's audit are additive to the same file.
- **Flow ownership.** Every `app/e2e/flows/*.yaml` is created by exactly one task, and the runner variables in the
  README's table are exported by `seed.sh` (task 3) before the task that consumes them.
- **`AppGraph` construction order** is identical in tasks 1–13 and never reordered; only insertions.

---

## Model-name pass

A follow-up pass rewrote every generated-model name in the README and the fourteen task files to the set pinned
above, because Fixes 7–15 pinned the names without rewriting the sites that used them. **228 occurrences across
13 files** (`01` and `05` needed none): README 57, `13` 57, `11` 36, `09` 17, `02` and `08` 15 each, `12` 10,
`07` 9, `06` 4, `10` 3, `03` and `04` 2 each, `14` 1. `ItemListPage` → `ItemsPage`, `LookupResult` →
`LookupResponse`, `LoginResponse` → `AuthResponse`, `ErrorEnvelope` → `ErrorBody`, and `Member` / `Invite` /
`User` / `Token` → `MemberDto` / `InviteDto` / `UserDto` / `TokenDto` — which also removed `13-settings-members.md`'s
four aliased imports (`import …MemberDto as Member`, and so on), a device that kept the short names alive in
twenty signatures and contradicted task 3's `Session.user: StateFlow<UserDto?>`; only `Role as WireRole` is still
aliased, and for a real collision. The `Item` sites were resolved one by one: **3 to `ItemDetail`** (the three
declarations of `ItemRepository.get` — README, `02`'s `Requests.kt` KDoc, `11`'s Consumes) and **109 to
`ItemDto`** (`ItemCache`, `TagIndex`, `IndexJournal`, `Resolution.Here` / `TrashedHere`, `ScanInput.ItemRefreshed`,
every write response, the fake server's `addItem` / `item` / `items`, `ItemDto.thumbRef()` / `imageRef()`, and the
five one-shot controllers). `Item` survives only as the screen, the route and `ScanHost.Item`; "Item names",
"Item is not in the trash" and "Token is gone" survive as prose and message strings.

Five sites were **defaulted to `ItemDto`** rather than decided, each recorded as a "Plan defects found" entry
in its own file, because the split is more than a rename and a naming pass cannot settle it: `ScanInput.ItemRefreshed`
(`07`, defect 12 — `FetchPath` answers `ItemDetail` but `refreshed()` folds the value into `Resolution.Here.item`,
which task 6 declares `ItemDto`, leaving `input.item.path` and `pathOf`'s `resolution.item.path` reading a field
`ItemDto` lacks); `doneOutcome` (`08`, defect 10) and `StowController` (`09`, defect 9), whose `not_trashed`
fallbacks pass an `ItemRepository.get` result into an `ItemDto` parameter and need `detail.toItem(json)` in a
controller that holds no `Json`; and `ItemUiState.item` / `PhotoUiState.item` (`11` defect 5, `12` defect 8), where
two of three sources are `ItemDto` and the third is the screen's own `items.get`. `ItemWrite` and `MeApi` were left
alone — Fixes 10, 13 and 14 own those, and they are outside this pass.
