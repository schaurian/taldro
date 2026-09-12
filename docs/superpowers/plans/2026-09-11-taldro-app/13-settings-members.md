# Task 13: Settings and Members

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/MembersViewModel.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/MembersScreen.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/platform/LastBaseUrl.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/LastBaseUrl.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/LastBaseUrl.ios.kt`
- Create: `app/e2e/flows/12-logout.yaml`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt` (`setDisplayName`, `changePassword`, `tokens`, `revokeToken`, `deleteAccount`), `app/shared/src/commonMain/kotlin/com/taldro/app/repo/InventoryRepository.kt` (`members`, `setRole`, `remove`, `invites`, `createInvite`, `revokeInvite`, `rename`, `delete`), `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Role.kt` (`toWire`, `toRole`), `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SystemSettings.kt` (`expect fun appVersion()`, `expect fun shareText(text)`), `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SystemSettings.android.kt` (both actuals), `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SystemSettings.ios.kt` (both actuals, which step 12's Apple compiles are the gate for), `app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt` (the trailing defaulted `onSet` hook), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`val preferences`, the trailing defaulted `lastBaseUrl`, the `BaseUrl` and `boot()` lines it feeds, `settingsViewModel()`, `membersViewModel()`), `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` (one named argument: `lastBaseUrl = lastBaseUrl()`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (the Settings and Members constants and builders, appended to `all`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt` (`MainNavHost`: the `SettingsRoute` and `MembersRoute` destinations, and `onSettings` and `keepAwake` on the `ScanRoute` destination), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt` (`keepAwake` into `KeepScreenOn`)
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt` (+ canned member, invite, token and user bodies for the task-2 `FakeTaldroServer`), `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/MembersViewModelTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/net/LastBaseUrlTest.kt`; modify `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt` (the same trailing defaulted `lastBaseUrl`, forwarded to `AppGraph`)

**Interfaces:**
- Consumes (every name as the README's Shared interfaces and Test harness interface give it):
  - `net` (task 2): `TaldroClient.call { … }` over `GeneratedApis` — `account: AccountApi` (every `/me` route is tagged `account`; there is no `MeApi`) (`updateMe(UpdateMeRequest)`, `changePassword(ChangePasswordRequest)`, `listTokens()`, `revokeToken(id)`, `deleteMe(DeleteMeRequest)`), `inventories: InventoriesApi` (`updateInventory(inv, InventoryWrite)`, `deleteInventory(inv)` — operation ids `update_inventory` / `delete_inventory`, both owner-only), `members: MembersApi` (`listMembers(inv)`, `updateMember(inv, user, RoleWrite)`, `removeMember(inv, user)`), `invites: InvitesApi` (`listInvites(inv)`, `createInvite(inv, InviteWrite)`, `revokeInvite(inv, id)`), `auth: AuthApi` (`logout()`, which task 3's `Session.signOut(UserRequested)` already sends; this task never calls it itself). These are five of the `GeneratedApis` properties in `net/TaldroClient.kt` on `main` (task 4 already calls `inventories`), and `AccountRepository.me()` already calls `account.me()` through the same receiver. `ApiResult.Ok/Err`; `TaldroError.Validation(fields)`, `InvalidCredentials`, `LastOwner(inventoryIds)`, `NotFound(resource)`, `Forbidden`, `Network`, `Timeout`, `Server`, `code`; `class BaseUrl(initial: String = DEFAULT)` with `val value: StateFlow<String>`, `fun set(origin: String): Result<Unit>` (which validates through `normalize` and keeps the previous value on failure) and `companion object { const val DEFAULT }` — step 6 gives that constructor one more trailing defaulted parameter.
  - Generated models (task 2, the names pinned in the README's Global Constraints): `UserDto` (`id`, `email`, `displayName`), `TokenDto` (`id`, `name`, `createdAt`, `lastUsedAt`, `current`), `MemberDto` (`userId`, `email`, `displayName`, `role`, `joinedAt`), `InviteDto` (`id`, `code`, `role`, `expiresAt`, `maxUses`, `uses`, `createdAt`), `InventorySummary`, `UpdateMeRequest(displayName)`, `ChangePasswordRequest(currentPassword, newPassword)`, `RoleWrite(role)`, `InviteWrite(role, expiresInHours, maxUses)`, `InventoryWrite(name)` (the `PATCH /inventories/{inv}` body; `name` is its only field and is required), `DeleteMeRequest(password)` (the `DELETE /me` body; `password` required), and the role enum `com.taldro.app.api.generated.models.Role` with its `value: String`. Where a generated name differs, the generator wins (Global Constraint) and only the import line changes: step 1 greps the committed client for all ten names, the package prefix and the receiver spellings.
  - `auth` (tasks 3, 4): `StoredSession(baseUrl, token, userId, activeInventoryId)` and `interface TokenStore { read(); write(session); clear() }` — spec 6.2 pins that record and that interface verbatim, so step 6 adds nothing to either; `Session` — `current: StateFlow<StoredSession?>` (`userId`), `user: StateFlow<UserDto?>`, `inventories: StateFlow<List<InventorySummary>>`, `refreshInventories(): ApiResult<List<InventorySummary>>` (task 4; it replaces the list, writes the `inventories` `ListCache` entry and re-`set`s `ActiveInventory` from the fresh summary, which is how a rename reaches the card here and the chip on `Scan`), `notice`, `signOut(SignOutReason)` (for `UserRequested` it sends `POST /auth/logout` best effort itself, then wipes — 11.4), `onInventoryGone(inventoryId)`; `SignOutReason.UserRequested`; `SessionNotice.AccessLost`; `ActiveInventory.current`, `.id`; `Role(VIEWER, EDITOR, OWNER)` with `wire`, `canEdit`, `isOwner`, `fromWire(wire)`, `InventorySummary.role()`, `InventorySummary?.isOwner`.
  - `repo` (tasks 3, 4): `AccountRepository(client)` — `me()`, whose `client.call { account.me() }` is the shape step 5 follows; `InventoryRepository(client, lists, active)` — `leave(userId)` and the two private helpers step 5's calls reuse, `ApiResult<T>.reportGone(inventoryId: String): ApiResult<T>` and `noActiveInventory(): TaldroError.NotFound`.
  - `platform` (task 5): `Haptics.enabled`; `@Composable fun KeepScreenOn(enabled: Boolean)`; `PlatformContext.context` (task 1).
  - `ui` (tasks 1, 7, 8) — the composables this task calls, as the README's `ui.components` block fixes them: `@Composable fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`; `@Composable fun HoldToConfirm(onConfirmed: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit)` (task 8's slot form, which also carries a defaulted `holdMillis: Long = 600L` before `content`; every call here names its arguments); `ScanScreen(vm, navigator, debug, notice, onDismissNotice, modifier, onCamera, onBrowse, onSettings, onOpenItem)` and `ScanIdleContent` (task 7) — `onSettings` is the `scan.settings` button's `onClick`, left at its `{}` default until this task, and `ScanIdleContent` holds task 7's `KeepScreenOn(enabled = true)`; `object Tags` with `val all: List<String>`; `Typography.itemName`, `.body`, `.tagMono` (task 1).
  - `ui.nav` (tasks 3, 7): `SettingsRoute`, `MembersRoute`, `InventoriesRoute`, `ScanRoute`; `Navigator.openSettings()`, `openMembers()`, `openInventories()`, `popToScan()`, `back()`; `MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator)` in `ui/nav/TaldroNavHost.kt` — task 7 hoisted the controller and the navigator into `TaldroApp`, so both are parameters in scope in every `composable<…>` block — with its `composable<ScanRoute>` and `composable<InventoriesRoute>` destinations.
  - Test harness (tasks 2, 3, 5, 6): `TestGraph(server, clock, scanner, haptics, tokenStore, scheduler, forceNoIndex, launchBaseUrl)` — step 6 appends one more trailing defaulted parameter — with `graph`, `scope`, `session`, `active`, `tokenStore`, `server`, `haptics`, `close()` and `suspend fun signedIn(user, inventoryId)`; `FakeTaldroServer.addUser`, `addInventory`, `addMember` (task 6), `requests` (each `Recorded.path` drops `/api/v1` and keeps its leading slash: `/me/tokens`), `clearRequests()`, `respond(method, path, status, body)`, `fail(method, pathPrefix, status, code, message, details, times)`, `calls()` (task 2, task 6); `FakeTokenStore.stored` and `FakeTokenStore.writes` (every `write()` and every `clear()`, the latter as `null`, in order); `TestGraph.graph` reaching `AppGraph.baseUrl` and `suspend fun boot(): RestoreResult`, and `RestoreResult.NoSession` (task 3). The fake's `MockEngine` answers on `Dispatchers.Unconfined` (task 3 set it, task 6's replacement keeps it), so `advanceUntilIdle()` **is** a barrier for a call a view model launched (task 6's rule) — and the same pump runs every timer the code armed to its end, which is why a case that must see a state before a timer fires pumps with `runCurrent()` instead. Neither view model here arms a timer; the tests below still name the state each answer produces.
  - `androidApp` (tasks 1, 3, 5): `TaldroApplication.graph(extras)`, the one place a real `AppGraph` is built, with every argument named — step 6 adds one to it and changes nothing else in that module.
  - Runner (tasks 1, 3, 4): `app/e2e/run.sh --flows 12`, `app/e2e/flows/subflows/sign-in.yaml`, the exports `BASE_URL`, `FORCE_NO_INDEX`, `E2E_EMAIL`, `E2E_PASSWORD`, `E2E_INVENTORY_ID`.
- Produces:
  - `package com.taldro.app.platform`: `class ScannerPreferences(haptics: Haptics)` — `hapticsEnabled: StateFlow<Boolean>`, `keepAwake: StateFlow<Boolean>`, `setHaptics(on)`, `setKeepAwake(on)`; `expect fun appVersion(): String`; `expect fun shareText(text: String)` and the two Android actuals; `interface LastBaseUrl { fun read(): String?; fun write(origin: String) }` with the nested `LastBaseUrl.InMemory(stored: String? = null)`, `LastBaseUrl.KEY` and `expect fun lastBaseUrl(): LastBaseUrl`, plus the Android (`SharedPreferences`) and iOS (`NSUserDefaults`) actuals.
  - `package com.taldro.app.net`: `BaseUrl` gains the trailing defaulted `onSet: (String) -> Unit = {}`, run after a successful `set`.
  - `package com.taldro.app.auth`: `fun Role.toWire(): com.taldro.app.api.generated.models.Role`; `fun com.taldro.app.api.generated.models.Role.toRole(): Role`.
  - `package com.taldro.app.repo`: `AccountRepository.setDisplayName(name): ApiResult<UserDto>`, `.changePassword(current, new): ApiResult<Unit>`, `.tokens(): ApiResult<List<TokenDto>>`, `.revokeToken(id): ApiResult<Unit>`, `.deleteAccount(password): ApiResult<Unit>`; `InventoryRepository.members(): ApiResult<List<MemberDto>>`, `.setRole(userId, role): ApiResult<MemberDto>`, `.remove(userId): ApiResult<Unit>`, `.invites(): ApiResult<List<InviteDto>>`, `.createInvite(role, expiresInHours: Int?, maxUses: Int?): ApiResult<InviteDto>`, `.revokeInvite(id): ApiResult<Unit>`, `.rename(name): ApiResult<InventorySummary>`, `.delete(): ApiResult<Unit>` (the last two owner-only).
  - `package com.taldro.app.vm`: `data class SettingsUiState` (with `displayNameDirty`, `passwordDirty`, `busy`); `sealed interface SettingsEvent { data object Left }`; `class SettingsViewModel(session, account, inventories, active, preferences, baseUrl, version, scope: CoroutineScope? = null) : ViewModel` — `state`, `events`, `setDisplayName`, `cancelDisplayName`, `saveDisplayName`, `setCurrentPassword`, `setNewPassword`, `cancelPassword`, `savePassword`, `refreshTokens`, `revokeToken`, `leave`, `signOut`, `setInventoryName`, `cancelInventoryName`, `saveInventoryName`, `deleteInventory`, `setDeleteAccountPassword`, `deleteAccount`, `setHaptics`, `setKeepAwake`, `clearError`; `data class MembersUiState`; `class MembersViewModel(session, inventories, active, scope: CoroutineScope? = null) : ViewModel` — `state`, `refresh`, `cycleRole`, `remove`, `toggleCompose`, `cycleInviteRole`, `setExpiryHours`, `setMaxUses`, `createInvite`, `revokeInvite`, `clearError`.
  - `package com.taldro.app.ui.screens`: `@Composable fun SettingsScreen(vm, onMembers, onSwitch, onLeft, modifier)`; `@Composable fun MembersScreen(vm, modifier)`; task 7's `ScanScreen` gains a last parameter `keepAwake: Boolean = true`, which it hands to `KeepScreenOn`.
  - `Tags`: `SETTINGS_ROOT`, `SETTINGS_INVENTORY_NAME`, `SETTINGS_INVENTORY_NAME_FIELD`, `SETTINGS_INVENTORY_NAME_SAVE`, `SETTINGS_INVENTORY_ROLE`, `SETTINGS_MEMBERS`, `SETTINGS_LEAVE`, `SETTINGS_DELETE_INVENTORY`, `SETTINGS_SWITCH`, `SETTINGS_DISPLAY_NAME`, `SETTINGS_DISPLAY_NAME_FIELD`, `SETTINGS_DISPLAY_NAME_SAVE`, `SETTINGS_PASSWORD_CURRENT`, `SETTINGS_PASSWORD_NEW`, `SETTINGS_PASSWORD_SAVE`, `SETTINGS_DELETE_ACCOUNT_PASSWORD`, `SETTINGS_DELETE_ACCOUNT`, `SETTINGS_HAPTICS`, `SETTINGS_KEEP_AWAKE`, `SETTINGS_BASE_URL`, `SETTINGS_SIGN_OUT`, `SETTINGS_VERSION`, `SETTINGS_ERROR`, `SETTINGS_ERROR_CODE`, `MEMBERS_ROOT`, `MEMBERS_INVITE_CREATE`, `MEMBERS_INVITE_ROLE`, `MEMBERS_INVITE_EXPIRY`, `MEMBERS_INVITE_MAX_USES`, `MEMBERS_INVITE_CONFIRM`, `MEMBERS_NEW_CODE`, `MEMBERS_NEW_CODE_COPY`, `MEMBERS_NEW_CODE_SHARE`, `MEMBERS_ERROR`, `MEMBERS_ERROR_CODE`; builders `settingsToken(id)`, `settingsTokenRevoke(id)`, `settingsFieldError(field)`, `membersRow(userId)`, `membersRole(userId)`, `membersRemove(userId)`, `membersInvite(id)`, `membersInviteCode(id)`, `membersInviteCopy(id)`, `membersInviteRevoke(id)`.
  - `di`: `AppGraph.preferences: ScannerPreferences`; `AppGraph`'s trailing defaulted `lastBaseUrl: LastBaseUrl = LastBaseUrl.InMemory()`, which feeds `BaseUrl`'s `onSet` and `boot()`'s last arm; `fun settingsViewModel(): SettingsViewModel`; `fun membersViewModel(): MembersViewModel`.
  - `commonTest/fake`: `TestGraph`'s matching trailing defaulted `lastBaseUrl: LastBaseUrl = LastBaseUrl.InMemory()`.
  - `e2e`: `app/e2e/flows/12-logout.yaml`.

- [ ] **Step 1: Worktree, SDK location, and the names task 2 generated**

```bash
cd /home/schaurian/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-13-settings-members -b app-13-settings-members origin/main
cd .claude/worktrees/app-13-settings-members
printf 'sdk.dir=%s\n' "$HOME/Android/Sdk" > app/local.properties
git check-ignore -v app/local.properties
git log --oneline -1 -- app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/HoldToConfirm.kt
grep -n 'KeepScreenOn' app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt
grep -n -A3 'fun MainNavHost' app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt
grep -c 'onSettings' app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt
```

Expected: `.gitignore:<n>:/app/local.properties	app/local.properties` (it is never committed); one commit for `HoldToConfirm.kt` once task 8 has merged — if it prints nothing, task 8 is not on `main` yet (it is not: app tasks 1-7 are merged and 8 is not) and this task cannot start, because every destructive control on these two screens is a `HoldToConfirm`, which is task 8's (the README's dependency line: "13 needs 8"); `KeepScreenOn` twice in `ScanScreen.kt`, the import and task 7's `KeepScreenOn(enabled = true)` inside `ScanIdleContent`, which step 12 turns into the setting; in `TaldroNavHost.kt`, `fun MainNavHost(` followed by `graph: AppGraph,`, `nav: NavHostController,` and `navigator: Navigator,` — task 7's hoisted signature in ktlint's layout; and `0` for `onSettings` — task 7 left the `scan.settings` button's lambda at its `{}` default and nothing has passed it since, so until step 12 the tap does nothing.

`.mise.toml` exports `ANDROID_HOME` for the whole repo (`ANDROID_HOME = "{{ env.ANDROID_HOME | default(value=env.HOME ~ '/Android/Sdk') }}"`), so `mise run app:*` resolves the SDK; no shell profile exports it, and `app/local.properties` is gitignored, so the `printf` above is what covers a bare `./gradlew` in a shell where mise is not activated — without either, every Gradle invocation below fails with "SDK location not found". Any direct `adb` call is addressed as `"$HOME/Android/Sdk/platform-tools/adb"`, never bare.

```bash
cd app && ./gradlew --no-daemon :shared:testDebugUnitTest && cd ..
```

Expected: `BUILD SUCCESSFUL`. If `api/openapi.json` changed since the last app task, run `mise run app:client` first and commit the diff as `chore(app): regenerate client from api/openapi.json`.

**The generated names this task compiles against.** Task 3 step 1 and task 4 step 1 each pin theirs with a grep block before writing a line, because the generator's names are not knowable from the plan; this task consumes more of them than either — five API receivers, thirteen operations, ten models — so pin them the same way:

```bash
cd /home/schaurian/Sync/code/taldro/.claude/worktrees/app-13-settings-members
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
grep -rhoE '(data )?class (UserDto|TokenDto|MemberDto|InviteDto)\b' "$GEN" | sort -u
grep -rhoE '(data )?class (UpdateMeRequest|ChangePasswordRequest|RoleWrite|InviteWrite|InventorySummary|InventoryWrite|DeleteMeRequest)\b' "$GEN" | sort -u
grep -rhoE 'class (AuthApi|AccountApi|MeApi|MembersApi|InvitesApi|InventoriesApi)\b' "$GEN" | sort -u
grep -rhoE 'suspend fun (updateMe|changePassword|listTokens|revokeToken|deleteMe|listMembers|updateMember|removeMember|listInvites|createInvite|revokeInvite|updateInventory|deleteInventory)\(' "$GEN" | sort -u
grep -rhoE 'val (current|lastUsedAt|uses|maxUses|expiresInHours|userId): kotlin\.[A-Za-z]+\??' "$GEN" | sort -u
grep -rho 'package com.taldro.app.api.generated[.a-z]*' "$GEN" | sort -u
grep -nE 'val (auth|me|account|members|invites|inventories): ' app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt
grep -n 'import com.taldro.app.api.generated' \
  app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt \
  app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt
```

Expected, and what each line settles:

- **The four response models.** `UserDto`, `TokenDto`, `MemberDto`, `InviteDto` — utoipa names schemas after the Rust structs, task 4 step 1 records `UserDto` as fact and task 3 already carries it in `Session.user: StateFlow<UserDto?>`. Every code block below writes these four names unqualified. If the grep prints something else, that is the truth (Global Constraint) and only the import lines change.
- **The four request models and `InventorySummary`,** each once, under the names written throughout this file.
- **One `*Api` class per receiver:** `AccountApi` for the `/me` operations — the API tags them `account`, so `AccountApi` is pinned in the README's Global Constraints and there is no `MeApi`; plus `MembersApi`, `InvitesApi`, `AuthApi`.
- **The ten operations,** each once. These are the API's handler fn names (`update_me`, `change_password`, `list_tokens`, `revoke_token`, `list_members`, `update_member`, `remove_member`, `list_invites`, `create_invite`, `revoke_invite`), so they are the lowest-risk line here.
- **The field types the code blocks read,** five lines: `val current: kotlin.Boolean`, `val expiresInHours: kotlin.Long?` (`expires_in_hours` is `i64` in `api/src/inventories/invites.rs`, hence step 5's `.toLong()`), `val maxUses: kotlin.Int?`, `val userId: kotlin.String`, `val uses: kotlin.Int`. `lastUsedAt` prints nothing: it is a `kotlinx.datetime.Instant?`, which the `kotlin\.` pattern does not match, and no code block reads it.
- **The package prefix:** four lines, `package com.taldro.app.api.generated.apis`, `….auth`, `….infrastructure` and `….models` — the nested layout, so every model import below reads `com.taldro.app.api.generated.models.…`. The last two greps print the five receiver properties of `GeneratedApis` this task uses — `val auth: AuthApi`, `val account: AccountApi`, `val members: MembersApi`, `val invites: InvitesApi` and `val inventories: InventoriesApi` (task 4 already calls that last one for `listInventories` / `createInventory`); there is no `me`, the `/me` operations are `account`'s, the receiver `AccountRepository.me()` already calls — and the `…generated.models.` imports the two already-merged files carry.

**The rule every code block below follows.** They write `UserDto`, `TokenDto`, `MemberDto`, `InviteDto` and `WireRole` unqualified in about twenty places — signatures, state fields, composable parameters. The first four are the generated names themselves and take a plain import; only the role enum is aliased, because `com.taldro.app.auth.Role` already owns that name in every one of these files:

```kotlin
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.Role as WireRole
```

Write the names the greps printed, and add an `as` clause for any model the generator emitted under a different name. `InventorySummary`, `UpdateMeRequest`, `ChangePasswordRequest`, `RoleWrite`, `InviteWrite`, `InventoryWrite` and `DeleteMeRequest` are used under their own names and take the prefix only. Record what the greps printed in the PR description, as task 2's PR did (Global Constraint: where this plan and the generated client disagree, the generated client is right).

**The four base-URL call sites step 6 edits.** They belong to tasks 2 and 3 and none of them has changed since; pin them before touching any of them, because step 6 appends to each rather than rewriting it:

```bash
cd /home/schaurian/Sync/code/taldro/.claude/worktrees/app-13-settings-members
grep -n 'class BaseUrl(\|initial: String = DEFAULT\|fun set(origin' app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt
grep -n 'val baseUrl: BaseUrl\|stored != null ->\|launch != null ->' app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt
grep -n 'launchBaseUrl' app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt
grep -n 'launchBaseUrl = extras.baseUrl' app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt
```

Expected: in `BaseUrl.kt`, `class BaseUrl(`, `initial: String = DEFAULT,` and `fun set(origin: String): Result<Unit> = normalize(origin).map { state.value = it }` — one constructor parameter, so step 6's `onSet` is the second and last; in `AppGraph.kt`, `val baseUrl: BaseUrl = BaseUrl()` and the two arms of `boot()`'s `when`, which step 6 gives a third; in `TestGraph.kt`, `launchBaseUrl` twice — a constructor parameter and the argument it forwards to `AppGraph`, which is the shape step 6 copies; and in `TaldroApplication.kt`, `launchBaseUrl = extras.baseUrl,` inside the one `AppGraph(` call. Every argument at both call sites is named, so step 6's extra one moves nothing, wherever in the list it lands.

- [ ] **Step 2: Failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt`. Task 2's `FakeTaldroServer` answers `respond`-registered routes with canned bodies, and a canned route takes precedence over the in-memory model task 6 adds. That model answers `GET …/members` and `DELETE …/members/{user}` but not `PATCH …/members/{user}`, the three invite routes, `PATCH /me`, `POST /me/password` or `/me/tokens` (Plan defects, item 2), so this task drives every route it tests with canned bodies. Every name here is distinct from task 4's `fake/Bodies.kt` so the two files can share the package.

```kotlin
package com.taldro.app.fake

import com.taldro.app.api.generated.models.InventorySummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The Json the canned bodies are built and encoded with: the same leniency as TaldroClient.json. */
val accountJson: Json = Json { ignoreUnknownKeys = true; explicitNulls = false }

const val ACCOUNT_TS = "2026-09-11T00:00:00Z"

fun userBody(id: String, email: String, displayName: String = email.substringBefore('@')): JsonObject =
    buildJsonObject {
        put("id", id)
        put("email", email)
        put("display_name", displayName)
        put("created_at", ACCOUNT_TS)
    }

fun tokenBody(id: String, name: String, current: Boolean, lastUsedAt: String? = null): JsonObject =
    buildJsonObject {
        put("id", id)
        put("name", name)
        put("created_at", ACCOUNT_TS)
        put("last_used_at", if (lastUsedAt == null) JsonNull else JsonPrimitive(lastUsedAt))
        put("current", current)
    }

fun memberBody(
    userId: String,
    email: String,
    role: String,
    displayName: String = email.substringBefore('@'),
): JsonObject = buildJsonObject {
    put("user_id", userId)
    put("email", email)
    put("display_name", displayName)
    put("role", role)
    put("joined_at", ACCOUNT_TS)
}

fun inviteBody(
    id: String,
    code: String,
    role: String = "editor",
    expiresAt: String? = null,
    maxUses: Int? = null,
    uses: Int = 0,
): JsonObject = buildJsonObject {
    put("id", id)
    put("code", code)
    put("role", role)
    put("expires_at", if (expiresAt == null) JsonNull else JsonPrimitive(expiresAt))
    put("max_uses", if (maxUses == null) JsonNull else JsonPrimitive(maxUses))
    put("uses", uses)
    put("created_at", ACCOUNT_TS)
}

/** An array body for a list route. */
fun bodies(vararg objects: JsonObject): JsonArray = JsonArray(objects.toList())

/** `GET /inventories` rebuilt from summaries the model already handed out. */
fun summaries(vararg inventories: InventorySummary): JsonArray =
    JsonArray(inventories.map { accountJson.encodeToJsonElement(InventorySummary.serializer(), it) })

/** `details` of a 409 `last_owner` (API section 11). */
fun inventoryIdsDetails(vararg inventoryIds: String): JsonObject =
    buildJsonObject { put("inventory_ids", JsonArray(inventoryIds.map { JsonPrimitive(it) })) }

/** `details` of a 422 `validation_failed` (API section 10). */
fun fieldDetails(vararg fields: Pair<String, String>): JsonArray =
    JsonArray(
        fields.map { (field, message) ->
            buildJsonObject {
                put("field", field)
                put("message", message)
            }
        },
    )
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt`. One rule these tests follow, which task 6 states for every later task: **`advanceUntilIdle()` is a barrier for the fake.** `FakeTaldroServer`'s `MockEngine` runs its handler on `Dispatchers.Unconfined` (task 3 set it, task 6's replacement keeps it), in the coroutine that sent the request, and the answer resumes the caller on the test scheduler — so when the pump returns, a call the view model launched has been answered and everything the answer queued has run. The same pump also runs every armed timer to its end, which is why a test that must observe a state before a timer fires uses `runCurrent()` instead; neither view model here arms one, so `advanceUntilIdle()` is safe in every case below. `awaitState` pumps and then names the state the case is waiting for, which returns at once when the pump already got there — the named state, not the pump, is what each assertion rests on. A step with no network call behind it (the two toggles) pumps and asserts directly:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.fake.fieldDetails
import com.taldro.app.fake.inventoryIdsDetails
import com.taldro.app.fake.summaries
import com.taldro.app.fake.tokenBody
import com.taldro.app.fake.userBody
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsViewModelTest {

    private fun settings(g: TestGraph) = SettingsViewModel(
        session = g.session,
        account = g.graph.account,
        inventories = g.graph.inventories,
        active = g.active,
        preferences = g.graph.preferences,
        baseUrl = g.graph.baseUrl,
        version = "1.4.0",
        scope = g.scope,
    )

    /**
     * Pumps the scheduler, which carries the launched call to the fake and back (its engine is `Unconfined`), then
     * names the state the case waits for — [flow] is [done] — and pumps once more for what that state queued.
     */
    private suspend fun <T> TestScope.awaitState(
        flow: StateFlow<T>,
        done: (T) -> Boolean,
    ) {
        advanceUntilIdle()
        flow.first { done(it) }
        advanceUntilIdle()
    }

    @Test
    fun a_password_change_reports_its_field_error_and_a_success_refetches_the_token_list() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond(
            "GET",
            "/me/tokens",
            200,
            bodies(tokenBody("t-1", "phone", current = true), tokenBody("t-2", "tablet", current = false)),
        )
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }
        assertEquals(listOf("t-1", "t-2"), vm.state.value.tokens.map { it.id })

        g.server.clearRequests()
        g.server.fail(
            "POST",
            "/me/password",
            422,
            "validation_failed",
            details = fieldDetails("new_password" to "must be 8 to 128 characters"),
        )
        vm.setCurrentPassword("correct horse")
        vm.setNewPassword("short")
        vm.savePassword()
        awaitState(vm.state) { it.error != null }

        assertEquals("must be 8 to 128 characters", vm.state.value.fieldErrors["new_password"])
        assertEquals("validation_failed", vm.state.value.error?.code)
        assertEquals("short", vm.state.value.newPassword, "a rejected change keeps what was typed")
        assertEquals(listOf("/me/password"), g.server.requests.map { it.path }, "no refetch after a failure")

        g.server.clearRequests()
        g.server.respond("POST", "/me/password", 204, null)
        g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
        vm.setNewPassword("a longer password")
        vm.savePassword()
        awaitState(vm.state) { it.tokens.size == 1 }

        assertTrue(vm.state.value.passwordChanged)
        assertEquals("", vm.state.value.newPassword)
        assertEquals("", vm.state.value.currentPassword)
        assertTrue(vm.state.value.fieldErrors.isEmpty())
        assertEquals(listOf("t-1"), vm.state.value.tokens.map { it.id }, "the server revoked every other token")
        assertEquals(listOf("/me/password", "/me/tokens"), g.server.requests.map { it.path })
        g.close()
    }

    @Test
    fun a_wrong_current_password_lands_on_its_field_and_never_signs_out() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }

        g.server.fail("POST", "/me/password", 401, "invalid_credentials")
        vm.setCurrentPassword("wrong")
        vm.setNewPassword("a longer password")
        vm.savePassword()
        awaitState(vm.state) { it.error != null }

        assertEquals("Current password is wrong", vm.state.value.fieldErrors["current_password"])
        assertEquals("invalid_credentials", vm.state.value.error?.code)
        assertFalse(vm.state.value.passwordChanged)
        assertTrue(g.session.current.value != null, "invalid_credentials never signs out (11.4)")
        g.close()
    }

    @Test
    fun the_display_name_saves_once_and_reports_its_field_error() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }

        g.server.clearRequests()
        g.server.fail("PATCH", "/me", 422, "validation_failed", details = fieldDetails("display_name" to "is required"))
        vm.setDisplayName("")
        vm.saveDisplayName()
        awaitState(vm.state) { it.error != null }
        assertEquals("is required", vm.state.value.fieldErrors["display_name"])

        g.server.respond("PATCH", "/me", 200, userBody(owner.id, owner.email, "New Name"))
        vm.setDisplayName(" New Name ")
        vm.saveDisplayName()
        awaitState(vm.state) { it.savedDisplayName == "New Name" }

        assertEquals("New Name", vm.state.value.savedDisplayName)
        assertEquals("New Name", vm.state.value.displayName)
        assertFalse(vm.state.value.displayNameDirty)
        assertEquals(listOf("/me", "/me"), g.server.requests.map { it.path }, "one PATCH per save, no refetch")
        assertEquals("New Name", g.server.requests.last().body?.fieldText("display_name"), "the trimmed name")
        g.close()
    }

    @Test
    fun revoking_another_token_removes_its_row() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond(
            "GET",
            "/me/tokens",
            200,
            bodies(tokenBody("t-1", "phone", current = true), tokenBody("t-2", "tablet", current = false)),
        )
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }

        g.server.clearRequests()
        g.server.respond("DELETE", "/me/tokens/t-2", 204, null)
        g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
        vm.revokeToken("t-2")
        awaitState(vm.state) { it.tokens.size == 1 }

        assertEquals(listOf("t-1"), vm.state.value.tokens.map { it.id })
        assertNull(vm.state.value.busyTokenId)
        assertEquals(listOf("/me/tokens/t-2", "/me/tokens"), g.server.requests.map { it.path })
        assertEquals(listOf("DELETE", "GET"), g.server.requests.map { it.method })
        g.close()
    }

    @Test
    fun revoking_the_current_token_signs_out_instead_of_deleting_it() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }

        g.server.clearRequests()
        g.server.respond("POST", "/auth/logout", 204, null)
        vm.revokeToken("t-1")
        awaitState(g.session.current) { it == null }

        assertEquals(listOf("/auth/logout"), g.server.requests.map { it.path })
        assertNull(g.session.current.value)
        assertNull(g.tokenStore.stored)
        g.close()
    }

    @Test
    fun sign_out_wipes_the_session_even_when_logout_fails() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }

        g.server.clearRequests()
        g.server.fail("POST", "/auth/logout", 500, "internal")
        vm.signOut()
        awaitState(g.session.current) { it == null }

        assertEquals(listOf("/auth/logout"), g.server.requests.map { it.path }, "best effort, once")
        assertNull(g.session.current.value)
        assertNull(g.tokenStore.stored)
        assertNull(g.active.current.value)
        g.close()
    }

    @Test
    fun leave_refused_by_last_owner_names_the_inventory_and_changes_nothing() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }

        g.server.fail(
            "DELETE",
            "/inventories/${home.id}/members/${owner.id}",
            409,
            "last_owner",
            details = inventoryIdsDetails(home.id),
        )
        vm.leave()
        awaitState(vm.state) { it.error != null }

        val error = assertIs<TaldroError.LastOwner>(vm.state.value.error)
        assertEquals(listOf(home.id), error.inventoryIds, "a member route names only its own inventory")
        assertEquals("last_owner", error.code)
        assertContains(vm.state.value.errorMessage.orEmpty(), "Home")
        assertEquals(home.id, g.active.id, "a refused leave keeps the active inventory")
        g.close()
    }

    @Test
    fun leaving_hands_the_inventory_to_the_gone_rule() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val garage = g.server.addInventory("Garage", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        val events = mutableListOf<SettingsEvent>()
        g.scope.launch { vm.events.collect { events += it } }
        awaitState(vm.state) { !it.tokensLoading }

        g.server.respond("DELETE", "/inventories/${home.id}/members/${owner.id}", 204, null)
        g.server.respond("GET", "/inventories", 200, summaries(garage))
        vm.leave()
        awaitState(g.active.current) { it?.id == garage.id }

        assertEquals(listOf(SettingsEvent.Left), events)
        assertEquals(garage.id, g.active.id, "one inventory left, so 6.8 phase three selects it")
        assertIs<com.taldro.app.auth.SessionNotice.AccessLost>(g.session.notice.value)
        assertNull(vm.state.value.error)
        g.close()
    }

    @Test
    fun the_two_scanner_preferences_toggle_their_backing_state() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }

        assertTrue(vm.state.value.hapticsEnabled)
        assertTrue(vm.state.value.keepAwake)
        vm.setHaptics(false)
        vm.setKeepAwake(false)
        advanceUntilIdle()

        assertFalse(vm.state.value.hapticsEnabled)
        assertFalse(vm.state.value.keepAwake)
        assertFalse(g.haptics.enabled, "the Haptics seam is the one the pipeline plays through")
        assertEquals("Home", vm.state.value.inventoryName)
        assertEquals("1.4.0", vm.state.value.version)
        g.close()
    }

    // --- 4.8: rename and delete the inventory, delete the account ---

    @Test
    fun renaming_the_inventory_sends_only_the_name_and_refreshes_the_summary() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }
        g.server.clearRequests()

        vm.setInventoryName(" Garage ")
        assertTrue(vm.state.value.inventoryNameDirty)
        vm.saveInventoryName()
        awaitState(vm.state) { !it.inventoryNameBusy }

        val patch = g.server.requests.single { it.method == "PATCH" }
        assertEquals("/inventories/${home.id}", patch.path)
        assertEquals("Garage", patch.body!!.fieldText("name"), "trimmed, and the only field sent")
        // refreshInventories re-sets ActiveInventory from the fresh summary, which is what renames the chip.
        assertTrue(g.server.requests.any { it.method == "GET" && it.path == "/inventories" })
        assertEquals("", vm.state.value.inventoryNameDraft)
        g.close()
    }

    @Test
    fun deleting_the_inventory_hands_it_to_the_gone_rule() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val garage = g.server.addInventory("Garage", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        val events = mutableListOf<SettingsEvent>()
        g.scope.launch { vm.events.collect { events += it } }
        awaitState(vm.state) { !it.tokensLoading }

        g.server.respond("DELETE", "/inventories/${home.id}", 204, null)
        g.server.respond("GET", "/inventories", 200, summaries(garage))
        vm.deleteInventory()
        advanceUntilIdle()

        assertEquals(listOf(SettingsEvent.Left), events, "the screen pops to Scan, as after a leave")
        assertEquals(garage.id, g.active.id, "6.8 picked the one that is left")
        g.close()
    }

    @Test
    fun neither_inventory_write_is_offered_or_sent_for_an_editor() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val editor = g.server.addUser("editor@taldro.test")
        g.server.addMember(home.id, editor, "editor")
        g.signedIn(editor, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }
        g.server.clearRequests()

        assertFalse(vm.state.value.isOwner, "the screen hides both controls")
        vm.setInventoryName("Garage")
        vm.saveInventoryName()
        vm.deleteInventory()
        advanceUntilIdle()

        assertTrue(
            g.server.requests.none { it.method == "PATCH" || it.method == "DELETE" },
            "the view model refuses even if a stale recomposition taps",
        )
        g.close()
    }

    @Test
    fun deleting_the_account_sends_the_typed_password_and_wipes_the_session() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }
        g.server.clearRequests()
        g.server.respond("DELETE", "/me", 204, null)

        vm.setDeleteAccountPassword("hunter2")
        vm.deleteAccount()
        advanceUntilIdle()

        val sent = g.server.requests.single { it.method == "DELETE" && it.path == "/me" }
        assertEquals("hunter2", sent.body!!.fieldText("password"))
        assertNull(g.tokenStore.stored, "the token died with the account")
        g.close()
    }

    @Test
    fun a_wrong_password_lands_on_the_delete_field_and_a_last_owner_names_the_inventories() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }

        g.server.fail("DELETE", "/me", 401, "invalid_credentials")
        vm.setDeleteAccountPassword("wrong")
        vm.deleteAccount()
        awaitState(vm.state) { !it.deleteAccountBusy }
        // The refusal belongs to this field, not to the Change password one above it.
        assertEquals("That password is wrong", vm.state.value.fieldErrors["password"])
        assertNull(vm.state.value.fieldErrors["current_password"])
        assertTrue(g.tokenStore.stored != null, "a refused delete signs nobody out")

        g.server.fail(
            "DELETE",
            "/me",
            409,
            "last_owner",
            details = inventoryIdsDetails(home.id),
        )
        vm.deleteAccount()
        awaitState(vm.state) { it.error is TaldroError.LastOwner }
        assertContains(vm.state.value.errorMessage.orEmpty(), "Home")
        g.close()
    }
}

/** `Recorded.body` is the request JSON; this reads one string field out of it. */
private fun kotlinx.serialization.json.JsonElement.fieldText(name: String): String? =
    (this as? kotlinx.serialization.json.JsonObject)
        ?.get(name)
        ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
        ?.content
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/MembersViewModelTest.kt`, waiting on the state the same way:

```kotlin
package com.taldro.app.vm

import com.taldro.app.auth.Role
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.fake.inviteBody
import com.taldro.app.fake.memberBody
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MembersViewModelTest {

    private fun members(g: TestGraph) = MembersViewModel(
        session = g.session,
        inventories = g.graph.inventories,
        active = g.active,
        scope = g.scope,
    )

    /** As in `SettingsViewModelTest`: pump, name the state the answer lands in, then pump for what it queued. */
    private suspend fun <T> TestScope.awaitState(
        flow: StateFlow<T>,
        done: (T) -> Boolean,
    ) {
        advanceUntilIdle()
        flow.first { done(it) }
        advanceUntilIdle()
    }

    @Test
    fun an_owner_sees_the_member_list_and_the_invites() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val mate = g.server.addUser("mate@taldro.test")
        g.server.addMember(home.id, mate, "editor")
        g.signedIn(owner, home.id)
        g.server.respond(
            "GET",
            "/inventories/${home.id}/members",
            200,
            bodies(
                memberBody(owner.id, owner.email, "owner"),
                memberBody(mate.id, mate.email, "editor"),
            ),
        )
        g.server.respond(
            "GET",
            "/inventories/${home.id}/invites",
            200,
            bodies(inviteBody("i-1", "ABCDEFGHJK", maxUses = 3, uses = 1)),
        )
        val vm = members(g)
        awaitState(vm.state) { !it.loading }

        assertTrue(vm.state.value.isOwner)
        assertEquals("Home", vm.state.value.inventoryName)
        assertEquals(listOf(owner.id, mate.id), vm.state.value.members.map { it.userId })
        assertEquals(listOf("ABCDEFGHJK"), vm.state.value.invites.map { it.code })
        assertEquals(owner.id, vm.state.value.meUserId)
        assertFalse(vm.state.value.loading)

        g.server.clearRequests()
        vm.cycleRole(owner.id)
        vm.remove(owner.id)
        advanceUntilIdle()
        assertTrue(
            g.server.requests.isEmpty(),
            "the caller's own row renders neither control; leaving is Settings' job, so 6.8 runs (4.8)",
        )
        g.close()
    }

    @Test
    fun a_role_change_sends_the_next_role_and_replaces_the_row() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val mate = g.server.addUser("mate@taldro.test")
        g.server.addMember(home.id, mate, "editor")
        g.signedIn(owner, home.id)
        g.server.respond(
            "GET",
            "/inventories/${home.id}/members",
            200,
            bodies(memberBody(owner.id, owner.email, "owner"), memberBody(mate.id, mate.email, "editor")),
        )
        g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
        val vm = members(g)
        awaitState(vm.state) { !it.loading }

        g.server.clearRequests()
        g.server.respond(
            "PATCH",
            "/inventories/${home.id}/members/${mate.id}",
            200,
            memberBody(mate.id, mate.email, "owner"),
        )
        vm.cycleRole(mate.id)
        awaitState(vm.state) { state -> state.members.any { it.userId == mate.id && it.role.value == "owner" } }

        assertEquals(listOf("/inventories/${home.id}/members/${mate.id}"), g.server.requests.map { it.path })
        assertEquals(listOf("PATCH"), g.server.requests.map { it.method })
        val sent = g.server.requests.last().body as JsonObject
        assertEquals("owner", (sent["role"] as JsonPrimitive).content)
        assertEquals("owner", vm.state.value.members.first { it.userId == mate.id }.role.value)
        assertNull(vm.state.value.busyUserId)
        g.close()
    }

    @Test
    fun removing_a_member_drops_the_row() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val mate = g.server.addUser("mate@taldro.test")
        g.server.addMember(home.id, mate, "editor")
        g.signedIn(owner, home.id)
        g.server.respond(
            "GET",
            "/inventories/${home.id}/members",
            200,
            bodies(memberBody(owner.id, owner.email, "owner"), memberBody(mate.id, mate.email, "editor")),
        )
        g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
        val vm = members(g)
        awaitState(vm.state) { !it.loading }

        g.server.respond("DELETE", "/inventories/${home.id}/members/${mate.id}", 204, null)
        vm.remove(mate.id)
        awaitState(vm.state) { it.members.size == 1 }

        assertEquals(listOf(owner.id), vm.state.value.members.map { it.userId })
        assertNull(vm.state.value.error)
        g.close()
    }

    @Test
    fun creating_an_invite_sends_the_expiry_and_the_cap_and_shows_the_new_code() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond(
            "GET",
            "/inventories/${home.id}/members",
            200,
            bodies(memberBody(owner.id, owner.email, "owner")),
        )
        g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
        val vm = members(g)
        awaitState(vm.state) { !it.loading }

        vm.toggleCompose()
        vm.setExpiryHours("24")
        vm.setMaxUses("3")
        vm.cycleInviteRole()
        assertEquals(Role.OWNER, vm.state.value.inviteRole, "editor is the default, one tap advances it")
        vm.cycleInviteRole()
        assertEquals(Role.VIEWER, vm.state.value.inviteRole)

        g.server.clearRequests()
        g.server.respond(
            "POST",
            "/inventories/${home.id}/invites",
            201,
            inviteBody("i-9", "MNPQRSTUVW", role = "viewer", maxUses = 3),
        )
        vm.createInvite()
        awaitState(vm.state) { it.newInvite != null }

        val body = g.server.requests.last().body as JsonObject
        assertEquals("viewer", (body["role"] as JsonPrimitive).content)
        assertEquals("24", (body["expires_in_hours"] as JsonPrimitive).content)
        assertEquals("3", (body["max_uses"] as JsonPrimitive).content)
        assertEquals("MNPQRSTUVW", vm.state.value.newInvite?.code)
        assertEquals(listOf("MNPQRSTUVW"), vm.state.value.invites.map { it.code })
        assertFalse(vm.state.value.composing)
        assertEquals("", vm.state.value.expiryHours)

        g.server.clearRequests()
        vm.toggleCompose()
        vm.setExpiryHours("soon")
        vm.createInvite()
        advanceUntilIdle()
        assertEquals("Hours must be a whole number", vm.state.value.errorMessage)
        assertTrue(g.server.requests.isEmpty(), "an unparsable expiry never reaches the API")
        g.close()
    }

    @Test
    fun revoking_an_invite_drops_it() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond(
            "GET",
            "/inventories/${home.id}/members",
            200,
            bodies(memberBody(owner.id, owner.email, "owner")),
        )
        g.server.respond(
            "GET",
            "/inventories/${home.id}/invites",
            200,
            bodies(inviteBody("i-1", "ABCDEFGHJK"), inviteBody("i-2", "KLMNPQRSTU")),
        )
        val vm = members(g)
        awaitState(vm.state) { !it.loading }

        g.server.clearRequests()
        g.server.respond("DELETE", "/inventories/${home.id}/invites/i-1", 204, null)
        vm.revokeInvite("i-1")
        awaitState(vm.state) { it.invites.size == 1 }

        assertEquals(listOf("/inventories/${home.id}/invites/i-1"), g.server.requests.map { it.path })
        assertEquals(listOf("i-2"), vm.state.value.invites.map { it.id })
        assertNull(vm.state.value.busyInviteId)
        g.close()
    }

    @Test
    fun an_editor_sees_the_member_list_only() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val editor = g.server.addUser("editor@taldro.test")
        g.server.addMember(home.id, editor, "editor")
        g.signedIn(editor, home.id)
        g.server.respond(
            "GET",
            "/inventories/${home.id}/members",
            200,
            bodies(memberBody(owner.id, owner.email, "owner"), memberBody(editor.id, editor.email, "editor")),
        )
        val vm = members(g)
        awaitState(vm.state) { !it.loading }

        assertFalse(vm.state.value.isOwner)
        assertEquals(2, vm.state.value.members.size)
        assertTrue(vm.state.value.invites.isEmpty())
        assertTrue(
            g.server.requests.none { it.path.endsWith("/invites") },
            "an editor never asks for invites, so 403 forbidden is unreachable by design",
        )

        vm.cycleRole(owner.id)
        vm.remove(owner.id)
        advanceUntilIdle()
        assertTrue(
            g.server.requests.none { it.method == "PATCH" || it.method == "DELETE" },
            "the view model refuses admin actions it does not render",
        )
        g.close()
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/net/LastBaseUrlTest.kt`. Spec 4.1 prefills the base URL field "from the `base_url` launch extra in debug, else **the last used value**, else `https://api.taldro.com`", and today there is no last used value to fall back on: the origin lives only inside `StoredSession` (6.2), which `TokenStore.clear()` drops on every sign-out, so a self-hoster who signs out and restarts the process types their server address again. Spec 6.2 pins `StoredSession`'s four fields and `TokenStore`'s three methods verbatim, so the fix is neither a fifth field nor a fourth method: it is `LastBaseUrl` (spec 7.4), one small preference of its own beside the session record, written whenever `BaseUrl.set` succeeds and never reached by `clear()`. The first case is pure; the second is the scenario end to end:

```kotlin
package com.taldro.app.net

import com.taldro.app.auth.RestoreResult
import com.taldro.app.auth.SignOutReason
import com.taldro.app.fake.FakeTokenStore
import com.taldro.app.fake.TestGraph
import com.taldro.app.platform.LastBaseUrl
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SELF_HOSTED = "https://taldro.example.test"

class LastBaseUrlTest {

    @Test
    fun a_refused_origin_is_never_remembered() {
        val remembered = LastBaseUrl.InMemory()
        val baseUrl = BaseUrl(onSet = remembered::write)

        assertNull(remembered.read(), "constructing a BaseUrl writes nothing; only set() does")
        assertTrue(baseUrl.set(SELF_HOSTED).isSuccess)
        assertEquals(SELF_HOSTED, remembered.read())

        assertTrue(baseUrl.set("taldro.example.test").isFailure, "no scheme")
        assertEquals(SELF_HOSTED, baseUrl.value.value)
        assertEquals(SELF_HOSTED, remembered.read(), "a refused origin changes neither the value nor the preference")
    }

    @Test
    fun the_origin_outlives_a_sign_out_and_the_next_process() = runTest {
        val remembered = LastBaseUrl.InMemory()
        val first = TestGraph(scheduler = testScheduler, lastBaseUrl = remembered)
        val owner = first.server.addUser("owner@taldro.test")
        val home = first.server.addInventory("Home", owner)
        assertTrue(first.graph.baseUrl.set(SELF_HOSTED).isSuccess)
        first.signedIn(owner, home.id)
        first.server.respond("POST", "/auth/logout", 204, null)
        assertEquals(SELF_HOSTED, first.tokenStore.stored?.baseUrl, "the session record carries it too (6.2)")

        first.session.signOut(SignOutReason.UserRequested)
        advanceUntilIdle()

        assertNull(first.tokenStore.stored, "the record is gone")
        assertNull(first.tokenStore.writes.last(), "…because the wipe ended in clear()")
        assertEquals(SELF_HOSTED, remembered.read(), "which never reaches the preference beside it")
        first.close()

        // The next process: a fresh graph over the same preference, with nothing in the token store.
        val restarted = TestGraph(scheduler = testScheduler, tokenStore = FakeTokenStore(), lastBaseUrl = remembered)
        assertEquals(RestoreResult.NoSession, restarted.graph.boot())

        assertEquals(SELF_HOSTED, restarted.graph.baseUrl.value.value, "SignIn prefills the last used origin (4.1)")
        assertEquals(emptyList(), restarted.server.calls(), "a boot with no session asks nothing")
        restarted.close()
    }
}
```

- [ ] **Step 3: Run to verify failure**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.vm.SettingsViewModelTest' \
  --tests 'com.taldro.app.vm.MembersViewModelTest' \
  --tests 'com.taldro.app.net.LastBaseUrlTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with
`e: … SettingsViewModelTest.kt:… Unresolved reference 'SettingsViewModel'` and
`e: … MembersViewModelTest.kt:… Unresolved reference 'MembersViewModel'`, plus
`Unresolved reference 'SettingsEvent'` and `Unresolved reference 'preferences'` on `g.graph.preferences`,
and from `LastBaseUrlTest.kt` `Unresolved reference 'LastBaseUrl'` with `No parameter with name 'onSet'`
(`BaseUrl` has one constructor parameter until step 6) and `No parameter with name 'lastBaseUrl'` (`TestGraph`
likewise). `--tests` filters execution, not compilation, so all three files fail in the one compile task.

- [ ] **Step 4: testTags**

Append to `object Tags` in `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, before `val all`:

```kotlin
    const val SETTINGS_ROOT = "settings.root"
    const val SETTINGS_INVENTORY_NAME = "settings.inventoryName"
    const val SETTINGS_INVENTORY_NAME_FIELD = "settings.inventoryNameField"
    const val SETTINGS_INVENTORY_NAME_SAVE = "settings.inventoryNameSave"
    const val SETTINGS_INVENTORY_ROLE = "settings.inventoryRole"
    const val SETTINGS_MEMBERS = "settings.members"
    const val SETTINGS_LEAVE = "settings.leave"
    const val SETTINGS_DELETE_INVENTORY = "settings.deleteInventory"
    const val SETTINGS_SWITCH = "settings.switch"
    const val SETTINGS_DISPLAY_NAME = "settings.displayName"
    const val SETTINGS_DISPLAY_NAME_FIELD = "settings.displayNameField"
    const val SETTINGS_DISPLAY_NAME_SAVE = "settings.displayNameSave"
    const val SETTINGS_PASSWORD_CURRENT = "settings.passwordCurrent"
    const val SETTINGS_PASSWORD_NEW = "settings.passwordNew"
    const val SETTINGS_PASSWORD_SAVE = "settings.passwordSave"
    const val SETTINGS_DELETE_ACCOUNT_PASSWORD = "settings.deleteAccountPassword"
    const val SETTINGS_DELETE_ACCOUNT = "settings.deleteAccount"
    const val SETTINGS_HAPTICS = "settings.haptics"
    const val SETTINGS_KEEP_AWAKE = "settings.keepAwake"
    const val SETTINGS_BASE_URL = "settings.baseUrl"
    const val SETTINGS_SIGN_OUT = "settings.signOut"
    const val SETTINGS_VERSION = "settings.version"
    const val SETTINGS_ERROR = "settings.error"
    const val SETTINGS_ERROR_CODE = "settings.errorCode"

    const val MEMBERS_ROOT = "members.root"
    const val MEMBERS_INVITE_CREATE = "members.inviteCreate"
    const val MEMBERS_INVITE_ROLE = "members.inviteRole"
    const val MEMBERS_INVITE_EXPIRY = "members.inviteExpiry"
    const val MEMBERS_INVITE_MAX_USES = "members.inviteMaxUses"
    const val MEMBERS_INVITE_CONFIRM = "members.inviteConfirm"
    const val MEMBERS_NEW_CODE = "members.newCode"
    const val MEMBERS_NEW_CODE_COPY = "members.newCodeCopy"
    const val MEMBERS_NEW_CODE_SHARE = "members.newCodeShare"
    const val MEMBERS_ERROR = "members.error"
    const val MEMBERS_ERROR_CODE = "members.errorCode"

    /** `settings.token.<tokenId>` — the qualifier is the server id (spec 4.8). */
    fun settingsToken(tokenId: String): String = "settings.token.$tokenId"

    fun settingsTokenRevoke(tokenId: String): String = "settings.tokenRevoke.$tokenId"

    /** `settings.fieldError.<field>` — the qualifier is the API field name of `details[].field`. */
    fun settingsFieldError(field: String): String = "settings.fieldError.$field"

    fun membersRow(userId: String): String = "members.row.$userId"

    fun membersRole(userId: String): String = "members.role.$userId"

    fun membersRemove(userId: String): String = "members.remove.$userId"

    fun membersInvite(inviteId: String): String = "members.invite.$inviteId"

    fun membersInviteCode(inviteId: String): String = "members.inviteCode.$inviteId"

    fun membersInviteCopy(inviteId: String): String = "members.inviteCopy.$inviteId"

    fun membersInviteRevoke(inviteId: String): String = "members.inviteRevoke.$inviteId"
```

and extend `val all` with the thirty-five new constants (builders are not listed, per task 1's comment):

```kotlin
    val all: List<String> = listOf(
        // … every constant tasks 1–12 already listed, unchanged …
        SETTINGS_ROOT, SETTINGS_INVENTORY_NAME, SETTINGS_INVENTORY_NAME_FIELD, SETTINGS_INVENTORY_NAME_SAVE,
        SETTINGS_INVENTORY_ROLE, SETTINGS_MEMBERS,
        SETTINGS_LEAVE, SETTINGS_DELETE_INVENTORY, SETTINGS_SWITCH, SETTINGS_DISPLAY_NAME,
        SETTINGS_DISPLAY_NAME_FIELD,
        SETTINGS_DISPLAY_NAME_SAVE, SETTINGS_PASSWORD_CURRENT, SETTINGS_PASSWORD_NEW,
        SETTINGS_PASSWORD_SAVE, SETTINGS_DELETE_ACCOUNT_PASSWORD, SETTINGS_DELETE_ACCOUNT,
        SETTINGS_HAPTICS, SETTINGS_KEEP_AWAKE, SETTINGS_BASE_URL,
        SETTINGS_SIGN_OUT, SETTINGS_VERSION, SETTINGS_ERROR, SETTINGS_ERROR_CODE,
        MEMBERS_ROOT, MEMBERS_INVITE_CREATE, MEMBERS_INVITE_ROLE, MEMBERS_INVITE_EXPIRY,
        MEMBERS_INVITE_MAX_USES, MEMBERS_INVITE_CONFIRM, MEMBERS_NEW_CODE, MEMBERS_NEW_CODE_COPY,
        MEMBERS_NEW_CODE_SHARE, MEMBERS_ERROR, MEMBERS_ERROR_CODE,
    )
```

```bash
cd app
./gradlew --no-daemon :shared:compileDebugKotlinAndroid
```

Expected: `BUILD SUCCESSFUL` — the thirty-five constants and the ten builders compile.

Task 1's `TagsTest` cannot run here, and `--tests 'com.taldro.app.ui.TagsTest'` would not make it: `--tests` filters *execution*, not *compilation*, so `:shared:testDebugUnitTest` still runs `:shared:compileDebugUnitTestKotlinAndroid` over the whole `commonTest` source set — including step 2's three files, which do not compile until `SettingsViewModel` (step 7), `MembersViewModel` (step 8) and `AppGraph.preferences`, `LastBaseUrl`, `BaseUrl`'s `onSet` and `TestGraph`'s `lastBaseUrl` (all step 6) exist. That is exactly the failure step 3 just asserted, so the gate here would print step 3's errors, not `BUILD SUCCESSFUL`. `compileDebugKotlinAndroid` touches `commonMain` only. `TagsTest` re-checks convention and uniqueness over the grown list in step 9, which runs it beside the two new classes once the test source set compiles.

- [ ] **Step 5: Role conversion and the repository calls**

Append the two functions below to `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Role.kt` (task 4), and put the import with the file's others at the top. `WireRole` is the generated role enum; only this import moves if task 2 recorded a different generated name:

```kotlin
import com.taldro.app.api.generated.models.Role as WireRole

/** The app role as the generated request models want it. */
fun Role.toWire(): WireRole = WireRole.entries.first { it.value == wire }

/** The generated role as the app wants it; an unknown value is a viewer, like `Role.fromWire`. */
fun WireRole.toRole(): Role = Role.fromWire(value)
```

Append to `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt` (task 3), inside the class:

```kotlin
    /** `PATCH /me` (spec 4.8). 422 lands on `settings.fieldError.display_name`. */
    suspend fun setDisplayName(name: String): ApiResult<UserDto> =
        client.call { account.updateMe(UpdateMeRequest(displayName = name.trim())) }

    /** `POST /me/password`; on success the server revoked every other token, so the caller refetches. */
    suspend fun changePassword(current: String, new: String): ApiResult<Unit> =
        client.call {
            account.changePassword(ChangePasswordRequest(currentPassword = current, newPassword = new))
        }

    /** `GET /me/tokens`; exactly one entry carries `current = true`. */
    suspend fun tokens(): ApiResult<List<TokenDto>> = client.call { account.listTokens() }

    /** `DELETE /me/tokens/{id}`. Revoking the current token is a sign-out and never comes here. */
    suspend fun revokeToken(id: String): ApiResult<Unit> = client.call { account.revokeToken(id) }

    /**
     * `DELETE /me` (4.8). The body carries the current password (`DeleteMeRequest`, required); a wrong one is
     * 401 `invalid_credentials` and a 409 `last_owner` lists the inventories that would be left ownerless.
     * On 204 the caller wipes the session — the token is gone with the account.
     */
    suspend fun deleteAccount(password: String): ApiResult<Unit> =
        client.call { account.deleteMe(DeleteMeRequest(password = password)) }
```

with the imports `com.taldro.app.api.generated.models.ChangePasswordRequest`, `.DeleteMeRequest`, `.TokenDto` and `.UpdateMeRequest` (`UserDto` is already imported for task 3's `me()`). Inside `client.call { … }` the receiver is `GeneratedApis`, whose `account` property carries every `/me` operation — the same `account.` prefix `me()` uses.

Append to `app/shared/src/commonMain/kotlin/com/taldro/app/repo/InventoryRepository.kt` (task 4), inside the class, after `leave`. Every call goes through task 4's two private helpers exactly as `leave` does: `reportGone(inventoryId)`, which turns a 404 naming the inventory into `active.reportGone(inventoryId)` (6.8), and `noActiveInventory()`, the `TaldroError.NotFound` naming the inventory resource that a call with no active inventory answers. Neither is declared again here: a second `noActiveInventory()` with the same empty parameter list is a *Conflicting overloads* error whatever it returns, and a second `reportGone` a redeclaration:

```kotlin
    /** `GET /inventories/{inv}/members` — viewer and up (API section 7). */
    suspend fun members(): ApiResult<List<MemberDto>> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.listMembers(inv) }.reportGone(inv)
    }

    /** `PATCH /inventories/{inv}/members/{user}` — owner only; 409 `last_owner` on demoting the last owner. */
    suspend fun setRole(userId: String, role: Role): ApiResult<MemberDto> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.updateMember(inv, userId, RoleWrite(role = role.toWire())) }.reportGone(inv)
    }

    /** `DELETE /inventories/{inv}/members/{user}` — owner, or self (`leave`). */
    suspend fun remove(userId: String): ApiResult<Unit> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.removeMember(inv, userId) }.reportGone(inv)
    }

    /** `GET /inventories/{inv}/invites` — owner only; the screen asks only when the role is owner. */
    suspend fun invites(): ApiResult<List<InviteDto>> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { invites.listInvites(inv) }.reportGone(inv)
    }

    /** `POST /inventories/{inv}/invites`; `expires_in_hours` 1…8760 and `max_uses` 1…1000 when given. */
    suspend fun createInvite(role: Role, expiresInHours: Int?, maxUses: Int?): ApiResult<InviteDto> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        val body = InviteWrite(
            role = role.toWire(),
            expiresInHours = expiresInHours?.toLong(),
            maxUses = maxUses,
        )
        return client.call { invites.createInvite(inv, body) }.reportGone(inv)
    }

    /** `DELETE /inventories/{inv}/invites/{id}`. */
    suspend fun revokeInvite(id: String): ApiResult<Unit> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { invites.revokeInvite(inv, id) }.reportGone(inv)
    }

    /** `PATCH /inventories/{inv}` (4.8) — owner only; the body is `{"name"}` and the answer the fresh summary. */
    suspend fun rename(name: String): ApiResult<InventorySummary> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { inventories.updateInventory(inv, InventoryWrite(name = name.trim())) }
            .reportGone(inv)
    }

    /** `DELETE /inventories/{inv}` (4.8) — owner only; 204, and everything in it goes with it. */
    suspend fun delete(): ApiResult<Unit> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { inventories.deleteInventory(inv) }.reportGone(inv)
    }
```

with the imports `com.taldro.app.api.generated.models.InviteDto`, `.InviteWrite`, `.InventoryWrite`, `.MemberDto`, `.RoleWrite`, `com.taldro.app.auth.Role` and `com.taldro.app.auth.toWire` (`InventorySummary` is already imported by task 4's file) (`ApiResult` is already imported by task 4's file, as are the `ErrorParser`, `TaldroError` and `onErr` its two helpers use).

`expires_in_hours` is `i64` in the API (`api/src/inventories/invites.rs`), so the generated `InviteWrite.expiresInHours` is `kotlin.Long?` (step 1's grep) and the app-facing `Int?` converts at this boundary with `.toLong()`; `max_uses` is `int32`, so `maxUses` passes through as `Int?`.

- [ ] **Step 6: Preferences, version, share and last-origin seams, graph wiring**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt`:

```kotlin
package com.taldro.app.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The two scanner preferences of Settings (spec 4.8): haptics and keep-screen-on.
 * In memory for v1 — nothing in the design asks for them to survive a restart, and the two stores that do persist
 * (the token store and `LastBaseUrl`) each answer a spec line of their own.
 * `keepAwake` is what `KeepScreenOn` reads while `Scan` is visible (spec 3.3).
 */
class ScannerPreferences(private val haptics: Haptics) {
    private val hapticsState = MutableStateFlow(haptics.enabled)
    val hapticsEnabled: StateFlow<Boolean> = hapticsState.asStateFlow()

    private val keepAwakeState = MutableStateFlow(true)
    val keepAwake: StateFlow<Boolean> = keepAwakeState.asStateFlow()

    fun setHaptics(on: Boolean) {
        haptics.enabled = on
        hapticsState.value = on
    }

    fun setKeepAwake(on: Boolean) {
        keepAwakeState.value = on
    }
}
```

Append to `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SystemSettings.kt` (task 5):

```kotlin
/** The installed app's version name; rendered verbatim by `settings.version` (spec 4.8). */
expect fun appVersion(): String

/** Hands `text` to the platform share sheet; `members.newCodeShare` (spec 4.9). */
expect fun shareText(text: String)
```

Append to `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SystemSettings.android.kt`:

```kotlin
actual fun appVersion(): String {
    val context = PlatformContext.context
    return runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        .getOrNull()
        ?: "unknown"
}

actual fun shareText(text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(send, null).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    PlatformContext.context.startActivity(chooser)
}
```

with the imports `android.content.Intent` and `com.taldro.app.platform.PlatformContext` (already imported by the file's other actuals).

Every `expect` in `commonMain` needs an iOS actual or *Expected appVersion has no actual declaration in module <commonMain> for Native*, and the tasks that report it are `:shared:compileKotlinIosArm64` and `:shared:compileKotlinIosSimulatorArm64` — step 12's gate, and the CI `app` job's "iosMain compiles for the Apple targets" step. `:shared:compileCommonMainKotlinMetadata` does **not** catch a missing actual: it compiles `commonMain` alone and so only proves that no JVM-only API leaked into it. That matters here because neither `mise run app:lint` nor `mise run app:check` runs the two Apple compiles (both stop at the metadata task), so a missing actual passes every other local gate and turns the `app` job red on this task's own PR. Both compiles run on this Linux host: Kotlin/Native ships Linux-hosted prebuilt platform libraries for `ios_arm64` and `ios_simulator_arm64`, and the comment above that CI step records the experiment that proved it; macOS is needed only to link a framework or run a simulator, neither of which happens here. (The README's "`src/iosMain/` empty in v1" is about screens, not seams: task 5's `openNfcSystemSettings` and `openAppSystemSettings` and task 3's `deviceModel` already have iOS actuals.) Append to `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SystemSettings.ios.kt` — the file task 5 created for exactly that reason; if task 5 named it differently, append to the file that holds `actual fun openNfcSystemSettings()`:

```kotlin
actual fun appVersion(): String =
    NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "unknown"

/** iOS ships in a later version (spec 7.5); a UIActivityViewController needs a root view
 *  controller `shared` does not hold, and no iOS screen calls this yet. */
actual fun shareText(text: String) = Unit
```

with the import `platform.Foundation.NSBundle`. Step 9's `git add` stages `app/shared/src/iosMain` for this file and for the `LastBaseUrl.ios.kt` below; leave either unstaged and step 12 still passes on the working tree while `main` fails.

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, in the class body immediately after the `val itemCache: ItemCache` property (task 6) — the slot the README's `di` block gives it, between `itemCache` and `listCache` — add the property below. It reads only `haptics`, a constructor property since task 5, so nothing in the construction order of section 8 moves:

```kotlin
    /** Scanner preferences (task 13); in memory, built over the haptics seam. */
    val preferences: ScannerPreferences = ScannerPreferences(haptics)
```

with the import `com.taldro.app.platform.ScannerPreferences`.

**The last used origin (spec 4.1).** The base URL field prefills "from the `base_url` launch extra in debug, else the last used value, else `https://api.taldro.com`", and the middle one has nowhere to live: the origin is `StoredSession.baseUrl`, and `TokenStore.clear()` drops the whole record at every sign-out (11.4). Spec 6.2 pins `StoredSession`'s four fields and `TokenStore`'s three methods verbatim, so this does not become a fifth field or a fourth method — it becomes one small preference of its own, written whenever `BaseUrl.set` succeeds and out of `clear()`'s reach by construction. That is what spec 7.4 declares (`interface LastBaseUrl { fun read(): String?; fun write(origin: String) }` plus `expect fun lastBaseUrl(): LastBaseUrl`), what spec 6.2 explains, and what spec section 13 assigns to this task; the code below is that interface with the `InMemory` default and the shared key the spec leaves to the plan. Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/LastBaseUrl.kt`:

```kotlin
package com.taldro.app.platform

/**
 * The last origin `BaseUrl` accepted, so SignIn prefills it after a sign-out and a restart (spec 4.1).
 * It sits beside the session record and never in it: `TokenStore.clear()` is right to drop a token and wrong to
 * drop a server address a self-hoster would then retype. Both calls are synchronous — `BaseUrl.set` writes from
 * whatever thread the field is on, and `AppGraph.boot` reads once per process.
 */
interface LastBaseUrl {
    fun read(): String?

    fun write(origin: String)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk, which is what a test wants. */
    class InMemory(private var stored: String? = null) : LastBaseUrl {
        override fun read(): String? = stored

        override fun write(origin: String) {
            stored = origin
        }
    }

    companion object {
        /** The one key, shared by both actuals. */
        const val KEY = "last_base_url"
    }
}

expect fun lastBaseUrl(): LastBaseUrl
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/LastBaseUrl.android.kt`:

```kotlin
package com.taldro.app.platform

import android.content.Context

/** A `SharedPreferences` file of its own — never `taldro_session.preferences_pb`, which `TokenStore.clear()` wipes. */
private const val PREFS_FILE = "taldro_base_url"

actual fun lastBaseUrl(): LastBaseUrl = AndroidLastBaseUrl(PlatformContext.context)

private class AndroidLastBaseUrl(context: Context) : LastBaseUrl {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(LastBaseUrl.KEY, null)

    override fun write(origin: String) {
        prefs.edit().putString(LastBaseUrl.KEY, origin).apply()
    }
}
```

`SharedPreferences` rather than the `DataStore` of `TokenStore`: this is one non-secret string, `read()` has to answer without suspending, and `apply()` returns before the write reaches disk, so `BaseUrl.set` never blocks the field. The file is separate, so no edit to the token store's `clear()` can reach it.

Create `app/shared/src/iosMain/kotlin/com/taldro/app/platform/LastBaseUrl.ios.kt` — a real implementation, not a stub like `shareText`, because `NSUserDefaults` needs no view controller:

```kotlin
package com.taldro.app.platform

import platform.Foundation.NSUserDefaults

actual fun lastBaseUrl(): LastBaseUrl = IosLastBaseUrl

private object IosLastBaseUrl : LastBaseUrl {
    override fun read(): String? = NSUserDefaults.standardUserDefaults.stringForKey(LastBaseUrl.KEY)

    override fun write(origin: String) {
        NSUserDefaults.standardUserDefaults.setObject(origin, LastBaseUrl.KEY)
    }
}
```

Both arguments of `setObject` are positional here: the selector is `setObject:forKey:`, and passing them by position needs no assumption about how the interop named the second one.

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt` (task 2), give the constructor a second, defaulted parameter and run it from `set`:

```kotlin
class BaseUrl(
    initial: String = DEFAULT,
    private val onSet: (String) -> Unit = {},
) {
```

```kotlin
    /** Validates and stores. On failure the previous value is kept and the message is what the field renders. */
    fun set(origin: String): Result<Unit> =
        normalize(origin).map {
            state.value = it
            onSet(it)
        }
```

Only `set` runs the hook. The constructor normalizes `initial` without it, so the `BaseUrl(base)` that task 3's and task 4's test helpers build per test still writes nothing, and a refused origin — `normalize` failing — leaves both the value and the preference alone. The hook is a `(String) -> Unit` and not a `LastBaseUrl`, so `net` gains no dependency on `platform`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, append one more defaulted constructor parameter, last — after `stateDispatcher`, or after whatever tasks 4–12 left at the end (the class already carries `@Suppress("LongParameterList")`; every call site names its arguments, so nothing moves):

```kotlin
    private val lastBaseUrl: LastBaseUrl = LastBaseUrl.InMemory(),
```

give `baseUrl` the hook:

```kotlin
    val baseUrl: BaseUrl = BaseUrl(onSet = lastBaseUrl::write)
```

and give `boot()`'s `when` a last arm, leaving its two existing arms exactly as they are:

```kotlin
                    else -> lastBaseUrl.read()?.let { baseUrl.set(it) }
```

That is spec 4.1's order end to end: the launch extra, else the stored session's origin, else the last used one, else the `BaseUrl.DEFAULT` the constructor already holds. The first two arms go through `set` as well, so the preference keeps step with the origin the app is actually talking to.

with the import `com.taldro.app.platform.LastBaseUrl`.

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, add the same parameter last, after `launchBaseUrl`, and forward it to the `AppGraph(...)` call beneath:

```kotlin
    val lastBaseUrl: LastBaseUrl = LastBaseUrl.InMemory(),
```

```kotlin
            lastBaseUrl = lastBaseUrl,
```

with the import `com.taldro.app.platform.LastBaseUrl`. It is defaulted and last, so no existing `TestGraph(...)` in tasks 3–12 changes, and the `@Suppress("LongParameterList")` the class already carries covers the extra parameter.

In `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, give the one `AppGraph(...)` call in `graph(extras)` its last named argument — the only place the real store is built:

```kotlin
                lastBaseUrl = lastBaseUrl(),
```

with the import `com.taldro.app.platform.lastBaseUrl`. Everything else keeps the in-memory default, so no local unit test touches `SharedPreferences` or `PlatformContext.context`, which a local unit test never initialises.

- [ ] **Step 7: SettingsViewModel**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.Session
import com.taldro.app.auth.SignOutReason
import com.taldro.app.auth.role
import com.taldro.app.net.ApiResult
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.repo.AccountRepository
import com.taldro.app.repo.InventoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val inventoryName: String? = null,
    val role: Role? = null,
    val displayName: String = "",
    val savedDisplayName: String = "",
    val displayNameBusy: Boolean = false,
    val currentPassword: String = "",
    val newPassword: String = "",
    val passwordBusy: Boolean = false,
    val passwordChanged: Boolean = false,
    val tokens: List<TokenDto> = emptyList(),
    val tokensLoading: Boolean = false,
    val busyTokenId: String? = null,
    val leaveBusy: Boolean = false,
    val signOutBusy: Boolean = false,
    /** 4.8: the inventory name is an inline edit for an owner, with its own Save in the ThumbBar. */
    val inventoryNameDraft: String = "",
    val inventoryNameBusy: Boolean = false,
    val deleteInventoryBusy: Boolean = false,
    /** 4.8: `DELETE /me` carries the current password, so the account section holds one of its own. */
    val deleteAccountPassword: String = "",
    val deleteAccountBusy: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val keepAwake: Boolean = true,
    val baseUrl: String = "",
    val version: String = "",
    val fieldErrors: Map<String, String> = emptyMap(),
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    val displayNameDirty: Boolean get() = displayName.trim() != savedDisplayName
    val passwordDirty: Boolean get() = currentPassword.isNotEmpty() || newPassword.isNotEmpty()

    /** 4.8: renaming and deleting the inventory are owner-only, hidden — not disabled — for anyone else (3.2). */
    val isOwner: Boolean get() = role == Role.OWNER
    val inventoryNameDirty: Boolean
        get() = isOwner && inventoryNameDraft.isNotBlank() && inventoryNameDraft.trim() != inventoryName

    val busy: Boolean
        get() = displayNameBusy || passwordBusy || tokensLoading || leaveBusy || signOutBusy ||
            inventoryNameBusy || deleteInventoryBusy || deleteAccountBusy || busyTokenId != null
}

sealed interface SettingsEvent {
    /** The leave call succeeded; the screen pops to Scan and 6.8 takes over from there. */
    data object Left : SettingsEvent
}

/** Spec 4.8. Every mutating control is hidden for a role that may not use it; the view model refuses anyway. */
@Suppress("LongParameterList")
class SettingsViewModel(
    private val session: Session,
    private val account: AccountRepository,
    private val inventories: InventoryRepository,
    private val active: ActiveInventory,
    private val preferences: ScannerPreferences,
    baseUrl: BaseUrl,
    version: String,
    scope: CoroutineScope? = null,
) : ViewModel() {

    private val work: CoroutineScope = scope ?: viewModelScope
    private var displayNameTouched = false

    private val mutable = MutableStateFlow(
        SettingsUiState(
            baseUrl = baseUrl.value.value,
            version = version,
            hapticsEnabled = preferences.hapticsEnabled.value,
            keepAwake = preferences.keepAwake.value,
        ),
    )
    val state: StateFlow<SettingsUiState> = mutable.asStateFlow()

    private val eventChannel = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SettingsEvent> = eventChannel.asSharedFlow()

    private data class Ambient(
        val name: String?,
        val role: Role?,
        val displayName: String,
        val haptics: Boolean,
        val keepAwake: Boolean,
    )

    init {
        work.launch {
            combine(
                active.current,
                session.user,
                preferences.hapticsEnabled,
                preferences.keepAwake,
            ) { inventory, user, haptics, awake ->
                Ambient(inventory?.name, inventory?.role(), user?.displayName.orEmpty(), haptics, awake)
            }.collect { ambient ->
                mutable.update {
                    it.copy(
                        inventoryName = ambient.name,
                        role = ambient.role,
                        savedDisplayName = ambient.displayName,
                        displayName = if (displayNameTouched) it.displayName else ambient.displayName,
                        hapticsEnabled = ambient.haptics,
                        keepAwake = ambient.keepAwake,
                    )
                }
            }
        }
        refreshTokens()
    }

    fun refreshTokens() {
        work.launch {
            mutable.update { it.copy(tokensLoading = true) }
            when (val result = account.tokens()) {
                is ApiResult.Ok -> mutable.update { it.copy(tokens = result.value, tokensLoading = false) }
                is ApiResult.Err -> mutable.update { it.copy(tokensLoading = false).withError(result.error) }
            }
        }
    }

    fun setDisplayName(value: String) {
        displayNameTouched = true
        mutable.update { it.copy(displayName = value, fieldErrors = it.fieldErrors - "display_name") }
    }

    fun cancelDisplayName() {
        displayNameTouched = false
        mutable.update {
            it.copy(displayName = it.savedDisplayName, fieldErrors = it.fieldErrors - "display_name")
        }
    }

    fun saveDisplayName() {
        val name = mutable.value.displayName.trim()
        if (mutable.value.displayNameBusy) return
        work.launch {
            mutable.update {
                it.copy(
                    displayNameBusy = true,
                    error = null,
                    errorMessage = null,
                    fieldErrors = it.fieldErrors - "display_name",
                )
            }
            when (val result = account.setDisplayName(name)) {
                is ApiResult.Ok -> {
                    displayNameTouched = false
                    mutable.update {
                        it.copy(
                            displayNameBusy = false,
                            displayName = result.value.displayName,
                            savedDisplayName = result.value.displayName,
                        )
                    }
                }
                is ApiResult.Err -> mutable.update { it.copy(displayNameBusy = false).withError(result.error) }
            }
        }
    }

    fun setCurrentPassword(value: String) {
        mutable.update {
            it.copy(currentPassword = value, passwordChanged = false, fieldErrors = it.fieldErrors - "current_password")
        }
    }

    fun setNewPassword(value: String) {
        mutable.update {
            it.copy(newPassword = value, passwordChanged = false, fieldErrors = it.fieldErrors - "new_password")
        }
    }

    fun cancelPassword() {
        mutable.update {
            it.copy(
                currentPassword = "",
                newPassword = "",
                fieldErrors = it.fieldErrors - "current_password" - "new_password",
            )
        }
    }

    fun savePassword() {
        val snapshot = mutable.value
        if (snapshot.passwordBusy) return
        work.launch {
            mutable.update {
                it.copy(
                    passwordBusy = true,
                    passwordChanged = false,
                    error = null,
                    errorMessage = null,
                    fieldErrors = it.fieldErrors - "current_password" - "new_password",
                )
            }
            when (val result = account.changePassword(snapshot.currentPassword, snapshot.newPassword)) {
                is ApiResult.Ok -> {
                    mutable.update {
                        it.copy(passwordBusy = false, passwordChanged = true, currentPassword = "", newPassword = "")
                    }
                    // The server revoked every other token, so the list on screen is stale (4.8).
                    refreshTokens()
                }
                is ApiResult.Err -> mutable.update { it.copy(passwordBusy = false).withError(result.error) }
            }
        }
    }

    /** The row marked `current` is labelled Sign out and behaves as the sign-out below (4.8). */
    fun revokeToken(id: String) {
        val token = mutable.value.tokens.firstOrNull { it.id == id } ?: return
        if (token.current) {
            signOut()
            return
        }
        if (mutable.value.busyTokenId != null) return
        work.launch {
            mutable.update { it.copy(busyTokenId = id, error = null, errorMessage = null) }
            when (val result = account.revokeToken(id)) {
                is ApiResult.Ok -> {
                    mutable.update { it.copy(busyTokenId = null) }
                    refreshTokens()
                }
                is ApiResult.Err -> mutable.update { it.copy(busyTokenId = null).withError(result.error) }
            }
        }
    }

    /** `Session.signOut(UserRequested)` is the whole of 11.4: `POST /auth/logout` best effort, then the wipe. */
    fun signOut() {
        if (mutable.value.signOutBusy) return
        work.launch {
            mutable.update { it.copy(signOutBusy = true) }
            session.signOut(SignOutReason.UserRequested)
            mutable.update { it.copy(signOutBusy = false) }
        }
    }

    /** `DELETE /inventories/{inv}/members/{me}`; on Ok the caller runs the inventory-gone rule (6.8). */
    fun leave() {
        val inventoryId = active.id ?: return
        val userId = session.current.value?.userId ?: return
        if (mutable.value.leaveBusy) return
        work.launch {
            mutable.update { it.copy(leaveBusy = true, error = null, errorMessage = null) }
            when (val result = inventories.leave(userId)) {
                is ApiResult.Ok -> {
                    eventChannel.tryEmit(SettingsEvent.Left)
                    session.onInventoryGone(inventoryId)
                    mutable.update { it.copy(leaveBusy = false) }
                }
                is ApiResult.Err -> mutable.update { it.copy(leaveBusy = false).withError(result.error) }
            }
        }
    }

    // --- 4.8: rename and delete the active inventory (owner only), and delete the account ---

    fun setInventoryName(value: String) {
        mutable.update { it.copy(inventoryNameDraft = value) }
    }

    fun cancelInventoryName() {
        mutable.update { it.copy(inventoryNameDraft = "") }
    }

    /** `PATCH /inventories/{inv}`; the fresh `InventorySummary` reaches the chip on Scan through `Session`. */
    fun saveInventoryName() {
        val state = mutable.value
        // The role is recomputed continuously from `active.current`, so a downgrade with the field open must
        // not be able to write — the guard the screen's hiding rule is the other half of.
        if (!state.isOwner || !state.inventoryNameDirty || state.inventoryNameBusy) return
        work.launch {
            mutable.update { it.copy(inventoryNameBusy = true, error = null, errorMessage = null) }
            when (val result = inventories.rename(state.inventoryNameDraft)) {
                is ApiResult.Ok -> {
                    session.refreshInventories()
                    mutable.update { it.copy(inventoryNameBusy = false, inventoryNameDraft = "") }
                }
                is ApiResult.Err ->
                    mutable.update { it.copy(inventoryNameBusy = false).withError(result.error) }
            }
        }
    }

    /** `DELETE /inventories/{inv}` — everything in it goes too, so the control is a `HoldToConfirm` (4.8). */
    fun deleteInventory() {
        val inventoryId = active.id ?: return
        if (!mutable.value.isOwner || mutable.value.deleteInventoryBusy) return
        work.launch {
            mutable.update { it.copy(deleteInventoryBusy = true, error = null, errorMessage = null) }
            when (val result = inventories.delete()) {
                is ApiResult.Ok -> {
                    // The same tail `leave` takes: the screen pops to Scan and 6.8 picks the next inventory.
                    eventChannel.tryEmit(SettingsEvent.Left)
                    session.onInventoryGone(inventoryId)
                    mutable.update { it.copy(deleteInventoryBusy = false) }
                }
                is ApiResult.Err ->
                    mutable.update { it.copy(deleteInventoryBusy = false).withError(result.error) }
            }
        }
    }

    fun setDeleteAccountPassword(value: String) {
        mutable.update {
            it.copy(deleteAccountPassword = value, fieldErrors = it.fieldErrors - "password")
        }
    }

    /**
     * `DELETE /me`. A wrong password is 401 `invalid_credentials` and a 409 `last_owner` names the inventories
     * that would be left without an owner; on 204 the token is gone with the account, so the app wipes the
     * session the way a sign-out does rather than calling `POST /auth/logout` with a dead token.
     */
    fun deleteAccount() {
        val password = mutable.value.deleteAccountPassword
        if (password.isEmpty() || mutable.value.deleteAccountBusy) return
        work.launch {
            mutable.update { it.copy(deleteAccountBusy = true, error = null, errorMessage = null) }
            when (val result = account.deleteAccount(password)) {
                is ApiResult.Ok -> {
                    mutable.update { it.copy(deleteAccountBusy = false, deleteAccountPassword = "") }
                    session.signOut(SignOutReason.UserRequested)
                }
                // `withError` first, then clear the flag: it reads `deleteAccountBusy` to decide which password
                // field a 401 `invalid_credentials` belongs to.
                is ApiResult.Err ->
                    mutable.update { it.withError(result.error).copy(deleteAccountBusy = false) }
            }
        }
    }

    fun setHaptics(on: Boolean) {
        preferences.setHaptics(on)
    }

    fun setKeepAwake(on: Boolean) {
        preferences.setKeepAwake(on)
    }

    fun clearError() {
        mutable.update { it.copy(error = null, errorMessage = null) }
    }

    private fun SettingsUiState.withError(error: TaldroError): SettingsUiState = when (error) {
        is TaldroError.Validation -> copy(
            error = error,
            errorMessage = error.fields
                .filter { it.field !in MAPPED_FIELDS }
                .joinToString("; ") { it.message }
                .ifBlank { null },
            fieldErrors = fieldErrors + error.fields
                .filter { it.field in MAPPED_FIELDS }
                .associate { it.field to it.message },
        )
        is TaldroError.InvalidCredentials -> copy(
            error = error,
            errorMessage = null,
            // `DELETE /me` and `POST /me/password` are the only two senders of a password, and only one can be
            // in flight: the busy flag says which field the refusal belongs to.
            fieldErrors = fieldErrors + if (deleteAccountBusy) {
                "password" to "That password is wrong"
            } else {
                "current_password" to "Current password is wrong"
            },
        )
        is TaldroError.LastOwner -> copy(
            error = error,
            errorMessage = "Make someone else an owner first: " + names(error.inventoryIds),
        )
        else -> copy(error = error, errorMessage = plainMessage(error))
    }

    private fun names(ids: List<String>): String = ids.joinToString(", ") { id ->
        session.inventories.value.firstOrNull { it.id == id }?.name ?: id
    }

    private fun plainMessage(error: TaldroError): String = when (error) {
        is TaldroError.Network -> "No connection"
        is TaldroError.Timeout -> "That took too long"
        is TaldroError.Forbidden -> "You can only view this inventory"
        is TaldroError.NotFound -> "That is gone"
        is TaldroError.Server -> "Something went wrong" + (error.requestId?.let { " ($it)" } ?: "")
        else -> error.message.ifBlank { "Something went wrong" }
    }

    private companion object {
        /** The three `details[].field` values Settings renders on a `settings.fieldError.<field>` node. */
        val MAPPED_FIELDS = setOf("display_name", "current_password", "new_password", "name", "password")
    }
}
```

- [ ] **Step 8: MembersViewModel**

**Self-removal is `Settings` › Leave inventory, never a `Members` row — this is what `meUserId` is for.** Spec 6.8 phase one requires the app's own successful `DELETE …/members/{me}` to call `Session.onInventoryGone(inv)` directly, and `SettingsViewModel.leave` (step 7) is the only place that does it: it also owns the `SettingsEvent.Left` pop back to `Scan` and the `last_owner` message that names the inventories. A second self-removal path here would either duplicate all three or strand the app on an inventory it is no longer a member of until the next `/inventories/{inv}/…` 404. So `meUserId`, computed in `refresh()`, has two consumers: `MembersScreen` renders the signed-in user's own row **without** the role chip and **without** Remove (hidden, not disabled, like every other role-gated control, Global Constraints), and `cycleRole` and `remove` refuse that id anyway — the same belt and braces the `isOwner` guard gets, so a stale recomposition cannot send the request. `MembersViewModelTest`'s owner case asserts that neither call reaches the server.

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/MembersViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.Session
import com.taldro.app.auth.isOwner
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.InventoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MembersUiState(
    val inventoryName: String = "",
    val isOwner: Boolean = false,
    val meUserId: String? = null,
    val members: List<MemberDto> = emptyList(),
    val invites: List<InviteDto> = emptyList(),
    val loading: Boolean = false,
    val busyUserId: String? = null,
    val busyInviteId: String? = null,
    val composing: Boolean = false,
    val inviteRole: Role = Role.EDITOR,
    val expiryHours: String = "",
    val maxUses: String = "",
    val creating: Boolean = false,
    val newInvite: InviteDto? = null,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
)

/** Spec 4.9. Editors and viewers see the member list only, so 403 forbidden is unreachable by design. */
class MembersViewModel(
    private val session: Session,
    private val inventories: InventoryRepository,
    private val active: ActiveInventory,
    scope: CoroutineScope? = null,
) : ViewModel() {

    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutable = MutableStateFlow(MembersUiState())
    val state: StateFlow<MembersUiState> = mutable.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        work.launch {
            val owner = active.current.value.isOwner
            mutable.update {
                it.copy(
                    loading = true,
                    isOwner = owner,
                    inventoryName = active.current.value?.name.orEmpty(),
                    meUserId = session.current.value?.userId,
                    error = null,
                    errorMessage = null,
                )
            }
            when (val result = inventories.members()) {
                is ApiResult.Ok -> mutable.update { it.copy(members = result.value) }
                is ApiResult.Err -> mutable.update { it.withError(result.error) }
            }
            if (owner) {
                when (val result = inventories.invites()) {
                    is ApiResult.Ok -> mutable.update { it.copy(invites = result.value) }
                    is ApiResult.Err -> mutable.update { it.withError(result.error) }
                }
            }
            mutable.update { it.copy(loading = false) }
        }
    }

    /** The row carries exactly one testTag, so the chooser is a chip that advances viewer → editor → owner. */
    fun cycleRole(userId: String) {
        val snapshot = mutable.value
        if (!snapshot.isOwner || snapshot.busyUserId != null) return
        if (userId == snapshot.meUserId) return
        val member = snapshot.members.firstOrNull { it.userId == userId } ?: return
        val next = nextRole(Role.fromWire(member.role.value))
        work.launch {
            mutable.update { it.copy(busyUserId = userId, error = null, errorMessage = null) }
            when (val result = inventories.setRole(userId, next)) {
                is ApiResult.Ok -> mutable.update { current ->
                    current.copy(
                        busyUserId = null,
                        members = current.members.map { if (it.userId == userId) result.value else it },
                    )
                }
                is ApiResult.Err -> mutable.update { it.copy(busyUserId = null).withError(result.error) }
            }
        }
    }

    /**
     * Never the caller's own row: `DELETE …/members/{me}` must run the inventory-gone rule of 6.8, and
     * `SettingsViewModel.leave` is the one place that does. `MembersScreen` renders neither control on that row.
     */
    fun remove(userId: String) {
        val snapshot = mutable.value
        if (!snapshot.isOwner || snapshot.busyUserId != null) return
        if (userId == snapshot.meUserId) return
        work.launch {
            mutable.update { it.copy(busyUserId = userId, error = null, errorMessage = null) }
            when (val result = inventories.remove(userId)) {
                is ApiResult.Ok -> mutable.update { current ->
                    current.copy(busyUserId = null, members = current.members.filterNot { it.userId == userId })
                }
                is ApiResult.Err -> mutable.update { it.copy(busyUserId = null).withError(result.error) }
            }
        }
    }

    fun toggleCompose() {
        mutable.update { it.copy(composing = !it.composing, newInvite = null, error = null, errorMessage = null) }
    }

    fun cycleInviteRole() {
        mutable.update { it.copy(inviteRole = nextRole(it.inviteRole)) }
    }

    fun setExpiryHours(value: String) {
        mutable.update { it.copy(expiryHours = value, errorMessage = null) }
    }

    fun setMaxUses(value: String) {
        mutable.update { it.copy(maxUses = value, errorMessage = null) }
    }

    fun createInvite() {
        val snapshot = mutable.value
        if (!snapshot.isOwner || snapshot.creating) return
        val hours = snapshot.expiryHours.trim()
        val cap = snapshot.maxUses.trim()
        val expires = if (hours.isEmpty()) null else hours.toIntOrNull()
        val uses = if (cap.isEmpty()) null else cap.toIntOrNull()
        if (hours.isNotEmpty() && expires == null) {
            mutable.update { it.copy(errorMessage = "Hours must be a whole number") }
            return
        }
        if (cap.isNotEmpty() && uses == null) {
            mutable.update { it.copy(errorMessage = "Max uses must be a whole number") }
            return
        }
        work.launch {
            mutable.update { it.copy(creating = true, error = null, errorMessage = null) }
            when (val result = inventories.createInvite(snapshot.inviteRole, expires, uses)) {
                is ApiResult.Ok -> mutable.update {
                    it.copy(
                        creating = false,
                        composing = false,
                        expiryHours = "",
                        maxUses = "",
                        newInvite = result.value,
                        invites = it.invites + result.value,
                    )
                }
                is ApiResult.Err -> mutable.update { it.copy(creating = false).withError(result.error) }
            }
        }
    }

    fun revokeInvite(id: String) {
        val snapshot = mutable.value
        if (!snapshot.isOwner || snapshot.busyInviteId != null) return
        work.launch {
            mutable.update { it.copy(busyInviteId = id, error = null, errorMessage = null) }
            when (val result = inventories.revokeInvite(id)) {
                is ApiResult.Ok -> mutable.update { current ->
                    current.copy(
                        busyInviteId = null,
                        invites = current.invites.filterNot { it.id == id },
                        newInvite = current.newInvite?.takeIf { it.id != id },
                    )
                }
                is ApiResult.Err -> mutable.update { it.copy(busyInviteId = null).withError(result.error) }
            }
        }
    }

    fun clearError() {
        mutable.update { it.copy(error = null, errorMessage = null) }
    }

    private fun nextRole(role: Role): Role = when (role) {
        Role.VIEWER -> Role.EDITOR
        Role.EDITOR -> Role.OWNER
        Role.OWNER -> Role.VIEWER
    }

    private fun MembersUiState.withError(error: TaldroError): MembersUiState = copy(
        error = error,
        errorMessage = when (error) {
            is TaldroError.LastOwner -> "Make someone else an owner first"
            is TaldroError.Validation -> error.fields.joinToString("; ") { "${it.field}: ${it.message}" }
            is TaldroError.Network -> "No connection"
            is TaldroError.Timeout -> "That took too long"
            is TaldroError.Forbidden -> "Only an owner can do that"
            is TaldroError.NotFound -> "That is gone"
            else -> error.message.ifBlank { "Something went wrong" }
        },
    )
}
```

- [ ] **Step 9: Run the tests until green**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.vm.SettingsViewModelTest' \
  --tests 'com.taldro.app.vm.MembersViewModelTest' \
  --tests 'com.taldro.app.net.LastBaseUrlTest' \
  --tests 'com.taldro.app.ui.TagsTest'
```

Expected: `BUILD SUCCESSFUL`; 22 tests pass (14 in `SettingsViewModelTest`, 6 in `MembersViewModelTest`, 2 in `LastBaseUrlTest`) plus task 1's `TagsTest` cases over the list step 4 grew — the run step 4 could not do, because only now does the whole `commonTest` source set compile.

```bash
grep -h -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.vm.SettingsViewModelTest.xml \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.vm.MembersViewModelTest.xml \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.net.LastBaseUrlTest.xml \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.ui.TagsTest.xml
```

Expected: `tests="14" skipped="0" failures="0" errors="0"`, `tests="6" …`, `tests="2" …`, and a fourth line whose `tests="…"` is whatever tasks 1 and 8 left in `TagsTest` (four cases as the plan stands — this task writes none), every one of them with `failures="0" errors="0"`.

The `pre-commit` hook runs `ktlint` in check mode on the staged files, and the blocks above are not all in `ktlint_official` layout (one-line signatures, expression bodies that open a multi-line call); `ktlintFormat` rewrites every one of those, so run it before staging — and run it with `--no-build-cache`, because the ktlint plugin's format tasks are cacheable and a cache hit restores the task's report without rewriting a single source file, so the hook still fails (the README's lint convention):

```bash
cd /home/schaurian/Sync/code/taldro/.claude/worktrees/app-13-settings-members/app
./gradlew --no-daemon ktlintFormat --no-build-cache
cd ..
git add app/shared/src/commonTest app/shared/src/commonMain/kotlin/com/taldro/app/vm \
  app/shared/src/commonMain/kotlin/com/taldro/app/repo app/shared/src/commonMain/kotlin/com/taldro/app/auth \
  app/shared/src/commonMain/kotlin/com/taldro/app/platform app/shared/src/commonMain/kotlin/com/taldro/app/net \
  app/shared/src/androidMain app/shared/src/iosMain \
  app/shared/src/commonMain/kotlin/com/taldro/app/di app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
  app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt
git status --porcelain app/shared/src/iosMain
git commit -m "feat(app): settings and members view models, repository calls and the remembered server origin"
```

`app/shared/src/iosMain` is in that list because step 6's three iOS actuals live there and no other step stages it: step 13 adds `…/commonMain/…/ui` and `…/di`, and step 15 the flow. `git status --porcelain` must print both

```
M  app/shared/src/iosMain/kotlin/com/taldro/app/platform/SystemSettings.ios.kt
A  app/shared/src/iosMain/kotlin/com/taldro/app/platform/LastBaseUrl.ios.kt
```

before the commit. Step 12's Apple compiles read the **working tree**, so an unstaged actual passes there and reaches `main` as a missing `actual` for `appVersion`, `shareText` or `lastBaseUrl` in the CI `app` job's "iosMain compiles for the Apple targets" step — the one gate that resolves actuals at all.

- [ ] **Step 10: SettingsScreen**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`. The `ThumbBar` owns the bottom 40 % and holds every primary and destructive action; the per-row Revoke belongs to its row and is a 48 dp `HoldToConfirm` there (spec 3.3).

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.itemName
import com.taldro.app.vm.SettingsEvent
import com.taldro.app.vm.SettingsUiState
import com.taldro.app.vm.SettingsViewModel

@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onMembers: () -> Unit,
    onSwitch: () -> Unit,
    onLeft: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm) {
        vm.events.collect { event -> if (event is SettingsEvent.Left) onLeft() }
    }
    Column(modifier.fillMaxSize().testTag(Tags.SETTINGS_ROOT)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InventoryCard(state, vm, onMembers, onSwitch)
            HorizontalDivider()
            AccountSection(state, vm)
            HorizontalDivider()
            TokenSection(state, vm)
            HorizontalDivider()
            PreferenceSection(state, vm)
            Text(state.baseUrl, Modifier.testTag(Tags.SETTINGS_BASE_URL), style = MaterialTheme.typography.body)
            Text(
                state.version,
                Modifier.testTag(Tags.SETTINGS_VERSION),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SettingsBanner(state)
        SettingsThumbBar(state, vm)
    }
}

@Composable
private fun InventoryCard(
    state: SettingsUiState,
    vm: SettingsViewModel,
    onMembers: () -> Unit,
    onSwitch: () -> Unit,
) {
    Text(
        state.inventoryName.orEmpty(),
        Modifier.testTag(Tags.SETTINGS_INVENTORY_NAME),
        style = MaterialTheme.typography.itemName,
    )
    // 4.8: renaming is owner-only and hidden, not disabled, for anyone else (3.2). Empty means "unchanged",
    // so the field seeds itself from the active inventory the first time it is touched, like the display name.
    if (state.isOwner) {
        OutlinedTextField(
            value = state.inventoryNameDraft.ifEmpty { state.inventoryName.orEmpty() },
            onValueChange = vm::setInventoryName,
            label = { Text("Inventory name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_INVENTORY_NAME_FIELD),
        )
        FieldError(state, "name")
    }
    Text(state.role?.wire.orEmpty(), Modifier.testTag(Tags.SETTINGS_INVENTORY_ROLE))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(
            onClick = onMembers,
            modifier = Modifier.height(48.dp).testTag(Tags.SETTINGS_MEMBERS),
        ) { Text("Members & invites") }
        TextButton(
            onClick = onSwitch,
            modifier = Modifier.height(48.dp).testTag(Tags.SETTINGS_SWITCH),
        ) { Text("Switch inventory") }
    }
}

@Composable
private fun AccountSection(state: SettingsUiState, vm: SettingsViewModel) {
    Text(state.savedDisplayName, Modifier.testTag(Tags.SETTINGS_DISPLAY_NAME), style = MaterialTheme.typography.body)
    OutlinedTextField(
        value = state.displayName,
        onValueChange = vm::setDisplayName,
        label = { Text("Display name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_DISPLAY_NAME_FIELD),
    )
    FieldError(state, "display_name")
    OutlinedTextField(
        value = state.currentPassword,
        onValueChange = vm::setCurrentPassword,
        label = { Text("Current password") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_PASSWORD_CURRENT),
    )
    FieldError(state, "current_password")
    OutlinedTextField(
        value = state.newPassword,
        onValueChange = vm::setNewPassword,
        label = { Text("New password") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_PASSWORD_NEW),
    )
    FieldError(state, "new_password")
    if (state.passwordChanged) {
        Text("Password changed — your other devices were signed out", style = MaterialTheme.typography.bodySmall)
    }
    // 4.8: `DELETE /me` carries the current password, and the confirm itself is in the ThumbBar below.
    OutlinedTextField(
        value = state.deleteAccountPassword,
        onValueChange = vm::setDeleteAccountPassword,
        label = { Text("Password, to delete this account") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_DELETE_ACCOUNT_PASSWORD),
    )
    FieldError(state, "password")
}

@Composable
private fun FieldError(state: SettingsUiState, field: String) {
    val message = state.fieldErrors[field] ?: return
    Text(
        message,
        Modifier.testTag(Tags.settingsFieldError(field)),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun TokenSection(state: SettingsUiState, vm: SettingsViewModel) {
    Text("This account's devices", style = MaterialTheme.typography.titleMedium)
    state.tokens.forEach { token ->
        TokenRow(token, busy = state.busyTokenId == token.id, vm = vm)
    }
}

@Composable
private fun TokenRow(token: TokenDto, busy: Boolean, vm: SettingsViewModel) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).testTag(Tags.settingsToken(token.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (token.current) "${token.name} (this device)" else token.name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.body,
        )
        HoldToConfirm(
            onConfirmed = { vm.revokeToken(token.id) },
            modifier = Modifier.height(48.dp).testTag(Tags.settingsTokenRevoke(token.id)),
            enabled = !busy,
        ) { Text(if (token.current) "Sign out" else "Revoke") }
    }
}

@Composable
private fun PreferenceSection(state: SettingsUiState, vm: SettingsViewModel) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Haptics", Modifier.weight(1f), style = MaterialTheme.typography.body)
        Switch(
            checked = state.hapticsEnabled,
            onCheckedChange = vm::setHaptics,
            modifier = Modifier.testTag(Tags.SETTINGS_HAPTICS),
        )
    }
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Keep the screen on while scanning", Modifier.weight(1f), style = MaterialTheme.typography.body)
        Switch(
            checked = state.keepAwake,
            onCheckedChange = vm::setKeepAwake,
            modifier = Modifier.testTag(Tags.SETTINGS_KEEP_AWAKE),
        )
    }
}

@Composable
private fun SettingsBanner(state: SettingsUiState) {
    val error = state.error ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            state.errorMessage ?: error.message,
            Modifier.testTag(Tags.SETTINGS_ERROR),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.body,
        )
        Text(error.code, Modifier.testTag(Tags.SETTINGS_ERROR_CODE), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SettingsThumbBar(state: SettingsUiState, vm: SettingsViewModel) {
    ThumbBar {
        if (state.displayNameDirty) {
            Button(
                onClick = vm::saveDisplayName,
                enabled = !state.displayNameBusy,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.SETTINGS_DISPLAY_NAME_SAVE),
            ) { Text("Save name") }
        }
        if (state.passwordDirty) {
            Button(
                onClick = vm::savePassword,
                enabled = !state.passwordBusy,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.SETTINGS_PASSWORD_SAVE),
            ) { Text("Change password") }
        }
        if (state.inventoryNameDirty) {
            Button(
                onClick = vm::saveInventoryName,
                enabled = !state.inventoryNameBusy,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.SETTINGS_INVENTORY_NAME_SAVE),
            ) { Text("Save inventory name") }
        }
        HoldToConfirm(
            onConfirmed = vm::leave,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag(Tags.SETTINGS_LEAVE),
            enabled = !state.leaveBusy,
        ) { Text("Leave inventory") }
        // Owner only, and hidden for anyone else: deleting takes every item in the inventory with it (4.8).
        if (state.isOwner) {
            HoldToConfirm(
                onConfirmed = vm::deleteInventory,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag(Tags.SETTINGS_DELETE_INVENTORY),
                enabled = !state.deleteInventoryBusy,
            ) { Text("Delete this inventory and everything in it") }
        }
        Button(
            onClick = vm::signOut,
            enabled = !state.signOutBusy,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.SETTINGS_SIGN_OUT),
        ) { Text("Sign out") }
        // Composed only once the password is typed, so the row cannot be held by accident.
        if (state.deleteAccountPassword.isNotEmpty()) {
            HoldToConfirm(
                onConfirmed = vm::deleteAccount,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag(Tags.SETTINGS_DELETE_ACCOUNT),
                enabled = !state.deleteAccountBusy,
            ) { Text("Delete this account") }
        }
    }
}
```

- [ ] **Step 11: MembersScreen**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/MembersScreen.kt`. Compose 1.9 deprecates `LocalClipboardManager` in favour of the suspending `LocalClipboard` ("Use LocalClipboard instead which supports suspend functions"); the deprecation carries no level, so it is a warning and not an error, and `ClipboardManager.setText` is synchronous, which is what a Copy tap wants. Step 13's build prints that warning and still ends `BUILD SUCCESSFUL`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.platform.shareText
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.MembersUiState
import com.taldro.app.vm.MembersViewModel

@Composable
fun MembersScreen(vm: MembersViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    Column(modifier.fillMaxSize().testTag(Tags.MEMBERS_ROOT)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(state.inventoryName, style = MaterialTheme.typography.itemName)
            state.members.forEach { member -> MemberRow(member, state, vm) }
            if (state.isOwner) {
                HorizontalDivider()
                Text("Invites", style = MaterialTheme.typography.titleMedium)
                state.invites.forEach { invite -> InviteRow(invite, state, vm, clipboard) }
                state.newInvite?.let { invite -> NewCode(invite, clipboard) }
            }
        }
        MembersBanner(state)
        MembersThumbBar(state, vm)
    }
}

@Composable
private fun MemberRow(member: MemberDto, state: MembersUiState, vm: MembersViewModel) {
    // The signed-in user's own row carries no role chip and no Remove: leaving is Settings › Leave
    // inventory, the one path that runs the inventory-gone rule of 6.8. Hidden, not disabled (3.3).
    val admin = state.isOwner && member.userId != state.meUserId
    Row(
        Modifier.fillMaxWidth().testTag(Tags.membersRow(member.userId)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(member.displayName, style = MaterialTheme.typography.body)
            Text(member.email, style = MaterialTheme.typography.bodySmall)
        }
        if (admin) {
            TextButton(
                onClick = { vm.cycleRole(member.userId) },
                enabled = state.busyUserId == null,
                modifier = Modifier.height(48.dp).testTag(Tags.membersRole(member.userId)),
            ) { Text(member.role.value) }
            HoldToConfirm(
                onConfirmed = { vm.remove(member.userId) },
                modifier = Modifier.height(48.dp).testTag(Tags.membersRemove(member.userId)),
                enabled = state.busyUserId == null,
            ) { Text("Remove") }
        } else {
            Text(member.role.value, Modifier.testTag(Tags.membersRole(member.userId)))
        }
    }
}

@Composable
private fun InviteRow(invite: InviteDto, state: MembersUiState, vm: MembersViewModel, clipboard: ClipboardManager) {
    Row(
        Modifier.fillMaxWidth().testTag(Tags.membersInvite(invite.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                invite.code,
                Modifier.testTag(Tags.membersInviteCode(invite.id)),
                style = MaterialTheme.typography.tagMono,
            )
            Text(inviteSubtitle(invite), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(
            onClick = { clipboard.setText(AnnotatedString(invite.code)) },
            modifier = Modifier.height(48.dp).testTag(Tags.membersInviteCopy(invite.id)),
        ) { Text("Copy") }
        HoldToConfirm(
            onConfirmed = { vm.revokeInvite(invite.id) },
            modifier = Modifier.height(48.dp).testTag(Tags.membersInviteRevoke(invite.id)),
            enabled = state.busyInviteId == null,
        ) { Text("Revoke") }
    }
}

private fun inviteSubtitle(invite: InviteDto): String {
    val uses = invite.maxUses?.let { "${invite.uses}/$it uses" } ?: "${invite.uses} uses"
    val expiry = invite.expiresAt?.let { "expires $it" } ?: "no expiry"
    return "${invite.role.value} · $uses · $expiry"
}

@Composable
private fun NewCode(invite: InviteDto, clipboard: ClipboardManager) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            invite.code,
            Modifier.testTag(Tags.MEMBERS_NEW_CODE),
            style = MaterialTheme.typography.itemName,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                onClick = { clipboard.setText(AnnotatedString(invite.code)) },
                modifier = Modifier.height(48.dp).testTag(Tags.MEMBERS_NEW_CODE_COPY),
            ) { Text("Copy") }
            TextButton(
                onClick = { shareText(invite.code) },
                modifier = Modifier.height(48.dp).testTag(Tags.MEMBERS_NEW_CODE_SHARE),
            ) { Text("Share") }
        }
    }
}

@Composable
private fun MembersBanner(state: MembersUiState) {
    val error = state.error ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            state.errorMessage ?: error.message,
            Modifier.testTag(Tags.MEMBERS_ERROR),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.body,
        )
        Text(error.code, Modifier.testTag(Tags.MEMBERS_ERROR_CODE), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun MembersThumbBar(state: MembersUiState, vm: MembersViewModel) {
    if (!state.isOwner) return
    ThumbBar {
        if (state.composing) {
            TextButton(
                onClick = vm::cycleInviteRole,
                modifier = Modifier.height(48.dp).testTag(Tags.MEMBERS_INVITE_ROLE),
            ) { Text("Role: ${state.inviteRole.wire}") }
            OutlinedTextField(
                value = state.expiryHours,
                onValueChange = vm::setExpiryHours,
                label = { Text("Expires in hours (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.MEMBERS_INVITE_EXPIRY),
            )
            OutlinedTextField(
                value = state.maxUses,
                onValueChange = vm::setMaxUses,
                label = { Text("Max uses (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.MEMBERS_INVITE_MAX_USES),
            )
            Button(
                onClick = vm::createInvite,
                enabled = !state.creating,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.MEMBERS_INVITE_CONFIRM),
            ) { Text("Create invite") }
        } else {
            Button(
                onClick = vm::toggleCompose,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.MEMBERS_INVITE_CREATE),
            ) { Text("Create invite") }
        }
    }
}
```

- [ ] **Step 12: The two destinations, the way in from Scan, and keep-screen-on**

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, after `fun inventoriesViewModel()` (task 4), add the two factories the README's `di` block names, in the style of `signInViewModel()`:

```kotlin
    /** Settings (4.8). The version is read here, so the view model itself stays buildable in `commonTest`. */
    fun settingsViewModel(): SettingsViewModel =
        SettingsViewModel(
            session = session,
            account = account,
            inventories = inventories,
            active = activeInventory,
            preferences = preferences,
            baseUrl = baseUrl,
            version = appVersion(),
        )

    /** Members (4.9). */
    fun membersViewModel(): MembersViewModel =
        MembersViewModel(
            session = session,
            inventories = inventories,
            active = activeInventory,
        )
```

with the imports `com.taldro.app.platform.appVersion`, `com.taldro.app.vm.MembersViewModel` and `com.taldro.app.vm.SettingsViewModel`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, inside `MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator)` — task 7's signature, so `graph` and `navigator` are in scope in every destination — make three changes. First, next to the `active` and `notice` collectors at the top of its body:

```kotlin
    val keepAwake by graph.preferences.keepAwake.collectAsStateWithLifecycle()
```

Second, in the `composable<ScanRoute>` destination, give the `ScanScreen(...)` call the two arguments this task owns, after the ones already there. Task 7 left `onSettings` at its `{}` default, so `scan.settings` renders and does nothing until this line; any lambda tasks 10–12 already pass stays as it is:

```kotlin
                    onSettings = { navigator.openSettings() },
                    keepAwake = keepAwake,
```

Third, next to the existing `composable<InventoriesRoute>` block, add the two destinations:

```kotlin
            composable<SettingsRoute> {
                val settings = viewModel { graph.settingsViewModel() }
                SettingsScreen(
                    vm = settings,
                    onMembers = { navigator.openMembers() },
                    onSwitch = { navigator.openInventories() },
                    onLeft = { navigator.popToScan() },
                )
            }
            composable<MembersRoute> {
                val members = viewModel { graph.membersViewModel() }
                MembersScreen(vm = members)
            }
```

with the imports `com.taldro.app.ui.screens.MembersScreen` and `com.taldro.app.ui.screens.SettingsScreen`. `viewModel`, `collectAsStateWithLifecycle` and `getValue` are imported already, and the routes live in this package.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt`, turn task 7's hard-coded `KeepScreenOn(enabled = true)` into the setting. Add a last parameter to `ScanScreen`, after `onOpenItem`:

```kotlin
    keepAwake: Boolean = true,
```

make this the first statement of `ScanScreen`'s body, ahead of anything tasks 9 and 12 put there:

```kotlin
    // Keep the screen on while Scan is visible, in every mode it has (3.3); Settings owns the switch (4.8).
    KeepScreenOn(enabled = keepAwake)
```

and delete the two lines task 7 wrote at the top of `ScanIdleContent`:

```kotlin
    // Keep the screen on while Scan is visible; task 13 turns the setting into the argument (3.3).
    KeepScreenOn(enabled = true)
```

The call belongs to the wrapper because the wrapper is composed in every mode of `Scan` — idle, task 9's `Stowing` branch, task 12's camera panel — while `ScanIdleContent` is swapped out in Stow. `keepAwake` defaults to `true`, the setting's own default (3.3), so no other caller of `ScanScreen` changes; `ScanIdleContent`'s signature does not change at all, and `KeepScreenOn` is already imported.

Back from `Settings` goes to `Scan` and from `Members` to `Settings` through the system back button, which the `NavHost` already handles; neither screen composes a back control, so neither needs a testTag for one.

```bash
cd app
./gradlew --no-daemon :shared:compileDebugKotlinAndroid :shared:compileCommonMainKotlinMetadata \
  :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64
```

Expected: `BUILD SUCCESSFUL` for all four. They prove different things, and the last two are the ones this task needs: the metadata compile proves no JVM-only API leaked into `commonMain`, and the two Apple compiles are the only tasks anywhere that resolve `iosMain` actuals — so they, and nothing before them, prove that step 6's three `iosMain` actuals cover the three new `expect` declarations (`appVersion`, `shareText`, `lastBaseUrl`). A missing one, or one in a file outside `src/iosMain/`, fails here with *Expected lastBaseUrl has no actual declaration in module <commonMain> for Native* (the form task 3 records for `tokenStore`), while the metadata task, `mise run app:lint` and `mise run app:check` all stay green. The README's Global Constraints require a task that adds an `expect` or an `actual` to run these in its own gate, which is why tasks 3, 5 and 12 do. Both run on this Linux host — Kotlin/Native ships Linux-hosted prebuilt platform libraries for `ios_arm64` and `ios_simulator_arm64` — and if nothing has compiled an Apple target on this machine yet, the first of the two downloads the Kotlin/Native distribution into `~/.konan`, which takes a few minutes.

- [ ] **Step 13: Lints and the whole unit suite**

```bash
cd app
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
```

Expected: `BUILD SUCCESSFUL` twice. They are two invocations because `org.gradle.parallel=true` can schedule `ktlintCheck` before `ktlintFormat` rewrote a file, and `--no-build-cache` is on the format run because `org.gradle.caching=true` would otherwise let a cache hit restore `ktlintFormat` without rewriting one. No line in any file this task touches exceeds 120 characters — `app/.editorconfig` sets `max_line_length = 120` and ktlint applies it to `.kts` too. `SettingsViewModel`'s eight constructor parameters are over detekt's `constructorThreshold` of 7 (`app/config/detekt/detekt.yml` exempts only `@Composable` functions), which is what its `@Suppress("LongParameterList")` is for.

```bash
cd /home/schaurian/Sync/code/taldro/.claude/worktrees/app-13-settings-members
mise run app:test
```

Expected: `BUILD SUCCESSFUL`; every `commonTest` and `androidUnitTest` class of tasks 1–12 still green alongside the three new ones. `SessionTest` and `SignInViewModelTest` are the ones to watch: they drive `AppGraph.boot()` and `BaseUrl.set`, which step 6 changed, and they pass because `TestGraph`'s `LastBaseUrl.InMemory()` default reaches neither disk nor `PlatformContext`.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui app/shared/src/commonMain/kotlin/com/taldro/app/di
git commit -m "feat(app): settings and members screens"
```

- [ ] **Step 14: The logout flow**

Create `app/e2e/flows/12-logout.yaml` (spec 9.4, row `12`: sign in, `scan.settings`, `settings.signOut`, assert `signin.root`):

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml
- tapOn:
    id: "scan.settings"
- assertVisible:
    id: "settings.root"
- assertVisible:
    id: "settings.inventoryName"
- tapOn:
    id: "settings.signOut"
- assertVisible:
    id: "signin.root"
- assertNotVisible:
    id: "scan.root"
```

`settings.signOut` is a plain 56 dp button, not a `HoldToConfirm`: spec 3.3 lists purge, empty trash, delete photo, remove member, revoke token, trash with children, leave inventory and Switch-from-Stow as the hold actions, and sign-out is not among them. Every selector is an `id:`; the flow asserts no copy.

The two nodes it asserts on `Settings` and the one it taps are all on screen the moment the route opens: `settings.root` is the whole screen, `settings.inventoryName` is the **first** child of the scrolling column, and `settings.signOut` lives in the `ThumbBar` that owns the bottom 40 % (spec 3.3). `settings.version` is deliberately **not** asserted: it is the **last** child of that column, below the base URL, the two preference rows, one 48 dp row per signed-in token, three text fields and two dividers — well past the fold of the `taldro-e2e` viewport — and Maestro's `assertVisible` does not scroll (only `scrollUntilVisible` does), so asserting it fails this task's own gate. Spec 9.4 row 12 asserts `signin.root` and nothing else; task 14's `TestTagAuditTest` walks every route and is what covers the tags no flow reaches.

- [ ] **Step 15: Gate — `run.sh --flows 12`**

The runner boots the AVD itself and resolves the SDK through `lib.sh:ensure_sdk`; `.env.e2e` carries `TALDRO_E2E_BASE_URL=https://staging.api.taldro.com` and `TALDRO_E2E_SEED_TOKEN` (Bitwarden item "taldro staging seed owner", AI Access collection). The login shell here is fish, so the sourcing runs inside `bash -c`:

```bash
cd /home/schaurian/Sync/code/taldro/.claude/worktrees/app-13-settings-members
bash -c 'set -a; . .env.e2e; set +a; export RUN_ID=$(date -u +%Y%m%dT%H%M%SZ); echo "RUN_ID=$RUN_ID"; app/e2e/run.sh --flows 12'
```

Expected, in order: `[e2e] emulator emulator-5554 booted after <N>s` (or `[e2e] emulator emulator-5554 already running`), `[e2e] step 2: installDebug + connectedDebugAndroidTest on emulator-5554` with `:androidApp:installDebug` and `:androidApp:connectedDebugAndroidTest` `BUILD SUCCESSFUL`, `[e2e] step 3: seed.sh pass1` writing `app/e2e/out/<RUN_ID>/env.pass1`, then Maestro's summary for the single flow —

```
[Passed] 12-logout (…)
1/1 Flow Passed
```

— then `run <RUN_ID>: OK`, with `app/e2e/out/<RUN_ID>/` holding the Maestro report, the screenshots and `logcat.txt`. Pass 2 does not run: it triggers only when `--flows` names `07` or `08`.

If staging is down, the documented fallback is a local API (`docker compose -f compose.test.yml up -d`, `TALDRO_E2E_BASE_URL=http://10.0.2.2:8090`, the seed token from the bootstrap `POST /auth/register`); a gate run that way is reported as a local-API run in the PR, never as a staging run.

```bash
"$HOME/Android/Sdk/platform-tools/adb" shell pm list packages | grep com.taldro.app.debug
```

Expected: `package:com.taldro.app.debug` — the flow drove the debug build, as `appId` says.

```bash
git add app/e2e/flows/12-logout.yaml
git commit -m "test(app): logout flow"
git push -u origin app-13-settings-members
gh pr create --title "feat(app): settings and members" --body "$(cat <<'EOF'
Settings and Members (plan task 13).

**Does:** `SettingsViewModel` and `MembersViewModel`; `SettingsScreen` (inventory card with
Members & invites and Switch, display-name inline edit, change password with the token list
refetched afterwards, per-token Revoke with the current row acting as Sign out, haptics and
keep-screen-on, read-only server URL, Sign out, version; and, for an owner, the inventory name as
an inline edit with its own Save and **Delete this inventory and everything in it**, plus **Delete
this account** behind its own password field, for any role); `MembersScreen` (members with a role
chip and Remove for owners on every row but their own, invites with Copy and Revoke, Create invite with role, optional
expiry hours and optional max uses, the new code with Copy and Share); `InventoryRepository`
members and invites calls plus `rename` (`PATCH /inventories/{inv}`) and `delete`
(`DELETE /inventories/{inv}`); `AccountRepository` display name, password, tokens and
`deleteAccount` (`DELETE /me`); leave with
`last_owner` and the inventory-gone rule of 6.8, which the inventory delete goes through too, so
every endpoint spec 4.10 lists as reachable now has a control; the way in from Scan (`scan.settings` opens
Settings) and the keep-screen-on switch driving `KeepScreenOn` on Scan; the last used server
origin remembered as a preference of its own (`LastBaseUrl`, written from `BaseUrl.set`, read by
`AppGraph.boot`), so SignIn still prefills it after a sign-out and a restart (4.1) without
touching the `StoredSession` spec 6.2 pins; `app/e2e/flows/12-logout.yaml`.

**Verified:**
- `./gradlew --no-daemon :shared:testDebugUnitTest --tests '…SettingsViewModelTest' --tests '…MembersViewModelTest' --tests '…LastBaseUrlTest'` → BUILD SUCCESSFUL, 14 + 6 + 2 tests.
- `mise run app:test` → BUILD SUCCESSFUL.
- `./gradlew --no-daemon ktlintCheck detekt` → BUILD SUCCESSFUL.
- `./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64` → BUILD SUCCESSFUL: the three new `expect`s have their iOS actuals, which neither `app:lint` nor `app:check` checks.
- `app/e2e/run.sh --flows 12` against staging → `1/1 Flow Passed`, RUN_ID `<RUN_ID>`; screenshots from `app/e2e/out/<RUN_ID>/` attached.

**Deliberately left out:** the two scanner preferences are in memory (nothing in the design
persists them); `Session.user` keeps the pre-change display name until the next `restore()`, and only Settings
renders it; removing yourself is not a `Members` control (the caller's own row shows its role
only) because leaving must go through `Settings` › Leave inventory, the one path that runs the
inventory-gone rule of 6.8; `settings.version` is not asserted by `12-logout.yaml` (below the
fold, and `assertVisible` does not scroll) — task 14's audit covers it; Members has no Maestro
flow by design (spec 9.4 covers it with `commonTest`); the `SharedPreferences` and `NSUserDefaults`
actuals of `LastBaseUrl` have no automated test, as `appVersion` and `shareText` do not —
`LastBaseUrlTest` covers the behaviour over the in-memory implementation, and `12-logout.yaml`
cannot see it because the runner launches with a `base_url` extra, which outranks it.
EOF
)"
```

Expected: the PR URL. Then wait the checks out in the form CLAUDE.md names as the merge gate — the URL comes from `gh pr view`, so the line is runnable as written from the branch's worktree:

```bash
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
```

Expected: the `app` job green beside the existing jobs (`pr-title`, `workflows`, `api` and whatever the delivery plan has added). The task closes when that command reports every check passing and the gate of the README's task index row 13 is green: `SettingsViewModelTest`, `MembersViewModelTest` and `run.sh --flows 12`.

## Plan defects found

1. **The two scanner preferences are not persisted.** Spec 4.8 gives Settings `settings.haptics` and `settings.keepAwake`, and 3.3 says "keep the screen on while `Scan` is visible (setting, default on)", but nothing in the design asks for either to survive a restart, and neither of the two stores that do persist fits: the token store is spec 6.2's and `LastBaseUrl` (step 6) is spec 4.1's. `ScannerPreferences` therefore holds both in memory, and a restart puts them back to their defaults. The keep-awake value reaches the screen through `MainNavHost` into `ScanScreen`'s `KeepScreenOn(enabled = keepAwake)` (step 12), where task 7 left a hard-coded `true` for this task to replace.
2. **`FakeTaldroServer`'s model covers only part of what Settings and Members call.** Spec 12.1 enumerates the semantics the in-memory model implements (tags, cycle, trash, paging, lookups, `details.resource`, `updated_at`, the envelope); task 6's model answers the member list and `DELETE …/members/{user}` besides, but not `PATCH …/members/{user}`, the three invite routes, `PATCH /me`, `POST /me/password` or `/me/tokens`. This task therefore drives every route it tests with task 2's `respond` / `fail` canned bodies, which is sufficient for two view models but would not be for a repository-level test. Either say so in the Test harness interface or give the model those routes.
3. **Spec 4.1's "last used value" had nowhere to live.** The base URL field prefills "from the `base_url` launch extra in debug, else the last used value, else `https://api.taldro.com`", but the origin was `StoredSession.baseUrl` alone and `TokenStore.clear()` drops the whole record at sign-out (11.4), so a self-hoster retyped their server after every sign-out that outlived the process. Spec 6.2 pins `StoredSession` and `TokenStore` verbatim, so step 6 adds a preference of its own instead — `LastBaseUrl` in `platform`, written from `BaseUrl.set` and read by `AppGraph.boot`. Recorded since: spec 4.1 names the preference, spec 6.2 says the origin is not kept in the session record and why, spec 7.4 declares the seam beside `tokenStore()`, spec 7.5 notes the iOS actual is real already, spec 8's `platform/` block lists the file, spec 12.1 names `LastBaseUrlTest`, spec section 13 assigns all of it to this task, and the spec's chosen/rejected table records the rejected fourth `TokenStore` method; the README carries the seam in Global Constraints, its file structure, its `platform`, `di` and `TestGraph` blocks and its task-index row 13. Nothing is unrecorded.
4. **`Session` cannot be told about a changed user.** `Session.user` is a `StateFlow<UserDto?>` with no setter in the README's block, so after `PATCH /me` the session's copy is stale until the next `restore()`. `SettingsViewModel` keeps the `UserDto` the response returned. Either add `Session.applyUser(user: UserDto)` to Shared interfaces or record that the staleness is accepted because Settings is the only reader of `displayName`.
