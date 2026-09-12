# Task 6: Tag index, item cache, item repositories, resolver, image loader

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/cache/ItemCache.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/index/IndexEntry.kt`, `index/IndexState.kt`, `index/IndexJournal.kt`, `index/TagIndex.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt`, `repo/LookupRepository.kt`, `repo/TrashRepository.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/scan/Resolution.kt`, `scan/ResolveStep.kt`, `scan/ScanResolver.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/images/ImageRef.kt`, `images/ImageRefMapper.kt`, `images/ImageLoaderFactory.kt`
- Modify: `app/shared/build.gradle.kts` (the `coil` bundle in `commonMain`, as `api` — see step 2), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`itemCache`, `index`, `items`, `lookup`, `trash`, `resolver`, `images`, the three `SessionParts` arguments), `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` (the image-loader factory and Coil's singleton)
- Modify: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt` (replaced whole: task 2's canned-body form grows into the in-memory model of spec 12.1; task 2's `FakeTaldroServerTest`, with the two dispatcher cases task 3 appended, is not edited and keeps passing), `commonTest/fake/TestGraph.kt` (the task-6 shortcuts and `signedIn`)
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/Fixtures.kt`
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/cache/ItemCacheTest.kt`, `index/TagIndexTest.kt`, `index/TagIndexPropertyTest.kt`, `repo/ItemRepositoryTest.kt`, `scan/ScanResolverTest.kt`, `net/TaldroClientTest.kt` (task 2's file; the Coil case is appended)

**Interfaces:**
- Consumes (task 2, `net`, `api/generated` and `fake`): `TaldroClient(baseUrl: StateFlow<String>, token: () -> String?, engine, debug)` — `json`, `http`, `apis`, `suspend fun <T : Any> call(auth: Boolean = true, block: suspend GeneratedApis.() -> HttpResponse<T>): ApiResult<T>` (the generated `infrastructure.HttpResponse`), `suspend fun <T> raw(block: suspend HttpClient.() -> io.ktor.client.statement.HttpResponse, decode: KSerializer<T>, auth: Boolean = true): ApiResult<T>`; `ApiResult.Ok(value, requestId)` / `ApiResult.Err(error)`; `TaldroError` (`NotFound(resource, …)`, `TagTaken(tag, itemId, …)`, `Cycle`, `NotTrashed`, `Validation(fields, …)`, `BadRequest`, `Server`, `Network`, `Timeout`, `code`); `ErrorParser.RESOURCE_INVENTORY` (the literal `"inventory"` that `api/src/inventories/model.rs` emits; `api/src/items/queries.rs` emits `"item"` and `api/src/items/lookup.rs` `"tag"`); `NullableField.PARENT_ID` / `.IMAGE` and `patchBody(json, write, nulls)`; `BaseUrl`. Generated (the API's struct names win over the README's, Global Constraints): `ItemDto`, `ItemDetail` (`ItemDto`'s thirteen fields, flattened, plus `path` — an independent class, not a subtype), `ItemsPage(items, nextCursor)`, `CreateItem`, `UpdateItem`, `ImageWrite(base64, mime)`, `ImageInfo(url, thumbUrl, mime, size, width, height, updatedAt)`, `PathEntry(id, name)`, `TrashEntry(item, contains)`, `LookupMatch(inventory, item)`, `LookupResponse(matches)`, `InventorySummary`, `UserDto`, `Role`. `GeneratedApis.items: ItemsApi` (`listItems(inv, parent, q, limit: Long?, cursor)` — `limit` is `int64` in the API, so every limit this task publishes stays an `Int` and is converted with `.toLong()` at the call, as `child_count` is converted with `.toInt()`; `createItem(inv, createItem)`, `getItem(inv, id)`, `deleteItem(inv, id)`, `restoreItem(inv, id)`), `trash: TrashApi` (`listTrash(inv)`, `purgeItem(inv, id)`, `purgeAll(inv)`) — operation ids are the API handler names; where task 2 recorded a different generated spelling, that spelling wins and this file is corrected. `GeneratedApis.lookup` is `@Deprecated` and is not used: the generated `LookupApi` substitutes the tag raw and then splits the path on `/`, so a QR payload carrying `/`, `?` or `#` addresses the wrong route. Task 2's KDoc on that property hands both lookup endpoints to this task, which reaches them through `raw {}` with `io.ktor.http.encodeURLPathPart()` on the tag; `TaldroClientTest` pins the broken generated behaviour. `PATCH .../items/{id}` never goes through the generated `updateItem`: spec 6.1 sends the `JsonObject` of `patchBody` through `raw {}`. The test double as task 2 ships it: `FakeTaldroServer` — `Recorded(method, path, query, body, bearer, requestId)` whose `path` drops `/api/v1` and keeps its leading slash (`/inventories/{inv}/items`), every registration normalised to that same form (`respond("GET", "me", …)` and `respond("GET", "/me", …)` are one route), `respond`, `fail`, `failNetwork` (throws `FakeNetworkFailure`), `failTimeout` (throws `SocketTimeoutException`), `delay`, `gate(method, pathPrefix, exact = false): Gate` with `arrived` and `release`, `revokeToken`, `requests`, `clearRequests`, `engine`, and request ids `fake-req-1`, `fake-req-2`, … counted per request — plus `FakeTaldroServerTest`, which pins that contract. Two properties of the generated item model decide how the code below is written: the type of `updatedAt` / `deletedAt` (task 2 generates with `dateLibrary=kotlinx-datetime` and records a documented fallback to `dateLibrary=string`) and the nullability of `tags`. Step 1 reads both out of the committed model and states the one rule every later step follows; nothing below guesses.
- Consumes (task 3, `auth` / `platform` / `fake`): `ActiveInventory` (`current`, `id`, `gone`, `reportGone`); the **top-level** one-method seams `auth/SessionParts.kt` ships — `fun interface ClearablePart { suspend fun clear() }`, `interface IndexPart : ClearablePart { suspend fun rebuild() }`, `fun interface ImageCachePart { fun clearAll() }` (top level, not nested under a `SessionPart` namespace) — and `class SessionParts(pipeline, tape, itemCache, listCache, index, images, scanner)`, every field defaulted to null and filled by named argument; `Session` (`signIn`, `selectInventory`, `indexRebuild`), `StoredSession`; `AppClock`, `SystemClock`; `FakeClock`, `FakeTokenStore`, the `clock: FakeClock = FakeClock()` constructor parameter task 3 adds to task 2's `FakeTaldroServer` and the `MockEngine` task 3 moves onto `Dispatchers.Unconfined` (which is what makes `advanceUntilIdle()` wait for the fake's answers), `TestGraph(server, clock, tokenStore, scheduler, forceNoIndex = true, launchBaseUrl)` with `dispatcher`, `scope`, `graph`, `session`, `active`, `close()` — `forceNoIndex` defaults to `true`, so a selection in a test lists nothing unless the test opts in with `forceNoIndex = false`; `AppGraph(engine, tokenStore, clock, scope, debug, forceNoIndex, launchBaseUrl)` as task 3 ships it — task 4 appends `stateDispatcher`, and task 5, when it merged first, inserts `scanner`, `codeScanner` and `haptics` after `tokenStore`; every call site passes named arguments.
- Consumes (task 4, `cache` / `auth` / `repo`): `Bounded<K, V>(capacity)` (`get`, `put`, `remove`, `clear`, `snapshot()`, `size`), `Cached<T>(value, fetchedAt, stale)`, `ListCache(dispatcher, capacity, clock)` (`flow`, `invalidate(prefix)`, `clear(except: String? = null)`, `put(key, value)`, `peek<T>(key)`, `keys()`), `ListKeys` (`INVENTORIES`, `CHILDREN`, `TRASH`, `children(parentId)`, `CHILDREN_TTL`, `TRASH_TTL`), `AppGraph.stateDispatcher` (declared by task 4 as the last constructor parameter, because `ListCache` needs it), `TestGraph.lists`, `Session.selectInventory(id: String)` (the by-id variant, which refreshes `inventories` first), `Role`, `InventorySummary.role()`, `InventoryRepository`.
- Consumes (task 5, only if it is already merged): nothing. Task 6 does not read `TagScanner`, `Haptics` or the debug injector; `forceNoIndex` reaches `TagIndex` from `AppGraph`, which task 1 already threads through from the `force_no_index` launch extra.
- Produces:
  - `package com.taldro.app.cache`: `class ItemCache(dispatcher: CoroutineDispatcher, val capacity: Int = 256) : ClearablePart` — `items: StateFlow<Map<String, ItemDto>>`, `get(id): ItemDto?` (pure, any thread), `suspend apply(item)`, `suspend invalidate(id)`, `override suspend clear()`.
  - `package com.taldro.app.index`: `data class IndexEntry(itemId, name, parentId, thumbUrl, childCount, tags, updatedAt)`; `sealed interface IndexState { Empty; Loading(pages); Ready(builtAt, itemCount); Partial(builtAt, itemCount); Disabled }`; `internal class IndexJournal` with `Op.Apply(item)` / `Op.Remove(itemId)`; `class TagIndex(api, active, dispatcher, debug, forceNoIndex = false, clock = SystemClock, maxItems = MAX_ITEMS) : IndexPart` — `state: StateFlow<IndexState>`, `warning: StateFlow<String?>`, `val maxItems`, `lookup(tag)` (null for every tag while `forceNoIndex` is set, so every scan of that session takes 5.4's miss path; `apply` and `remove` still write), `byId(itemId)`, `isDescendant(itemId, ofId)`, `suspend rebuild()`, `refresh()`, `suspend apply(item)`, `suspend remove(itemId)`, `suspend removeSubtree(rootId): Set<String>` (the ids it dropped; see "Plan defects found" 8), `suspend clear()`; constants `MAX_ITEMS = 5000`, `WARN_ABOVE = 2000`, `PAGE_LIMIT = 1000`, `REBUILD_DEBOUNCE = 5.seconds`, `MAX_DEPTH = 64`.
  - `package com.taldro.app.repo`: `class ItemRepository(client, cache, index, lists, active)` — `get(id): ApiResult<ItemDetail>`, `children(parentId, limit = 1000): ApiResult<ItemsPage>`, `search(q, limit = 50): ApiResult<ItemsPage>`, `create(body: CreateItem): ApiResult<ItemDto>`, `patch(id, body: UpdateItem, nulls = emptySet()): ApiResult<ItemDto>` (throws `IllegalArgumentException` on a body carrying `tags` or `properties`), `move(id, parentId)`, `setQuantity(id, quantity)`, `addTag(id, tag)`, `removeTag(id, tag)`, `setProperty(id, key, value)`, `removeProperty(id, key)`, `setProperties(id, mutate)`, `setImage(id, jpeg)`, `removeImage(id)`, `trash(id): ApiResult<Unit>`, `restore(id): ApiResult<ItemDto>`; `fun ItemDetail.toItem(): ItemDto` — a field-by-field copy, no `Json`: a caller reads `path` off the `ItemDetail` and then converts. `class LookupRepository(client, cache, index, active)` — `inInventory(tag): ApiResult<ItemDto>`, `everywhere(tag): ApiResult<LookupResponse>`. `class TrashRepository(client, cache, index, lists, active)` — `list(): ApiResult<List<TrashEntry>>`, `purge(id): ApiResult<Unit>`, `purgeAll(): ApiResult<Unit>`.
  - `package com.taldro.app.scan`: `sealed interface Resolution { Here(tag, item, inventory, elsewhere); TrashedHere(tag, item, inventory); Elsewhere(tag, match); Several(tag, matches); Unknown(tag); Failed(tag, error, guess) }`, `val Resolution.variantName: String`; `sealed interface ResolveStep { Provisional(entry); Confirmed(resolution, corrected) }`; `class ScanResolver(index, api, active, cache, lookup, items)` — `fun resolve(tag: String): Flow<ResolveStep>` (at most one `Provisional`, then exactly one `Confirmed`).
  - `package com.taldro.app.images`: `data class ImageRef(path)`, `fun ItemDto.thumbRef(): ImageRef?`, `fun ItemDto.imageRef(): ImageRef?`; `class ImageRefMapper(baseUrl: StateFlow<String>) : Mapper<ImageRef, String>`, `fun absoluteImageUrl(origin: String, ref: ImageRef): String`; `fun imageLoader(context: coil3.PlatformContext, client: TaldroClient, baseUrl: StateFlow<String>, diskCacheDir: okio.Path): ImageLoader`.
  - `package com.taldro.app.di`: `AppGraph` gains `itemCache`, `index`, `items`, `lookup`, `trash`, `resolver`, `images: ImageLoader?` and the constructor parameter `imageLoaderFactory: ((TaldroClient, StateFlow<String>) -> ImageLoader)? = null`, inserted before `launchBaseUrl` where the README's `di` block puts it; the existing `SessionParts(…)` call **gains** the three named arguments `itemCache = itemCache`, `index = index`, `images = …` and keeps every argument already there (`listCache = listCache` from task 4, `scanner = scanner` from task 5 when it merged first).
  - `commonTest/fake`: `FakeTaldroServer` with the in-memory model (`addUser`, `addInventory`, `addMember`, `addInvite`, `addItem`, `trashItem`, `item`, `items`, `userDto`, `calls()`, `requests`, `clearRequests`, `respond`, `fail`, `failNetwork`, `failTimeout`, `delay`, `gate`, `revokeToken`), as strict as the API about bearers: an authenticated route that no canned answer or fault covers answers 401 `unauthorized` to a token none of the model's users holds; `Fixtures.kt` with `data class Seeded(...)` and `fun FakeTaldroServer.seedInventory(owner, name = "Home"): Seeded`; `TestGraph.index`, `.items`, `.cache`, `.lookup`, `.trash`, `.resolver`, `.images`, `suspend fun signedIn(user, inventoryId): TestGraph`.

- [ ] **Step 1: Worktree and SDK location**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-06-index-cache-repos -b app-06-index-cache-repos origin/main
cd .claude/worktrees/app-06-index-cache-repos
printf 'sdk.dir=%s\n' "$HOME/Android/Sdk" > app/local.properties
ls app/shared/src/commonMain/kotlin/com/taldro/app/cache/ListCache.kt \
   app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/ItemDto.kt
cd app && ./gradlew --no-daemon :shared:testDebugUnitTest && cd ..
```

Expected: both files listed (tasks 2 and 4 are on `main`) and `BUILD SUCCESSFUL`. `app/local.properties` is gitignored and is what makes every bare `./gradlew` below find the SDK; `ANDROID_HOME` is not exported on this machine. If the generated file is called something other than `ItemDto.kt`, read `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/` and use the names that are there — the generated client wins over this file (Global Constraints). If `api/openapi.json` changed since the last app task: `mise run app:client` and commit `chore(app): regenerate client from api/openapi.json` before anything else.

**Then settle the two generated shapes every step below depends on**, so nothing further down guesses:

```bash
grep -n "updatedAt\|deletedAt\|val tags\|^import" \
  app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/ItemDto.kt
```

- **Timestamps.** Task 2 generates with `dateLibrary=kotlinx-datetime` and records a documented fallback to `dateLibrary=string` (its step 3). *Case A — `updatedAt: Instant` / `deletedAt: Instant?`* (kotlinx-datetime 0.7 aliases `kotlinx.datetime.Instant` to `kotlin.time.Instant`, which is what `AppClock.now()` returns): every file below is written exactly as given. *Case B — both are `kotlin.String`*: `IndexEntry.updatedAt` stays `kotlin.time.Instant` (it is a hand-written model, not a generated one) and exactly four places change — add the file-private helper `private fun ItemDto.updatedInstant(): Instant = Instant.parse(updatedAt)` to `index/TagIndex.kt` and to `cache/ItemCache.kt`, use it in both `apply` guards and in the `IndexEntry` projection; and in the tests write the string form: `updatedAt = (Instant.parse(item.updatedAt) + 1.minutes).toString()` for every `copy(updatedAt = …)` in `ItemCacheTest`, `TagIndexTest` and `ScanResolverTest`, and `deletedAt = clock.now().toString()` for the one trashed copy in `TagIndexTest`. `deletedAt != null` and `deletedAt = null` are a null check either way and never change; `FakeTaldroServer`'s own `Row` keeps `kotlin.time.Instant` in both cases, because it only ever emits `toString()` into JSON.
- **`tags`.** If the generated property is `List<String>?` rather than `List<String>`, read it as `tags.orEmpty()` at every use — `TagIndex.applying`, `ItemRepository.addTag` / `removeTag`, and the `stored.tags` assertion in `ItemRepositoryTest` — and keep writing `UpdateItem(tags = …)` with a non-null list. The same `orEmpty()` rule applies to `properties`.

Write the answer (Case A or B, `tags` nullable or not) into the PR description: tasks 8, 10 and 11 read the same generated model and need the same rule.

- [ ] **Step 2: Coil on the common classpath**

In `app/shared/build.gradle.kts`, inside `commonMain.dependencies { … }`, add after the task-3 lines:

```kotlin
            api(libs.bundles.coil)
```

`api`, not `implementation`: Coil types stand in `shared`'s **public** API — `AppGraph.images: ImageLoader?`, the `imageLoaderFactory` parameter, `imageLoader(context, client, baseUrl, diskCacheDir): ImageLoader` and `ImageRefMapper : Mapper<ImageRef, String>` — and `app/androidApp/build.gradle.kts` depends on the module as `implementation(project(":shared"))`, which exposes only the `api` dependencies of `shared`. With `implementation` here, step 14's `coil3.SingletonImageLoader`, `okio.Path.Companion.toPath` and the `ImageLoader` type of `graph.images` all fail `:androidApp:compileDebugKotlin` with `Unresolved reference`. No line in a Gradle script may exceed the 120 characters `app/.editorconfig` sets, which ktlint checks for `.kts` too.

Run from `app/`:

```bash
./gradlew --no-daemon :shared:dependencies --configuration debugRuntimeClasspath \
  | grep -oE 'io\.coil-kt\.coil3:coil-(compose|network-ktor3|network-cache-control):[0-9][^ ]*' | sort -u
./gradlew --no-daemon :androidApp:dependencies --configuration debugCompileClasspath \
  | grep -oE '(io\.coil-kt\.coil3:coil-(compose|network-ktor3|network-cache-control)|com\.squareup\.okio:okio):[0-9][^ ]*( -> [0-9][^ ]*)?' \
  | sort -u
```

Expected: the first command prints `io.coil-kt.coil3:coil-compose:3.3.0`, `io.coil-kt.coil3:coil-network-cache-control:3.3.0` and `io.coil-kt.coil3:coil-network-ktor3:3.3.0`; the second prints the same three lines **and** `com.squareup.okio:okio:…` (with a `->` to the version Gradle resolved), which `coil-core` exposes as an `api` dependency (its `DiskCache.Builder().directory(…)` takes an `okio.Path`) and which is what lets `TaldroApplication` call `toPath()` in step 14. The trees are deep and these artifacts sit far below their first `coil` line, so read them through the `grep -o` above rather than the top of the report. If `okio` is absent from the second list, add it to the catalog at the version `:shared`'s runtime classpath resolves for it (the first command with `okio` in its pattern) — `okio = { module = "com.squareup.okio:okio", version.ref = "okio" }` in `app/gradle/libs.versions.toml` — and `implementation(libs.okio)` to `app/androidApp/build.gradle.kts`; never hard-code a version outside the catalog (Global Constraints).

- [ ] **Step 3: Test harness — `FakeTaldroServer` grows into the in-memory model**

Replace `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt` whole. Read the file on `main` first: task 2's surface and its contracts are kept verbatim — `Recorded`, the path contract (`/api/v1` dropped, the leading slash kept, every registration normalised by `canon`), `respond`, `fail`, `failNetwork` with `FakeNetworkFailure`, `failTimeout` with `SocketTimeoutException`, `delay`, `gate` with its `Gate(method, prefix, exact)`, `revokeToken`, `clearRequests`, `requests`, `engine`, the `fake-req-N` request id counted per request — and so are the two things task 3 changed: the `clock` parameter, and the engine built from a `MockEngineConfig` whose `dispatcher` is `Dispatchers.Unconfined` (task 3's two `FakeTaldroServerTest` cases fail if the replacement loses it). That is what keeps task 2's `FakeTaldroServerTest` and `TaldroClientTest` and tasks 3 and 4's tests passing; if any of those members on `main` differs from what is written below, `main` wins. Everything a canned answer does not override now comes from the model of spec 12.1.

```kotlin
package com.taldro.app.fake

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.UserDto
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.decodeURLPart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * The fake API (spec 12.1): a Ktor [MockEngine] over an in-memory model of users, inventories,
 * members, invites, items, tags and trash. The generated client runs unchanged over [engine], so
 * these tests also exercise the generated (de)serialisation. Every request is recorded, in order.
 *
 * Paths drop the `/api/v1` prefix and keep their leading slash — `/me`, `/auth/login`,
 * `/inventories/{id}/items` — both in [Recorded.path] and in what the registrations below match on, so that
 * `path.substringAfter("/inventories/$id")` is a suffix rather than the whole string. Registrations are
 * normalised to that form, so `respond("GET", "me", …)` and `respond("GET", "/me", …)` are the same route:
 * a spelling that could never match would be a fault that silently never fires. A canned answer replaces
 * the model for its route; every other route is answered by the model, which is as strict as the API: a
 * bearer none of its users holds is a 401 `unauthorized`, so a test that signs in with a token the model
 * never issued cans every authenticated route it reaches. A double kinder than the API would pass code
 * that fails in production.
 *
 * Timestamps come from [clock]; every successful write stamps `updated_at` and then advances the
 * clock by one millisecond, so two writes never share a timestamp and the `updated_at` rule of
 * spec 5.5 is exercised by ordinary test flows.
 */
@Suppress("LargeClass")
class FakeTaldroServer(val clock: FakeClock = FakeClock()) {

    data class Recorded(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val body: JsonElement?,
        val bearer: String?,
        val requestId: String,
    )

    /** Thrown by `failNetwork`. `ErrorParser` maps anything that is not a timeout to `TaldroError.Network`. */
    class FakeNetworkFailure(message: String) : Exception(message)

    data class FakeUser(
        val id: String,
        val email: String,
        val password: String,
        val displayName: String,
        val token: String,
    )

    /**
     * A gate held by the handler: [arrived] completes when the matching request reaches it, [release] lets it
     * go. Waiting for [arrived] before completing [release] is what makes a gate usable in a concurrency test.
     * [exact] matches that one path and nothing below it, so a gate on the listing `/inventories/{id}/items`
     * does not also catch the read-modify-write `GET …/items/{id}` and hold a request nothing will release.
     */
    class Gate(val method: String, val prefix: String, val exact: Boolean = false) {
        val arrived: CompletableDeferred<Unit> = CompletableDeferred()
        val release: CompletableDeferred<Unit> = CompletableDeferred()

        internal fun matches(method: String, path: String): Boolean =
            method == this.method && if (exact) path == prefix else path.startsWith(prefix)
    }

    private class Envelope(val status: Int, val code: String, val message: String, val details: JsonElement?)

    private enum class Kind { ERROR, NETWORK, TIMEOUT }

    private class Fault(val method: String, val prefix: String, val kind: Kind, val envelope: Envelope?) {
        var remaining: Int = 1

        fun matches(method: String, path: String): Boolean = method == this.method && path.startsWith(prefix)
    }

    private class Delayed(val method: String, val prefix: String, val by: Duration) {
        fun matches(method: String, path: String): Boolean = method == this.method && path.startsWith(prefix)
    }

    @Suppress("LongParameterList")
    private class Row(
        val id: String,
        val inventoryId: String,
        var parentId: String?,
        var name: String,
        var description: String,
        var quantity: Int,
        var tags: MutableList<String>,
        var properties: MutableMap<String, String>,
        var image: Boolean,
        var deletedAt: Instant?,
        var deletionId: String?,
        val createdAt: Instant,
        var updatedAt: Instant,
    )

    private class Inv(val id: String, var name: String, val createdAt: Instant, var updatedAt: Instant)

    private class Membership(val inventoryId: String, val userId: String, var role: String)

    @Suppress("LongParameterList")
    private class InviteRow(
        val id: String,
        val inventoryId: String,
        val code: String,
        val role: String,
        val expiresAt: Instant?,
        val maxUses: Int?,
        var uses: Int,
        val createdAt: Instant,
    )

    private val usersModel = mutableListOf<FakeUser>()
    private val inventoriesModel = mutableListOf<Inv>()
    private val membershipsModel = mutableListOf<Membership>()
    private val invitesModel = mutableListOf<InviteRow>()
    private val itemsModel = mutableListOf<Row>()
    private val revokedTokens = mutableSetOf<String>()
    private val canned = mutableMapOf<String, Pair<Int, JsonElement?>>()
    private val faults = mutableListOf<Fault>()
    private val delays = mutableListOf<Delayed>()
    private val gates = mutableListOf<Gate>()
    private val recorded = mutableListOf<Recorded>()

    /** Counts requests and nothing else: the ids are `fake-req-1`, `fake-req-2`, … whatever a test seeded. */
    private var sequence = 0

    /** Counts model entities, apart from [sequence], so seeding never shifts a request id. */
    private var ids = 0

    /**
     * The model's own reader and writer: every `decode` below and every recorded request body goes through it.
     * It is deliberately not `TaldroClient.json` — the fake must stay usable without a client — and it is
     * lenient in the same two ways, so a generated model with a field the fake does not emit still decodes.
     */
    private val bodyJson = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    val requests: List<Recorded> get() = recorded.toList()

    /**
     * The handler runs on [Dispatchers.Unconfined], in the coroutine that sent the request, and the answer
     * resumes the caller on the caller's own dispatcher: in a test, once `advanceUntilIdle()` returns, every
     * request the scheduler's work sent has been answered. A [gate] still holds its request until the test
     * completes [Gate.release].
     */
    val engine: HttpClientEngine =
        MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Unconfined
                addHandler { request -> handle(request) }
            },
        )

    fun clearRequests() {
        recorded.clear()
    }

    /** Recorded requests as `"GET /me"`, in order. */
    fun calls(): List<String> = recorded.map { "${it.method} ${it.path}" }

    // ---------------------------------------------------------------- model

    fun addUser(
        email: String,
        password: String = "correct horse",
        displayName: String = email.substringBefore('@'),
    ): FakeUser {
        val user = FakeUser(nextId("usr"), email.trim().lowercase(), password, displayName, "tal_${nextId("tok")}")
        usersModel += user
        return user
    }

    fun addInventory(name: String, owner: FakeUser): InventorySummary {
        val inv = Inv(nextId("inv"), name, clock.now(), clock.now())
        inventoriesModel += inv
        membershipsModel += Membership(inv.id, owner.id, "owner")
        return decode(InventorySummary.serializer(), inventoryJson(inv, owner.id))
    }

    fun addMember(inventoryId: String, user: FakeUser, role: String) {
        val existing = membershipsModel.firstOrNull { it.inventoryId == inventoryId && it.userId == user.id }
        if (existing != null) existing.role = role else membershipsModel += Membership(inventoryId, user.id, role)
    }

    fun addInvite(
        inventoryId: String,
        role: String = "editor",
        expiresAt: Instant? = null,
        maxUses: Int? = null,
    ): JsonObject {
        val invite = InviteRow(
            id = nextId("inv8"),
            inventoryId = inventoryId,
            code = nextId("CODE").uppercase(),
            role = role,
            expiresAt = expiresAt,
            maxUses = maxUses,
            uses = 0,
            createdAt = clock.now(),
        )
        invitesModel += invite
        return inviteJson(invite)
    }

    @Suppress("LongParameterList")
    fun addItem(
        inventoryId: String,
        name: String,
        parentId: String? = null,
        tags: List<String> = emptyList(),
        quantity: Int = 1,
        properties: Map<String, String> = emptyMap(),
        withImage: Boolean = false,
    ): ItemDto {
        val row = Row(
            id = nextId("itm"),
            inventoryId = inventoryId,
            parentId = parentId,
            name = name,
            description = "",
            quantity = quantity,
            tags = tags.toMutableList(),
            properties = properties.toMutableMap(),
            image = withImage,
            deletedAt = null,
            deletionId = null,
            createdAt = clock.now(),
            updatedAt = clock.now(),
        )
        itemsModel += row
        clock.advance(1.milliseconds)
        return decode(ItemDto.serializer(), itemJson(row))
    }

    /** Stamps `deleted_at` and one fresh `deletion_id` on the item and every live descendant. */
    fun trashItem(inventoryId: String, itemId: String) {
        val deletionId = nextId("del")
        val now = clock.now()
        subtree(inventoryId, itemId).filter { it.deletedAt == null }.forEach { row ->
            row.deletedAt = now
            row.deletionId = deletionId
            row.updatedAt = now
        }
        clock.advance(1.milliseconds)
    }

    /** Current state of one item, trashed included; null when it was purged or never existed. */
    fun item(inventoryId: String, itemId: String): ItemDto? =
        row(inventoryId, itemId)?.let { decode(ItemDto.serializer(), itemJson(it)) }

    fun items(inventoryId: String): List<ItemDto> =
        itemsModel.filter { it.inventoryId == inventoryId }.sortedBy { it.id }
            .map { decode(ItemDto.serializer(), itemJson(it)) }

    fun userDto(user: FakeUser): UserDto = decode(UserDto.serializer(), userJson(user))

    fun revokeToken(token: String) {
        revokedTokens += token
    }

    // ------------------------------------------------------- canned answers

    /** Canned answer for one exact route (no query), replacing the model for it. */
    fun respond(method: String, path: String, status: Int, body: JsonElement?) {
        canned[key(method, path)] = status to body
    }

    /** The next `times` matching requests answer with the error envelope and a request id. */
    @Suppress("LongParameterList")
    fun fail(
        method: String,
        pathPrefix: String,
        status: Int,
        code: String,
        message: String = code,
        details: JsonElement? = null,
        times: Int = 1,
    ) {
        faults +=
            Fault(method.uppercase(), canon(pathPrefix), Kind.ERROR, Envelope(status, code, message, details))
                .also { it.remaining = times }
    }

    fun failNetwork(method: String, pathPrefix: String, times: Int = 1) {
        faults += Fault(method.uppercase(), canon(pathPrefix), Kind.NETWORK, null).also { it.remaining = times }
    }

    fun failTimeout(method: String, pathPrefix: String, times: Int = 1) {
        faults += Fault(method.uppercase(), canon(pathPrefix), Kind.TIMEOUT, null).also { it.remaining = times }
    }

    /**
     * Suspends the handler by [by] before it answers, for ordering tests. The engine runs on
     * [Dispatchers.Unconfined], which is not a `Delay`, so this waits in real time and not on the test
     * scheduler: keep it to a few milliseconds, and reach for [gate] when a test wants to hold a request
     * open until it says so.
     */
    fun delay(method: String, pathPrefix: String, by: Duration) {
        delays += Delayed(method.uppercase(), canon(pathPrefix), by)
    }

    /**
     * The next matching request completes [Gate.arrived] and suspends until [Gate.release] completes; the gate
     * is consumed by that one request. Pass `exact = true` when a prefix would also catch a longer path the
     * same call makes — the listing versus `…/items/{id}` is the case `ItemRepositoryTest` hits.
     */
    fun gate(method: String, pathPrefix: String, exact: Boolean = false): Gate {
        val gate = Gate(method.uppercase(), canon(pathPrefix), exact)
        gates += gate
        return gate
    }

    // ------------------------------------------------------------ plumbing

    private fun key(method: String, path: String) = "${method.uppercase()} ${canon(path)}"

    /** The canonical spelling of a path: no `/api/v1`, exactly one leading slash. */
    private fun canon(path: String) = "/" + path.removePrefix(API_PREFIX).trimStart('/')

    private fun bodyOf(request: HttpRequestData): JsonElement? {
        val text = (request.body as? TextContent)?.text ?: return null
        return runCatching { bodyJson.parseToJsonElement(text) }.getOrNull()
    }

    private fun nextId(prefix: String): String {
        ids += 1
        return "$prefix-" + ids.toString().padStart(6, '0')
    }

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, element: JsonElement): T =
        bodyJson.decodeFromString(serializer, element.toString())

    private fun row(inventoryId: String, itemId: String): Row? =
        itemsModel.firstOrNull { it.inventoryId == inventoryId && it.id == itemId }

    /**
     * What the API's `GET`, `PATCH` and `DELETE …/items/{id}` see: live items only, so a trashed one is a 404
     * naming the item. Restore, purge, the image route and both lookups read [row] and see trashed items too.
     */
    private fun liveRow(inventoryId: String, itemId: String): Row? =
        row(inventoryId, itemId)?.takeIf { it.deletedAt == null }

    /** The API's image version: nanoseconds, so two writes inside one second never share a `?v=` or an ETag. */
    private fun version(row: Row): Long =
        row.updatedAt.epochSeconds * NANOS_PER_SECOND + row.updatedAt.nanosecondsOfSecond

    private fun subtree(inventoryId: String, itemId: String): List<Row> {
        val out = mutableListOf<Row>()
        val start = row(inventoryId, itemId) ?: return out
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            out += next
            queue += itemsModel.filter { it.inventoryId == inventoryId && it.parentId == next.id }
        }
        return out
    }

    private fun childCount(row: Row): Int =
        itemsModel.count { it.inventoryId == row.inventoryId && it.parentId == row.id && it.deletedAt == null }

    private fun roleOf(inventoryId: String, userId: String): String? =
        membershipsModel.firstOrNull { it.inventoryId == inventoryId && it.userId == userId }?.role

    private fun inventoryJson(inv: Inv, userId: String): JsonObject = buildJsonObject {
        put("id", inv.id)
        put("name", inv.name)
        put("role", roleOf(inv.id, userId) ?: "viewer")
        put("item_count", itemsModel.count { it.inventoryId == inv.id && it.deletedAt == null })
        put("created_at", inv.createdAt.toString())
        put("updated_at", inv.updatedAt.toString())
    }

    private fun userJson(user: FakeUser): JsonObject = buildJsonObject {
        put("id", user.id)
        put("email", user.email)
        put("display_name", user.displayName)
        put("created_at", clock.now().toString())
    }

    private fun inviteJson(invite: InviteRow): JsonObject = buildJsonObject {
        put("id", invite.id)
        put("code", invite.code)
        put("role", invite.role)
        put("expires_at", invite.expiresAt?.toString())
        put("max_uses", invite.maxUses)
        put("uses", invite.uses)
        put("created_at", invite.createdAt.toString())
    }

    private fun imageJson(row: Row): JsonObject {
        val base = "/api/v1/inventories/${row.inventoryId}/items/${row.id}/image?v=${version(row)}"
        return buildJsonObject {
            put("url", base)
            put("thumb_url", "$base&size=thumb")
            put("mime", "image/jpeg")
            put("size", IMAGE_BYTES.size)
            put("width", 800)
            put("height", 600)
            put("updated_at", row.updatedAt.toString())
        }
    }

    private fun itemJson(row: Row): JsonObject = buildJsonObject {
        put("id", row.id)
        put("inventory_id", row.inventoryId)
        put("parent_id", row.parentId)
        put("name", row.name)
        put("description", row.description)
        put("quantity", row.quantity)
        put("tags", JsonArray(row.tags.map { JsonPrimitive(it) }))
        putJsonObject("properties") { row.properties.forEach { (k, v) -> put(k, v) } }
        put("image", if (row.image) imageJson(row) else JsonNull)
        put("child_count", childCount(row))
        put("deleted_at", row.deletedAt?.toString())
        put("created_at", row.createdAt.toString())
        put("updated_at", row.updatedAt.toString())
    }

    private fun detailJson(row: Row): JsonObject {
        val ancestors = mutableListOf<Row>()
        var parent = row.parentId?.let { this.row(row.inventoryId, it) }
        var hops = 0
        while (parent != null && hops < PATH_DEPTH) {
            ancestors += parent
            parent = parent.parentId?.let { this.row(row.inventoryId, it) }
            hops += 1
        }
        val path = buildJsonArray {
            ancestors.reversed().forEach { entry ->
                add(buildJsonObject { put("id", entry.id); put("name", entry.name) })
            }
        }
        return JsonObject(itemJson(row) + ("path" to path))
    }

    private companion object {
        const val API_PREFIX = "/api/v1"
        const val PATH_DEPTH = 64
        const val DEFAULT_LIMIT = 100
        const val NANOS_PER_SECOND = 1_000_000_000L
        val IMAGE_BYTES = ByteArray(64) { it.toByte() }
        val PROTECTED_FIELDS = listOf("name", "description", "quantity", "tags", "properties")
    }
}
```

The routing half of the same file follows in step 4; write both before running anything.

- [ ] **Step 4: Test harness — the routes**

Insert these members into the same class, immediately before the `private companion object` block written in step 3.

```kotlin
    @Suppress("LongParameterList")
    private class Req(
        val method: String,
        val segments: List<String>,
        val query: Map<String, String>,
        val body: JsonElement?,
        val caller: FakeUser?,
        val requestId: String,
        val ifNoneMatch: String?,
    )

    /**
     * Task 2's order, unchanged: record, gate, delay, fault, revoked token, canned answer. Only what reaches the
     * end is new — the model answers it instead of a 404 for a route nothing registered.
     */
    private suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val method = request.method.value.uppercase()
        val path = canon(request.url.encodedPath)
        val query = request.url.parameters.entries().associate { it.key to it.value.first() }
        val body = bodyOf(request)
        val bearer = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
        sequence += 1
        val requestId = "fake-req-$sequence"
        recorded += Recorded(method, path, query, body, bearer, requestId)

        gates.firstOrNull { it.matches(method, path) }?.let { gate ->
            gates -= gate
            gate.arrived.complete(Unit)
            gate.release.await()
        }
        delays.firstOrNull { it.matches(method, path) }?.let { kotlinx.coroutines.delay(it.by) }
        faults.firstOrNull { it.matches(method, path) }?.let { fault ->
            fault.remaining -= 1
            if (fault.remaining <= 0) faults -= fault
            when (fault.kind) {
                Kind.NETWORK -> throw FakeNetworkFailure("fake network failure for $method $path")
                Kind.TIMEOUT -> throw SocketTimeoutException("fake timeout for $method $path", null)
                Kind.ERROR -> {
                    val envelope = checkNotNull(fault.envelope)
                    return error(envelope.status, envelope.code, envelope.message, requestId, envelope.details)
                }
            }
        }
        if (bearer != null && bearer in revokedTokens) {
            return error(401, "unauthorized", "Your session ended", requestId)
        }
        canned[key(method, path)]?.let { (status, answer) ->
            return json(HttpStatusCode.fromValue(status), answer, requestId)
        }
        // The model routes on decoded segments, so a tag sent through `encodeURLPathPart()` is one segment.
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }.map { it.decodeURLPart() }
        val caller = usersModel.firstOrNull { it.token == bearer }
        return route(Req(method, segments, query, body, caller, requestId, request.headers[HttpHeaders.IfNoneMatch]))
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun MockRequestHandleScope.route(req: Req): HttpResponseData {
        val s = req.segments
        val anonymous = (s.size == 2 && s[0] == "auth" && (s[1] == "register" || s[1] == "login")) ||
            (req.method == "GET" && s.size == 2 && s[0] == "invites")
        // The API's answer to a token it never issued, canned-login tokens such as `tal_new` included.
        if (!anonymous && req.caller == null) {
            return error(401, "unauthorized", "Missing or unknown bearer token", req.requestId)
        }
        return when {
            s == listOf("auth", "register") && req.method == "POST" -> register(req)
            s == listOf("auth", "login") && req.method == "POST" -> login(req)
            s == listOf("auth", "logout") && req.method == "POST" -> {
                revokedTokens += req.caller!!.token
                json(HttpStatusCode.NoContent, null, req.requestId)
            }
            s == listOf("me") && req.method == "GET" -> json(HttpStatusCode.OK, userJson(req.caller!!), req.requestId)
            s.size == 2 && s[0] == "lookup" && req.method == "GET" -> lookupEverywhere(req, s[1])
            s == listOf("inventories") && req.method == "GET" -> {
                val mine = inventoriesModel.filter { roleOf(it.id, req.caller!!.id) != null }.sortedBy { it.name }
                json(HttpStatusCode.OK, JsonArray(mine.map { inventoryJson(it, req.caller!!.id) }), req.requestId)
            }
            s == listOf("inventories") && req.method == "POST" -> {
                val name = (req.body as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                if (name.isBlank()) {
                    validation(listOf("name" to "must not be empty"), req.requestId)
                } else {
                    val created = addInventory(name, req.caller!!)
                    val inv = inventoriesModel.first { it.id == created.id }
                    json(HttpStatusCode.Created, inventoryJson(inv, req.caller.id), req.requestId)
                }
            }
            s.size == 2 && s[0] == "invites" && req.method == "GET" -> previewInvite(req, s[1])
            s.size == 3 && s[0] == "invites" && s[2] == "accept" && req.method == "POST" -> acceptInvite(req, s[1])
            s.size >= 2 && s[0] == "inventories" -> inInventory(req, s[1], s.drop(2))
            else -> notFound("route", req.requestId)
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun MockRequestHandleScope.inInventory(req: Req, inv: String, rest: List<String>): HttpResponseData {
        val role = roleOf(inv, req.caller!!.id)
            ?: return notFound("inventory", req.requestId)
        val writing = req.method != "GET"
        if (writing && role == "viewer" && rest.firstOrNull() != "members") {
            return error(403, "forbidden", "You can only view this inventory", req.requestId)
        }
        return when {
            rest == listOf("members") && req.method == "GET" -> members(req, inv)
            rest.size == 2 && rest[0] == "members" && req.method == "DELETE" -> removeMember(req, inv, rest[1])
            rest == listOf("items") && req.method == "GET" -> listItems(req, inv)
            rest == listOf("items") && req.method == "POST" -> createItem(req, inv)
            rest.size == 2 && rest[0] == "items" && req.method == "GET" ->
                liveRow(inv, rest[1])?.let { json(HttpStatusCode.OK, detailJson(it), req.requestId) }
                    ?: notFound("item", req.requestId)
            rest.size == 2 && rest[0] == "items" && req.method == "PATCH" -> updateItem(req, inv, rest[1])
            rest.size == 2 && rest[0] == "items" && req.method == "DELETE" -> deleteItem(req, inv, rest[1])
            rest.size == 3 && rest[0] == "items" && rest[2] == "restore" && req.method == "POST" ->
                restoreItem(req, inv, rest[1])
            rest.size == 3 && rest[0] == "items" && rest[2] == "image" && req.method == "GET" ->
                image(req, inv, rest[1])
            rest == listOf("trash") && req.method == "GET" -> listTrash(req, inv)
            rest == listOf("trash") && req.method == "DELETE" -> {
                itemsModel.removeAll { it.inventoryId == inv && it.deletedAt != null }
                json(HttpStatusCode.NoContent, null, req.requestId)
            }
            rest.size == 2 && rest[0] == "trash" && req.method == "DELETE" -> purge(req, inv, rest[1])
            rest.size == 2 && rest[0] == "lookup" && req.method == "GET" -> lookupHere(req, inv, rest[1])
            else -> notFound("route", req.requestId)
        }
    }

    private fun MockRequestHandleScope.register(req: Req): HttpResponseData {
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val email = obj["email"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
        val password = obj["password"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val code = obj["invite_code"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        if (usersModel.any { it.email == email }) {
            return error(409, "email_taken", "That email is already registered", req.requestId)
        }
        // The API's order: the first account bootstraps its own Home and ignores any code; after that an absent
        // or blank code is a 422 on `invite_code` and an unknown one a 404 naming the invite.
        val invite = if (usersModel.isEmpty()) {
            null
        } else {
            val wanted = code ?: return validation(listOf("invite_code" to "is required"), req.requestId)
            invitesModel.firstOrNull { it.code.equals(wanted, ignoreCase = true) }
                ?: return notFound("invite", req.requestId)
        }
        val user = addUser(email, password, displayName)
        val inventoryId = if (invite != null) {
            invite.uses += 1
            addMember(invite.inventoryId, user, invite.role)
            invite.inventoryId
        } else {
            addInventory("Home", user).id
        }
        val inv = inventoriesModel.first { it.id == inventoryId }
        return json(
            HttpStatusCode.Created,
            buildJsonObject {
                put("token", user.token)
                put("user", userJson(user))
                put("inventory", inventoryJson(inv, user.id))
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.login(req: Req): HttpResponseData {
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val email = obj["email"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
        val password = obj["password"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val user = usersModel.firstOrNull { it.email == email && it.password == password }
            ?: return error(401, "invalid_credentials", "Email or password is wrong", req.requestId)
        revokedTokens -= user.token
        return json(
            HttpStatusCode.OK,
            buildJsonObject {
                put("token", user.token)
                put("user", userJson(user))
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.previewInvite(req: Req, code: String): HttpResponseData {
        val invite = invitesModel.firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?: return notFound("invite", req.requestId)
        val expired = invite.expiresAt?.let { it <= clock.now() } == true ||
            (invite.maxUses != null && invite.uses >= invite.maxUses)
        if (expired) return error(410, "invite_expired", "That invite is used up", req.requestId)
        val inv = inventoriesModel.first { it.id == invite.inventoryId }
        return json(
            HttpStatusCode.OK,
            buildJsonObject {
                put("inventory_name", inv.name)
                put("role", invite.role)
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.acceptInvite(req: Req, code: String): HttpResponseData {
        val invite = invitesModel.firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?: return notFound("invite", req.requestId)
        if (roleOf(invite.inventoryId, req.caller!!.id) == null) {
            invite.uses += 1
            addMember(invite.inventoryId, req.caller, invite.role)
        }
        val inv = inventoriesModel.first { it.id == invite.inventoryId }
        return json(HttpStatusCode.OK, inventoryJson(inv, req.caller.id), req.requestId)
    }

    private fun MockRequestHandleScope.members(req: Req, inv: String): HttpResponseData {
        val rows = membershipsModel.filter { it.inventoryId == inv }.mapNotNull { membership ->
            usersModel.firstOrNull { it.id == membership.userId }?.let { user ->
                buildJsonObject {
                    put("user_id", user.id)
                    put("email", user.email)
                    put("display_name", user.displayName)
                    put("role", membership.role)
                    put("joined_at", clock.now().toString())
                }
            }
        }
        return json(HttpStatusCode.OK, JsonArray(rows), req.requestId)
    }

    private fun MockRequestHandleScope.removeMember(req: Req, inv: String, userId: String): HttpResponseData {
        val membership = membershipsModel.firstOrNull { it.inventoryId == inv && it.userId == userId }
            ?: return notFound("member", req.requestId)
        val owners = membershipsModel.count { it.inventoryId == inv && it.role == "owner" }
        if (membership.role == "owner" && owners == 1 && membershipsModel.count { it.inventoryId == inv } > 1) {
            return error(
                409,
                "last_owner",
                "Make someone else an owner first",
                req.requestId,
                buildJsonObject { put("inventory_ids", buildJsonArray { add(JsonPrimitive(inv)) }) },
            )
        }
        membershipsModel.remove(membership)
        return json(HttpStatusCode.NoContent, null, req.requestId)
    }

    private fun MockRequestHandleScope.listItems(req: Req, inv: String): HttpResponseData {
        val limit = req.query["limit"]?.toIntOrNull() ?: DEFAULT_LIMIT
        if (limit !in 1..1000) return validation(listOf("limit" to "must be between 1 and 1000"), req.requestId)
        val parent = req.query["parent"]
        val needle = req.query["q"]?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val cursor = req.query["cursor"]
        val matching = itemsModel.asSequence()
            .filter { it.inventoryId == inv && it.deletedAt == null }
            .filter {
                when (parent) {
                    null -> true
                    "root" -> it.parentId == null
                    else -> it.parentId == parent
                }
            }
            .filter { row ->
                needle == null || row.name.lowercase().contains(needle) ||
                    row.description.lowercase().contains(needle)
            }
            .sortedBy { it.id }
            .filter { cursor == null || it.id > cursor }
            .toList()
        val page = matching.take(limit)
        val next = if (matching.size > limit) page.lastOrNull()?.id else null
        return json(
            HttpStatusCode.OK,
            buildJsonObject {
                put("items", JsonArray(page.map { itemJson(it) }))
                put("next_cursor", next)
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.createItem(req: Req, inv: String): HttpResponseData {
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) return validation(listOf("name" to "must be 1 to 200 characters"), req.requestId)
        val parentId = obj["parent_id"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        val liveParent = itemsModel.any { it.inventoryId == inv && it.id == parentId && it.deletedAt == null }
        if (parentId != null && !liveParent) {
            return validation(listOf("parent_id" to "must reference a live item"), req.requestId)
        }
        val tags = obj["tags"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        tags.forEach { tag ->
            val holder = itemsModel.firstOrNull { it.inventoryId == inv && tag in it.tags }
            if (holder != null) return tagTaken(tag, holder.id, req.requestId)
        }
        val created = addItem(
            inventoryId = inv,
            name = name,
            parentId = parentId,
            tags = tags,
            quantity = obj["quantity"]?.jsonPrimitive?.int ?: 1,
            properties = obj["properties"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty(),
            withImage = obj["image"]?.takeIf { it !is JsonNull } != null,
        )
        val row = itemsModel.first { it.id == created.id }
        row.description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return json(HttpStatusCode.Created, itemJson(row), req.requestId)
    }

    @Suppress("CyclomaticComplexMethod")
    private fun MockRequestHandleScope.updateItem(req: Req, inv: String, id: String): HttpResponseData {
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val nulls = PROTECTED_FIELDS.filter { obj[it] is JsonNull }
        if (nulls.isNotEmpty()) return validation(nulls.map { it to "must not be null" }, req.requestId)
        val row = liveRow(inv, id) ?: return notFound("item", req.requestId)
        if (obj.containsKey("parent_id")) {
            val parentId = obj["parent_id"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            if (parentId != null) {
                val parent = row(inv, parentId)
                if (parent == null || parent.deletedAt != null) {
                    return validation(listOf("parent_id" to "must reference a live item"), req.requestId)
                }
                if (subtree(inv, id).any { it.id == parentId }) {
                    return error(409, "cycle", "That item contains this box", req.requestId)
                }
            }
            row.parentId = parentId
        }
        obj["tags"]?.jsonArray?.map { it.jsonPrimitive.content }?.let { tags ->
            tags.forEach { tag ->
                val holder = itemsModel.firstOrNull { it.inventoryId == inv && it.id != id && tag in it.tags }
                if (holder != null) return tagTaken(tag, holder.id, req.requestId)
            }
            row.tags = tags.toMutableList()
        }
        obj["properties"]?.jsonObject?.let { props ->
            row.properties = props.mapValues { it.value.jsonPrimitive.content }.toMutableMap()
        }
        obj["name"]?.jsonPrimitive?.contentOrNull?.let { row.name = it }
        obj["description"]?.jsonPrimitive?.contentOrNull?.let { row.description = it }
        obj["quantity"]?.jsonPrimitive?.int?.let { row.quantity = it }
        if (obj.containsKey("image")) row.image = obj["image"] !is JsonNull
        row.updatedAt = clock.now()
        clock.advance(1.milliseconds)
        return json(HttpStatusCode.OK, itemJson(row), req.requestId)
    }

    private fun MockRequestHandleScope.deleteItem(req: Req, inv: String, id: String): HttpResponseData {
        liveRow(inv, id) ?: return notFound("item", req.requestId)
        trashItem(inv, id)
        return json(HttpStatusCode.NoContent, null, req.requestId)
    }

    private fun MockRequestHandleScope.restoreItem(req: Req, inv: String, id: String): HttpResponseData {
        val row = row(inv, id) ?: return notFound("item", req.requestId)
        if (row.deletedAt == null) return error(409, "not_trashed", "Item is not in the trash", req.requestId)
        val deletionId = row.deletionId
        val now = clock.now()
        subtree(inv, id).filter { it.deletionId == deletionId }.forEach { r ->
            r.deletedAt = null
            r.deletionId = null
            r.updatedAt = now
        }
        var parent = row.parentId?.let { row(inv, it) }
        while (parent != null && parent.deletedAt != null) {
            parent = parent.parentId?.let { row(inv, it) }
        }
        row.parentId = parent?.id
        clock.advance(1.milliseconds)
        return json(HttpStatusCode.OK, itemJson(row), req.requestId)
    }

    private fun MockRequestHandleScope.listTrash(req: Req, inv: String): HttpResponseData {
        val trashed = itemsModel.filter { it.inventoryId == inv && it.deletedAt != null }
        val roots = trashed.filter { candidate ->
            val parent = candidate.parentId?.let { row(inv, it) }
            parent == null || parent.deletedAt == null || parent.deletionId != candidate.deletionId
        }.sortedBy { it.id }
        val entries = roots.map { root ->
            val contains = subtree(inv, root.id).count { it.id != root.id && it.deletionId == root.deletionId }
            buildJsonObject {
                put("item", itemJson(root))
                put("contains", contains)
            }
        }
        return json(HttpStatusCode.OK, JsonArray(entries), req.requestId)
    }

    private fun MockRequestHandleScope.purge(req: Req, inv: String, id: String): HttpResponseData {
        val row = row(inv, id) ?: return notFound("item", req.requestId)
        if (row.deletedAt == null) return error(409, "not_trashed", "Item is not in the trash", req.requestId)
        val doomed = subtree(inv, id).map { it.id }.toSet()
        itemsModel.removeAll { it.inventoryId == inv && it.id in doomed }
        return json(HttpStatusCode.NoContent, null, req.requestId)
    }

    private fun MockRequestHandleScope.lookupHere(req: Req, inv: String, tag: String): HttpResponseData {
        val row = itemsModel.firstOrNull { it.inventoryId == inv && tag.trim() in it.tags }
            ?: return notFound("tag", req.requestId)
        return json(HttpStatusCode.OK, itemJson(row), req.requestId)
    }

    private fun MockRequestHandleScope.lookupEverywhere(req: Req, tag: String): HttpResponseData {
        val mine = inventoriesModel.filter { roleOf(it.id, req.caller!!.id) != null }.map { it.id }.toSet()
        val matches = itemsModel.filter { it.inventoryId in mine && tag.trim() in it.tags }.sortedBy { it.inventoryId }
        return json(
            HttpStatusCode.OK,
            buildJsonObject {
                put(
                    "matches",
                    JsonArray(
                        matches.map { row ->
                            val owner = inventoriesModel.first { it.id == row.inventoryId }
                            buildJsonObject {
                                put("inventory", inventoryJson(owner, req.caller!!.id))
                                put("item", itemJson(row))
                            }
                        },
                    ),
                )
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.image(req: Req, inv: String, id: String): HttpResponseData {
        val row = row(inv, id)?.takeIf { it.image } ?: return notFound("image", req.requestId)
        val etag = "\"${version(row)}\""
        val headers = Headers.build {
            append(HttpHeaders.ETag, etag)
            append(HttpHeaders.CacheControl, "private, max-age=31536000, immutable")
            append("x-request-id", req.requestId)
        }
        if (req.ifNoneMatch == etag) {
            return respond(content = ByteArray(0), status = HttpStatusCode.NotModified, headers = headers)
        }
        return respond(
            content = IMAGE_BYTES,
            status = HttpStatusCode.OK,
            headers = Headers.build {
                appendAll(headers)
                append(HttpHeaders.ContentType, "image/jpeg")
            },
        )
    }

    private fun MockRequestHandleScope.json(
        status: HttpStatusCode,
        body: JsonElement?,
        requestId: String,
    ): HttpResponseData = respond(
        content = body?.toString() ?: "",
        status = status,
        headers = Headers.build {
            if (body != null) append(HttpHeaders.ContentType, "application/json")
            append("x-request-id", requestId)
        },
    )

    private fun MockRequestHandleScope.error(
        status: Int,
        code: String,
        message: String,
        requestId: String,
        details: JsonElement? = null,
    ): HttpResponseData = json(
        HttpStatusCode.fromValue(status),
        buildJsonObject {
            putJsonObject("error") {
                put("code", code)
                put("message", message)
                put("details", details ?: JsonNull)
                put("request_id", requestId)
            }
        },
        requestId,
    )

    private fun MockRequestHandleScope.notFound(resource: String, requestId: String): HttpResponseData =
        error(404, "not_found", "No such $resource", requestId, buildJsonObject { put("resource", resource) })

    private fun MockRequestHandleScope.tagTaken(tag: String, holderId: String, requestId: String): HttpResponseData =
        error(
            409,
            "tag_taken",
            "That tag is already on another item",
            requestId,
            buildJsonObject {
                put("tag", tag)
                put("item_id", holderId)
            },
        )

    private fun MockRequestHandleScope.validation(
        fields: List<Pair<String, String>>,
        requestId: String,
    ): HttpResponseData = error(
        422,
        "validation_failed",
        "Some fields are invalid",
        requestId,
        buildJsonArray {
            fields.forEach { (field, message) ->
                add(
                    buildJsonObject {
                        put("field", field)
                        put("message", message)
                    },
                )
            }
        },
    )
```

- [ ] **Step 5: Test harness — fixtures and the `TestGraph` shortcuts**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/Fixtures.kt`. The shelf is the e2e fixture set of spec 9.5, so a `commonTest` case and a Maestro flow describe the same thing.

```kotlin
package com.taldro.app.fake

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto

/** The e2e shelf of spec 9.5, in memory. `trashed` is the item after its `DELETE`. */
data class Seeded(
    val inventory: InventorySummary,
    val boxA: ItemDto,
    val boxB: ItemDto,
    val itemInB: ItemDto,
    val itemA: ItemDto,
    val itemC: ItemDto,
    val itemD: ItemDto,
    val trashed: ItemDto,
)

fun FakeTaldroServer.seedInventory(
    owner: FakeTaldroServer.FakeUser,
    name: String = "Home",
): Seeded {
    val inventory = addInventory(name, owner)
    val inv = inventory.id
    val boxA = addItem(inv, "e2e box A", tags = listOf("e2e-box-a"))
    val boxB = addItem(inv, "e2e box B", parentId = boxA.id, tags = listOf("e2e-box-b"))
    val itemInB = addItem(inv, "e2e in B", parentId = boxB.id, tags = listOf("e2e-item-in-b"))
    val itemA = addItem(inv, "e2e item A", tags = listOf("e2e-item-a"))
    val itemC = addItem(inv, "e2e item C", parentId = boxA.id, tags = listOf("e2e-item-c"))
    val itemD = addItem(inv, "e2e item D", tags = listOf("e2e-item-d"))
    val trashedLive = addItem(inv, "e2e trashed", tags = listOf("e2e-item-trashed"))
    trashItem(inv, trashedLive.id)
    return Seeded(
        inventory = inventory,
        boxA = item(inv, boxA.id)!!,
        boxB = item(inv, boxB.id)!!,
        itemInB = itemInB,
        itemA = itemA,
        itemC = itemC,
        itemD = itemD,
        trashed = item(inv, trashedLive.id)!!,
    )
}
```

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, add the task-6 shortcuts next to the ones tasks 3 and 4 left, and the `signedIn` helper the README's harness names:

```kotlin
    val cache get() = graph.itemCache
    val index get() = graph.index
    val items get() = graph.items
    val lookup get() = graph.lookup
    val trash get() = graph.trash
    val resolver get() = graph.resolver
    val images get() = graph.images

    /**
     * Sign in as [user], select [inventoryId] and wait for the index rebuild that selection launched: a full
     * listing on a graph built with `forceNoIndex = false`, and nothing at all under the default.
     */
    suspend fun signedIn(user: FakeTaldroServer.FakeUser, inventoryId: String): TestGraph {
        session.signIn(graph.baseUrl.value.value, user.token, server.userDto(user))
        session.selectInventory(inventoryId)
        session.indexRebuild?.join()
        return this
    }
```

`TestGraph` builds its graph with `forceNoIndex = true` unless a test says otherwise (task 3), so the rebuild every selection launches lists nothing in a test that is not about the index. That matters to every test that signs in with a canned token such as `tal_new`: the model answers the listing with a 401 for a token none of its users holds, the client fires `onUnauthorized`, and the graph signs the test's session out. **The index, repository and resolver tests below read the index or resolve tags through it, so every `TestGraph` in them is built with `forceNoIndex = false`**; the two `force_no_index` cases pass `true` so that they say what they test. A later task's test that reads the index opts in the same way.

- [ ] **Step 6: Failing tests — `ItemCacheTest` and `TagIndexTest`**

One rule these tests follow, and every later task inherits: **`advanceUntilIdle()` is a barrier for `FakeTaldroServer`.** Its `MockEngine` runs the handler on `Dispatchers.Unconfined` (task 3 set it, step 3 keeps it), in the coroutine that sent the request, and the answer resumes the caller on the caller's own dispatcher — the test scheduler. So when `advanceUntilIdle()` returns, every request the scheduler's work sent has been answered and the answer has been applied, `stateDispatcher` work included. It does not wait for three things: a request a `gate` holds, which stays held until the test completes `release` — await `Gate.arrived` to know the request got there, and after the release await the call or pump again; work that runs off the test scheduler, such as `ItemCacheTest`'s `Dispatchers.Default` writer, which the test joins; and `backgroundScope` work, because `advanceUntilIdle()` returns as soon as only that is left (task 4). **And a barrier is not a freeze: it advances virtual time, so every timer the code under test has armed also runs to its end before it returns** — the 8 s auto-dismiss a resolved sheet arms, the 400 ms quantity coalesce and the 600 ms flash of the tasks that follow. Where a timer must not fire before the assertion, pump with `runCurrent()` instead: the fake answers within the current virtual instant, so a request the current step sent is answered without the clock moving at all. No test in this task arms a timer — `REBUILD_DEBOUNCE` is compared against `clock`, never awaited — so every pump below is `advanceUntilIdle()`. Awaiting the real thing directly (a `suspend` call, `Job.join()`, `Gate.arrived.await()`, `state.first { … }`) stays correct everywhere.

Create `app/shared/src/commonTest/kotlin/com/taldro/app/cache/ItemCacheTest.kt`:

```kotlin
package com.taldro.app.cache

import com.taldro.app.fake.FakeTaldroServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ItemCacheTest {
    private fun server(): FakeTaldroServer = FakeTaldroServer()

    @Test
    fun apply_stores_the_item_and_get_is_a_snapshot_read() = runTest {
        val server = server()
        val owner = server.addUser("owner@taldro.test")
        val inventory = server.addInventory("Home", owner)
        val item = server.addItem(inventory.id, "drill")
        val cache = ItemCache(StandardTestDispatcher(testScheduler))

        assertNull(cache.get(item.id))
        cache.apply(item)
        assertEquals(item, cache.get(item.id))
        assertEquals(listOf(item.id), cache.items.value.keys.toList())
    }

    @Test
    fun an_older_copy_never_replaces_a_newer_one_and_an_equal_timestamp_applies() = runTest {
        val server = server()
        val owner = server.addUser("owner@taldro.test")
        val inventory = server.addInventory("Home", owner)
        val item = server.addItem(inventory.id, "drill")
        val cache = ItemCache(StandardTestDispatcher(testScheduler))
        val newer = item.copy(name = "newer", updatedAt = item.updatedAt + 1.minutes)
        val older = item.copy(name = "older", updatedAt = item.updatedAt - 1.minutes)
        val sameInstant = item.copy(name = "same", updatedAt = newer.updatedAt)

        cache.apply(newer)
        cache.apply(older)
        assertEquals("newer", cache.get(item.id)?.name, "a listing that started earlier cannot overwrite a PATCH")
        cache.apply(sameInstant)
        assertEquals("same", cache.get(item.id)?.name, "equal timestamps apply (5.5)")
    }

    @Test
    fun eviction_is_by_write_recency_and_reads_never_make_an_entry_young() = runTest {
        val server = server()
        val owner = server.addUser("owner@taldro.test")
        val inventory = server.addInventory("Home", owner)
        val a = server.addItem(inventory.id, "a")
        val b = server.addItem(inventory.id, "b")
        val c = server.addItem(inventory.id, "c")
        val cache = ItemCache(StandardTestDispatcher(testScheduler), capacity = 2)

        cache.apply(a)
        cache.apply(b)
        repeat(5) { cache.get(a.id) }
        cache.apply(c)
        assertEquals(setOf(b.id, c.id), cache.items.value.keys, "the oldest write goes, however often it was read")

        cache.apply(b.copy(name = "b again", updatedAt = b.updatedAt + 1.seconds))
        cache.apply(a)
        assertEquals(setOf(b.id, a.id), cache.items.value.keys, "re-writing b made it the newest, so c went")
    }

    @Test
    fun invalidate_drops_one_entry_and_clear_drops_all_of_them() = runTest {
        val server = server()
        val owner = server.addUser("owner@taldro.test")
        val inventory = server.addInventory("Home", owner)
        val a = server.addItem(inventory.id, "a")
        val b = server.addItem(inventory.id, "b")
        val cache = ItemCache(StandardTestDispatcher(testScheduler))

        cache.apply(a)
        cache.apply(b)
        cache.invalidate(a.id)
        assertNull(cache.get(a.id))
        assertEquals(b, cache.get(b.id))
        cache.clear()
        assertEquals(emptyMap(), cache.items.value)
    }

    @Test
    fun concurrent_pure_reads_leave_the_map_equal_to_a_sequential_replay() = runTest(timeout = 60.seconds) {
        val server = server()
        val owner = server.addUser("owner@taldro.test")
        val inventory = server.addInventory("Home", owner)
        val template = server.addItem(inventory.id, "template")
        val writer = Dispatchers.Default.limitedParallelism(1)
        val cache = ItemCache(writer, capacity = 512)
        val ids = List(2_000) { "i-$it" }

        val readers = List(4) {
            launch(Dispatchers.Default) {
                repeat(10_000) { n -> cache.get(ids[n % ids.size]); cache.items.value.size }
            }
        }
        val writes = launch(writer) {
            ids.forEachIndexed { n, id ->
                cache.apply(template.copy(id = id, updatedAt = template.updatedAt + n.seconds))
                if (n % 10 == 0) cache.invalidate(ids[maxOf(0, n - 5)])
            }
        }
        joinAll(*readers.toTypedArray(), writes)
        withContext(writer) { }

        val expected = Bounded<String, String>(512)
        ids.forEachIndexed { n, id ->
            expected.put(id, id)
            if (n % 10 == 0) expected.remove(ids[maxOf(0, n - 5)])
        }
        assertEquals(expected.snapshot().keys, cache.items.value.keys)
        advanceUntilIdle()
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/index/TagIndexTest.kt`:

```kotlin
package com.taldro.app.index

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class TagIndexTest {

    private class Fixture(val graph: TestGraph, val owner: FakeTaldroServer.FakeUser, val seeded: Seeded) {
        val inv get() = seeded.inventory.id
        val server get() = graph.server
        val index get() = graph.index
    }

    private suspend fun fixture(graph: TestGraph): Fixture {
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        return Fixture(graph, owner, seeded)
    }

    private fun listingCalls(f: Fixture): List<FakeTaldroServer.Recorded> =
        f.server.requests.filter { it.method == "GET" && it.path == "/inventories/${f.inv}/items" }

    @Test
    fun a_rebuild_pages_through_the_listing_indexes_every_tag_and_warns_above_two_thousand() = runTest {
        val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = graph.server.addUser("owner@taldro.test")
        val inventory = graph.server.addInventory("Home", owner)
        repeat(2_500) { n -> graph.server.addItem(inventory.id, "item $n", tags = listOf("tag-$n")) }
        graph.signedIn(owner, inventory.id)

        val state = graph.index.state.value
        assertTrue(state is IndexState.Ready, "state was $state")
        assertEquals(2_500, state.itemCount)
        val listingPath = "/inventories/${inventory.id}/items"
        val listings = graph.server.requests.filter { it.method == "GET" && it.path == listingPath }
        assertEquals(3, listings.size, "1000 per page, so 2500 items are three pages")
        assertNull(listings[0].query["cursor"])
        assertEquals("1000", listings[0].query["limit"])
        assertNotNull(listings[1].query["cursor"], "the second page follows next_cursor")
        assertNotNull(listings[2].query["cursor"])
        assertEquals("item 0", graph.index.lookup("tag-0")?.name)
        assertEquals("item 2499", graph.index.lookup("tag-2499")?.name)
        assertNotNull(graph.index.warning.value, "a debug build warns above 2000 entries")
    }

    @Test
    fun below_the_warning_threshold_nothing_is_logged() = runTest {
        val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        assertNull(f.index.warning.value)
    }

    @Test
    fun past_the_cap_the_index_is_Partial_and_the_rest_take_the_network_path() = runTest {
        val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = graph.server.addUser("owner@taldro.test")
        val inventory = graph.server.addInventory("Home", owner)
        repeat(25) { n -> graph.server.addItem(inventory.id, "item $n", tags = listOf("tag-$n")) }
        graph.signedIn(owner, inventory.id)
        val small = TagIndex(
            api = graph.graph.client,
            active = graph.active,
            dispatcher = graph.dispatcher,
            debug = true,
            clock = graph.clock,
            maxItems = 10,
        )

        small.rebuild()

        val state = small.state.value
        assertTrue(state is IndexState.Partial, "state was $state")
        assertEquals(10, state.itemCount)
        assertNotNull(small.lookup("tag-0"))
        assertNull(small.lookup("tag-24"), "past the cap the tag misses and 5.4's network path answers")
        assertEquals(5_000, graph.index.maxItems, "the shipped cap is 5000 (5.5)")
    }

    @Test
    fun isDescendant_walks_parents_and_says_no_when_a_link_is_missing() = runTest {
        val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))

        assertTrue(f.index.isDescendant(f.seeded.itemInB.id, ofId = f.seeded.boxA.id), "in B, B in A")
        assertTrue(f.index.isDescendant(f.seeded.boxB.id, ofId = f.seeded.boxA.id))
        assertFalse(f.index.isDescendant(f.seeded.boxA.id, ofId = f.seeded.itemInB.id))
        assertFalse(
            f.index.isDescendant(f.seeded.boxA.id, ofId = f.seeded.boxA.id),
            "an item is not its own descendant",
        )
        assertFalse(f.index.isDescendant("i-unknown", ofId = f.seeded.boxA.id), "a missing link is advisory: false")
    }

    @Test
    fun apply_honours_updated_at_and_drops_the_tags_the_item_lost() = runTest {
        val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val boxA = f.seeded.boxA

        f.index.apply(boxA.copy(tags = listOf("e2e-box-a", "extra"), updatedAt = boxA.updatedAt + 1.seconds))
        assertEquals(boxA.id, f.index.lookup("extra")?.itemId)

        f.index.apply(boxA.copy(name = "stale", tags = listOf("stale-tag"), updatedAt = boxA.updatedAt - 1.seconds))
        assertEquals("e2e box A", f.index.byId(boxA.id)?.name, "an older body is a no-op")
        assertNull(f.index.lookup("stale-tag"))

        f.index.apply(boxA.copy(tags = listOf("e2e-box-a"), updatedAt = boxA.updatedAt + 2.seconds))
        assertNull(f.index.lookup("extra"), "a tag removed on Item stops resolving immediately")
        assertEquals(boxA.id, f.index.lookup("e2e-box-a")?.itemId)
    }

    @Test
    fun remove_and_a_trashed_body_drop_the_entry_with_every_tag() = runTest {
        val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))

        f.index.remove(f.seeded.itemA.id)
        assertNull(f.index.lookup("e2e-item-a"))
        assertNull(f.index.byId(f.seeded.itemA.id))

        val trashedC = f.seeded.itemC.copy(
            deletedAt = f.graph.clock.now(),
            updatedAt = f.seeded.itemC.updatedAt + 1.seconds,
        )
        f.index.apply(trashedC)
        assertNull(f.index.lookup("e2e-item-c"), "the index holds live items only, as a rebuild would")
    }

    @Test
    fun writes_during_a_rebuild_are_replayed_onto_the_new_snapshot() = runTest {
        val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val gate = f.server.gate("GET", "/inventories/${f.inv}/items")
        val rebuild = async { f.index.rebuild() }

        gate.arrived.await()
        val boxA = f.seeded.boxA
        val tags = listOf("e2e-box-a", "landed-mid-rebuild")
        f.index.apply(boxA.copy(tags = tags, updatedAt = boxA.updatedAt + 5.seconds))
        gate.release.complete(Unit)
        rebuild.await()

        assertEquals(boxA.id, f.index.lookup("landed-mid-rebuild")?.itemId, "no write applied during a rebuild is lost")
        assertEquals(boxA.id, f.index.lookup("e2e-box-a")?.itemId)
        assertTrue(f.index.state.value is IndexState.Ready)
    }

    @Test
    fun force_no_index_reports_Disabled_and_every_lookup_misses() = runTest {
        val graph = TestGraph(scheduler = testScheduler, forceNoIndex = true)
        val f = fixture(graph)

        assertEquals(IndexState.Disabled, f.index.state.value)
        assertNull(f.index.lookup("e2e-box-a"))
        assertNull(f.index.byId(f.seeded.boxA.id))
        assertTrue(listingCalls(f).isEmpty(), "a disabled index never lists")

        // A write-through from the miss path lands in the snapshot and still never answers a lookup.
        f.index.apply(f.seeded.boxA)
        assertNotNull(f.index.byId(f.seeded.boxA.id), "apply is not disabled; nothing has to know about the flag")
        assertNull(f.index.lookup("e2e-box-a"), "every scan of the session takes the miss path (5.5)")
    }

    @Test
    fun refresh_is_debounced_and_a_request_after_the_window_builds_again() = runTest {
        val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.server.clearRequests()

        val first = f.server.gate("GET", "/inventories/${f.inv}/items")
        f.index.refresh()
        first.arrived.await()
        first.release.complete(Unit)
        f.index.state.first { it is IndexState.Ready }

        f.index.refresh()
        advanceUntilIdle()
        assertEquals(1, listingCalls(f).size, "a second request inside 5 s is dropped without a call")

        f.graph.clock.advance(6.seconds)
        val second = f.server.gate("GET", "/inventories/${f.inv}/items")
        f.index.refresh()
        second.arrived.await()
        second.release.complete(Unit)
        f.index.state.first { it is IndexState.Ready }
        assertEquals(2, listingCalls(f).size)
    }

    @Test
    fun a_rebuild_that_404s_on_the_inventory_reports_it_gone_and_keeps_the_old_snapshot() = runTest {
        val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val gone = mutableListOf<String>()
        val collector = launch { f.graph.active.gone.toList(gone) }
        f.server.fail(
            method = "GET",
            pathPrefix = "/inventories/${f.inv}/items",
            status = 404,
            code = "not_found",
            details = buildJsonObject { put("resource", "inventory") },
            times = 1,
        )

        f.index.rebuild()

        assertEquals(listOf(f.inv), gone, "6.8 takes over; the index does not")
        assertEquals(f.seeded.boxA.id, f.index.lookup("e2e-box-a")?.itemId, "a failed rebuild keeps the old snapshot")
        collector.cancel()
    }

    @Test
    fun clear_empties_both_maps() = runTest {
        val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.index.clear()
        assertNull(f.index.lookup("e2e-box-a"))
        assertNull(f.index.byId(f.seeded.boxA.id))
        assertEquals(IndexState.Empty, f.index.state.value)
    }
}
```

- [ ] **Step 7: Failing tests — property, repository, resolver and the Coil case**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/index/TagIndexPropertyTest.kt`:

```kotlin
package com.taldro.app.index

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * Random create / move / trash / restore sequences leave the write-through index agreeing with a
 * naive rebuild from the same server. `childCount` is deliberately out of scope: a write-through
 * only ever sees the item the server returned, never its old siblings, and 5.4's confirmation is
 * what refreshes a count. The tag map and the parent links are what the index is asked for.
 *
 * Two asymmetries of the design bound what "agreeing" can mean, and the generator respects both:
 * trashing a box takes its whole subtree on the server, so `ItemRepository.trash` drops the whole
 * indexed subtree (`TagIndex.removeSubtree`) and the two sides stay equal; **restore** is the
 * mirror image and cannot be closed locally, because the server restores every row of the deletion
 * while `POST …/restore` answers with the root alone (6.6), so this generator restores only a
 * trashed **leaf**. A restored descendant is simply missing from the index until the next rebuild,
 * which costs one extra round trip on 5.4's miss path and never a wrong answer.
 */
class TagIndexPropertyTest {

    @Test
    fun random_write_sequences_agree_with_a_fresh_rebuild() = runTest(timeout = 120.seconds) {
        for (seed in 1..5) {
            val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = graph.server.addUser("owner-$seed@taldro.test")
            val seeded = graph.server.seedInventory(owner)
            graph.signedIn(owner, seeded.inventory.id)
            val random = Random(seed)
            val inv = seeded.inventory.id

            repeat(40) { step ->
                val live = graph.server.items(inv).filter { it.deletedAt == null }
                val trashed = graph.server.items(inv).filter { it.deletedAt != null }
                when (random.nextInt(4)) {
                    0 -> graph.items.create(
                        com.taldro.app.api.generated.models.CreateItem(
                            name = "created $seed-$step",
                            parentId = live.randomOrNull(random)?.id,
                            tags = listOf("tag-$seed-$step"),
                        ),
                    )
                    1 -> live.randomOrNull(random)?.let { item ->
                        graph.items.move(item.id, live.filter { it.id != item.id }.randomOrNull(random)?.id)
                    }
                    2 -> live.randomOrNull(random)?.let { graph.items.trash(it.id) }
                    else ->
                        trashed.filter { candidate -> trashed.none { it.parentId == candidate.id } }
                            .randomOrNull(random)
                            ?.let { graph.items.restore(it.id) }
                }
            }

            assertAgrees(graph, inv, "seed $seed")
        }
    }

    @Test
    fun applies_interleaved_into_a_running_rebuild_agree_with_a_fresh_rebuild() = runTest(timeout = 120.seconds) {
        val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        val inv = seeded.inventory.id
        val random = Random(99)

        val gate = graph.server.gate("GET", "/inventories/$inv/items")
        val rebuild = async { graph.index.rebuild() }
        gate.arrived.await()
        repeat(6) { step ->
            val live = graph.server.items(inv).filter { it.deletedAt == null }
            val victim = live.randomOrNull(random) ?: return@repeat
            graph.items.addTag(victim.id, "mid-$step")
        }
        gate.release.complete(Unit)
        rebuild.await()

        assertAgrees(graph, inv, "interleaved")
    }

    private suspend fun assertAgrees(graph: TestGraph, inv: String, label: String) {
        val fresh = TagIndex(
            api = graph.graph.client,
            active = graph.active,
            dispatcher = graph.dispatcher,
            debug = false,
            clock = graph.clock,
        )
        fresh.rebuild()

        val live = graph.server.items(inv).filter { it.deletedAt == null }
        val tags = graph.server.items(inv).flatMap { it.tags }.distinct()
        assertEquals(
            tags.associateWith { fresh.lookup(it)?.itemId },
            tags.associateWith { graph.index.lookup(it)?.itemId },
            "$label: the tag map disagrees",
        )
        assertEquals(
            live.associate { it.id to fresh.byId(it.id)?.parentId },
            live.associate { it.id to graph.index.byId(it.id)?.parentId },
            "$label: the parent links disagree",
        )
        assertEquals(
            live.associate { it.id to it.name },
            live.associate { it.id to graph.index.byId(it.id)?.name },
            "$label: a name is stale",
        )
    }

    private fun <T> List<T>.randomOrNull(random: Random): T? = if (isEmpty()) null else this[random.nextInt(size)]
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/repo/ItemRepositoryTest.kt`:

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.cache.ListKeys
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemRepositoryTest {

    private class Fixture(val graph: TestGraph, val owner: FakeTaldroServer.FakeUser, val seeded: Seeded) {
        val inv get() = seeded.inventory.id
        val server get() = graph.server
        val items get() = graph.items

        /** Recorded (method, path after `/inventories/{inv}`), in order. */
        fun trace(): List<Pair<String, String>> =
            server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }
    }

    private suspend fun fixtureOf(graph: TestGraph): Fixture {
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        graph.server.clearRequests()
        return Fixture(graph, owner, seeded)
    }

    @Test
    fun get_returns_the_path_and_applies_the_item_to_the_cache_and_the_index() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

        val result = f.items.get(f.seeded.itemInB.id)

        val detail = (result as ApiResult.Ok).value
        assertEquals(listOf(f.seeded.boxA.id, f.seeded.boxB.id), detail.path.map { it.id }, "root first, parent last")
        assertEquals("e2e in B", f.graph.cache.get(f.seeded.itemInB.id)?.name)
        assertEquals(f.seeded.itemInB.id, f.graph.index.lookup("e2e-item-in-b")?.itemId)
    }

    @Test
    fun get_on_a_trashed_item_is_a_404_naming_the_item() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        assertTrue(f.server.item(f.inv, f.seeded.trashed.id)?.deletedAt != null, "the model still holds it, trashed")

        val result = f.items.get(f.seeded.trashed.id)

        val error = (result as ApiResult.Err).error as TaldroError.NotFound
        assertEquals("item", error.resource, "GET …/items/{id} is live-only; only the lookups include trashed items")
        assertNull(f.graph.cache.get(f.seeded.trashed.id))
    }

    @Test
    fun children_stores_one_page_under_the_children_key() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

        f.items.children(f.seeded.boxA.id)
        f.items.children(null)
        advanceUntilIdle() // ListCache stores on stateDispatcher, which the test scheduler runs

        assertEquals(
            setOf(f.seeded.boxB.id, f.seeded.itemC.id),
            f.graph.lists.peek<ItemsPage>(ListKeys.children(f.seeded.boxA.id))?.value?.items?.map { it.id }?.toSet(),
        )
        assertEquals(
            setOf(f.seeded.boxA.id, f.seeded.itemA.id, f.seeded.itemD.id),
            f.graph.lists.peek<ItemsPage>(ListKeys.children(null))?.value?.items?.map { it.id }?.toSet(),
            "children:root is the top level",
        )
        assertEquals(listOf("1000", "1000"), f.server.requests.map { it.query["limit"] })
        assertEquals(listOf(f.seeded.boxA.id, "root"), f.server.requests.map { it.query["parent"] })
    }

    @Test
    fun patch_refuses_a_body_carrying_tags_or_properties() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

        assertFailsWith<IllegalArgumentException> { f.items.patch(f.seeded.itemA.id, UpdateItem(tags = listOf("x"))) }
        assertFailsWith<IllegalArgumentException> {
            f.items.patch(f.seeded.itemA.id, UpdateItem(properties = mapOf("k" to "v")))
        }
        assertTrue(f.server.requests.isEmpty(), "the rule is enforced before any request")
    }

    @Test
    fun tags_and_properties_are_read_modify_write_with_the_GET_immediately_before_the_PATCH() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val id = f.seeded.itemA.id

        f.items.addTag(id, "second-tag")
        f.items.setProperty(id, "color", "red")
        f.items.setProperty(id, "size", "M")
        f.items.removeProperty(id, "color")
        f.items.removeTag(id, "e2e-item-a")

        assertEquals(
            List(5) { listOf("GET" to "/items/$id", "PATCH" to "/items/$id") }.flatten(),
            f.trace(),
            "every tags/properties write fetches first (5.8)",
        )
        val stored = f.server.item(f.inv, id)!!
        assertEquals(listOf("second-tag"), stored.tags)
        assertEquals(mapOf("size" to "M"), stored.properties)
        val lastBody = f.server.requests.last().body!!.jsonObject
        assertEquals(setOf("tags"), lastBody.keys, "a partial body carries only what changed")
    }

    @Test
    fun move_to_the_root_and_removeImage_send_explicit_nulls_and_nothing_else_is_ever_null() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val withImage = f.server.addItem(f.inv, "photographed", parentId = f.seeded.boxA.id, withImage = true)

        f.items.move(withImage.id, null)
        val moveBody = f.server.requests.last().body!!.jsonObject
        assertEquals(JsonNull, moveBody["parent_id"])
        assertEquals(setOf("parent_id"), moveBody.keys)

        f.items.removeImage(withImage.id)
        val imageBody = f.server.requests.last().body!!.jsonObject
        assertEquals(JsonNull, imageBody["image"])
        assertEquals(setOf("image"), imageBody.keys)

        f.items.patch(withImage.id, UpdateItem(name = "renamed"))
        f.items.setQuantity(withImage.id, 2_000_000)
        assertEquals(1_000_000, f.server.item(f.inv, withImage.id)!!.quantity, "clamped to 0…1 000 000 (API 10)")
        val protectedFields = listOf("name", "description", "quantity", "tags", "properties")
        val nulled = f.server.requests
            .filter { it.method == "PATCH" }
            .flatMap { req -> protectedFields.filter { req.body!!.jsonObject[it] == JsonNull } }
        assertEquals(emptyList(), nulled, "a null for these five is a 422 (API 9)")
    }

    @Test
    fun create_move_trash_and_restore_invalidate_the_children_keys_they_touch() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        suspend fun warm() {
            f.items.children(null)
            f.items.children(f.seeded.boxA.id)
            f.items.children(f.seeded.boxB.id)
            advanceUntilIdle()
        }

        warm()
        f.items.create(CreateItem(name = "fresh", parentId = f.seeded.boxA.id))
        advanceUntilIdle()
        assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(f.seeded.boxA.id)))
        assertTrue(f.graph.lists.keys().contains(ListKeys.children(null)), "an untouched level keeps its page")

        warm()
        f.items.move(f.seeded.itemC.id, f.seeded.boxB.id)
        advanceUntilIdle()
        assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(f.seeded.boxA.id)), "the previous box")
        assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(f.seeded.boxB.id)), "and the new one")

        warm()
        f.items.trash(f.seeded.itemD.id)
        advanceUntilIdle()
        assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(null)))
        assertNull(f.graph.lists.peek<List<Any>>(ListKeys.TRASH))
        assertNull(f.graph.cache.get(f.seeded.itemD.id))
        assertNull(f.graph.index.lookup("e2e-item-d"), "a trashed item stops resolving")

        warm()
        val restored = f.items.restore(f.seeded.trashed.id)
        advanceUntilIdle()
        assertEquals("e2e trashed", (restored as ApiResult.Ok).value.name)
        assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(null)))
        assertEquals(f.seeded.trashed.id, f.graph.index.lookup("e2e-item-trashed")?.itemId, "write-through")
    }

    @Test
    fun trashing_a_box_drops_its_whole_subtree_from_the_index_and_the_item_cache() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.items.get(f.seeded.itemInB.id)

        f.items.trash(f.seeded.boxA.id)
        advanceUntilIdle()

        assertNull(f.graph.index.lookup("e2e-box-a"))
        assertNull(f.graph.index.lookup("e2e-box-b"), "one DELETE trashes the subtree, so the index drops it")
        assertNull(f.graph.index.lookup("e2e-item-in-b"))
        assertNull(f.graph.index.lookup("e2e-item-c"))
        assertNull(f.graph.index.byId(f.seeded.itemInB.id))
        assertNull(f.graph.cache.get(f.seeded.itemInB.id), "every dropped id leaves the item cache too")
        assertEquals(f.seeded.itemA.id, f.graph.index.lookup("e2e-item-a")?.itemId, "a sibling is untouched")
    }

    @Test
    fun purging_a_subtree_trashed_elsewhere_drops_every_entry_the_index_still_holds() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.graph.trash.list()
        advanceUntilIdle()
        f.server.trashItem(f.inv, f.seeded.boxA.id)   // another device trashed it; this one never heard

        f.graph.trash.purge(f.seeded.boxA.id)
        advanceUntilIdle()

        assertNull(f.graph.index.lookup("e2e-box-a"))
        assertNull(f.graph.index.lookup("e2e-item-in-b"), "purge drops what the missed trash left behind")
        assertNull(f.graph.lists.peek<List<Any>>(ListKeys.TRASH), "the trash listing refetches after a purge")
        assertEquals(f.seeded.itemA.id, f.graph.index.lookup("e2e-item-a")?.itemId)
    }

    @Test
    fun a_404_or_409_on_a_write_invalidates_the_item_the_levels_and_the_index() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.items.children(f.seeded.boxA.id)
        f.items.get(f.seeded.boxA.id)
        advanceUntilIdle()
        assertEquals("e2e box A", f.graph.cache.get(f.seeded.boxA.id)?.name)
        val rebuild = f.server.gate("GET", "/inventories/${f.inv}/items")

        val result = f.items.move(f.seeded.boxA.id, f.seeded.itemInB.id)
        advanceUntilIdle()

        assertTrue((result as ApiResult.Err).error is TaldroError.Cycle)
        assertNull(f.graph.cache.get(f.seeded.boxA.id))
        assertTrue(f.graph.lists.keys().none { it.startsWith(ListKeys.CHILDREN) }, "every level is refetched (6.4)")
        rebuild.arrived.await()
        rebuild.release.complete(Unit)
    }

    @Test
    fun a_tag_taken_conflict_invalidates_the_holder_named_in_the_details() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.items.get(f.seeded.itemA.id)
        // `exact = true`: addTag reads `GET …/items/{id}` immediately before its PATCH (5.8), and a prefix
        // gate would hold that read instead of the rebuild — the call would never return to release it.
        val rebuild = f.server.gate("GET", "/inventories/${f.inv}/items", exact = true)

        val result = f.items.addTag(f.seeded.itemD.id, "e2e-item-a")
        advanceUntilIdle()

        val error = (result as ApiResult.Err).error as TaldroError.TagTaken
        assertEquals(f.seeded.itemA.id, error.itemId)
        assertNull(f.graph.cache.get(f.seeded.itemA.id), "the holder from details.item_id is the stale one")
        rebuild.arrived.await()
        rebuild.release.complete(Unit)
    }

    @Test
    fun a_404_naming_the_inventory_is_reported_gone_and_never_refreshes_the_index() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val gone = mutableListOf<String>()
        val collector = launch { f.graph.active.gone.toList(gone) }
        f.server.fail(
            method = "PATCH",
            pathPrefix = "/inventories/${f.inv}/items/",
            status = 404,
            code = "not_found",
            details = buildJsonObject { put("resource", "inventory") },
        )

        val result = f.items.patch(f.seeded.itemA.id, UpdateItem(name = "nope"))
        advanceUntilIdle() // `reportGone` only buffers the id; the collector appends it when the scheduler runs it

        assertTrue(result is ApiResult.Err)
        assertEquals(listOf(f.inv), gone)
        assertEquals(
            f.seeded.itemA.id,
            f.graph.index.lookup("e2e-item-a")?.itemId,
            "6.4 is skipped for this error, which is what stops the loop (6.8)",
        )
        collector.cancel()
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanResolverTest.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.index.IndexState
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanResolverTest {

    private class Fixture(val graph: TestGraph, val owner: FakeTaldroServer.FakeUser, val seeded: Seeded) {
        val inv get() = seeded.inventory.id
        val server get() = graph.server
        suspend fun steps(tag: String): List<ResolveStep> = graph.resolver.resolve(tag).toList()
        fun paths(): List<String> = server.requests.map { it.path }
    }

    private suspend fun fixtureOf(graph: TestGraph): Fixture {
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        graph.server.clearRequests()
        return Fixture(graph, owner, seeded)
    }

    private fun confirmed(steps: List<ResolveStep>): ResolveStep.Confirmed {
        assertEquals(1, steps.count { it is ResolveStep.Confirmed }, "exactly one Confirmed")
        assertTrue(steps.count { it is ResolveStep.Provisional } <= 1, "at most one Provisional")
        assertTrue(steps.last() is ResolveStep.Confirmed, "Confirmed is last")
        return steps.last() as ResolveStep.Confirmed
    }

    @Test
    fun an_index_hit_the_server_agrees_with_is_Here_and_not_corrected() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

        val steps = f.steps("e2e-item-a")

        assertEquals(f.seeded.itemA.id, (steps.first() as ResolveStep.Provisional).entry.itemId)
        val step = confirmed(steps)
        val here = step.resolution as Resolution.Here
        assertEquals(f.seeded.itemA.id, here.item.id)
        assertEquals(f.inv, here.inventory.id)
        assertEquals(emptyList(), here.elsewhere, "the per-inventory lookup carries no elsewhere list")
        assertEquals(false, step.corrected)
        assertEquals(listOf("/inventories/${f.inv}/lookup/e2e-item-a"), f.paths())
    }

    @Test
    fun an_index_hit_the_server_contradicts_is_corrected() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val holder = f.server.addItem(f.inv, "the real holder")
        f.graph.items.removeTag(f.seeded.itemA.id, "e2e-item-a")
        f.graph.items.addTag(holder.id, "e2e-item-a")
        // The index is now what it would be after the tag moved without this device hearing about it.
        f.graph.index.apply(f.seeded.itemA.copy(tags = listOf("e2e-item-a"), updatedAt = f.graph.clock.now()))
        f.server.clearRequests()

        val step = confirmed(f.steps("e2e-item-a"))

        assertEquals(holder.id, (step.resolution as Resolution.Here).item.id)
        assertEquals(true, step.corrected)
    }

    @Test
    fun an_index_hit_on_a_trashed_item_is_TrashedHere_and_corrected() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.graph.index.apply(f.seeded.trashed.copy(deletedAt = null))
        f.server.clearRequests()

        val step = confirmed(f.steps("e2e-item-trashed"))

        val trashed = step.resolution as Resolution.TrashedHere
        assertEquals(f.seeded.trashed.id, trashed.item.id)
        assertEquals(f.inv, trashed.inventory.id)
        assertEquals(true, step.corrected)
    }

    @Test
    fun a_404_on_the_tag_drops_the_entry_and_falls_back_to_the_global_lookup() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val other = f.server.addInventory("Other", f.owner)
        f.server.addItem(other.id, "twin", tags = listOf("ghost"))
        f.graph.index.apply(f.seeded.itemA.copy(tags = listOf("e2e-item-a", "ghost")))
        f.server.clearRequests()

        val steps = f.steps("ghost")

        val step = confirmed(steps)
        assertEquals(other.id, (step.resolution as Resolution.Elsewhere).match.inventory.id)
        assertEquals(true, step.corrected)
        assertEquals(listOf("/inventories/${f.inv}/lookup/ghost", "/lookup/ghost"), f.paths())
        assertNull(f.graph.index.lookup("ghost"), "the stale entry is dropped")
    }

    @Test
    fun a_404_naming_the_inventory_fails_the_scan_and_keeps_the_guess() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.server.fail(
            method = "GET",
            pathPrefix = "/inventories/${f.inv}/lookup/",
            status = 404,
            code = "not_found",
            details = buildJsonObject { put("resource", "inventory") },
        )

        val step = confirmed(f.steps("e2e-item-a"))

        val failed = step.resolution as Resolution.Failed
        assertEquals(f.seeded.itemA.id, failed.guess?.itemId, "the guess is kept for the Failed sheet's hint")
        assertEquals(false, step.corrected)
        assertEquals(1, f.paths().size, "no global fallback for an inventory that is gone")
    }

    @Test
    fun a_server_failure_on_the_confirmation_is_Failed_with_the_guess() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        f.server.fail("GET", "/inventories/${f.inv}/lookup/", 503, "unavailable")

        val step = confirmed(f.steps("e2e-item-a"))

        val failed = step.resolution as Resolution.Failed
        assertTrue(failed.error is TaldroError.Server)
        assertEquals(f.seeded.itemA.id, failed.guess?.itemId)
        assertEquals(false, step.corrected)
    }

    @Test
    fun an_index_miss_classifies_the_global_lookup_and_adds_a_Here_to_the_index() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val fresh = f.server.addItem(f.inv, "arrived after the build", tags = listOf("late"))

        val steps = f.steps("late")

        assertTrue(steps.none { it is ResolveStep.Provisional }, "a miss opens the skeleton, not a provisional sheet")
        val step = confirmed(steps)
        assertEquals(fresh.id, (step.resolution as Resolution.Here).item.id)
        assertEquals(false, step.corrected)
        assertEquals(listOf("/lookup/late"), f.paths())
        assertEquals(fresh.id, f.graph.index.lookup("late")?.itemId, "the miss path warms the index")
    }

    @Test
    fun one_foreign_match_is_Elsewhere_and_several_are_Several() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val second = f.server.addInventory("Second", f.owner)
        val third = f.server.addInventory("Third", f.owner)
        f.server.addItem(second.id, "there", tags = listOf("shared"))

        val one = confirmed(f.steps("shared"))
        assertEquals(second.id, (one.resolution as Resolution.Elsewhere).match.inventory.id)

        f.server.addItem(third.id, "there too", tags = listOf("shared"))
        val many = confirmed(f.steps("shared"))
        assertEquals(
            listOf(second.id, third.id),
            (many.resolution as Resolution.Several).matches.map { it.inventory.id },
        )
    }

    @Test
    fun no_match_anywhere_is_Unknown_and_a_network_failure_is_Failed_without_a_guess() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

        assertEquals(Resolution.Unknown("nobody-holds-this"), confirmed(f.steps("nobody-holds-this")).resolution)

        // Two, not one: task 2's HttpRequestRetry retries a GET once on an exception, so a single
        // failure is swallowed by the retry and the lookup would answer Unknown again.
        f.server.failNetwork("GET", "/lookup/", times = 2)
        val step = confirmed(f.steps("nobody-holds-this"))
        val failed = step.resolution as Resolution.Failed
        assertTrue(failed.error is TaldroError.Network)
        assertNull(failed.guess)
    }

    @Test
    fun a_tag_carrying_a_slash_and_a_question_mark_reaches_the_lookup_as_one_path_segment() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
        val payload = "TALDRO/e2e?run=1"
        val labelled = f.server.addItem(f.inv, "QR labelled", tags = listOf(payload))

        val step = confirmed(f.steps(payload))

        assertEquals(labelled.id, (step.resolution as Resolution.Here).item.id)
        // The generated LookupApi would send `/lookup/TALDRO/e2e` and lose `?run=1` to the query (task 2's pin).
        assertEquals(2, f.paths().single().count { it == '/' }, "the payload travels as one encoded segment")
    }

    @Test
    fun force_no_index_sends_every_scan_down_the_miss_path() = runTest {
        val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = true))

        val steps = f.steps("e2e-item-a")

        assertEquals(IndexState.Disabled, f.graph.index.state.value)
        assertTrue(steps.none { it is ResolveStep.Provisional })
        assertEquals(listOf("/lookup/e2e-item-a"), f.paths())
        assertEquals(f.seeded.itemA.id, (confirmed(steps).resolution as Resolution.Here).item.id)

        // Pass 2 of flow 07 scans the same tag again. The first scan's write-through put the item in the
        // snapshot (`LookupRepository.everywhere` applies every match in the active inventory), so without
        // the flag on `lookup` the second scan would be provisional and the confirmation row would vanish.
        val again = f.steps("e2e-item-a")

        assertTrue(again.none { it is ResolveStep.Provisional }, "the second scan misses too")
        assertEquals(listOf("/lookup/e2e-item-a", "/lookup/e2e-item-a"), f.paths())
        assertEquals(f.seeded.itemA.id, (confirmed(again).resolution as Resolution.Here).item.id)
    }

    @Test
    fun a_tag_past_a_Partial_cap_takes_the_miss_path() = runTest {
        val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = graph.server.addUser("owner@taldro.test")
        val inventory = graph.server.addInventory("Home", owner)
        repeat(25) { n -> graph.server.addItem(inventory.id, "item $n", tags = listOf("tag-$n")) }
        graph.signedIn(owner, inventory.id)
        graph.server.clearRequests()

        assertTrue(graph.index.state.value is IndexState.Ready)
        assertNull(graph.index.lookup("tag-nope"))
        val steps = graph.resolver.resolve("tag-24").toList()
        assertTrue(steps.first() is ResolveStep.Provisional, "an indexed tag is provisional")
        val unindexed = graph.resolver.resolve("tag-nope").toList()
        assertTrue(unindexed.none { it is ResolveStep.Provisional }, "an unindexed tag misses, as under Partial")
    }

}
```

Append to task 2's `app/shared/src/commonTest/kotlin/com/taldro/app/net/TaldroClientTest.kt` — inside the existing class — the case the README's gate names for this task:

```kotlin
    @Test
    fun image_requests_share_the_client_so_the_bearer_travels_and_a_304_is_honoured() = runTest {
        val server = FakeTaldroServer()
        val owner = server.addUser("owner@taldro.test")
        val inventory = server.addInventory("Home", owner)
        val item = server.addItem(inventory.id, "photographed", withImage = true)
        val origin = "https://staging.api.taldro.com"
        val client = TaldroClient(BaseUrl(origin).value, token = { owner.token }, engine = server.engine, debug = true)
        val ref = item.thumbRef()!!

        assertEquals("$origin${ref.path}", absoluteImageUrl(origin, ref), "the origin only; the path carries /api/v1")
        assertTrue(ref.path.contains("size=thumb"))

        val first = client.http.get(absoluteImageUrl(origin, ref))
        assertEquals(HttpStatusCode.OK, first.status)
        assertEquals(owner.token, server.requests.last().bearer, "Coil's fetcher is this client, so the bearer travels")
        assertEquals("private, max-age=31536000, immutable", first.headers[HttpHeaders.CacheControl])

        val etag = first.headers[HttpHeaders.ETag]!!
        val second = client.http.get(absoluteImageUrl(origin, ref)) { header(HttpHeaders.IfNoneMatch, etag) }
        assertEquals(HttpStatusCode.NotModified, second.status, "CacheControlCacheStrategy revalidates with the ETag")
    }
```

and the three imports it needs that task 2's file does not already carry (`io.ktor.client.request.get`, `HttpHeaders` and `HttpStatusCode` are there; a second copy is a duplicate import):

```kotlin
import com.taldro.app.images.absoluteImageUrl
import com.taldro.app.images.thumbRef
import io.ktor.client.request.header
```

- [ ] **Step 8: Run to verify failure**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.cache.ItemCacheTest' \
  --tests 'com.taldro.app.index.*' --tests 'com.taldro.app.repo.ItemRepositoryTest' \
  --tests 'com.taldro.app.scan.ScanResolverTest' --tests 'com.taldro.app.net.TaldroClientTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `e: … Unresolved reference 'ItemCache'`, `'TagIndex'`, `'IndexState'`, `'ItemRepository'`, `'ScanResolver'`, `'ResolveStep'`, `'Resolution'`, `'absoluteImageUrl'` and `'thumbRef'` — every symbol steps 9 to 13 create — and, in `TestGraph.kt`, `'itemCache'`, `'index'`, `'items'`, `'lookup'`, `'trash'`, `'resolver'` and `'images'` on `AppGraph`, which step 14 adds. `FakeTaldroServer` and `Fixtures.kt` compile already; if they do not, fix them before writing any production code.

- [ ] **Step 9: `ItemCache`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/cache/ItemCache.kt`:

```kotlin
package com.taldro.app.cache

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ClearablePart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Items by id, in memory only (spec 6.3). [get] is a pure snapshot read from any thread; every
 * mutation runs on `dispatcher`, the single writer of 5.1. Eviction is by **write** recency: a read
 * never touches the structure, because a read-recency LRU would make a view model a second writer.
 */
class ItemCache(
    private val dispatcher: CoroutineDispatcher,
    val capacity: Int = DEFAULT_CAPACITY,
) : ClearablePart {

    private val stored = Bounded<String, ItemDto>(capacity)
    private val _items = MutableStateFlow<Map<String, ItemDto>>(emptyMap())

    /** Insertion-ordered snapshot, newest write last. */
    val items: StateFlow<Map<String, ItemDto>> = _items.asStateFlow()

    fun get(id: String): ItemDto? = _items.value[id]

    /** Write-through under the `updated_at` rule of 5.5; re-inserts at the newest end. */
    suspend fun apply(item: ItemDto): Unit = withContext(dispatcher) {
        val current = stored[item.id]
        if (current != null && current.updatedAt > item.updatedAt) return@withContext
        stored.put(item.id, item)
        _items.value = stored.snapshot()
    }

    suspend fun invalidate(id: String): Unit = withContext(dispatcher) {
        stored.remove(id)
        _items.value = stored.snapshot()
    }

    override suspend fun clear(): Unit = withContext(dispatcher) {
        stored.clear()
        _items.value = emptyMap()
    }

    companion object {
        const val DEFAULT_CAPACITY = 256
    }
}
```

Run from `app/`: `./gradlew --no-daemon :shared:compileDebugKotlinAndroid`

Expected: `BUILD SUCCESSFUL` — `commonMain` compiles. The test source set is one compilation unit, so no test can run green until step 14 has wired the graph; steps 9 to 13 each check `commonMain` only. If `Bounded.put` does not re-insert an existing key at the newest end, fix `Bounded` (task 4) rather than `ItemCache` — the write-recency rule is `Bounded`'s job and `ListCacheTest` asserts the same thing.

- [ ] **Step 10: `TagIndex` and its three companions**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/index/IndexEntry.kt`:

```kotlin
package com.taldro.app.index

import kotlin.time.Instant

/** The projection of an item the index keeps (spec 5.5). Never an `ItemDto`. */
data class IndexEntry(
    val itemId: String,
    val name: String,
    val parentId: String?,
    val thumbUrl: String?,
    val childCount: Int,
    val tags: List<String>,
    val updatedAt: Instant,
)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/index/IndexState.kt`:

```kotlin
package com.taldro.app.index

import kotlin.time.Instant

sealed interface IndexState {
    data object Empty : IndexState

    data class Loading(val pages: Int) : IndexState

    data class Ready(val builtAt: Instant, val itemCount: Int) : IndexState

    /** The cap was reached: the first [itemCount] items are indexed, the rest take the network path. */
    data class Partial(val builtAt: Instant, val itemCount: Int) : IndexState

    /** The debug `force_no_index` launch extra. */
    data object Disabled : IndexState
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/index/IndexJournal.kt`:

```kotlin
package com.taldro.app.index

import com.taldro.app.api.generated.models.ItemDto

/**
 * The `apply` / `remove` calls recorded while a rebuild is running. They are replayed onto the new
 * map before it is swapped in (5.5), so no write applied during a rebuild is lost.
 */
internal class IndexJournal {
    private val ops = mutableListOf<Op>()

    fun record(op: Op) {
        ops += op
    }

    fun drain(): List<Op> {
        val out = ops.toList()
        ops.clear()
        return out
    }

    sealed interface Op {
        data class Apply(val item: ItemDto) : Op

        data class Remove(val itemId: String) : Op
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/index/TagIndex.kt`:

```kotlin
package com.taldro.app.index

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.IndexPart
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * `tag -> IndexEntry` for the active inventory, plus `itemId -> IndexEntry` (spec 5.5). An
 * accelerator, never a truth: every provisional sheet is confirmed against the server before any
 * write, so a stale entry costs a `CORRECTED` sheet and never a wrong write.
 *
 * Reads are lock-free snapshot reads from any thread. Every mutation runs on `dispatcher` — the one
 * writer of 5.1 — and publishes a fresh immutable snapshot.
 */
@Suppress("LongParameterList")
class TagIndex(
    private val api: TaldroClient,
    private val active: ActiveInventory,
    private val dispatcher: CoroutineDispatcher,
    private val debug: Boolean,
    private val forceNoIndex: Boolean = false,
    private val clock: AppClock = SystemClock,
    val maxItems: Int = MAX_ITEMS,
) : IndexPart {

    private data class Snapshot(
        val byTag: Map<String, IndexEntry> = emptyMap(),
        val byId: Map<String, IndexEntry> = emptyMap(),
    )

    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private val buildLock = Mutex()
    private val snapshot = MutableStateFlow(Snapshot())
    private val _state = MutableStateFlow<IndexState>(if (forceNoIndex) IndexState.Disabled else IndexState.Empty)
    private val _warning = MutableStateFlow<String?>(null)
    private var journal: IndexJournal? = null
    private var lastRefreshAt: Instant? = null

    val state: StateFlow<IndexState> = _state.asStateFlow()

    /** The debug size warning of 5.5; null in release builds and below [WARN_ABOVE] entries. */
    val warning: StateFlow<String?> = _warning.asStateFlow()

    /**
     * The resolver's guess, and null while `force_no_index` is set: spec 5.5 says every scan takes 5.4's
     * miss path under the flag, for the whole session and not only until the first write lands. The
     * write-through carries on — [apply] and [remove] keep the snapshot honest, so nothing has to know
     * about the flag — and nothing reads it: this is the only call that decides a provisional sheet, while
     * [byId] and [isDescendant] label a row or advise a cycle check and change no path.
     */
    fun lookup(tag: String): IndexEntry? = if (forceNoIndex) null else snapshot.value.byTag[tag]

    fun byId(itemId: String): IndexEntry? = snapshot.value.byId[itemId]

    /** Walks `parentId` upwards. Advisory: a missing link answers false and the server's `cycle` decides. */
    fun isDescendant(itemId: String, ofId: String): Boolean {
        if (itemId == ofId) return false
        val byId = snapshot.value.byId
        var parent = byId[itemId]?.parentId
        var hops = 0
        while (parent != null && hops < MAX_DEPTH) {
            if (parent == ofId) return true
            parent = byId[parent]?.parentId
            hops += 1
        }
        return false
    }

    /** Full build for `active.current`, coalesced: a concurrent caller waits for the build in flight. */
    override suspend fun rebuild() {
        if (forceNoIndex) {
            withContext(dispatcher) { _state.value = IndexState.Disabled }
            return
        }
        buildLock.withLock { build() }
    }

    /** Requests a rebuild (6.4). Debounced by [REBUILD_DEBOUNCE]; a request during a build queues one more run. */
    fun refresh() {
        if (forceNoIndex) return
        scope.launch {
            val now = clock.now()
            val last = lastRefreshAt
            if (last != null && now - last < REBUILD_DEBOUNCE) return@launch
            lastRefreshAt = now
            rebuild()
        }
    }

    suspend fun apply(item: ItemDto): Unit = withContext(dispatcher) {
        journal?.record(IndexJournal.Op.Apply(item))
        snapshot.value = snapshot.value.applying(item)
    }

    suspend fun remove(itemId: String): Unit = withContext(dispatcher) {
        journal?.record(IndexJournal.Op.Remove(itemId))
        snapshot.value = snapshot.value.removing(itemId)
    }

    /**
     * Drops [rootId] and every descendant the index knows, which is what one `DELETE` does on the server:
     * trashing or purging a box takes its whole subtree with it (API 9), and the response names the root
     * alone. Returns the ids it dropped — [rootId] included even when nothing was indexed for it — so the
     * caller invalidates exactly the same items in `ItemCache`. See "Plan defects found" 8.
     */
    suspend fun removeSubtree(rootId: String): Set<String> = withContext(dispatcher) {
        val doomed = subtreeIds(snapshot.value, rootId)
        doomed.forEach { id ->
            journal?.record(IndexJournal.Op.Remove(id))
            snapshot.value = snapshot.value.removing(id)
        }
        doomed
    }

    override suspend fun clear(): Unit = withContext(dispatcher) {
        snapshot.value = Snapshot()
        _warning.value = null
        _state.value = if (forceNoIndex) IndexState.Disabled else IndexState.Empty
    }

    /** One pass of 5.5 — page, cap, replay the journal, swap — kept whole so the journal window has one owner. */
    @Suppress("LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth")
    private suspend fun build() {
        val inventoryId = active.id
        if (inventoryId == null) {
            clear()
            return
        }
        val previous = _state.value
        withContext(dispatcher) {
            journal = IndexJournal()
            _state.value = IndexState.Loading(0)
        }
        var fresh = Snapshot()
        var cursor: String? = null
        var pages = 0
        var capped = false
        while (true) {
            val page = api.call { items.listItems(inventoryId, limit = PAGE_LIMIT.toLong(), cursor = cursor) }
            when (page) {
                is ApiResult.Err -> {
                    val error = page.error
                    if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
                        active.reportGone(inventoryId)
                    }
                    // Scanning continues from the snapshot that is already published (11.3).
                    withContext(dispatcher) {
                        journal = null
                        _state.value = previous
                    }
                    return
                }

                is ApiResult.Ok -> {
                    pages += 1
                    for (item in page.value.items) {
                        if (fresh.byId.size >= maxItems) {
                            capped = true
                            break
                        }
                        fresh = fresh.applying(item)
                    }
                    withContext(dispatcher) { _state.value = IndexState.Loading(pages) }
                    cursor = page.value.nextCursor
                    if (capped || cursor == null) break
                }
            }
        }
        withContext(dispatcher) {
            for (op in journal?.drain().orEmpty()) {
                fresh = when (op) {
                    is IndexJournal.Op.Apply -> fresh.applying(op.item)
                    is IndexJournal.Op.Remove -> fresh.removing(op.itemId)
                }
            }
            journal = null
            snapshot.value = fresh
            val builtAt = clock.now()
            val count = fresh.byId.size
            _state.value = if (capped) IndexState.Partial(builtAt, count) else IndexState.Ready(builtAt, count)
            _warning.value = if (debug && count > WARN_ABOVE) {
                "tag index holds $count items; scanning stays correct but the index is large"
            } else {
                null
            }
        }
    }

    private fun Snapshot.applying(item: ItemDto): Snapshot {
        val current = byId[item.id]
        if (current != null && current.updatedAt > item.updatedAt) return this
        if (item.deletedAt != null) return removing(item.id)
        val entry = IndexEntry(
            itemId = item.id,
            name = item.name,
            parentId = item.parentId,
            thumbUrl = item.image?.thumbUrl,
            childCount = item.childCount.toInt(),
            tags = item.tags,
            updatedAt = item.updatedAt,
        )
        val tags = byTag.toMutableMap()
        current?.tags?.forEach { old ->
            if (old !in entry.tags && tags[old]?.itemId == item.id) tags.remove(old)
        }
        entry.tags.forEach { tag -> tags[tag] = entry }
        return Snapshot(byTag = tags, byId = byId + (item.id to entry))
    }

    private fun Snapshot.removing(itemId: String): Snapshot {
        val current = byId[itemId] ?: return this
        val tags = byTag.toMutableMap()
        current.tags.forEach { tag -> if (tags[tag]?.itemId == itemId) tags.remove(tag) }
        return Snapshot(byTag = tags, byId = byId - itemId)
    }

    /** [rootId] plus every entry reachable downwards through `parentId`, bounded by [MAX_DEPTH]. */
    private fun subtreeIds(from: Snapshot, rootId: String): Set<String> {
        val out = linkedSetOf(rootId)
        var frontier = setOf(rootId)
        var hops = 0
        while (frontier.isNotEmpty() && hops < MAX_DEPTH) {
            frontier = from.byId.values
                .filter { it.parentId in frontier && it.itemId !in out }
                .map { it.itemId }
                .toSet()
            out += frontier
            hops += 1
        }
        return out
    }

    companion object {
        const val MAX_ITEMS = 5_000
        const val WARN_ABOVE = 2_000
        const val PAGE_LIMIT = 1_000
        const val MAX_DEPTH = 64
        val REBUILD_DEBOUNCE = 5.seconds
    }
}
```

`childCount` and the listing's `limit` are `int64` in the API, so the generated property and parameter are `Long`: `toInt()` is the projection on the way in and `PAGE_LIMIT.toLong()` the conversion on the way out, and the published constants stay `Int`.

Run from `app/`: `./gradlew --no-daemon :shared:compileDebugKotlinAndroid`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 11: `ItemRepository`, `LookupRepository`, `TrashRepository`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt`:

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.ItemDetail
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.NullableField
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.patchBody
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Every item read and write (spec 6.6). Returned items are applied write-through to [ItemCache] and
 * [TagIndex]; a write invalidates the `children:` keys it touched; a 404 or 409 on a write runs 6.4;
 * a 404 whose `details.resource` names the inventory goes to [ActiveInventory.reportGone] (6.8).
 * The repository never holds or calls `Session`.
 */
class ItemRepository(
    private val client: TaldroClient,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val lists: ListCache,
    private val active: ActiveInventory,
) {

    suspend fun get(id: String): ApiResult<ItemDetail> {
        val inv = active.id ?: return noInventory()
        return finish(client.call { items.getItem(inv, id) }, inv) { applyItem(it.toItem()) }
    }

    /** One page of a level; stored under `children:<parentId ?: "root">` for Browse and Item (6.3). */
    suspend fun children(parentId: String?, limit: Int = CHILDREN_LIMIT): ApiResult<ItemsPage> {
        val inv = active.id ?: return noInventory()
        val result = client.call { items.listItems(inv, parent = parentId ?: ROOT, limit = limit.toLong()) }
        return finish(result, inv) { page ->
            page.items.forEach { index.apply(it) }
            lists.put(ListKeys.children(parentId), page)
        }
    }

    suspend fun search(q: String, limit: Int = SEARCH_LIMIT): ApiResult<ItemsPage> {
        val inv = active.id ?: return noInventory()
        return finish(client.call { items.listItems(inv, q = q, limit = limit.toLong()) }, inv) { page ->
            page.items.forEach { index.apply(it) }
        }
    }

    suspend fun create(body: CreateItem): ApiResult<ItemDto> {
        val inv = active.id ?: return noInventory()
        val result = client.call { items.createItem(inv, body) }
        return finish(
            result = result,
            inv = inv,
            onOk = { item ->
                applyItem(item)
                lists.invalidate(ListKeys.children(item.parentId))
            },
            onErr = { invalidateOnWriteFailure(it, null) },
        )
    }

    /** Partial update. Rejects `tags` and `properties`: those go through the read-modify-write pairs (5.8). */
    suspend fun patch(
        id: String,
        body: UpdateItem,
        nulls: Set<NullableField> = emptySet(),
    ): ApiResult<ItemDto> {
        require(body.tags == null && body.properties == null) {
            "patch() cannot send tags or properties; use addTag/removeTag/setProperty/removeProperty (spec 5.8)"
        }
        return send(id, body, nulls)
    }

    suspend fun move(id: String, parentId: String?): ApiResult<ItemDto> {
        val previous = cache.get(id)?.parentId ?: index.byId(id)?.parentId
        val nulls = if (parentId == null) setOf(NullableField.PARENT_ID) else emptySet()
        val result = patch(id, UpdateItem(parentId = parentId), nulls)
        if (result is ApiResult.Ok) {
            lists.invalidate(ListKeys.children(previous))
            lists.invalidate(ListKeys.children(result.value.parentId))
        }
        return result
    }

    suspend fun setQuantity(id: String, quantity: Int): ApiResult<ItemDto> =
        patch(id, UpdateItem(quantity = quantity.coerceIn(0, MAX_QUANTITY)))

    suspend fun addTag(id: String, tag: String): ApiResult<ItemDto> =
        readModifyWrite(id) { fresh -> UpdateItem(tags = (fresh.tags + tag).distinct()) }

    suspend fun removeTag(id: String, tag: String): ApiResult<ItemDto> =
        readModifyWrite(id) { fresh -> UpdateItem(tags = fresh.tags.filterNot { it == tag }) }

    suspend fun setProperty(id: String, key: String, value: String): ApiResult<ItemDto> =
        setProperties(id) { it + (key to value) }

    suspend fun removeProperty(id: String, key: String): ApiResult<ItemDto> =
        setProperties(id) { it - key }

    suspend fun setProperties(
        id: String,
        mutate: (Map<String, String>) -> Map<String, String>,
    ): ApiResult<ItemDto> = readModifyWrite(id) { fresh -> UpdateItem(properties = mutate(fresh.properties)) }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun setImage(id: String, jpeg: ByteArray): ApiResult<ItemDto> =
        patch(id, UpdateItem(image = ImageWrite(base64 = Base64.Default.encode(jpeg), mime = "image/jpeg")))

    suspend fun removeImage(id: String): ApiResult<ItemDto> =
        patch(id, UpdateItem(), nulls = setOf(NullableField.IMAGE))

    suspend fun trash(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        val previous = cache.get(id)?.parentId ?: index.byId(id)?.parentId
        val result = client.call { items.deleteItem(inv, id) }
        return finish(
            result = result,
            inv = inv,
            onOk = {
                // One DELETE trashes the whole subtree (API 9) and answers 204, so the local index is the
                // only thing that knows the descendants: drop them here, or their tags keep resolving to
                // items the server has already trashed.
                index.removeSubtree(id).forEach { cache.invalidate(it) }
                lists.invalidate(ListKeys.children(previous))
                lists.invalidate(ListKeys.TRASH)
            },
            onErr = { invalidateOnWriteFailure(it, id) },
        )
    }

    suspend fun restore(id: String): ApiResult<ItemDto> {
        val inv = active.id ?: return noInventory()
        val result = client.call { items.restoreItem(inv, id) }
        return finish(
            result = result,
            inv = inv,
            onOk = { item ->
                // The mirror image of `trash`, and it cannot be closed locally: the server restores every
                // row of the deletion while the body carries the root alone, so restored descendants stay
                // out of the index until the next rebuild and 5.4's miss path answers for them meanwhile.
                applyItem(item)
                lists.invalidate(ListKeys.children(item.parentId))
                lists.invalidate(ListKeys.TRASH)
            },
            onErr = { invalidateOnWriteFailure(it, id) },
        )
    }

    /** The rule of 5.8: `GET` immediately before the `PATCH`, body computed from what came back. */
    private suspend fun readModifyWrite(id: String, body: (ItemDto) -> UpdateItem): ApiResult<ItemDto> =
        when (val fresh = get(id)) {
            is ApiResult.Err -> fresh
            is ApiResult.Ok -> send(id, body(fresh.value.toItem()), emptySet())
        }

    /** The one place a `PATCH` body is sent: the `JsonObject` of [patchBody] through `raw {}` (6.1). */
    private suspend fun send(id: String, body: UpdateItem, nulls: Set<NullableField>): ApiResult<ItemDto> {
        val inv = active.id ?: return noInventory()
        val payload = patchBody(client.json, body, nulls)
        val result = client.raw(
            {
                patch("inventories/$inv/items/$id") {
                    contentType(ContentType.Application.Json)
                    setBody(payload)
                }
            },
            ItemDto.serializer(),
        )
        return finish(result, inv, onOk = { applyItem(it) }, onErr = { invalidateOnWriteFailure(it, id) })
    }

    private suspend fun applyItem(item: ItemDto) {
        cache.apply(item)
        if (item.inventoryId == active.id) index.apply(item)
    }

    private suspend fun <T> finish(
        result: ApiResult<T>,
        inv: String,
        onErr: suspend (TaldroError) -> Unit = {},
        onOk: suspend (T) -> Unit,
    ): ApiResult<T> {
        when (result) {
            is ApiResult.Ok -> onOk(result.value)
            is ApiResult.Err -> if (!reportGoneIfInventory(result.error, inv)) onErr(result.error)
        }
        return result
    }

    /** 6.8: a 404 naming the inventory is never an item error and never refreshes anything. */
    private fun reportGoneIfInventory(error: TaldroError, inv: String): Boolean {
        val gone = error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY
        if (gone) active.reportGone(inv)
        return gone
    }

    /** 6.4: any 404 or 409 on a write. */
    private suspend fun invalidateOnWriteFailure(error: TaldroError, itemId: String?) {
        val stale = when (error) {
            is TaldroError.TagTaken -> error.itemId
            is TaldroError.NotFound, is TaldroError.Cycle, is TaldroError.NotTrashed -> itemId
            else -> return
        }
        if (stale != null) cache.invalidate(stale)
        lists.invalidate(ListKeys.CHILDREN)
        index.refresh()
    }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))

    companion object {
        const val CHILDREN_LIMIT = 1_000
        const val SEARCH_LIMIT = 50
        const val MAX_QUANTITY = 1_000_000
        const val ROOT = "root"
    }
}

/**
 * `GET …/items/{id}` answers `ItemDetail`: `ItemDto`'s thirteen fields, flattened into an independent class, plus
 * `path`. A field-by-field copy keeps the cache and the index storing plain `ItemDto`s and needs no `Json`, so any
 * caller can use it; read `path` off the `ItemDetail` before converting. A required field the generator adds to
 * `ItemDto` stops this compiling, which is the signal wanted.
 */
fun ItemDetail.toItem(): ItemDto =
    ItemDto(
        childCount = childCount,
        createdAt = createdAt,
        description = description,
        id = id,
        inventoryId = inventoryId,
        name = name,
        properties = properties,
        quantity = quantity,
        tags = tags,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        image = image,
        parentId = parentId,
    )
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/repo/LookupRepository.kt`:

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupResponse
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ItemCache
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import io.ktor.client.request.get
import io.ktor.http.encodeURLPathPart

/**
 * The two lookup endpoints (API 7). No screen calls them: `ScanResolver` is the only caller (5.1). Both go through
 * `raw {}` with the tag percent-encoded as one path segment, never through the generated `LookupApi`: a QR payload
 * carries `/`, `?` or `#`, which the generated operation splits into the wrong route (task 2 deprecates
 * `GeneratedApis.lookup` for exactly this, and `TaldroClientTest` pins it).
 */
class LookupRepository(
    private val client: TaldroClient,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val active: ActiveInventory,
) {

    /** `GET /inventories/{inv}/lookup/{tag}` — trashed items included, which is what makes 5.4's case two possible. */
    suspend fun inInventory(tag: String): ApiResult<ItemDto> {
        val inv = active.id ?: return ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))
        val path = "inventories/$inv/lookup/${tag.encodeURLPathPart()}"
        val result = client.raw({ get(path) }, ItemDto.serializer())
        when (result) {
            is ApiResult.Ok -> {
                cache.apply(result.value)
                index.apply(result.value)
            }

            is ApiResult.Err -> {
                val error = result.error
                if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
                    active.reportGone(inv)
                }
            }
        }
        return result
    }

    /** `GET /lookup/{tag}` — every inventory the caller is a member of; an empty match list is a 200. */
    suspend fun everywhere(tag: String): ApiResult<LookupResponse> {
        val result = client.raw({ get("lookup/${tag.encodeURLPathPart()}") }, LookupResponse.serializer())
        if (result is ApiResult.Ok) {
            val activeId = active.id
            result.value.matches.forEach { match ->
                cache.apply(match.item)
                if (match.inventory.id == activeId) index.apply(match.item)
            }
        }
        return result
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/repo/TrashRepository.kt`:

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError

/**
 * The trash tab of 4.7. The listing is live-only in the caches' sense: trashed items are never put
 * into [ItemCache] or [TagIndex], which hold what a rebuild would hold.
 */
class TrashRepository(
    private val client: TaldroClient,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val lists: ListCache,
    private val active: ActiveInventory,
) {

    /** The API caps this listing at 1000 entries; the screen renders a footer when it receives that many. */
    suspend fun list(): ApiResult<List<TrashEntry>> {
        val inv = active.id ?: return noInventory()
        val result = client.call { trash.listTrash(inv) }
        return finish(result, inv) { lists.put(ListKeys.TRASH, it) }
    }

    suspend fun purge(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        val result = client.call { trash.purgeItem(inv, id) }
        return finish(result, inv) {
            // A purge takes the subtree with it, exactly as a trash does. Entries for the descendants
            // survive to this point only when the trash that created them happened on another device,
            // which is why this is the second place the subtree rule applies.
            index.removeSubtree(id).forEach { cache.invalidate(it) }
            lists.invalidate(ListKeys.TRASH)
            lists.invalidate(ListKeys.CHILDREN)
        }
    }

    suspend fun purgeAll(): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        val result = client.call { trash.purgeAll(inv) }
        return finish(result, inv) {
            lists.invalidate(ListKeys.TRASH)
            lists.invalidate(ListKeys.CHILDREN)
        }
    }

    private suspend fun <T> finish(result: ApiResult<T>, inv: String, onOk: suspend (T) -> Unit): ApiResult<T> {
        when (result) {
            is ApiResult.Ok -> onOk(result.value)
            is ApiResult.Err -> {
                val error = result.error
                if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
                    active.reportGone(inv)
                }
            }
        }
        return result
    }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))
}
```

Run from `app/`: `./gradlew --no-daemon :shared:compileDebugKotlinAndroid`

Expected: `BUILD SUCCESSFUL`. If `client.raw` takes its lambda and serializer in the other order, or `patchBody`'s parameter is named differently, follow task 2's file — it is the contract.

- [ ] **Step 12: `Resolution`, `ResolveStep`, `ScanResolver`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/Resolution.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.index.IndexEntry
import com.taldro.app.net.TaldroError

/** What a scan turned out to be (spec 5.3). The class name is what the `resolve.variant` node renders. */
sealed interface Resolution {
    val tag: String

    /** One live match in the active inventory. [elsewhere] lists matches in other inventories. */
    data class Here(
        override val tag: String,
        val item: ItemDto,
        val inventory: InventorySummary,
        val elsewhere: List<LookupMatch>,
    ) : Resolution

    /** The active inventory's match is trashed (`deleted_at != null`). */
    data class TrashedHere(
        override val tag: String,
        val item: ItemDto,
        val inventory: InventorySummary,
    ) : Resolution

    /** No match in the active inventory, exactly one elsewhere. */
    data class Elsewhere(override val tag: String, val match: LookupMatch) : Resolution

    /** No match in the active inventory, more than one elsewhere. */
    data class Several(override val tag: String, val matches: List<LookupMatch>) : Resolution

    /** No match anywhere the user is a member. */
    data class Unknown(override val tag: String) : Resolution

    /** The lookup itself failed; [guess] is the index entry when there was one. */
    data class Failed(override val tag: String, val error: TaldroError, val guess: IndexEntry?) : Resolution
}

val Resolution.variantName: String get() = this::class.simpleName!!
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ResolveStep.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.index.IndexEntry

/** The two steps of 5.4: the index guess, then the server's answer. */
sealed interface ResolveStep {
    data class Provisional(val entry: IndexEntry) : ResolveStep

    data class Confirmed(val resolution: Resolution, val corrected: Boolean) : ResolveStep
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanResolver.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ItemCache
import com.taldro.app.index.IndexEntry
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.LookupRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow

/**
 * A tag becomes a [Resolution] (spec 5.4): the local index guess first, then the server's word. No
 * screen calls a lookup endpoint; this is the only caller of [LookupRepository]. It reads the active
 * inventory from [ActiveInventory] and never from `Session` (5.1).
 */
@Suppress("LongParameterList")
class ScanResolver(
    private val index: TagIndex,
    /** Unused: every call goes through the repositories. Kept because this signature is fixed by the plan. */
    @property:Suppress("unused", "UnusedPrivateProperty") private val api: TaldroClient,
    private val active: ActiveInventory,
    /** Unused: the repositories are what write the cache. Kept for the same reason as [api]. */
    @property:Suppress("unused", "UnusedPrivateProperty") private val cache: ItemCache,
    private val lookup: LookupRepository,
    @property:Suppress("unused", "UnusedPrivateProperty") private val items: ItemRepository,
) {

    /** Emits [ResolveStep.Provisional] at most once, then exactly one [ResolveStep.Confirmed]. */
    fun resolve(tag: String): Flow<ResolveStep> = flow {
        val inventory = active.current.value
        val guess = index.lookup(tag)
        if (inventory == null) {
            val error = TaldroError.BadRequest(null, "No inventory is selected", null)
            emit(ResolveStep.Confirmed(Resolution.Failed(tag, error, guess), corrected = false))
            return@flow
        }
        if (guess == null) {
            classifyEverywhere(tag, inventory, guess = null, corrected = false)
            return@flow
        }
        emit(ResolveStep.Provisional(guess))
        when (val answer = lookup.inInventory(tag)) {
            is ApiResult.Ok -> {
                val item = answer.value
                val trashed = item.deletedAt != null
                val resolution = if (trashed) {
                    Resolution.TrashedHere(tag, item, inventory)
                } else {
                    Resolution.Here(tag, item, inventory, elsewhere = emptyList())
                }
                emit(ResolveStep.Confirmed(resolution, corrected = trashed || item.id != guess.itemId))
            }

            is ApiResult.Err -> {
                val error = answer.error
                val namesInventory = error is TaldroError.NotFound &&
                    error.resource == ErrorParser.RESOURCE_INVENTORY
                if (error is TaldroError.NotFound && !namesInventory) {
                    // `details.resource` named the tag or the item: the entry is stale, so drop it and ask
                    // every inventory instead (5.4). The inventory case is 6.8's and keeps the guess.
                    index.remove(guess.itemId)
                    classifyEverywhere(tag, inventory, guess = null, corrected = true)
                } else {
                    emit(ResolveStep.Confirmed(Resolution.Failed(tag, error, guess), corrected = false))
                }
            }
        }
    }

    private suspend fun FlowCollector<ResolveStep>.classifyEverywhere(
        tag: String,
        inventory: InventorySummary,
        guess: IndexEntry?,
        corrected: Boolean,
    ) {
        when (val answer = lookup.everywhere(tag)) {
            is ApiResult.Err ->
                emit(ResolveStep.Confirmed(Resolution.Failed(tag, answer.error, guess), corrected = false))

            is ApiResult.Ok -> {
                val matches = answer.value.matches
                val here = matches.firstOrNull { it.inventory.id == inventory.id }
                val elsewhere = matches.filter { it.inventory.id != inventory.id }
                val resolution = when {
                    here != null && here.item.deletedAt == null ->
                        Resolution.Here(tag, here.item, inventory, elsewhere)

                    here != null -> Resolution.TrashedHere(tag, here.item, inventory)
                    matches.isEmpty() -> Resolution.Unknown(tag)
                    matches.size == 1 -> Resolution.Elsewhere(tag, matches.first())
                    else -> Resolution.Several(tag, matches)
                }
                emit(ResolveStep.Confirmed(resolution, corrected))
            }
        }
    }
}
```

Run from `app/`: `./gradlew --no-daemon :shared:compileDebugKotlinAndroid`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 13: The Coil loader**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/images/ImageRef.kt`:

```kotlin
package com.taldro.app.images

import com.taldro.app.api.generated.models.ItemDto

/** An image path from the API: absolute and already carrying `/api/v1/…?v=<version>` (spec 6.5, API 8). */
data class ImageRef(val path: String)

fun ItemDto.thumbRef(): ImageRef? = image?.thumbUrl?.let(::ImageRef)

fun ItemDto.imageRef(): ImageRef? = image?.url?.let(::ImageRef)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/images/ImageRefMapper.kt`:

```kotlin
package com.taldro.app.images

import coil3.map.Mapper
import coil3.request.Options
import kotlinx.coroutines.flow.StateFlow

/** Prefixes the origin from `BaseUrl`, never the `/api/v1/` default request base (6.5). */
class ImageRefMapper(private val baseUrl: StateFlow<String>) : Mapper<ImageRef, String> {
    override fun map(data: ImageRef, options: Options): String = absoluteImageUrl(baseUrl.value, data)
}

/** The full URL is Coil's cache key, so a replaced image (`?v=` changes) is a new key. */
fun absoluteImageUrl(origin: String, ref: ImageRef): String = origin.trimEnd('/') + ref.path
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/images/ImageLoaderFactory.kt`:

```kotlin
package com.taldro.app.images

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.taldro.app.net.TaldroClient
import kotlinx.coroutines.flow.StateFlow
import okio.Path

/**
 * One loader for the whole app (6.5). It fetches through the authenticated [TaldroClient.http], so
 * the bearer header and the timeouts are the app's, and honours `Cache-Control` plus `ETag`, so an
 * expired entry is revalidated with `If-None-Match` and a 304 refreshes it.
 *
 * `diskCacheDir` is a parameter because `commonMain` cannot ask a `PlatformContext` for a cache
 * directory; `TaldroApplication` passes `cacheDir/taldro_images`.
 */
fun imageLoader(
    context: PlatformContext,
    client: TaldroClient,
    baseUrl: StateFlow<String>,
    diskCacheDir: Path,
): ImageLoader = ImageLoader.Builder(context)
    .components {
        add(ImageRefMapper(baseUrl))
        add(
            KtorNetworkFetcherFactory(
                httpClient = { client.http },
                cacheStrategy = { CacheControlCacheStrategy() },
            ),
        )
    }
    .memoryCache { MemoryCache.Builder().maxSizePercent(context, MEMORY_FRACTION).build() }
    .diskCache { DiskCache.Builder().directory(diskCacheDir).maxSizeBytes(DISK_CACHE_BYTES).build() }
    .build()

private const val MEMORY_FRACTION = 0.25
private const val DISK_CACHE_BYTES = 128L * 1024 * 1024
```

Run from `app/`: `./gradlew --no-daemon :shared:compileDebugKotlinAndroid :shared:compileCommonMainKotlinMetadata`

Expected: `BUILD SUCCESSFUL` for both — the iOS compilation is what proves nothing JVM-only leaked into `commonMain` (spec 7.5). If `KtorNetworkFetcherFactory` in Coil 3.3.0 names its parameters differently, read the artifact's signature and keep the two arguments: the shared `HttpClient` and `CacheControlCacheStrategy()`.

- [ ] **Step 14: Wiring — `AppGraph`, `TaldroApplication`**

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, add the imports:

```kotlin
import coil3.ImageLoader
import com.taldro.app.auth.ImageCachePart
import com.taldro.app.cache.ItemCache
import com.taldro.app.index.TagIndex
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.LookupRepository
import com.taldro.app.repo.TrashRepository
import com.taldro.app.scan.ScanResolver
import kotlinx.coroutines.flow.StateFlow
```

Add one constructor parameter, immediately before `launchBaseUrl` — the position the README's `di` block gives it. `stateDispatcher` stays last, where task 4 put it, and every call site passes named arguments, so none of them changes:

```kotlin
    /** Android supplies `imageLoader(context, client, baseUrl, cacheDir)`; commonTest supplies nothing. */
    imageLoaderFactory: ((TaldroClient, StateFlow<String>) -> ImageLoader)? = null,
```

Immediately after the `client` property, add — `stateDispatcher` is task 4's last constructor parameter, not a body property, so it is in scope in every initializer:

```kotlin
    val itemCache: ItemCache = ItemCache(stateDispatcher)
```

Immediately after the `listCache` property, add:

```kotlin
    val index: TagIndex = TagIndex(
        api = client,
        active = activeInventory,
        dispatcher = stateDispatcher,
        debug = debug,
        forceNoIndex = forceNoIndex,
        clock = clock,
    )
```

Immediately after the `inventories` property (task 4's `InventoryRepository`), add — this is the order of spec section 8 and it never changes:

```kotlin
    val items: ItemRepository = ItemRepository(client, itemCache, index, listCache, activeInventory)
    val lookup: LookupRepository = LookupRepository(client, itemCache, index, activeInventory)
    val trash: TrashRepository = TrashRepository(client, itemCache, index, listCache, activeInventory)
    val resolver: ScanResolver = ScanResolver(index, client, activeInventory, itemCache, lookup, items)
    val images: ImageLoader? = imageLoaderFactory?.invoke(client, baseUrl.value)
```

**Add** three named arguments to the `SessionParts(…)` call in the `session` property. Do not replace the argument list: `listCache = listCache` is task 4's and `scanner = scanner` is task 5's (present whenever task 5 merged first), and dropping either is a silent regression — `Session.signOut` would stop clearing the list cache or stop disarming the scanner, and no test in this task would notice.

```kotlin
        parts = SessionParts(
            // …every argument already here stays: listCache = listCache (task 4), scanner = scanner (task 5)…
            itemCache = itemCache,
            index = index,
            images = images?.let { loader ->
                object : ImageCachePart {
                    override fun clearAll() {
                        loader.memoryCache?.clear()
                        loader.diskCache?.clear()
                    }
                }
            },
        ),
```

`ItemCache` implements task 3's `ClearablePart` and `TagIndex` its `IndexPart`, so both go in as they are; Coil's `ImageLoader` is a third-party class and gets the adapter above, whose one method is `clearAll()` because that is what `ImageCachePart` declares — it is what 11.4's "Coil memory and disk caches cleared" means. `pipeline` and `tape` stay unset here: task 7 fills them, and `Session` skips a null part.

In `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, add the imports:

```kotlin
import coil3.SingletonImageLoader
import com.taldro.app.images.imageLoader
import okio.Path.Companion.toPath
```

In `fun graph(extras: Extras): AppGraph`, keep every argument the call already passes and append one more before the closing parenthesis:

```kotlin
            imageLoaderFactory = { client, baseUrl ->
                imageLoader(this, client, baseUrl, cacheDir.resolve("taldro_images").absolutePath.toPath())
            },
```

The function is a single `synchronized(lock) { built ?: AppGraph(…).also { built = it } }` expression, so there is no statement after the assignment to add a line to. Replace the `).also { built = it }` that closes the constructor call with the block below, which registers the graph's loader as Coil's singleton in the same step, so composables can call `AsyncImage` without threading a loader through every signature:

```kotlin
            ).also { graph ->
                built = graph
                graph.images?.let { loader -> SingletonImageLoader.setSafe { loader } }
            }
```

Run from `app/`:

```bash
./gradlew --no-daemon :shared:compileDebugKotlinAndroid :androidApp:compileDebugKotlin
grep -n "SessionParts(" -A 14 shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt
```

Expected: `BUILD SUCCESSFUL` for both modules — `:androidApp:compileDebugKotlin` is what proves step 2's `api(libs.bundles.coil)` really put Coil and okio on the app module's classpath. The `grep` must still show `listCache = listCache`, and `scanner = scanner` when task 5 is on `main`, beside the three arguments this step added; a four-argument list means the replacement dropped someone else's part.

- [ ] **Step 15: Run the tests until green**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.cache.ItemCacheTest' \
  --tests 'com.taldro.app.index.*' --tests 'com.taldro.app.repo.ItemRepositoryTest' \
  --tests 'com.taldro.app.scan.ScanResolverTest' --tests 'com.taldro.app.net.TaldroClientTest'
```

Expected: `BUILD SUCCESSFUL`. Counts: `ItemCacheTest` 5, `TagIndexTest` 11, `TagIndexPropertyTest` 2, `ItemRepositoryTest` 12, `ScanResolverTest` 12, `TaldroClientTest` task 2's cases plus one. Read `shared/build/reports/tests/testDebugUnitTest/index.html` for the per-class list.

Then the whole suite, so nothing tasks 1 to 5 left behind regressed:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest
```

Expected: `BUILD SUCCESSFUL`. Task 2's `FakeTaldroServerTest` and `TaldroClientTest` and the task-3 and task-4 tests still pass because the path contract, the `fake-req-N` request ids, the fault, delay and gate matching and `respond(...)` overriding the model are task 2's code, unchanged, and the `Dispatchers.Unconfined` engine is task 3's; because a canned answer or a fault is served before the model reads the bearer, so a test that cans the authenticated routes it reaches never meets the model's 401, and the anonymous invite preview answers an unknown code with a 404 as task 2's fake did; and because `TestGraph`'s default `forceNoIndex = true` keeps the selection those tests make from listing anything. A failure there that names a path without its leading slash, or a request id other than `fake-req-N`, means step 3 drifted from `main`: restore task 2's member rather than editing the test. A task-3 or task-4 test that ends `SignedOut(Expired)` instead reached an authenticated route it does not can, with a token the model never issued (`tal_new`); the model is right to refuse it, so stop and report the route rather than making the model accept the token.

Two failures to expect while iterating, and what they mean:

- A test that hangs until `runTest`'s timeout: it awaits something that never happens — most often a gate that caught a request nothing releases (a prefix gate on the listing also catches the read-modify-write `GET …/items/{id}`; pass `exact = true`), or `state.first { … }` on a state the code under test never reaches. `advanceUntilIdle()` itself never hangs on the fake: it returns with the gated request still held.
- `ItemRepositoryTest.tags_and_properties_are_read_modify_write…` failing with a `PATCH` that no `GET` precedes: `readModifyWrite` calls `get(id)`, which applies to the cache; it must not be short-circuited by a cached copy. The rule is a fetch every time (5.8, 11.2).

- [ ] **Step 16: Lints and commit**

Run from `app/`, in two invocations. Nothing orders the check task after the format task, so under `org.gradle.parallel=true` one invocation can run the check first; and the format task is cacheable, so without `--no-build-cache` a cache hit restores its output without rewriting a single source file:

```bash
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
```

Expected: `BUILD SUCCESSFUL` from each. The format run may instead end `BUILD FAILED` with `Exceeded max line length (120) (cannot be auto-corrected)` in the test files (`TaldroClientTest.kt` for one), although no line of the rewritten files is longer than 120 characters. The blocks in this file are not all in `ktlint_official` layout, and ktlint measures an intermediate state of its own rewrite: moving a `= runTest {` body or a `val x =` initializer onto its own line indents it four columns before the argument lists inside it are wrapped. The files are rewritten all the same, so run `./gradlew --no-daemon ktlintFormat --no-build-cache` once more; that run and `ktlintCheck detekt` must each end `BUILD SUCCESSFUL`, and a max-line-length the repeated run still reports is a real one, to wrap by hand. `api/generated/**` is excluded from both by task 1; nothing in this task edits a generated file. Every Kotlin line written here is inside the 120 characters `app/.editorconfig` sets, which ktlint also applies to `.kts`.

```bash
cd ..
git add app/ && git status --short
git commit -m "$(cat <<'MSG'
feat(app): tag index, item cache, item repositories, scan resolver and image loader

The local TagIndex (paged rebuild, 5000 cap, journal replay, write-through under
the updated_at rule), ItemCache with write-recency eviction and a pure get, the
item, lookup and trash repositories with the read-modify-write rule for tags and
properties and the 6.4 / 6.8 error paths, ScanResolver over ActiveInventory, and
the Coil loader that shares the authenticated client. FakeTaldroServer grows into
the in-memory model of spec 12.1.

Co-Authored-By: Claude Opus 5 <noreply@anthropic.com>
MSG
)"
```

Expected: the commit lists the 14 new `commonMain` files, the 6 test files, `Fixtures.kt`, the rewritten `FakeTaldroServer.kt`, `TestGraph.kt`, `AppGraph.kt`, `TaldroApplication.kt` and `shared/build.gradle.kts` — and no `app/local.properties` (gitignored).

- [ ] **Step 17: Gate**

The README's task index gates this task on tests only — no screen and no flow of this task is reachable from the UI yet. Run the gate and paste each summary line into the PR:

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.index.TagIndexTest' \
  --tests 'com.taldro.app.index.TagIndexPropertyTest' \
  --tests 'com.taldro.app.cache.ItemCacheTest' \
  --tests 'com.taldro.app.repo.ItemRepositoryTest' \
  --tests 'com.taldro.app.scan.ScanResolverTest' \
  --tests 'com.taldro.app.net.TaldroClientTest'
grep -ho 'tests="[0-9]*"[^>]*failures="[0-9]*"' shared/build/test-results/testDebugUnitTest/*.xml
./gradlew --no-daemon ktlintCheck detekt :shared:compileCommonMainKotlinMetadata
cd .. && mise run app:test
```

Expected, in order:

1. `BUILD SUCCESSFUL` for the six gate classes: `TagIndexTest` (paging over three pages, the 5000 cap as `Partial`, `isDescendant`, the `updated_at` ordering, tag removal on apply, journal replay, the 2000-item warning, `force_no_index` where a write lands and the lookup still misses), `TagIndexPropertyTest`, `ItemCacheTest` (write-recency bound, concurrent pure reads), `ItemRepositoryTest` (`GET` before every `PATCH` that carries `tags` or `properties`, `patch` refusing both, the two explicit nulls, write-through, `children:` invalidation on create, move, trash and restore, the subtree a trash and a purge drop from the index and the item cache, 6.4 invalidation, `reportGone` on an inventory 404, the 404 a trashed item answers on `GET`), `ScanResolverTest` (every row of 5.4 with its `corrected` flag, `force_no_index` for both scans of a repeated tag, the `Partial` miss, a tag carrying `/` and `?` sent as one path segment) and `TaldroClientTest` with the Coil case (bearer header on the image request, 304 on `If-None-Match`).
2. `failures="0"` on every line of the XML summary.
3. `BUILD SUCCESSFUL` for `ktlintCheck detekt :shared:compileCommonMainKotlinMetadata` — the iOS compilation is the standing proof that `commonMain` stayed platform-free.
4. `mise run app:test` green, so nothing tasks 1 to 5 left behind regressed.

The PR says what is deliberately left out: nothing calls `ScanResolver` yet (the pipeline is task 7), `setImage` / `removeImage` have no screen until task 12, `TrashRepository` has no screen until task 10, and `SessionParts.pipeline`, `.tape` and `.scanner` stay null. `ItemRepository.search` is written here and first used by task 10.

## Plan defects found

Reported, not worked around; each one is a correction the README needs.

1. **`GET …/items/{id}` answers `ItemDetail`, and the bridge to `ItemDto` must not need a `Json`.** `ItemDetail` is `ItemDto`'s thirteen fields flattened into an independent class, plus `path`, so there is no single item model with a nullable `path`. `ItemRepository.get` returns `ApiResult<ItemDetail>` and this task adds `fun ItemDetail.toItem(): ItemDto`, a field-by-field copy, for the cache and the index. It takes no `Json`: the two models share every field, so there is nothing to serialise, and most of the controllers and view models that hold an `ItemDetail` in tasks 7 to 12 have no `Json` to pass. The README's `repo` block should declare it next to `get`; every consumer reads `detail.path` and calls `detail.toItem()`.
2. **`imageLoader` and `AppGraph.images` cannot have the signatures the README gives.** `commonMain` has no way to ask a `coil3.PlatformContext` for a cache directory, so `imageLoader` takes `diskCacheDir: okio.Path`; `AppGraph`'s factory needs the origin as well as the client, so it is `((TaldroClient, StateFlow<String>) -> ImageLoader)?`; and `images` is **nullable**, because `coil3.PlatformContext` is `android.content.Context` on the Android target and `commonTest` (a local unit test, no Robolectric) cannot build an `ImageLoader`. Task 10's `ItemRow(images: ImageLoader, …)` should take `ImageLoader?` or read Coil's singleton, which step 14 sets.
3. **`TagIndex.maxItems` is a constructor parameter here.** The README declares `val maxItems: Int = 5000` in the class body, which would force the cap test to seed 5001 items through the fake on every run. It keeps the default and the property, and `TagIndexTest` still asserts `index.maxItems == 5000` for the shipped value.
4. **`TagIndex.refresh()` has no scope and the 2000-item warning has no surface.** `refresh()` is not `suspend` and must launch something, so `TagIndex` owns `CoroutineScope(dispatcher + SupervisorJob())`; and spec 5.5's "logs a warning above 2000 items" is unobservable from a test, so this task adds `val warning: StateFlow<String?>`, which the gate asserts and a debug screen can render later.
5. **Listing pages do not write `ItemCache`.** Spec 6.6 says every repository applies returned items to `ItemCache` and `TagIndex`, but 6.3 bounds `ItemCache` at 256 entries and 5.5 already excludes rebuild pages from it; a 1000-row `children` page would evict every item a screen is showing. `children`, `search` and the trash listing apply to the index only (the trash listing to neither, since the index holds live items). 6.6 should say so.
6. **`ScanResolver` keeps two parameters it cannot use.** The README fixes the signature as `ScanResolver(index, api, active, cache, lookup, items)` and says `api` "stays for the verbatim shape"; `cache` is equally unused once the repositories write the cache, and `items` is unused until task 8's `FetchPath`. They are kept with `@property:Suppress("unused", "UnusedPrivateProperty")` rather than dropped, so the signature stays the one later tasks read.
7. **The README's file table should say this task replaces `FakeTaldroServer.kt`, not extends it.** "task 6 grows the model" reads as an addition; the canned-body handler of task 2 becomes one branch (`respond` overrides) of a routing handler, so the file is rewritten whole, and task 2's tests keep passing only because the rewrite keeps task 2's members, its path contract, its request ids and its order verbatim, with the canned branch checked before the model.
8. **`TagIndex.remove(itemId)` alone cannot keep the index honest across a trash or a purge.** Spec 5.5 lists `remove(itemId)` and nothing else, but one `DELETE …/items/{id}` trashes the item *and every live descendant* (API 9) and answers 204, and `DELETE …/trash/{id}` purges the same subtree — so an index that drops the root only keeps resolving every descendant's tag to an item the server has already trashed, and a fresh rebuild and the write-through index disagree for the rest of the session. This task therefore adds `suspend fun removeSubtree(rootId): Set<String>`, used by `ItemRepository.trash` and `TrashRepository.purge`, which also invalidate the returned ids in `ItemCache`. **Restore is the mirror image and is left stale on purpose:** the server restores every row of the deletion while `POST …/restore` answers with the root alone, so restored descendants are missing from the index until the next rebuild and 5.4's miss path answers for them — one extra round trip, never a wrong answer. Spec 5.5 should name `removeSubtree`, and 6.6 should state the restore asymmetry; `TagIndexPropertyTest` restores only a trashed leaf for exactly this reason.
9. **Coil must be an `api` dependency of `shared`, not an `implementation` one.** The README's file table assigns the `coil` bundle to `shared`'s `commonMain` and stops there, but `:androidApp` depends on the module as `implementation(project(":shared"))` and `TaldroApplication` names `coil3.SingletonImageLoader`, `okio.Path.Companion.toPath` and the `coil3.ImageLoader` type of `AppGraph.images`. With `implementation`, `:androidApp:compileDebugKotlin` fails on all three; with `api(libs.bundles.coil)` the artifacts and the okio that `coil-core` exposes reach the app module. The same reasoning applies to any later task that puts a third-party type in `shared`'s public API.
10. **Task 2 leaves two shapes of the generated item model open and every later task has to pin them.** `dateLibrary=kotlinx-datetime` is the generated default of spec 6.1, with a documented fallback to `dateLibrary=string` recorded in task 2's step 3, so `updatedAt` / `deletedAt` are either an `Instant` or a `String`; the OpenAPI document likewise decides whether `tags` and `properties` are nullable. Both decide how `IndexEntry`, the two `apply` guards, `addTag` / `removeTag` and five test files are written. Step 1 reads the answer out of the committed model and states the one rule; the README's Global Constraints should say that the generated model's *shapes*, not only its names, win over a task file.
