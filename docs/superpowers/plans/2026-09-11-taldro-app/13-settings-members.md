# Task 13: Settings and Members

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/MembersViewModel.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/MembersScreen.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt`
- Create: `app/e2e/flows/12-logout.yaml`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt` (`setDisplayName`, `changePassword`, `tokens`, `revokeToken`), `app/shared/src/commonMain/kotlin/com/taldro/app/repo/InventoryRepository.kt` (`members`, `setRole`, `remove`, `invites`, `createInvite`, `revokeInvite`), `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Role.kt` (`toWire`, `toRole`), `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SystemSettings.kt` (`expect fun appVersion()`, `expect fun shareText(text)`), `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SystemSettings.android.kt` (both actuals), `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SystemSettings.ios.kt` (both actuals, so `compileCommonMainKotlinMetadata` still passes), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`val preferences`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (the Settings and Members constants and builders, appended to `all`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt` (the `SettingsRoute` and `MembersRoute` destinations)
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt` (+ canned member, invite, token and user bodies for the task-2 `FakeTaldroServer`), `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/MembersViewModelTest.kt`

**Interfaces:**
- Consumes (every name as the README's Shared interfaces and Test harness interface give it):
  - `net` (task 2): `TaldroClient.call { … }` over `GeneratedApis` — `account: AccountApi` (every `/me` route is tagged `account`; there is no `MeApi`) (`updateMe(UpdateMeRequest)`, `changePassword(ChangePasswordRequest)`, `listTokens()`, `revokeToken(id)`), `members: MembersApi` (`listMembers(inv)`, `updateMember(inv, user, RoleWrite)`, `removeMember(inv, user)`), `invites: InvitesApi` (`listInvites(inv)`, `createInvite(inv, InviteWrite)`, `revokeInvite(inv, id)`), `auth: AuthApi` (`logout()`, already called by task 3). The receiver names are whatever task 2 committed: `AccountRepository` already calls `me()` and `logout()`, so copy the receiver spelling out of that file. `ApiResult.Ok/Err`, `onErr`; `TaldroError.Validation(fields)`, `InvalidCredentials`, `LastOwner(inventoryIds)`, `NotFound(resource)`, `Forbidden`, `Network`, `Timeout`, `Server`, `BadRequest`, `code`; `ErrorParser.RESOURCE_INVENTORY`; `BaseUrl.value: StateFlow<String>`.
  - Generated models (task 2, the names pinned in the README's Global Constraints): `UserDto` (`id`, `email`, `displayName`), `TokenDto` (`id`, `name`, `createdAt`, `lastUsedAt`, `current`), `MemberDto` (`userId`, `email`, `displayName`, `role`, `joinedAt`), `InviteDto` (`id`, `code`, `role`, `expiresAt`, `maxUses`, `uses`, `createdAt`), `InventorySummary`, `UpdateMeRequest(displayName)`, `ChangePasswordRequest(currentPassword, newPassword)`, `RoleWrite(role)`, `InviteWrite(role, expiresInHours, maxUses)`, and the role enum `com.taldro.app.api.generated.models.Role` with its `value: String`. Where a generated name differs, the generator wins (Global Constraint) and only the import line changes: step 1 greps the committed client for all eight names, the package prefix and the receiver spellings — see Plan defects, item 6.
  - `auth` (tasks 3, 4): `Session` — `current: StateFlow<StoredSession?>` (`userId`), `user: StateFlow<UserDto?>`, `inventories: StateFlow<List<InventorySummary>>`, `notice`, `signOut(SignOutReason)`, `onInventoryGone(inventoryId)`; `SignOutReason.UserRequested`; `SessionNotice.AccessLost`; `ActiveInventory.current`, `.id`; `Role(VIEWER, EDITOR, OWNER)` with `wire`, `canEdit`, `isOwner`, `fromWire(wire)`, `InventorySummary.role()`, `InventorySummary?.isOwner`.
  - `repo` (tasks 3, 4): `AccountRepository(client)` — `logout()`, `me()`; `InventoryRepository(client, lists, active)` — `leave(userId)`.
  - `platform` (task 5): `Haptics.enabled`; `PlatformContext.context` (task 1).
  - `ui` (tasks 1, 7, 8) — the composables this task calls, with the signatures task 10's file fixed (the README's Shared interfaces do not fix them; Plan defects, item 2): `@Composable fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`; `@Composable fun HoldToConfirm(onConfirmed: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit)`; `object Tags` with `val all: List<String>`; `Typography.itemName`, `.body`, `.tagMono` (task 1).
  - `ui.nav` (task 3): `SettingsRoute`, `MembersRoute`, `InventoriesRoute`, `ScanRoute`; `Navigator.openMembers()`, `openInventories()`, `popToScan()`, `back()`; `TaldroNavHost`'s existing `composable<…>` blocks.
  - Test harness (tasks 2, 3, 6): `TestGraph(server, clock, scanner, haptics, tokenStore, scheduler, forceNoIndex)` with `graph`, `scope`, `session`, `active`, `tokenStore`, `server`, and `suspend fun signedIn(user, inventoryId)`; `FakeTaldroServer.addUser`, `addInventory`, `addMember`, `requests`, `clearRequests()`, `respond(method, path, status, body)`, `fail(method, pathPrefix, status, code, message, details, times)`; `FakeTokenStore.stored`.
  - Runner (tasks 1, 3, 4): `app/e2e/run.sh --flows 12`, `app/e2e/flows/subflows/sign-in.yaml`, the exports `BASE_URL`, `FORCE_NO_INDEX`, `E2E_EMAIL`, `E2E_PASSWORD`, `E2E_INVENTORY_ID`.
- Produces:
  - `package com.taldro.app.platform`: `class ScannerPreferences(haptics: Haptics)` — `hapticsEnabled: StateFlow<Boolean>`, `keepAwake: StateFlow<Boolean>`, `setHaptics(on)`, `setKeepAwake(on)`; `expect fun appVersion(): String`; `expect fun shareText(text: String)` and the two Android actuals.
  - `package com.taldro.app.auth`: `fun Role.toWire(): com.taldro.app.api.generated.models.Role`; `fun com.taldro.app.api.generated.models.Role.toRole(): Role`.
  - `package com.taldro.app.repo`: `AccountRepository.setDisplayName(name): ApiResult<UserDto>`, `.changePassword(current, new): ApiResult<Unit>`, `.tokens(): ApiResult<List<TokenDto>>`, `.revokeToken(id): ApiResult<Unit>`; `InventoryRepository.members(): ApiResult<List<MemberDto>>`, `.setRole(userId, role): ApiResult<MemberDto>`, `.remove(userId): ApiResult<Unit>`, `.invites(): ApiResult<List<InviteDto>>`, `.createInvite(role, expiresInHours: Int?, maxUses: Int?): ApiResult<InviteDto>`, `.revokeInvite(id): ApiResult<Unit>`.
  - `package com.taldro.app.vm`: `data class SettingsUiState` (with `displayNameDirty`, `passwordDirty`, `busy`); `sealed interface SettingsEvent { data object Left }`; `class SettingsViewModel(session, account, inventories, active, preferences, baseUrl, version, scope: CoroutineScope? = null) : ViewModel` — `state`, `events`, `setDisplayName`, `cancelDisplayName`, `saveDisplayName`, `setCurrentPassword`, `setNewPassword`, `cancelPassword`, `savePassword`, `refreshTokens`, `revokeToken`, `leave`, `signOut`, `setHaptics`, `setKeepAwake`, `clearError`; `data class MembersUiState`; `class MembersViewModel(session, inventories, active, scope: CoroutineScope? = null) : ViewModel` — `state`, `refresh`, `cycleRole`, `remove`, `toggleCompose`, `cycleInviteRole`, `setExpiryHours`, `setMaxUses`, `createInvite`, `revokeInvite`, `clearError`.
  - `package com.taldro.app.ui.screens`: `@Composable fun SettingsScreen(vm, onMembers, onSwitch, onLeft, modifier)`; `@Composable fun MembersScreen(vm, modifier)`.
  - `Tags`: `SETTINGS_ROOT`, `SETTINGS_INVENTORY_NAME`, `SETTINGS_INVENTORY_ROLE`, `SETTINGS_MEMBERS`, `SETTINGS_LEAVE`, `SETTINGS_SWITCH`, `SETTINGS_DISPLAY_NAME`, `SETTINGS_DISPLAY_NAME_FIELD`, `SETTINGS_DISPLAY_NAME_SAVE`, `SETTINGS_PASSWORD_CURRENT`, `SETTINGS_PASSWORD_NEW`, `SETTINGS_PASSWORD_SAVE`, `SETTINGS_HAPTICS`, `SETTINGS_KEEP_AWAKE`, `SETTINGS_BASE_URL`, `SETTINGS_SIGN_OUT`, `SETTINGS_VERSION`, `SETTINGS_ERROR`, `SETTINGS_ERROR_CODE`, `MEMBERS_ROOT`, `MEMBERS_INVITE_CREATE`, `MEMBERS_INVITE_ROLE`, `MEMBERS_INVITE_EXPIRY`, `MEMBERS_INVITE_MAX_USES`, `MEMBERS_INVITE_CONFIRM`, `MEMBERS_NEW_CODE`, `MEMBERS_NEW_CODE_COPY`, `MEMBERS_NEW_CODE_SHARE`, `MEMBERS_ERROR`, `MEMBERS_ERROR_CODE`; builders `settingsToken(id)`, `settingsTokenRevoke(id)`, `settingsFieldError(field)`, `membersRow(userId)`, `membersRole(userId)`, `membersRemove(userId)`, `membersInvite(id)`, `membersInviteCode(id)`, `membersInviteCopy(id)`, `membersInviteRevoke(id)`.
  - `di`: `AppGraph.preferences: ScannerPreferences`.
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
```

Expected: `.gitignore:<n>:/app/local.properties	app/local.properties` (it is never committed) and one commit — task 8 is merged. (The README's dependency line says "13 needs 7", which is wrong: every destructive control on these two screens is a `HoldToConfirm`, and that composable is task 8's. See Plan defects, item 1.)

`ANDROID_HOME` is not exported by any shell profile on this machine and `app/local.properties` is gitignored, so a fresh worktree has no SDK location until the `printf` above writes one; every Gradle invocation below fails with "SDK location not found" otherwise. Any direct `adb` call is addressed as `"$HOME/Android/Sdk/platform-tools/adb"`, never bare.

```bash
cd app && ./gradlew --no-daemon :shared:testDebugUnitTest && cd ..
```

Expected: `BUILD SUCCESSFUL`. If `api/openapi.json` changed since the last app task, run `mise run app:client` first and commit the diff as `chore(app): regenerate client from api/openapi.json`.

**The generated names this task compiles against.** Task 3 step 1 and task 4 step 1 each pin theirs with a grep block before writing a line, because the generator's names are not knowable from the plan; this task consumes more of them than either — four API receivers, ten operations, eight models — so pin them the same way:

```bash
cd /home/schaurian/Sync/code/taldro/.claude/worktrees/app-13-settings-members
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
grep -rhoE '(data )?class (UserDto|TokenDto|MemberDto|InviteDto)\b' "$GEN" | sort -u
grep -rhoE '(data )?class (UpdateMeRequest|ChangePasswordRequest|RoleWrite|InviteWrite|InventorySummary)\b' "$GEN" | sort -u
grep -rhoE 'class (AuthApi|AccountApi|MeApi|MembersApi|InvitesApi)\b' "$GEN" | sort -u
grep -rhoE 'suspend fun (updateMe|changePassword|listTokens|revokeToken|listMembers|updateMember|removeMember|listInvites|createInvite|revokeInvite)\(' "$GEN" | sort -u
grep -rhoE 'val (current|lastUsedAt|uses|maxUses|expiresInHours|userId): kotlin\.[A-Za-z]+\??' "$GEN" | sort -u
grep -rho 'package com.taldro.app.api.generated[.a-z]*' "$GEN" | sort -u
grep -nE 'val (auth|me|account|members|invites): ' app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt
grep -n 'import com.taldro.app.api.generated' \
  app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt \
  app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt
```

Expected, and what each line settles:

- **The four response models.** `UserDto`, `TokenDto`, `MemberDto`, `InviteDto` — utoipa names schemas after the Rust structs, task 4 step 1 records `UserDto` as fact and task 3 already carries it in `Session.user: StateFlow<UserDto?>`. Every code block below writes these four names unqualified. If the grep prints something else, that is the truth (Global Constraint) and only the import lines change.
- **The four request models and `InventorySummary`,** each once, under the names written throughout this file.
- **One `*Api` class per receiver:** `AccountApi` for the `/me` operations — the API tags them `account`, so `AccountApi` is pinned in the README's Global Constraints and there is no `MeApi`; plus `MembersApi`, `InvitesApi`, `AuthApi`.
- **The ten operations,** each once. These are the API's handler fn names (`update_me`, `change_password`, `list_tokens`, `revoke_token`, `list_members`, `update_member`, `remove_member`, `list_invites`, `create_invite`, `revoke_invite`), so they are the lowest-risk line here.
- **The field types the code blocks read:** `val current: kotlin.Boolean`, `val lastUsedAt: kotlin.String?`, `val uses: kotlin.Int`, `val maxUses: kotlin.Int?`, `val expiresInHours: kotlin.Long?` (`expires_in_hours` is `i64` in `api/src/inventories/invites.rs`; if it printed `kotlin.Int?`, drop step 5's `.toLong()`), `val userId: kotlin.String`.
- **The package prefix:** one line, either flat `com.taldro.app.api.generated` or nested `…generated.models` / `…generated.apis` — which is the layout task 2's step-1 listing expects and what task 3's `SessionTest` imports. The last two greps print the receiver property that carries the `/me` operations (`me` per task 2's `GeneratedApis`, `account` per task 3's step 1 — use the spelling `TaldroClient.kt` prints, which is the one `AccountRepository.me()` already calls) and the prefix the two already-merged files import with.

**The rule every code block below follows.** They write `UserDto`, `TokenDto`, `MemberDto`, `InviteDto` and `WireRole` unqualified in about twenty places — signatures, state fields, composable parameters. The first four are the generated names themselves and take a plain import; only the role enum is aliased, because `com.taldro.app.auth.Role` already owns that name in every one of these files:

```kotlin
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.Role as WireRole
```

Write the prefix and the names the greps printed: drop `models.` if the layout is flat, and add an `as` clause for any model the generator emitted under a different name. `InventorySummary`, `UpdateMeRequest`, `ChangePasswordRequest`, `RoleWrite` and `InviteWrite` are used under their own names and take the prefix only. Record what the greps printed in the PR description, as task 2's PR did (Global Constraint: where this plan and the generated client disagree, the generated client is right; Plan defects, item 6).

- [ ] **Step 2: Failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt`. Task 2's `FakeTaldroServer` answers `respond`-registered routes with canned bodies; its in-memory model (task 6) covers items, tags, trash, lookups and `GET /inventories`, and never covers members, invites or `/me/tokens` (Plan defects, item 5), so this task drives those six routes with canned bodies. Every name here is distinct from task 4's `fake/Bodies.kt` so the two files can share the package.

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

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt`:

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
import kotlinx.coroutines.launch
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
        advanceUntilIdle()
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
        advanceUntilIdle()

        assertEquals("must be 8 to 128 characters", vm.state.value.fieldErrors["new_password"])
        assertEquals("validation_failed", vm.state.value.error?.code)
        assertEquals("short", vm.state.value.newPassword, "a rejected change keeps what was typed")
        assertEquals(listOf("/me/password"), g.server.requests.map { it.path }, "no refetch after a failure")

        g.server.clearRequests()
        g.server.respond("POST", "/me/password", 204, null)
        g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
        vm.setNewPassword("a longer password")
        vm.savePassword()
        advanceUntilIdle()

        assertTrue(vm.state.value.passwordChanged)
        assertEquals("", vm.state.value.newPassword)
        assertEquals("", vm.state.value.currentPassword)
        assertTrue(vm.state.value.fieldErrors.isEmpty())
        assertEquals(listOf("t-1"), vm.state.value.tokens.map { it.id }, "the server revoked every other token")
        assertEquals(listOf("/me/password", "/me/tokens"), g.server.requests.map { it.path })
    }

    @Test
    fun a_wrong_current_password_lands_on_its_field_and_never_signs_out() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
        val vm = settings(g)
        advanceUntilIdle()

        g.server.fail("POST", "/me/password", 401, "invalid_credentials")
        vm.setCurrentPassword("wrong")
        vm.setNewPassword("a longer password")
        vm.savePassword()
        advanceUntilIdle()

        assertEquals("Current password is wrong", vm.state.value.fieldErrors["current_password"])
        assertEquals("invalid_credentials", vm.state.value.error?.code)
        assertFalse(vm.state.value.passwordChanged)
        assertTrue(g.session.current.value != null, "invalid_credentials never signs out (11.4)")
    }

    @Test
    fun the_display_name_saves_once_and_reports_its_field_error() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        advanceUntilIdle()

        g.server.clearRequests()
        g.server.fail("PATCH", "/me", 422, "validation_failed", details = fieldDetails("display_name" to "is required"))
        vm.setDisplayName("")
        vm.saveDisplayName()
        advanceUntilIdle()
        assertEquals("is required", vm.state.value.fieldErrors["display_name"])

        g.server.respond("PATCH", "/me", 200, userBody(owner.id, owner.email, "New Name"))
        vm.setDisplayName(" New Name ")
        vm.saveDisplayName()
        advanceUntilIdle()

        assertEquals("New Name", vm.state.value.savedDisplayName)
        assertEquals("New Name", vm.state.value.displayName)
        assertFalse(vm.state.value.displayNameDirty)
        assertEquals(listOf("/me", "/me"), g.server.requests.map { it.path }, "one PATCH per save, no refetch")
        assertEquals("New Name", g.server.requests.last().body?.fieldText("display_name"), "the trimmed name")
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
        advanceUntilIdle()

        g.server.clearRequests()
        g.server.respond("DELETE", "/me/tokens/t-2", 204, null)
        g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
        vm.revokeToken("t-2")
        advanceUntilIdle()

        assertEquals(listOf("t-1"), vm.state.value.tokens.map { it.id })
        assertNull(vm.state.value.busyTokenId)
        assertEquals(listOf("/me/tokens/t-2", "/me/tokens"), g.server.requests.map { it.path })
        assertEquals(listOf("DELETE", "GET"), g.server.requests.map { it.method })
    }

    @Test
    fun revoking_the_current_token_signs_out_instead_of_deleting_it() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
        val vm = settings(g)
        advanceUntilIdle()

        g.server.clearRequests()
        g.server.respond("POST", "/auth/logout", 204, null)
        vm.revokeToken("t-1")
        advanceUntilIdle()

        assertEquals(listOf("/auth/logout"), g.server.requests.map { it.path })
        assertNull(g.session.current.value)
        assertNull(g.tokenStore.stored)
    }

    @Test
    fun sign_out_wipes_the_session_even_when_logout_fails() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        advanceUntilIdle()

        g.server.clearRequests()
        g.server.fail("POST", "/auth/logout", 500, "internal")
        vm.signOut()
        advanceUntilIdle()

        assertEquals(listOf("/auth/logout"), g.server.requests.map { it.path }, "best effort, once")
        assertNull(g.session.current.value)
        assertNull(g.tokenStore.stored)
        assertNull(g.active.current.value)
    }

    @Test
    fun leave_refused_by_last_owner_names_the_inventories_and_changes_nothing() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val garage = g.server.addInventory("Garage", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        advanceUntilIdle()

        g.server.fail(
            "DELETE",
            "/inventories/${home.id}/members/${owner.id}",
            409,
            "last_owner",
            details = inventoryIdsDetails(home.id, garage.id),
        )
        vm.leave()
        advanceUntilIdle()

        val error = assertIs<TaldroError.LastOwner>(vm.state.value.error)
        assertEquals(listOf(home.id, garage.id), error.inventoryIds)
        assertEquals("last_owner", error.code)
        val message = vm.state.value.errorMessage.orEmpty()
        assertContains(message, "Home")
        assertContains(message, "Garage")
        assertEquals(home.id, g.active.id, "a refused leave keeps the active inventory")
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
        advanceUntilIdle()

        g.server.respond("DELETE", "/inventories/${home.id}/members/${owner.id}", 204, null)
        g.server.respond("GET", "/inventories", 200, summaries(garage))
        vm.leave()
        advanceUntilIdle()

        assertEquals(listOf(SettingsEvent.Left), events)
        assertEquals(garage.id, g.active.id, "one inventory left, so 6.8 phase three selects it")
        assertIs<com.taldro.app.auth.SessionNotice.AccessLost>(g.session.notice.value)
        assertNull(vm.state.value.error)
    }

    @Test
    fun the_two_scanner_preferences_toggle_their_backing_state() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        val vm = settings(g)
        advanceUntilIdle()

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
    }
}

/** `Recorded.body` is the request JSON; this reads one string field out of it. */
private fun kotlinx.serialization.json.JsonElement.fieldText(name: String): String? =
    (this as? kotlinx.serialization.json.JsonObject)
        ?.get(name)
        ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
        ?.content
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/MembersViewModelTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.auth.Role
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.fake.inviteBody
import com.taldro.app.fake.memberBody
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
        advanceUntilIdle()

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
        advanceUntilIdle()

        g.server.clearRequests()
        g.server.respond(
            "PATCH",
            "/inventories/${home.id}/members/${mate.id}",
            200,
            memberBody(mate.id, mate.email, "owner"),
        )
        vm.cycleRole(mate.id)
        advanceUntilIdle()

        assertEquals(listOf("/inventories/${home.id}/members/${mate.id}"), g.server.requests.map { it.path })
        assertEquals(listOf("PATCH"), g.server.requests.map { it.method })
        val sent = g.server.requests.last().body as JsonObject
        assertEquals("owner", (sent["role"] as JsonPrimitive).content)
        assertEquals("owner", vm.state.value.members.first { it.userId == mate.id }.role.value)
        assertNull(vm.state.value.busyUserId)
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
        advanceUntilIdle()

        g.server.respond("DELETE", "/inventories/${home.id}/members/${mate.id}", 204, null)
        vm.remove(mate.id)
        advanceUntilIdle()

        assertEquals(listOf(owner.id), vm.state.value.members.map { it.userId })
        assertNull(vm.state.value.error)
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
        advanceUntilIdle()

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
        advanceUntilIdle()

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
        advanceUntilIdle()

        g.server.clearRequests()
        g.server.respond("DELETE", "/inventories/${home.id}/invites/i-1", 204, null)
        vm.revokeInvite("i-1")
        advanceUntilIdle()

        assertEquals(listOf("/inventories/${home.id}/invites/i-1"), g.server.requests.map { it.path })
        assertEquals(listOf("i-2"), vm.state.value.invites.map { it.id })
        assertNull(vm.state.value.busyInviteId)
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
        advanceUntilIdle()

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
    }
}
```

- [ ] **Step 3: Run to verify failure**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.vm.SettingsViewModelTest' \
  --tests 'com.taldro.app.vm.MembersViewModelTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with
`e: … SettingsViewModelTest.kt:… Unresolved reference 'SettingsViewModel'` and
`e: … MembersViewModelTest.kt:… Unresolved reference 'MembersViewModel'`, plus
`Unresolved reference 'preferences'` on `g.graph.preferences`.

- [ ] **Step 4: testTags**

Append to `object Tags` in `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, before `val all`:

```kotlin
    const val SETTINGS_ROOT = "settings.root"
    const val SETTINGS_INVENTORY_NAME = "settings.inventoryName"
    const val SETTINGS_INVENTORY_ROLE = "settings.inventoryRole"
    const val SETTINGS_MEMBERS = "settings.members"
    const val SETTINGS_LEAVE = "settings.leave"
    const val SETTINGS_SWITCH = "settings.switch"
    const val SETTINGS_DISPLAY_NAME = "settings.displayName"
    const val SETTINGS_DISPLAY_NAME_FIELD = "settings.displayNameField"
    const val SETTINGS_DISPLAY_NAME_SAVE = "settings.displayNameSave"
    const val SETTINGS_PASSWORD_CURRENT = "settings.passwordCurrent"
    const val SETTINGS_PASSWORD_NEW = "settings.passwordNew"
    const val SETTINGS_PASSWORD_SAVE = "settings.passwordSave"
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

and extend `val all` with the thirty new constants (builders are not listed, per task 1's comment):

```kotlin
    val all: List<String> = listOf(
        // … every constant tasks 1–12 already listed, unchanged …
        SETTINGS_ROOT, SETTINGS_INVENTORY_NAME, SETTINGS_INVENTORY_ROLE, SETTINGS_MEMBERS,
        SETTINGS_LEAVE, SETTINGS_SWITCH, SETTINGS_DISPLAY_NAME, SETTINGS_DISPLAY_NAME_FIELD,
        SETTINGS_DISPLAY_NAME_SAVE, SETTINGS_PASSWORD_CURRENT, SETTINGS_PASSWORD_NEW,
        SETTINGS_PASSWORD_SAVE, SETTINGS_HAPTICS, SETTINGS_KEEP_AWAKE, SETTINGS_BASE_URL,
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

Expected: `BUILD SUCCESSFUL` — the thirty constants and the ten builders compile.

Task 1's `TagsTest` cannot run here, and `--tests 'com.taldro.app.ui.TagsTest'` would not make it: `--tests` filters *execution*, not *compilation*, so `:shared:testDebugUnitTest` still runs `:shared:compileDebugUnitTestKotlinAndroid` over the whole `commonTest` source set — including step 2's two files, which do not compile until `SettingsViewModel` (step 7), `MembersViewModel` (step 8) and `AppGraph.preferences` (step 6) exist. That is exactly the failure step 3 just asserted, so the gate here would print step 3's errors, not `BUILD SUCCESSFUL`. `compileDebugKotlinAndroid` touches `commonMain` only. `TagsTest` re-checks convention and uniqueness over the grown list in step 9, which runs it beside the two new classes once the test source set compiles.

- [ ] **Step 5: Role conversion and the repository calls**

Append to `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Role.kt` (task 4). `WireRole` is the generated role enum; only this import moves if task 2 recorded a different generated name:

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
        client.call { me.updateMe(UpdateMeRequest(displayName = name.trim())) }

    /** `POST /me/password`; on success the server revoked every other token, so the caller refetches. */
    suspend fun changePassword(current: String, new: String): ApiResult<Unit> =
        client.call {
            me.changePassword(ChangePasswordRequest(currentPassword = current, newPassword = new))
        }

    /** `GET /me/tokens`; exactly one entry carries `current = true`. */
    suspend fun tokens(): ApiResult<List<TokenDto>> = client.call { me.listTokens() }

    /** `DELETE /me/tokens/{id}`. Revoking the current token is a sign-out and never comes here. */
    suspend fun revokeToken(id: String): ApiResult<Unit> = client.call { me.revokeToken(id) }
```

with the imports `com.taldro.app.api.generated.models.ChangePasswordRequest`, `.TokenDto`, `.UpdateMeRequest`, `.UserDto`.

Append to `app/shared/src/commonMain/kotlin/com/taldro/app/repo/InventoryRepository.kt` (task 4), inside the class. Task 4 already declares a private helper that turns a 404 naming the inventory into `active.reportGone(inv)`; if it does, call that one and delete `reportGone` below — two identical private helpers in one file is a redeclaration error:

```kotlin
    /** `GET /inventories/{inv}/members` — viewer and up (API section 7). */
    suspend fun members(): ApiResult<List<MemberDto>> {
        val inv = active.id ?: return noActiveInventory()
        return client.call { members.listMembers(inv) }.reportGone(inv)
    }

    /** `PATCH /inventories/{inv}/members/{user}` — owner only; 409 `last_owner` on demoting the last owner. */
    suspend fun setRole(userId: String, role: Role): ApiResult<MemberDto> {
        val inv = active.id ?: return noActiveInventory()
        return client.call { members.updateMember(inv, userId, RoleWrite(role = role.toWire())) }.reportGone(inv)
    }

    /** `DELETE /inventories/{inv}/members/{user}` — owner, or self (`leave`). */
    suspend fun remove(userId: String): ApiResult<Unit> {
        val inv = active.id ?: return noActiveInventory()
        return client.call { members.removeMember(inv, userId) }.reportGone(inv)
    }

    /** `GET /inventories/{inv}/invites` — owner only; the screen asks only when the role is owner. */
    suspend fun invites(): ApiResult<List<InviteDto>> {
        val inv = active.id ?: return noActiveInventory()
        return client.call { invites.listInvites(inv) }.reportGone(inv)
    }

    /** `POST /inventories/{inv}/invites`; `expires_in_hours` 1…8760 and `max_uses` 1…1000 when given. */
    suspend fun createInvite(role: Role, expiresInHours: Int?, maxUses: Int?): ApiResult<InviteDto> {
        val inv = active.id ?: return noActiveInventory()
        val body = InviteWrite(
            role = role.toWire(),
            expiresInHours = expiresInHours?.toLong(),
            maxUses = maxUses,
        )
        return client.call { invites.createInvite(inv, body) }.reportGone(inv)
    }

    /** `DELETE /inventories/{inv}/invites/{id}`. */
    suspend fun revokeInvite(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noActiveInventory()
        return client.call { invites.revokeInvite(inv, id) }.reportGone(inv)
    }

    /** 6.8: a 404 whose `details.resource` names the inventory kind starts the inventory-gone rule. */
    private fun <T> ApiResult<T>.reportGone(inv: String): ApiResult<T> = onErr { error ->
        if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
            active.reportGone(inv)
        }
    }

    /** Settings and Members are only reachable with an inventory selected; this is the impossible branch. */
    private fun <T> noActiveInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(status = null, message = "No inventory is selected", requestId = null))
```

with the imports `com.taldro.app.api.generated.models.InviteDto`, `.InviteWrite`, `.MemberDto`, `.RoleWrite`, `com.taldro.app.auth.toWire`, `com.taldro.app.net.ErrorParser`, `com.taldro.app.net.TaldroError`, `com.taldro.app.net.onErr`.

`expires_in_hours` is `i64` in the API (`api/src/inventories/invites.rs`), so the generated field is `Long?`; drop the `.toLong()` if the generator emitted `Int?`.

- [ ] **Step 6: Preferences, version and share seams, graph wiring**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt`:

```kotlin
package com.taldro.app.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The two scanner preferences of Settings (spec 4.8): haptics and keep-screen-on.
 * In memory for v1 — nothing in the design persists them and the only persistent store is the token store.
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

Every `expect` in `commonMain` needs an iOS actual or `:shared:compileCommonMainKotlinMetadata` fails with *expected declaration has no actual declaration in module*, and that task is what `mise run app:lint` and the CI `app` job run (the README's "`src/iosMain/` empty in v1" is about screens, not seams: task 5's `openNfcSystemSettings`, `openAppSystemSettings` and `deviceModel` already have iOS actuals). Append to `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SystemSettings.ios.kt` — the file task 5 created for exactly that reason; if task 5 named it differently, append to the file that holds `actual fun deviceModel()`:

```kotlin
actual fun appVersion(): String =
    NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "unknown"

/** iOS ships in a later version (spec 7.5); a UIActivityViewController needs a root view
 *  controller `shared` does not hold, and no iOS screen calls this yet. */
actual fun shareText(text: String) = Unit
```

with the import `platform.Foundation.NSBundle`. Step 9's `git add` stages `app/shared/src/iosMain` for exactly this file; without it the tree compiles and `main` does not.

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, after the `val haptics: Haptics` property (the last of the seam properties, so the construction order of section 8 is untouched), add:

```kotlin
    /** Scanner preferences (task 13); in memory, built over the haptics seam. */
    val preferences: ScannerPreferences = ScannerPreferences(haptics)
```

with the import `com.taldro.app.platform.ScannerPreferences`.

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
    val busy: Boolean
        get() = displayNameBusy || passwordBusy || tokensLoading || leaveBusy || signOutBusy || busyTokenId != null
}

sealed interface SettingsEvent {
    /** The leave call succeeded; the screen pops to Scan and 6.8 takes over from there. */
    data object Left : SettingsEvent
}

/** Spec 4.8. Every mutating control is hidden for a role that may not use it; the view model refuses anyway. */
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

    /** `POST /auth/logout` best effort, then the wipe of 11.4. */
    fun signOut() {
        if (mutable.value.signOutBusy) return
        work.launch {
            mutable.update { it.copy(signOutBusy = true) }
            account.logout()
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
            fieldErrors = fieldErrors + ("current_password" to "Current password is wrong"),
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
        val MAPPED_FIELDS = setOf("display_name", "current_password", "new_password")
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
  --tests 'com.taldro.app.ui.TagsTest'
```

Expected: `BUILD SUCCESSFUL`; 15 tests pass (9 in `SettingsViewModelTest`, 6 in `MembersViewModelTest`) plus task 1's `TagsTest` cases over the list step 4 grew — the run step 4 could not do, because only now does the whole `commonTest` source set compile.

```bash
grep -h -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.vm.SettingsViewModelTest.xml \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.vm.MembersViewModelTest.xml \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.ui.TagsTest.xml
```

Expected: `tests="9" skipped="0" failures="0" errors="0"`, `tests="6" skipped="0" failures="0" errors="0"`, and a third line whose `tests="…"` is whatever tasks 1 and 8 left in `TagsTest` (four cases as the plan stands — this task writes none) with `failures="0" errors="0"`.

```bash
cd /home/schaurian/Sync/code/taldro/.claude/worktrees/app-13-settings-members
git add app/shared/src/commonTest app/shared/src/commonMain/kotlin/com/taldro/app/vm \
  app/shared/src/commonMain/kotlin/com/taldro/app/repo app/shared/src/commonMain/kotlin/com/taldro/app/auth \
  app/shared/src/commonMain/kotlin/com/taldro/app/platform app/shared/src/androidMain app/shared/src/iosMain \
  app/shared/src/commonMain/kotlin/com/taldro/app/di app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt
git status --porcelain app/shared/src/iosMain
git commit -m "feat(app): settings and members view models, account and member repository calls"
```

`app/shared/src/iosMain` is in that list because step 6's two iOS actuals live there and no other step stages it: step 13 adds `…/commonMain/…/ui` and step 15 the flow. `git status --porcelain` must print `A  app/shared/src/iosMain/kotlin/com/taldro/app/platform/SystemSettings.ios.kt` (or `M `, if task 5's file already held `deviceModel`) before the commit — step 12's `compileCommonMainKotlinMetadata` compiles the **working tree**, so an unstaged actual is invisible locally and reaches `main` as `expected declaration has no actual declaration in module` for both new `expect`s.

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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
    val state by vm.state.collectAsState()
    LaunchedEffect(vm) {
        vm.events.collect { event -> if (event is SettingsEvent.Left) onLeft() }
    }
    Column(modifier.fillMaxSize().testTag(Tags.SETTINGS_ROOT)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InventoryCard(state, onMembers, onSwitch)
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
private fun InventoryCard(state: SettingsUiState, onMembers: () -> Unit, onSwitch: () -> Unit) {
    Text(
        state.inventoryName.orEmpty(),
        Modifier.testTag(Tags.SETTINGS_INVENTORY_NAME),
        style = MaterialTheme.typography.itemName,
    )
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
        HoldToConfirm(
            onConfirmed = vm::leave,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag(Tags.SETTINGS_LEAVE),
            enabled = !state.leaveBusy,
        ) { Text("Leave inventory") }
        Button(
            onClick = vm::signOut,
            enabled = !state.signOutBusy,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.SETTINGS_SIGN_OUT),
        ) { Text("Sign out") }
    }
}
```

- [ ] **Step 11: MembersScreen**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/MembersScreen.kt`:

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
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
    val state by vm.state.collectAsState()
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

- [ ] **Step 12: The two destinations**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, next to the existing `composable<InventoriesRoute>` block, add:

```kotlin
        composable<SettingsRoute> {
            val settings = viewModel {
                SettingsViewModel(
                    session = graph.session,
                    account = graph.account,
                    inventories = graph.inventories,
                    active = graph.activeInventory,
                    preferences = graph.preferences,
                    baseUrl = graph.baseUrl,
                    version = appVersion(),
                )
            }
            SettingsScreen(
                vm = settings,
                onMembers = { navigator.openMembers() },
                onSwitch = { navigator.openInventories() },
                onLeft = { navigator.popToScan() },
            )
        }
        composable<MembersRoute> {
            val members = viewModel {
                MembersViewModel(
                    session = graph.session,
                    inventories = graph.inventories,
                    active = graph.activeInventory,
                )
            }
            MembersScreen(vm = members)
        }
```

with the imports `androidx.lifecycle.viewmodel.compose.viewModel`, `com.taldro.app.platform.appVersion`, `com.taldro.app.ui.screens.MembersScreen`, `com.taldro.app.ui.screens.SettingsScreen`, `com.taldro.app.vm.MembersViewModel`, `com.taldro.app.vm.SettingsViewModel`. `graph` and `navigator` are the parameters `TaldroNavHost` already takes (task 3); use its spelling.

Back from `Settings` goes to `Scan` and from `Members` to `Settings` through the system back button, which the `NavHost` already handles; neither screen composes a back control, so neither needs a testTag for one.

```bash
cd app
./gradlew --no-daemon :shared:compileDebugKotlinAndroid :shared:compileCommonMainKotlinMetadata
```

Expected: `BUILD SUCCESSFUL` for both. The iOS compile is what proves no JVM-only API leaked into `commonMain` and that step 6's two `iosMain` actuals cover the two new `expect` declarations; `expected declaration has no actual declaration in module` here means one of them is missing or sits in a file outside `src/iosMain/`.

- [ ] **Step 13: Lints and the whole unit suite**

```bash
cd app
./gradlew --no-daemon ktlintFormat
./gradlew --no-daemon ktlintCheck detekt
```

Expected: `BUILD SUCCESSFUL` twice (they are two invocations because `org.gradle.parallel=true` can schedule `ktlintCheck` before `ktlintFormat` rewrote a file). No line in any file this task touches exceeds 120 characters — `app/.editorconfig` sets `max_line_length = 120` and ktlint applies it to `.kts` too.

```bash
cd /home/schaurian/Sync/code/taldro/.claude/worktrees/app-13-settings-members
mise run app:test
```

Expected: `BUILD SUCCESSFUL`; every `commonTest` and `androidUnitTest` class of tasks 1–12 still green alongside the two new ones.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui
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

Expected, in order: `boot: emulator taldro-e2e ready`, `:androidApp:installDebug` and `:androidApp:connectedDebugAndroidTest` `BUILD SUCCESSFUL`, `seed: pass1 …` writing `app/e2e/out/<RUN_ID>/env.pass1`, then Maestro's summary for the single flow —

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
keep-screen-on, read-only server URL, Sign out, version); `MembersScreen` (members with a role
chip and Remove for owners on every row but their own, invites with Copy and Revoke, Create invite with role, optional
expiry hours and optional max uses, the new code with Copy and Share); `InventoryRepository`
members and invites calls; `AccountRepository` display name, password and tokens; leave with
`last_owner` and the inventory-gone rule of 6.8; `app/e2e/flows/12-logout.yaml`.

**Verified:**
- `./gradlew --no-daemon :shared:testDebugUnitTest --tests '…SettingsViewModelTest' --tests '…MembersViewModelTest'` → BUILD SUCCESSFUL, 9 + 6 tests.
- `mise run app:test` → BUILD SUCCESSFUL.
- `./gradlew --no-daemon ktlintCheck detekt` → BUILD SUCCESSFUL.
- `app/e2e/run.sh --flows 12` against staging → `1/1 Flow Passed`, RUN_ID `<RUN_ID>`; screenshots from `app/e2e/out/<RUN_ID>/` attached.

**Deliberately left out:** the two scanner preferences are in memory (nothing in the design
persists them) and `KeepScreenOn` still has no call site — see Plan defects in the task file;
`Session.user` keeps the pre-change display name until the next `restore()`, and only Settings
renders it; removing yourself is not a `Members` control (the caller's own row shows its role
only) because leaving must go through `Settings` › Leave inventory, the one path that runs the
inventory-gone rule of 6.8; `settings.version` is not asserted by `12-logout.yaml` (below the
fold, and `assertVisible` does not scroll) — task 14's audit covers it; Members has no Maestro
flow by design (spec 9.4 covers it with `commonTest`).
EOF
)"
```

Expected: the PR URL. The task closes when the gate of the README's task index row 13 is green: `SettingsViewModelTest`, `MembersViewModelTest` and `run.sh --flows 12`.

## Plan defects found

1. **Task 13 depends on task 8, not task 7.** The README's dependency line ("13 needs 7 … 13 beside 8–12") and spec 13's ("13 needs 7 (its screens are reached through `Scan`'s `ThumbBar`)") are both wrong: spec 3.3 makes *leave inventory*, *remove member* and *revoke token* `HoldToConfirm`, and `components/HoldToConfirm.kt` is delivered by task 8 (README file structure and task-index row 8). Correct to "13 needs 8" and "13 can run beside 9–12".
2. **The `ui.components` signatures are not fixed anywhere.** `ThumbBar`, `HoldToConfirm`, `ErrorBanner`, `ProgressHairline` are named in the README's file structure but have no entry in Shared interfaces, so tasks 10, 11, 12 and 13 each assume a signature independently (task 10's file already recorded this). Add a `ui.components` block to Shared interfaces with the four signatures.
3. **Nothing owns the keep-screen-on preference or calls `KeepScreenOn`.** Spec 4.8 gives Settings a `settings.keepAwake` toggle and 3.3 says "keep the screen on while `Scan` is visible (setting, default on)", but no task in the README creates a holder, `AppGraph` has no property for it, and task 5's `KeepScreenOn` composable has no named call site. This task creates `platform/ScannerPreferences.kt` and `AppGraph.preferences` because the toggle must move something real; the README should list the file and assign `KeepScreenOn(preferences.keepAwake)` to task 7's `ScanScreen`/`TaldroApp`. The preference is in memory — no task persists it and the only persistent store in the design is the token store.
4. **`settings.version` and `members.newCodeShare` have no seam.** Neither the app version nor a share sheet is reachable from `commonMain`. This task adds `expect fun appVersion(): String` and `expect fun shareText(text: String)` to `platform/SystemSettings.kt` (task 5's file, already merged) with Android actuals; the README's file-structure comment for `SystemSettings.kt` should name them alongside `openNfcSystemSettings`, `openAppSystemSettings` and `deviceModel`.
5. **`FakeTaldroServer` never covers members, invites or `/me/tokens`.** Spec 12.1 enumerates the semantics the in-memory model implements (tags, cycle, trash, paging, lookups, `details.resource`, `updated_at`, the envelope) and none of the three appear; the README assigns the model to task 6, whose gate names none of them either. This task therefore drives those six routes with task 2's `respond` / `fail` canned bodies, which is sufficient for two view models but would not be for a repository-level test. Either say so in the Test harness interface or assign the routes to task 6.
6. **`GeneratedApis.me: MeApi` and the README's four short model names are not what the generator emits; the README now pins the real ones (`AccountApi`, `MemberDto`, `InviteDto`, `TokenDto`, `UserDto`).** The API tags `/me`, `/me/password` and `/me/tokens` `account` (`#[utoipa::path(… tag = "account")]` in `api/src/auth/handlers.rs`), so openapi-generator emits `AccountApi`, and utoipa names schemas after the Rust types, so the models are likely `UserDto`, `TokenDto`, `MemberDto`, `InviteDto`. The Global Constraint settles the conflict in the generator's favour; the README's `GeneratedApis` block and the model list in Shared interfaces should be corrected from what task 2 recorded. Step 1 greps the committed client for all eight names, the package prefix and the receiver spellings before a line is written; every code block below is written with the pinned names, so only an import line changes if the generator disagrees. The PR records what it printed.
7. **`Session` cannot be told about a changed user.** `Session.user` is a `StateFlow<UserDto?>` with no setter in the README's block, so after `PATCH /me` the session's copy is stale until the next `restore()`. `SettingsViewModel` keeps the `UserDto` the response returned. Either add `Session.applyUser(user: UserDto)` to Shared interfaces or record that the staleness is accepted because Settings is the only reader of `displayName`.
8. **File naming.** The README task index names this file `13-settings-members.md`; every task file on disk is double-numbered (`01-01-…`, `03-03-…`, `04-04-…`, `05-05-…`, `09-09-…`, `10-10-…`), and this one follows that convention as `13-settings-members.md`. Fix the index or the file names so cross-references resolve.
