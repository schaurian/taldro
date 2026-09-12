# Task 2: Generated client, TaldroClient, patch bodies, spike

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` (openapi-generator output: `apis/`, `models/`, `infrastructure/`; committed, never edited by hand)
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt`, `net/ApiResult.kt`, `net/TaldroError.kt`, `net/ErrorParser.kt`, `net/PatchBody.kt`, `net/TaldroClient.kt`
- Create (only when Spike A fails, step 10): `app/shared/src/commonMain/kotlin/com/taldro/app/net/Requests.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/HttpEngine.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/HttpEngine.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/HttpEngine.ios.kt` (see "Plan defects found" 3)
- Create: `scripts/app-client.sh`, `app/e2e/verify-lookup-encoding.sh`
- Modify: `app/shared/build.gradle.kts` (ktor in `commonMain`, OkHttp in `androidMain`, MockEngine in `commonTest`), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`engine` parameter, `baseUrl`, `client`), `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` (passes `httpEngine()`)
- Modify: `.mise.toml` (tasks `app:client`, `app:client:check`; `check` depends on the latter), `lefthook.yml` (pre-push `app-client-fresh`), `.github/workflows/ci.yml` (freshness step in the `app` job)
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt` (v1: canned bodies and fault injection), `fake/FakeTaldroServerTest.kt` (its path and gate contracts), `commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`, `net/PatchBodyTest.kt`, `net/TaldroClientTest.kt`; temporary `commonTest/kotlin/com/taldro/app/net/SpikeTest.kt` (deleted at the end of step 4)

**Interfaces:**
- Consumes, from task 1: `AppGraph(scope, debug, forceNoIndex)`, `TaldroApplication.graph(extras)`, `app/gradle/libs.versions.toml` (`libs.bundles.ktor.client`, `libs.ktor.client.okhttp`, `libs.ktor.client.mock`, `libs.versions.openapi.generator` = `7.15.0`), `app/build.gradle.kts` (ktlint and detekt already exclude `**/api/generated/**`), `app/.editorconfig` (`max_line_length = 120` for `*.kt` and `*.kts`), the CI `app` job, the mise tasks `app:build`/`app:test`/`app:lint`, `lefthook.yml`'s `pre-push` job list, `app/e2e/lib.sh`. From the API plan, on `main`: `api/openapi.json`. From the delivery plan: a reachable API — staging (`TALDRO_E2E_BASE_URL`, `TALDRO_E2E_SEED_TOKEN` in `.env.e2e`) or the local fallback `compose.test.yml` on host port 8090.
- Produces:
  - `com.taldro.app.net`: `class BaseUrl(initial: String = DEFAULT)` with `val value: StateFlow<String>`, `fun set(origin: String): Result<Unit>`, `companion object { const val DEFAULT = "https://api.taldro.com"; fun normalize(origin: String): Result<String> }`; `sealed interface ApiResult<out T>` with `Ok<T>(value, requestId)` / `Err(error)` and `map`, `onOk`, `onErr`; `data class FieldError(field, message)`; `sealed interface TaldroError` with the seventeen data classes and `Overflow` of the README plus `val code: String`; `object ErrorParser { fun parse(status, body, requestId); fun fromThrowable(t); const val RESOURCE_INVENTORY }`; `enum class NullableField(val json: String)`; `fun patchBody(json, write: UpdateItem, nulls): JsonObject`; `class GeneratedApis(http, baseUrl)` — `baseUrl` is the **origin**, never `apiRoot()`, because `api/openapi.json`'s path keys already carry `/api/v1` — with `auth`, `account`, `inventories`, `members`, `invites`, `items`, `trash`, `lookup`; `class TaldroClient(baseUrl, token, engine, debug)` with `json`, `http`, `apis`, `onUnauthorized`, `suspend fun <T> call(auth: Boolean = true, block)`, `suspend fun <T> raw(block, decode, auth: Boolean = true)`, `companion object { const val API_PREFIX = "/api/v1" }`.
  - `com.taldro.app.platform`: `expect fun httpEngine(): HttpClientEngine` with the Android (OkHttp) and iOS (not-implemented) actuals.
  - `com.taldro.app.di`: `AppGraph(engine, scope, debug, forceNoIndex)` with `val baseUrl: BaseUrl` and `val client: TaldroClient`.
  - `com.taldro.app.fake.FakeTaldroServer` v1: `engine`, `requests`, `Recorded`, `clearRequests`, `respond`, `fail`, `failNetwork`, `failTimeout`, `delay`, `fun gate(method, pathPrefix, exact: Boolean = false): Gate` with `class Gate(method, prefix, exact = false)` carrying `val arrived` and `val release` (both `CompletableDeferred<Unit>`), `revokeToken`, `FakeNetworkFailure`. `Recorded.path` drops the `/api/v1` prefix and keeps its leading slash — `/me`, `/auth/login`, `/inventories/{id}/items` — so `path.substringAfter("/inventories/$id")` is a suffix; every registration (`respond`, `fail`, `failNetwork`, `failTimeout`, `delay`, `gate`) is normalised to that form, so `"me"` and `"/me"` name the same route; request ids are `fake-req-N`, counted per request.
  - Tooling: `mise run app:client`, `mise run app:client:check`, `scripts/app-client.sh generate|check`, `app/e2e/verify-lookup-encoding.sh`, the `pre-push` job `app-client-fresh` and the CI step "Generated client is fresh".
  - Recorded for every later task: the generated package layout (`…api.generated.apis`, `.models`, `.infrastructure`), the generated `*Api` class names and the generated model names. Two of those are already fixed by the API and are written here rather than discovered: every `/me` route carries `tag = "account"` with the handler `me` (API plan `03-auth.md` lines 846–927), so the class is `AccountApi` with `me()` and the `GeneratedApis` property is `account` — the README's `me: MeApi` is wrong and tasks 3, 4 and 13 already consume `account.me()`; and the item write side is **two** schemas, `CreateItem` (`request_body = CreateItem`, API plan `06-items.md` line 584) and `UpdateItem` (`request_body = UpdateItem`, `07-items-update.md` line 217), so no `ItemWrite` is emitted — `patchBody` takes `UpdateItem` and task 6's `ItemRepository.create` takes `CreateItem`. **Where this task's code and the generator disagree on a name, the generator is right** (README Global Constraints): the name is corrected here and the correction is written into the PR description so tasks 3–13 follow it.

Command blocks below are bash. This machine's login shell is fish, so run them from a `bash` subshell (`bash -lc '…'`).

- [ ] **Step 1: Worktree, SDK location, prerequisites**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-02-generated-client -b app-02-generated-client origin/main
cd .claude/worktrees/app-02-generated-client
```

`ANDROID_HOME` is not exported by any shell profile on this machine and `app/local.properties` is gitignored, so every worktree needs its own copy before Gradle runs (see "Plan defects found" 1):

```bash
printf 'sdk.dir=%s\n' "${ANDROID_HOME:-$HOME/Android/Sdk}" > app/local.properties
cat app/local.properties
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk`.

The task cannot start without the API document and a reachable API:

```bash
test -f api/openapi.json && python3 -c "import json;d=json.load(open('api/openapi.json'));print(d['info']['version'], len(d['paths']), 'paths')"
test -f .env.e2e && grep -c . .env.e2e
```

Expected: a version and `30 paths` (API design section 7 minus the five operational routes, which are deliberately outside the document); `.env.e2e` present. If `api/openapi.json` is absent the API plan has not reached its OpenAPI task and this task waits. If staging is down, the local fallback of the plan conventions is used for step 5 and reported as such:

```bash
docker compose -f compose.test.yml up -d
curl -fsS http://localhost:8090/readyz
```

Expected: the compose stack up and `readyz` answering 200.

- [ ] **Step 2: Ktor, the generator script and the mise tasks**

Edit `app/shared/build.gradle.kts`. Replace the `commonMain.dependencies` block and add the two source-set blocks around it (the ktor bundle is `api` rather than `implementation` because `TaldroClient`'s constructor and `httpEngine()` name `HttpClientEngine`, which `androidApp` has to see):

```kotlin
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            // ktor-client-core, content-negotiation, serialization-kotlinx-json, logging: the generated client
            // and TaldroClient both need them, and androidApp names HttpClientEngine.
            api(libs.bundles.ktor.client)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            implementation(libs.ktor.client.mock)
        }
```

Create `scripts/app-client.sh` (the generator command is spec 6.1's, verbatim; the jar comes from Maven Central and is checked against the digest Maven Central publishes beside it, so no node and no npm wrapper are involved and the CI `app` job needs only the Java it already has):

```bash
#!/usr/bin/env bash
# The committed Kotlin client (spec 6.1). api/openapi.json is the only source of request and response types.
#   scripts/app-client.sh generate   regenerate in place          (mise run app:client)
#   scripts/app-client.sh check      regenerate and diff, no writes (mise run app:client:check)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CATALOG="$ROOT/app/gradle/libs.versions.toml"
SPEC="$ROOT/api/openapi.json"
COMMITTED="$ROOT/app/shared/src/commonMain/kotlin/com/taldro/app/api/generated"
PACKAGE="com.taldro.app.api.generated"
VERSION="$(sed -n 's/^openapi-generator = "\([^"]*\)".*/\1/p' "$CATALOG")"
JAR_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/taldro/openapi-generator"
JAR="$JAR_DIR/openapi-generator-cli-$VERSION.jar"
MAVEN="https://repo1.maven.org/maven2/org/openapitools/openapi-generator-cli/$VERSION"

die() { printf 'app-client: %s\n' "$*" >&2; exit 1; }

[ -n "$VERSION" ] || die "no openapi-generator version in $CATALOG"
[ -f "$SPEC" ] || die "$SPEC is missing; run 'mise run api:openapi' and commit it"
command -v java >/dev/null || die "java is required (mise provides temurin 21)"

fetch_jar() {
  [ -f "$JAR" ] && return 0
  mkdir -p "$JAR_DIR"
  curl -fsSL "$MAVEN/openapi-generator-cli-$VERSION.jar" -o "$JAR.part"
  curl -fsSL "$MAVEN/openapi-generator-cli-$VERSION.jar.sha1" -o "$JAR.sha1"
  expected="$(tr -d ' \r\n' < "$JAR.sha1")"
  actual="$(sha1sum "$JAR.part" | cut -d' ' -f1)"
  [ "$expected" = "$actual" ] || die "checksum mismatch: $actual != $expected"
  mv "$JAR.part" "$JAR"
  rm -f "$JAR.sha1"
}

generate_into() {
  local out="$1"
  # The log sits beside $out, and on the first run in a fresh worktree app/shared/build does not exist yet:
  # without this mkdir the redirection below fails with "No such file or directory" before java ever starts.
  mkdir -p "$(dirname "$out")"
  rm -rf "$out"
  java -jar "$JAR" generate \
    -i "$SPEC" -g kotlin \
    --library multiplatform \
    --additional-properties=serializationLibrary=kotlinx_serialization,packageName=$PACKAGE,dateLibrary=kotlinx-datetime,enumPropertyNaming=UPPERCASE,omitGradlePluginVersions=true \
    -o "$out" >"$out.log" 2>&1 || { cat "$out.log" >&2; die "the generator failed"; }
  [ -d "$out/src/commonMain/kotlin/com/taldro/app/api/generated" ] ||
    die "the generator produced no $PACKAGE sources under $out"
  rm -f "$out.log"
}

case "${1:-}" in
  generate)
    fetch_jar
    out="$ROOT/app/shared/build/openapi-tmp"
    generate_into "$out"
    rm -rf "$COMMITTED"
    mkdir -p "$(dirname "$COMMITTED")"
    cp -r "$out/src/commonMain/kotlin/com/taldro/app/api/generated" "$COMMITTED"
    # Everything else the generator emits (its Gradle files, README, docs) is thrown away.
    rm -rf "$out"
    printf 'app-client: regenerated %s files in %s\n' "$(find "$COMMITTED" -name '*.kt' | wc -l)" "${COMMITTED#"$ROOT"/}"
    ;;
  check)
    [ -d "$COMMITTED" ] || die "the committed client is missing; run 'mise run app:client'"
    fetch_jar
    tmp="$(mktemp -d)"
    trap 'rm -rf "$tmp"' EXIT
    generate_into "$tmp/out"
    if ! diff -ruN "$COMMITTED" "$tmp/out/src/commonMain/kotlin/com/taldro/app/api/generated"; then
      die "the committed client is stale: run 'mise run app:client' and commit the result"
    fi
    printf 'app-client: the committed client matches api/openapi.json\n'
    ;;
  *) die "usage: app-client.sh generate|check" ;;
esac
```

```bash
chmod +x scripts/app-client.sh
```

Edit `.mise.toml`. Add after `[tasks."api:fuzz"]` and before the `app:*` tasks task 1 added:

```toml
[tasks."app:client"]
description = "Regenerate the committed Kotlin client from api/openapi.json (spec 6.1)"
run = "scripts/app-client.sh generate"

[tasks."app:client:check"]
description = "Fail when the committed Kotlin client has drifted from api/openapi.json"
run = "scripts/app-client.sh check"
```

and add `"app:client:check"` to `[tasks.check]`, first among the `app:*` entries:

```toml
[tasks.check]
description = "Everything CI runs, except the emulator"
depends = [
  "api:lint", "api:openapi:check", "api:test", "api:fuzz", "chart:lint", "workflows:lint",
  "app:client:check", "app:lint", "app:test", "app:build",
]
```

- [ ] **Step 3: Generate the client, record what it produced, commit it**

```bash
mise run app:client
```

Expected: `app-client: regenerated <n> files in app/shared/src/commonMain/kotlin/com/taldro/app/api/generated`.

Record the layout and the names every later task depends on:

```bash
cd app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
ls
ls apis models infrastructure | head -60
cd - >/dev/null
```

Expected: three directories `apis  infrastructure  models`; `apis/` holding `AccountApi.kt` (the `/me` routes are tagged `account`, not `me`), `AuthApi.kt`, `InventoriesApi.kt`, `InvitesApi.kt`, `ItemsApi.kt`, `LookupApi.kt`, `MembersApi.kt`, `TrashApi.kt` (one per OpenAPI tag); `models/` holding at least the schemas the API plan declares, which utoipa names after the Rust types — `ItemDto.kt` (the list, lookup and write response body), `ItemDetail.kt` (a **separate** schema: `ItemDto`'s fields plus `path`, answered by `GET …/items/{id}` only), `ItemsPage.kt`, `CreateItem.kt` and `UpdateItem.kt` (the two item write schemas — `POST …/items` declares `request_body = CreateItem`, `PATCH …/items/{id}` declares `request_body = UpdateItem`, so there is no single `ItemWrite`), `PathEntry.kt`, `ImageInfo.kt`, `ImageWrite.kt`, `InventorySummary.kt`, `InventoryWrite.kt`, `MemberDto.kt`, `InviteDto.kt`, `InvitePreview.kt`, `LookupMatch.kt`, `LookupResponse.kt`, `TrashEntry.kt`, `UserDto.kt`, `TokenDto.kt`, `AuthResponse.kt` (login), `RegisterResponse.kt`, `ErrorBody.kt`; `infrastructure/` holding `ApiClient.kt` and `HttpResponse.kt`. **Any name that differs from this list is the truth**: correct it in `GeneratedApis` (step 8), in the tests, and in the PR description, so tasks 3–13 use the generator's names. The names above are not guesses — every one of them is read off the API plan's handlers (`06-items.md`, `07-items-update.md`, `08-trash.md`, `09-lookup.md`, `03-auth.md`, `04-inventories.md`, `05-members-invites.md`, `12-middleware.md`), and the README's Shared interfaces were corrected to them by the whole-plan consistency pass. The README's older spelling `ItemWrite` is the one remaining name to expect a diff against.

Print the two declarations the rest of this task is written against:

```bash
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
grep -n "constructor\|^open class\|^class" $GEN/infrastructure/ApiClient.kt | head -20
grep -n "val \|class HttpResponse" $GEN/infrastructure/HttpResponse.kt | head -20
grep -n "suspend fun" $GEN/apis/AccountApi.kt
grep -rn "encodedPath\|\"/api/v1" $GEN/apis/AccountApi.kt | head -5
sed -n '1,40p' $GEN/models/UpdateItem.kt
```

Expected (this is what spec 11.6's first two assumptions say, and what step 4 proves): `ApiClient` with a `constructor(baseUrl: String, httpClient: HttpClient)` beside the engine-based one; `HttpResponse<T>` exposing `val response: io.ktor.client.statement.HttpResponse`, `val status: Int`, `val success: Boolean`, `val headers: Map<String, List<String>>` and `suspend fun body(): T`; `AccountApi` with one `suspend fun` per operation, each returning `HttpResponse<…>` (the `GET /me` operation is `me`, after the API handler name); **the operation's path literal carrying `/api/v1` already** — utoipa emits the mounted path, the API plan's contract test asserts `"/api/v1/me"` in the document (`11-openapi-metrics.md`), and openapi-generator copies that key verbatim into the `RequestConfig` and appends it to the `*Api`'s base path, which is why step 8 hands `GeneratedApis` the **origin** and not `apiRoot()`; `UpdateItem` a `@Serializable data class` whose every property is nullable with a default of `null` and carries a `@SerialName` of the snake-case JSON name.

Compile the generated sources on their own before anything depends on them:

```bash
cd app
./gradlew --no-daemon :shared:compileDebugKotlinAndroid :shared:compileCommonMainKotlinMetadata
cd ..
```

Expected: `BUILD SUCCESSFUL`. A failure on `kotlinx.datetime.Instant` (removed in kotlinx-datetime 0.7 in favour of `kotlin.time.Instant`) is a spike finding: record it, and regenerate with `dateLibrary=string` in `scripts/app-client.sh`, which changes spec 6.1's command and therefore goes into the PR as a spec amendment rather than a silent edit.

Commit the generated output on its own, as the plan conventions require:

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "chore(app): generate client from api/openapi.json"
git add scripts/app-client.sh .mise.toml app/shared/build.gradle.kts
git commit -m "chore(app): openapi-generator tasks app:client and app:client:check"
```

- [ ] **Step 4: Spike A — the generated client over an external HttpClient (spec 11.6, items 1 and 2)**

Create the temporary `app/shared/src/commonTest/kotlin/com/taldro/app/net/SpikeTest.kt`. It builds the `HttpClient` the way `TaldroClient` will, drives one generated operation through it and records the request path, so it fails to compile or to pass exactly when the design's first assumption is wrong — including the base-URL half of it, which an engine answering every URL would otherwise hide until step 9:

```kotlin
package com.taldro.app.net

import com.taldro.app.api.generated.apis.AccountApi
import com.taldro.app.api.generated.models.UpdateItem
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The origin alone: `api/openapi.json`'s path keys already carry `/api/v1`, so the api must not be given it. */
private const val ORIGIN = "https://api.example.test"
private const val USER =
    """{"id":"u1","email":"a@taldro.test","display_name":"A","created_at":"2026-09-11T00:00:00Z"}"""
private const val DENIED =
    """{"error":{"code":"unauthorized","message":"no","details":null,"request_id":"req-9"}}"""

class SpikeTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    /** Every path the engine was asked for, so the spike pins the base URL and not only the plumbing. */
    private val paths = mutableListOf<String>()

    private fun client(status: HttpStatusCode, body: String): HttpClient =
        HttpClient(
            MockEngine { request ->
                paths += request.url.encodedPath
                respond(
                    content = body,
                    status = status,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                        "x-request-id" to listOf("req-9"),
                    ),
                )
            },
        ) {
            expectSuccess = false
            install(ContentNegotiation) { json(json) }
        }

    @Test
    fun a_generated_api_runs_over_an_externally_built_http_client() = runTest {
        val api = AccountApi(ORIGIN, client(HttpStatusCode.OK, USER))
        val response = api.me()
        assertTrue(response.success)
        assertEquals("u1", response.body().id)
        // Exactly one prefix: the generated operation supplies it, the base URL must not.
        assertEquals(listOf("/api/v1/me"), paths)
    }

    @Test
    fun a_non_2xx_keeps_status_headers_and_body() = runTest {
        val api = AccountApi(ORIGIN, client(HttpStatusCode.Unauthorized, DENIED))
        val response = api.me()
        assertFalse(response.success)
        assertEquals(401, response.response.status.value)
        assertEquals("req-9", response.response.headers["x-request-id"])
        assertTrue(response.response.bodyAsText().contains("unauthorized"))
    }

    @Test
    fun the_patch_write_model_omits_every_field_it_was_not_given() {
        assertEquals("""{"quantity":3}""", json.encodeToJsonElement(UpdateItem(quantity = 3)).toString())
    }
}
```

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.net.SpikeTest'
cd ..
```

Expected: `BUILD SUCCESSFUL`, 3 tests, 0 failures — spec 11.6's first two assumptions hold and step 8 builds `GeneratedApis` on them. Record which of these four outcomes actually happened, because the rest of the task branches on it:

| Outcome | What it means | What this task does |
|---|---|---|
| all three green | `ApiClient` takes an `HttpClient`, the document's paths already carry `/api/v1`, non-2xx keeps status, headers and body, `UpdateItem` is all-nullable | steps 8 and 9 as written; step 10 is skipped |
| `AccountApi(baseUrl, http)` does not compile, or the second test fails | assumption 1 is wrong | step 10 (`net/Requests.kt`) replaces `GeneratedApis`; `apis` is dropped from `TaldroClient` and `call {}` with it; file the finding |
| only the path assertion fails, with `/me` instead of `/api/v1/me` | the document's path keys do **not** carry the prefix any more | `GeneratedApis` is built with `apiRoot()` instead of `origin()` in step 8 (one line), the assertion is corrected with it; file the finding against the API plan |
| only the third test fails | assumption 2 is wrong | `patchBody` takes `Map<String, JsonElement>` instead of `UpdateItem` (step 8 gives both); file the finding |

Delete the scratch file — step 6's `TaldroClientTest` carries the same assertions permanently, through `TaldroClient`:

```bash
rm app/shared/src/commonTest/kotlin/com/taldro/app/net/SpikeTest.kt
```

- [ ] **Step 5: Spike B — the verification items of spec 11.6 that need the API**

Create `app/e2e/verify-lookup-encoding.sh` (the third item of 11.6; it stays in the repository because the QR flows of task 12 depend on the same round trip):

```bash
#!/usr/bin/env bash
# Verification item of spec 11.6: a QR payload containing /, ?, # and a space round-trips through
# GET /api/v1/lookup/{tag} and GET /api/v1/inventories/{inv}/lookup/{tag} as one percent-encoded path
# segment. Reads TALDRO_E2E_BASE_URL and TALDRO_E2E_SEED_TOKEN (source .env.e2e first).
# Creates one inventory named client-spike-<stamp> and deletes it again, unless a check failed.
set -euo pipefail

BASE="${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL to an origin}"
TOKEN="${TALDRO_E2E_SEED_TOKEN:?set TALDRO_E2E_SEED_TOKEN}"
API="${BASE%/}/api/v1"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
TAG='TALDRO/spike?run=1#frag with space'

jqf() { python3 -c 'import json,sys;print(json.load(sys.stdin)["'"$1"'"])'; }
enc() { python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1], safe=""))' "$1"; }
api() {
  local method="$1" path="$2"
  shift 2
  curl -fsS -X "$method" "$API$path" -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/json' "$@"
}

INV="$(api POST /inventories -d "{\"name\":\"client-spike-$STAMP\"}" | jqf id)"
cleanup() { api DELETE "/inventories/$INV" >/dev/null || true; }
trap cleanup EXIT

ITEM="$(api POST "/inventories/$INV/items" \
  -d "$(python3 -c 'import json,sys;print(json.dumps({"name":"spike","tags":[sys.argv[1]]}))' "$TAG")" | jqf id)"
ENCODED="$(enc "$TAG")"
echo "tag        : $TAG"
echo "encoded    : $ENCODED"

GLOBAL="$(api GET "/lookup/$ENCODED" |
  python3 -c 'import json,sys;m=json.load(sys.stdin)["matches"];print(len(m), m[0]["item"]["id"] if m else "-")')"
SCOPED="$(api GET "/inventories/$INV/lookup/$ENCODED" | jqf id)"

echo "global     : $GLOBAL"
echo "scoped     : $SCOPED"
[ "$GLOBAL" = "1 $ITEM" ] || { echo "FAIL: GET /lookup/{tag} did not return the item" >&2; trap - EXIT; exit 1; }
[ "$SCOPED" = "$ITEM" ] || { echo "FAIL: the per-inventory lookup did not return the item" >&2; trap - EXIT; exit 1; }
echo "PASS: the payload round-trips as one percent-encoded path segment"
```

```bash
chmod +x app/e2e/verify-lookup-encoding.sh
set -a && . ./.env.e2e && set +a
app/e2e/verify-lookup-encoding.sh
```

Expected: the encoded line reads `TALDRO%2Fspike%3Frun%3D1%23frag%20with%20space` and the last line is `PASS: the payload round-trips as one percent-encoded path segment`. A failure is 11.6's fallback — "ask the API for `GET /lookup?tag=` before `api/openapi.json` is frozen" — and becomes an issue on the API plan before this PR merges.

The four remaining items are one request each. Run them against the same base URL, in one throwaway inventory:

```bash
set -a && . ./.env.e2e && set +a
API="${TALDRO_E2E_BASE_URL%/}/api/v1"
H=(-H "Authorization: Bearer $TALDRO_E2E_SEED_TOKEN" -H 'Content-Type: application/json')
INV=$(curl -fsS -X POST "$API/inventories" "${H[@]}" -d '{"name":"client-spike-items"}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')
ITEM=$(curl -fsS -X POST "$API/inventories/$INV/items" "${H[@]}" -d '{"name":"spike item"}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')

# (4) POST .../items/{id}/restore returns the restored ItemDto
curl -fsS -X DELETE "$API/inventories/$INV/items/$ITEM" "${H[@]}" -o /dev/null -w 'trash %{http_code}\n'
curl -fsS -X POST "$API/inventories/$INV/items/$ITEM/restore" "${H[@]}" |
  python3 -c 'import json,sys;b=json.load(sys.stdin);print("restore body keys:", sorted(b)[:6], "deleted_at:", b.get("deleted_at"))'

# (6) GET .../items/{id} succeeds on a trashed item
curl -fsS -X DELETE "$API/inventories/$INV/items/$ITEM" "${H[@]}" -o /dev/null -w 'trash %{http_code}\n'
curl -fsS "$API/inventories/$INV/items/$ITEM" "${H[@]}" -w '\nget-trashed %{http_code}\n' |
  python3 -c 'import sys;print(sys.stdin.read()[:200])'

# (7) the 404 envelope distinguishes an inventory from an item
curl -sS "$API/inventories/00000000-0000-7000-8000-000000000000/items" "${H[@]}" -w '\nstatus %{http_code}\n'
curl -sS "$API/inventories/$INV/items/00000000-0000-7000-8000-000000000000" "${H[@]}" -w '\nstatus %{http_code}\n'

# (5) POST /invites/{code}/accept returns the joined inventory as InventorySummary
CODE=$(curl -fsS -X POST "$API/inventories/$INV/invites" "${H[@]}" -d '{"role":"editor"}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["code"])')
B=$(curl -fsS -X POST "$API/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"client-spike-b@taldro.test\",\"password\":\"correct horse\",\"display_name\":\"B\",\"invite_code\":\"$CODE\"}" \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["token"])')
CODE2=$(curl -fsS -X POST "$API/inventories/$INV/invites" "${H[@]}" -d '{"role":"editor"}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["code"])')
curl -fsS -X POST "$API/invites/$CODE2/accept" -H "Authorization: Bearer $B" -H 'Content-Type: application/json' |
  python3 -c 'import json,sys;b=json.load(sys.stdin);print("accept body keys:", sorted(b))'
curl -fsS -X DELETE "$API/me" -H "Authorization: Bearer $B" -H 'Content-Type: application/json' \
  -d '{"password":"correct horse"}' -o /dev/null -w 'delete-user %{http_code}\n'
curl -fsS -X DELETE "$API/inventories/$INV" "${H[@]}" -o /dev/null -w 'delete-inventory %{http_code}\n'
```

Expected:

```
trash 204
restore body keys: ['child_count', 'created_at', 'deleted_at', 'description', 'id', 'image'] deleted_at: None
trash 204
{"id":"…","inventory_id":"…","parent_id":null,"name":"spike item",…,"deleted_at":"2026-09-11T…Z",…
get-trashed 200
{"error":{"code":"not_found","message":"…","details":{"resource":"inventory"},"request_id":"…"}}
status 404
{"error":{"code":"not_found","message":"…","details":{"resource":"item"},"request_id":"…"}}
status 404
accept body keys: ['created_at', 'id', 'item_count', 'name', 'role', 'updated_at']
delete-user 204
delete-inventory 204
```

Each of the four is one line in the PR's spike table. The `details.resource` value for an inventory is what `ErrorParser.RESOURCE_INVENTORY` is set to in step 8 — if the document spells it anything but `inventory`, the constant changes and section 6.8's rule follows the constant. A failure of item 4, 5 or 6 selects that row's fallback in 11.6 and is filed against the API plan before `api/openapi.json` is frozen.

```bash
git add app/e2e/verify-lookup-encoding.sh
git commit -m "chore(app): QR payload encoding check for the lookup endpoints"
```

- [ ] **Step 6: Failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt` — v1: canned bodies per route and fault injection. Task 6 grows it into the in-memory model; the public surface below never changes.

```kotlin
package com.taldro.app.fake

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration

/**
 * The fake API: a Ktor MockEngine handler the generated client and `TaldroClient` run over unchanged (spec 12.1).
 * Task 2 answers from canned bodies registered per route; task 6 replaces that with the in-memory model.
 *
 * Paths drop the `/api/v1` prefix and keep their leading slash — `/me`, `/auth/login`,
 * `/inventories/{id}/items` — both in [Recorded.path] and in what the registrations below match on, so that
 * `path.substringAfter("/inventories/$id")` is a suffix rather than the whole string. Registrations are
 * normalised to that form, so `respond("GET", "me", …)` and `respond("GET", "/me", …)` are the same route:
 * a spelling that could never match would be a fault that silently never fires.
 */
class FakeTaldroServer {
    data class Recorded(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val body: JsonElement?,
        val bearer: String?,
        val requestId: String,
    )

    /** Thrown by `failNetwork`. `ErrorParser` maps anything that is not a timeout to `TaldroError.Network`. */
    class FakeNetworkFailure(
        message: String,
    ) : Exception(message)

    private class Envelope(
        val status: Int,
        val code: String,
        val message: String,
        val details: JsonElement?,
    )

    private enum class Kind { ERROR, NETWORK, TIMEOUT }

    private class Fault(
        val method: String,
        val prefix: String,
        val kind: Kind,
        val envelope: Envelope?,
    ) {
        var remaining: Int = 1

        fun matches(
            method: String,
            path: String,
        ): Boolean = method == this.method && path.startsWith(prefix)
    }

    private class Delayed(
        val method: String,
        val prefix: String,
        val by: Duration,
    ) {
        fun matches(
            method: String,
            path: String,
        ): Boolean = method == this.method && path.startsWith(prefix)
    }

    /**
     * A gate held by the handler: [arrived] completes when the matching request reaches it, [release] lets it
     * go. Waiting for [arrived] before completing [release] is what makes a gate usable in a concurrency test.
     * [exact] matches that one path and nothing below it, so a gate on the listing `/inventories/{id}/items`
     * does not also catch the read-modify-write `GET …/items/{id}` and hold a request nothing will release.
     */
    class Gate(
        val method: String,
        val prefix: String,
        val exact: Boolean = false,
    ) {
        val arrived: CompletableDeferred<Unit> = CompletableDeferred()
        val release: CompletableDeferred<Unit> = CompletableDeferred()

        internal fun matches(
            method: String,
            path: String,
        ): Boolean = method == this.method && if (exact) path == prefix else path.startsWith(prefix)
    }

    private val canned = mutableMapOf<String, Pair<Int, JsonElement?>>()
    private val faults = mutableListOf<Fault>()
    private val delays = mutableListOf<Delayed>()
    private val gates = mutableListOf<Gate>()
    private val revoked = mutableSetOf<String>()
    private val recorded = mutableListOf<Recorded>()
    private var sequence = 0

    /** Every request in order, for call-order assertions. */
    val requests: List<Recorded> get() = recorded.toList()

    val engine: HttpClientEngine = MockEngine { request -> reply(this, request) }

    fun clearRequests() {
        recorded.clear()
    }

    /** Canned answer for one exact route (no query), replacing the model for it. */
    fun respond(
        method: String,
        path: String,
        status: Int,
        body: JsonElement?,
    ) {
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

    fun failNetwork(
        method: String,
        pathPrefix: String,
        times: Int = 1,
    ) {
        faults += Fault(method.uppercase(), canon(pathPrefix), Kind.NETWORK, null).also { it.remaining = times }
    }

    fun failTimeout(
        method: String,
        pathPrefix: String,
        times: Int = 1,
    ) {
        faults += Fault(method.uppercase(), canon(pathPrefix), Kind.TIMEOUT, null).also { it.remaining = times }
    }

    /** Suspends the handler; used with the test scheduler for ordering tests. */
    fun delay(
        method: String,
        pathPrefix: String,
        by: Duration,
    ) {
        delays += Delayed(method.uppercase(), canon(pathPrefix), by)
    }

    /**
     * The next matching request completes [Gate.arrived] and suspends until [Gate.release] completes; the gate
     * is consumed by that one request. Pass `exact = true` when the prefix would also catch a longer path the
     * same call makes — the listing versus `…/items/{id}` is the case task 6's `ItemRepositoryTest` hits.
     */
    fun gate(
        method: String,
        pathPrefix: String,
        exact: Boolean = false,
    ): Gate {
        val gate = Gate(method.uppercase(), canon(pathPrefix), exact)
        gates += gate
        return gate
    }

    /** Subsequent calls carrying this token answer 401 `unauthorized`. */
    fun revokeToken(token: String) {
        revoked += token
    }

    private fun key(
        method: String,
        path: String,
    ) = "${method.uppercase()} ${canon(path)}"

    /** The canonical spelling of a path: no `/api/v1`, exactly one leading slash. */
    private fun canon(path: String) = "/" + path.removePrefix(API_PREFIX).trimStart('/')

    private fun bodyOf(request: HttpRequestData): JsonElement? {
        val text = (request.body as? TextContent)?.text ?: return null
        return runCatching { Json.parseToJsonElement(text) }.getOrNull()
    }

    private suspend fun reply(
        scope: MockRequestHandleScope,
        request: HttpRequestData,
    ): HttpResponseData {
        val method = request.method.value.uppercase()
        val path = canon(request.url.encodedPath)
        val query =
            request.url.parameters
                .entries()
                .associate { it.key to it.value.first() }
        val bearer = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
        sequence += 1
        val id = "fake-req-$sequence"
        recorded += Recorded(method, path, query, bodyOf(request), bearer, id)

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
                    return scope.error(envelope, id)
                }
            }
        }
        if (bearer != null && bearer in revoked) {
            return scope.error(Envelope(401, "unauthorized", "Your session ended", null), id)
        }
        val answer =
            canned[key(method, path)]
                ?: return scope.error(
                    Envelope(404, "not_found", "no canned response for $method $path", resource("route")),
                    id,
                )
        return scope.body(answer.first, answer.second, id)
    }

    private fun resource(kind: String): JsonElement = buildJsonObject { put("resource", kind) }

    private fun MockRequestHandleScope.error(
        envelope: Envelope,
        requestId: String,
    ): HttpResponseData {
        val document =
            buildJsonObject {
                putJsonObject("error") {
                    put("code", envelope.code)
                    put("message", envelope.message)
                    put("details", envelope.details ?: JsonNull)
                    put("request_id", requestId)
                }
            }
        return body(envelope.status, document, requestId)
    }

    private fun MockRequestHandleScope.body(
        status: Int,
        body: JsonElement?,
        requestId: String,
    ): HttpResponseData =
        respond(
            content = body?.toString() ?: "",
            status = HttpStatusCode.fromValue(status),
            headers =
                headersOf(
                    HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                    "x-request-id" to listOf(requestId),
                ),
        )

    private companion object {
        const val API_PREFIX = "/api/v1"
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServerTest.kt` — the double's own contract, which every later task's tests are written against: the recorded path, the lenient registration and the gate.

```kotlin
package com.taldro.app.fake

import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import io.ktor.client.request.get
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

private val OK = buildJsonObject { put("ok", true) }

/** The test double's own contract, which every later task's tests are written against. */
class FakeTaldroServerTest {
    private fun client(server: FakeTaldroServer) =
        TaldroClient(MutableStateFlow("https://api.example.test"), { "tal_test" }, server.engine, debug = false)

    private suspend fun TaldroClient.fetch(path: String) = raw({ get(path) }, JsonObject.serializer())

    @Test
    fun a_recorded_path_drops_the_api_prefix_and_keeps_its_leading_slash() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories/inv-1/items", 200, OK)
            client(server).fetch("inventories/inv-1/items")
            val path = server.requests.single().path
            assertEquals("/inventories/inv-1/items", path)
            // The idiom every later task's assertions use. Without the leading slash `substringAfter` finds no
            // match and hands back the whole string, so the assertion passes while testing nothing.
            assertEquals("/items", path.substringAfter("/inventories/inv-1"))
        }

    @Test
    fun a_registration_matches_with_or_without_the_leading_slash() =
        runTest {
            val server = FakeTaldroServer()
            val subject = client(server)
            server.respond("GET", "me", 200, OK)
            assertIs<ApiResult.Ok<*>>(subject.fetch("me"))
            server.fail("GET", "/me", 500, "internal")
            assertIs<ApiResult.Err>(subject.fetch("me"))
            server.fail("GET", "me", 500, "internal")
            assertIs<ApiResult.Err>(subject.fetch("me"))
            assertIs<ApiResult.Ok<*>>(subject.fetch("me"))
        }

    @Test
    fun a_gate_reports_arrival_before_it_is_released() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories/inv-1/items", 200, OK)
            val subject = client(server)
            val gate = server.gate("GET", "/inventories/inv-1/items")

            val call = async { subject.fetch("inventories/inv-1/items") }
            gate.arrived.await()

            assertEquals("/inventories/inv-1/items", server.requests.single().path)
            assertFalse(call.isCompleted, "the handler holds the request until release completes")
            gate.release.complete(Unit)
            assertIs<ApiResult.Ok<*>>(call.await())
        }

    @Test
    fun an_exact_gate_holds_the_listing_and_lets_the_item_below_it_through() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories/inv-1/items", 200, OK)
            server.respond("GET", "/inventories/inv-1/items/item-1", 200, OK)
            val subject = client(server)

            val loose = server.gate("GET", "/inventories/inv-1/items")
            val read = async { subject.fetch("inventories/inv-1/items/item-1") }
            loose.arrived.await()
            assertEquals("/inventories/inv-1/items/item-1", server.requests.single().path)
            loose.release.complete(Unit)
            assertIs<ApiResult.Ok<*>>(read.await())

            server.clearRequests()
            val exact = server.gate("GET", "/inventories/inv-1/items", exact = true)
            assertIs<ApiResult.Ok<*>>(subject.fetch("inventories/inv-1/items/item-1"))
            assertFalse(exact.arrived.isCompleted, "an exact gate ignores the read-modify-write below the listing")

            val listing = async { subject.fetch("inventories/inv-1/items") }
            exact.arrived.await()
            exact.release.complete(Unit)
            assertIs<ApiResult.Ok<*>>(listing.await())
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt` — one recorded body per code of API section 11 (the bodies are the envelope of API section 8; the `not_found`, `tag_taken`, `last_owner` and `validation_failed` details are the ones step 5 printed from the real API):

```kotlin
package com.taldro.app.net

import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private fun envelope(code: String, message: String, details: String = "null"): String =
    """{"error":{"code":"$code","message":"$message","details":$details,"request_id":"req-1"}}"""

class ErrorParserTest {
    @Test
    fun the_two_401_codes_are_different_errors() {
        val expired = ErrorParser.parse(401, envelope("unauthorized", "Token is gone"), null)
        assertIs<TaldroError.Unauthorized>(expired)
        assertEquals("Token is gone", expired.message)
        assertEquals("req-1", expired.requestId)
        assertIs<TaldroError.InvalidCredentials>(
            ErrorParser.parse(401, envelope("invalid_credentials", "Email or password is wrong"), null),
        )
    }

    @Test
    fun not_found_carries_the_resource_details_names() {
        val gone = ErrorParser.parse(404, envelope("not_found", "no", """{"resource":"inventory"}"""), null)
        assertIs<TaldroError.NotFound>(gone)
        assertEquals(ErrorParser.RESOURCE_INVENTORY, gone.resource)
        val item = ErrorParser.parse(404, envelope("not_found", "no", """{"resource":"item"}"""), null)
        assertEquals("item", assertIs<TaldroError.NotFound>(item).resource)
        assertNull(assertIs<TaldroError.NotFound>(ErrorParser.parse(404, envelope("not_found", "no"), null)).resource)
    }

    @Test
    fun tag_taken_carries_the_tag_and_the_item_holding_it() {
        val details = """{"tag":"04a1b2c3d4e5f6","item_id":"01930000-0000-7000-8000-000000000001"}"""
        val taken = ErrorParser.parse(409, envelope("tag_taken", "Already on Drill", details), null)
        assertIs<TaldroError.TagTaken>(taken)
        assertEquals("04a1b2c3d4e5f6", taken.tag)
        assertEquals("01930000-0000-7000-8000-000000000001", taken.itemId)
    }

    @Test
    fun last_owner_carries_every_inventory_id() {
        val details = """{"inventory_ids":["inv-1","inv-2"]}"""
        val last = ErrorParser.parse(409, envelope("last_owner", "Make someone else an owner", details), null)
        assertEquals(listOf("inv-1", "inv-2"), assertIs<TaldroError.LastOwner>(last).inventoryIds)
    }

    @Test
    fun validation_failed_carries_every_failing_field() {
        val details = """[{"field":"email","message":"is not an email"},{"field":"password","message":"too short"}]"""
        val invalid = ErrorParser.parse(422, envelope("validation_failed", "Check the form", details), null)
        assertEquals(
            listOf(FieldError("email", "is not an email"), FieldError("password", "too short")),
            assertIs<TaldroError.Validation>(invalid).fields,
        )
    }

    @Test
    fun every_remaining_code_of_api_section_11_maps_to_its_case() {
        assertIs<TaldroError.BadRequest>(ErrorParser.parse(400, envelope("bad_request", "Malformed JSON"), null))
        assertIs<TaldroError.Forbidden>(ErrorParser.parse(403, envelope("forbidden", "View only"), null))
        assertIs<TaldroError.Timeout>(ErrorParser.parse(408, envelope("timeout", "Too slow"), null))
        assertIs<TaldroError.EmailTaken>(ErrorParser.parse(409, envelope("email_taken", "Taken"), null))
        assertIs<TaldroError.Cycle>(ErrorParser.parse(409, envelope("cycle", "That contains this"), null))
        assertIs<TaldroError.NotTrashed>(ErrorParser.parse(409, envelope("not_trashed", "It is live"), null))
        assertIs<TaldroError.InviteExpired>(ErrorParser.parse(410, envelope("invite_expired", "Used up"), null))
        assertIs<TaldroError.PayloadTooLarge>(ErrorParser.parse(413, envelope("payload_too_large", "Big"), null))
        assertIs<TaldroError.UnsupportedMedia>(
            ErrorParser.parse(415, envelope("unsupported_media_type", "Not an image"), null),
        )
        assertIs<TaldroError.Server>(ErrorParser.parse(500, envelope("internal", "Sorry"), null))
        assertIs<TaldroError.Server>(ErrorParser.parse(503, envelope("unavailable", "Not ready"), null))
    }

    @Test
    fun the_code_property_is_what_the_errorCode_nodes_render() {
        val codes = listOf(
            "bad_request" to 400, "unauthorized" to 401, "invalid_credentials" to 401, "forbidden" to 403,
            "not_found" to 404, "timeout" to 408, "email_taken" to 409, "cycle" to 409, "not_trashed" to 409,
            "invite_expired" to 410, "payload_too_large" to 413, "unsupported_media_type" to 415,
            "validation_failed" to 422, "internal" to 500, "unavailable" to 503,
        )
        for ((code, status) in codes) {
            assertEquals(code, ErrorParser.parse(status, envelope(code, code), null).code, code)
        }
        assertEquals("network", TaldroError.Network(IllegalStateException("no route")).code)
        assertEquals("overflow", TaldroError.Overflow.code)
    }

    @Test
    fun an_unknown_code_is_a_server_error_keeping_its_status() {
        val unknown = ErrorParser.parse(418, envelope("teapot", "I am a teapot"), null)
        assertIs<TaldroError.Server>(unknown)
        assertEquals(418, unknown.status)
        assertEquals("I am a teapot", unknown.message)
        assertEquals("server", unknown.code)
    }

    @Test
    fun an_unparsable_body_is_a_server_error_with_the_status() {
        for (body in listOf(null, "", "<html>502 Bad Gateway</html>", """{"oops":true}""")) {
            val error = ErrorParser.parse(502, body, "req-h")
            assertIs<TaldroError.Server>(error)
            assertEquals(502, error.status)
            assertEquals("req-h", error.requestId)
        }
    }

    @Test
    fun the_request_id_falls_back_to_the_header() {
        val withoutId = """{"error":{"code":"forbidden","message":"no","details":null}}"""
        assertEquals("req-header", ErrorParser.parse(403, withoutId, "req-header").requestId)
        assertEquals("req-1", ErrorParser.parse(403, envelope("forbidden", "no"), "req-header").requestId)
    }

    @Test
    fun timeouts_map_to_timeout_and_everything_else_to_network() {
        assertIs<TaldroError.Timeout>(ErrorParser.fromThrowable(SocketTimeoutException("slow", null)))
        assertIs<TaldroError.Timeout>(ErrorParser.fromThrowable(ConnectTimeoutException("slow", null)))
        assertIs<TaldroError.Timeout>(
            ErrorParser.fromThrowable(IllegalStateException("wrapped", SocketTimeoutException("slow", null))),
        )
        val offline = ErrorParser.fromThrowable(IllegalStateException("no route to host"))
        assertIs<TaldroError.Network>(offline)
        assertEquals("network", offline.code)
        assertNull(offline.status)
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/net/PatchBodyTest.kt`:

```kotlin
package com.taldro.app.net

import com.taldro.app.api.generated.models.UpdateItem
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class PatchBodyTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    @Test
    fun only_the_fields_that_were_set_are_encoded() {
        assertEquals("""{"quantity":3}""", patchBody(json, UpdateItem(quantity = 3)).toString())
        assertEquals("""{"name":"Shelf 2"}""", patchBody(json, UpdateItem(name = "Shelf 2")).toString())
    }

    @Test
    fun parent_id_null_is_a_move_to_the_root() {
        assertEquals("""{"parent_id":null}""", patchBody(json, UpdateItem(), setOf(NullableField.PARENT_ID)).toString())
    }

    @Test
    fun image_null_removes_the_image() {
        assertEquals("""{"image":null}""", patchBody(json, UpdateItem(), setOf(NullableField.IMAGE)).toString())
    }

    @Test
    fun a_set_field_and_a_meaningful_null_travel_together() {
        val body = patchBody(json, UpdateItem(name = "Bin 4"), setOf(NullableField.PARENT_ID))
        assertEquals(listOf("name", "parent_id"), body.keys.toList())
        assertEquals("""{"name":"Bin 4","parent_id":null}""", body.toString())
    }

    @Test
    fun no_null_is_ever_sent_for_the_five_fields_the_api_rejects() {
        val body = patchBody(json, UpdateItem(name = "x", description = "y", quantity = 1))
        assertEquals(setOf("name", "description", "quantity"), body.keys)
        val rejected = listOf("name", "description", "quantity", "tags", "properties")
        for (field in rejected) {
            assertEquals(false, patchBody(json, UpdateItem()).containsKey(field), field)
        }
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/net/TaldroClientTest.kt`:

```kotlin
package com.taldro.app.net

import com.taldro.app.fake.FakeTaldroServer
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val USER = buildJsonObject {
    put("id", "u1")
    put("email", "a@taldro.test")
    put("display_name", "A")
    put("created_at", "2026-09-11T00:00:00Z")
}

class TaldroClientTest {
    private fun client(
        server: FakeTaldroServer,
        token: String? = "tal_test",
        base: String = "https://api.example.test",
    ) = TaldroClient(MutableStateFlow(base), { token }, server.engine, debug = false)

    private suspend fun TaldroClient.me() = raw({ get("me") }, JsonObject.serializer())

    @Test
    fun the_base_url_is_read_on_every_request_and_carries_the_api_v1_prefix() = runTest {
        val seen = mutableListOf<String>()
        val engine = MockEngine { request ->
            seen += request.url.toString()
            respond(
                content = "{}",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val base = MutableStateFlow("https://one.example.test")
        val subject = TaldroClient(base, { "tal_test" }, engine, debug = false)
        subject.me()
        base.value = "https://two.example.test"
        subject.me()
        assertEquals(
            listOf("https://one.example.test/api/v1/me", "https://two.example.test/api/v1/me"),
            seen,
        )
    }

    @Test
    fun an_authenticated_call_carries_the_bearer_token() = runTest {
        val server = FakeTaldroServer()
        server.respond("GET", "/me", 200, USER)
        val ok = assertIs<ApiResult.Ok<*>>(client(server).me())
        assertEquals(USER, ok.value)
        assertEquals("tal_test", server.requests.single().bearer)
        assertEquals("/me", server.requests.single().path)
    }

    @Test
    fun a_call_without_a_token_never_reaches_the_network() = runTest {
        val server = FakeTaldroServer()
        var hook = 0
        val subject = client(server, token = null)
        subject.onUnauthorized = { hook += 1 }
        val result = subject.me()
        assertIs<TaldroError.Unauthorized>(assertIs<ApiResult.Err>(result).error)
        assertTrue(server.requests.isEmpty())
        assertEquals(0, hook)
    }

    @Test
    fun an_unauthenticated_call_goes_out_without_a_token() = runTest {
        val server = FakeTaldroServer()
        server.respond("POST", "/auth/login", 200, buildJsonObject { put("token", "tal_new") })
        val result = client(server, token = null)
            .raw({ post("auth/login") }, JsonObject.serializer(), auth = false)
        assertIs<ApiResult.Ok<*>>(result)
        assertEquals(1, server.requests.size)
        assertEquals(null, server.requests.single().bearer)
    }

    @Test
    fun the_request_id_header_is_captured_on_success_and_on_failure() = runTest {
        val server = FakeTaldroServer()
        server.respond("GET", "/me", 200, USER)
        assertEquals("fake-req-1", assertIs<ApiResult.Ok<*>>(client(server).me()).requestId)
        server.fail("GET", "/inventories", 500, "internal", "Sorry")
        val failed = client(server).raw({ get("inventories") }, JsonObject.serializer())
        assertEquals("fake-req-2", assertIs<ApiResult.Err>(failed).error.requestId)
    }

    @Test
    fun a_401_unauthorized_invokes_the_sign_out_hook_once() = runTest {
        val server = FakeTaldroServer()
        server.revokeToken("tal_test")
        var hook = 0
        val subject = client(server)
        subject.onUnauthorized = { hook += 1 }
        assertIs<TaldroError.Unauthorized>(assertIs<ApiResult.Err>(subject.me()).error)
        assertEquals(1, hook)
    }

    @Test
    fun a_401_invalid_credentials_does_not_invoke_the_hook() = runTest {
        val server = FakeTaldroServer()
        server.fail("POST", "/auth/login", 401, "invalid_credentials", "Email or password is wrong")
        var hook = 0
        val subject = client(server, token = null)
        subject.onUnauthorized = { hook += 1 }
        val result = subject.raw({ post("auth/login") }, JsonObject.serializer(), auth = false)
        assertIs<TaldroError.InvalidCredentials>(assertIs<ApiResult.Err>(result).error)
        assertEquals(0, hook)
    }

    @Test
    fun a_get_is_retried_once_on_a_transport_failure() = runTest {
        val server = FakeTaldroServer()
        server.respond("GET", "/me", 200, USER)
        server.failNetwork("GET", "/me", times = 1)
        assertIs<ApiResult.Ok<*>>(client(server).me())
        assertEquals(2, server.requests.size)
    }

    @Test
    fun a_post_is_never_retried() = runTest {
        val server = FakeTaldroServer()
        server.respond("POST", "/auth/logout", 204, null)
        server.failNetwork("POST", "/auth/logout", times = 1)
        val result = client(server).raw({ post("auth/logout") }, Unit.serializer())
        assertIs<TaldroError.Network>(assertIs<ApiResult.Err>(result).error)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun a_timeout_maps_to_timeout() = runTest {
        val server = FakeTaldroServer()
        server.failTimeout("POST", "/auth/logout")
        val result = client(server).raw({ post("auth/logout") }, Unit.serializer())
        val error = assertIs<ApiResult.Err>(result).error
        assertIs<TaldroError.Timeout>(error)
        assertEquals("timeout", error.code)
    }

    @Test
    fun an_empty_2xx_body_decodes_as_unit() = runTest {
        val server = FakeTaldroServer()
        server.respond("DELETE", "/me/tokens/t1", 204, null)
        val result = client(server).raw({ delete("me/tokens/t1") }, Unit.serializer())
        assertIs<ApiResult.Ok<*>>(result)
    }

    @Test
    fun an_error_envelope_becomes_its_typed_error() = runTest {
        val server = FakeTaldroServer()
        server.fail(
            method = "PATCH",
            pathPrefix = "/inventories/inv-1/items",
            status = 409,
            code = "tag_taken",
            message = "Already on Drill",
            details = buildJsonObject {
                put("tag", "04a1b2c3")
                put("item_id", "item-9")
            },
        )
        val result = client(server).raw({ patch("inventories/inv-1/items/item-1") }, JsonObject.serializer())
        val error = assertIs<TaldroError.TagTaken>(assertIs<ApiResult.Err>(result).error)
        assertEquals("item-9", error.itemId)
        assertEquals("tag_taken", error.code)
    }

    @Test
    fun a_generated_operation_runs_through_call() = runTest {
        // The permanent form of Spike A (step 4). When Spike A rejected the generated apis, step 10 replaces
        // this test with the `Requests.kt` equivalent and `call {}` does not exist.
        val server = FakeTaldroServer()
        server.respond("GET", "/me", 200, USER)
        val result = client(server).call { account.me() }
        val ok = assertIs<ApiResult.Ok<*>>(result)
        assertEquals("fake-req-1", ok.requestId)
        assertEquals(1, server.requests.size)
        // `canon` strips one `/api/v1`: "/api/v1/me" here would mean the apis were built with apiRoot() (step 8).
        assertEquals("/me", server.requests.single().path)
        assertEquals("tal_test", server.requests.single().bearer)
    }

    @Test
    fun the_base_url_holder_accepts_an_origin_and_rejects_everything_else() {
        val subject = BaseUrl()
        assertEquals(BaseUrl.DEFAULT, subject.value.value)
        assertTrue(subject.set("https://staging.api.taldro.com/").isSuccess)
        assertEquals("https://staging.api.taldro.com", subject.value.value)
        assertTrue(subject.set("http://10.0.2.2:8090").isSuccess)
        assertEquals("http://10.0.2.2:8090", subject.value.value)
        for (bad in listOf("", "   ", "api.taldro.com", "https://api.taldro.com/api/v1", "ftp://api.taldro.com")) {
            assertTrue(subject.set(bad).isFailure, bad)
        }
        assertEquals("http://10.0.2.2:8090", subject.value.value)
    }

    @Test
    fun an_invalid_initial_value_falls_back_to_the_default() {
        assertEquals(BaseUrl.DEFAULT, BaseUrl("not a url").value.value)
        assertEquals("https://api.example.test", BaseUrl("https://api.example.test/").value.value)
    }
}
```

- [ ] **Step 7: Run to verify failure**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.net.*'
cd ..
```

Expected: `BUILD FAILED` with `e: ... Unresolved reference: ErrorParser`, `Unresolved reference: patchBody`, `Unresolved reference: TaldroClient`, `Unresolved reference: BaseUrl` — the three test classes, and `FakeTaldroServerTest` with them, compile against a `net` package that does not exist yet. `FakeTaldroServer` itself must compile; if it does not, fix it now, because nothing in step 8 depends on it.

- [ ] **Step 8: The net layer**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/BaseUrl.kt`:

```kotlin
package com.taldro.app.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The API origin, and nothing else: no path, no `/api/v1`, no trailing slash (plan Global Constraints, spec 6.1).
 * `TaldroClient` appends the prefix, and image paths from the API already carry it, so they take the origin alone.
 */
class BaseUrl(initial: String = DEFAULT) {
    private val state = MutableStateFlow(normalize(initial).getOrDefault(DEFAULT))

    val value: StateFlow<String> = state.asStateFlow()

    /** Validates and stores. On failure the previous value is kept and the message is what the field renders. */
    fun set(origin: String): Result<Unit> = normalize(origin).map { state.value = it }

    companion object {
        const val DEFAULT = "https://api.taldro.com"

        /** Host and optional port only; an IPv6 literal is out of scope, as is a proxy path prefix. */
        private val AUTHORITY = Regex("[A-Za-z0-9.\\-]+(:\\d{1,5})?")

        /** Trims, drops trailing slashes and lower-cases the host; scheme `http` or `https`, nothing after it. */
        fun normalize(origin: String): Result<String> {
            val trimmed = origin.trim().trimEnd('/')
            if (trimmed.isEmpty()) return failure("Enter a server address")
            val scheme = listOf("https://", "http://").firstOrNull { trimmed.startsWith(it) }
                ?: return failure("Start with http:// or https://")
            val authority = trimmed.removePrefix(scheme)
            if (authority.isEmpty()) return failure("Enter a server address")
            if (!AUTHORITY.matches(authority)) {
                return failure("Leave off the path — just the host, like https://api.taldro.com")
            }
            return Result.success(scheme + authority.lowercase())
        }

        private fun failure(message: String): Result<String> = Result.failure(IllegalArgumentException(message))
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/ApiResult.kt`:

```kotlin
package com.taldro.app.net

/** The result of one API call. `requestId` is the `x-request-id` header, shown with server errors (spec 6.7). */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T, val requestId: String?) : ApiResult<T>

    data class Err(val error: TaldroError) : ApiResult<Nothing>
}

inline fun <T, R> ApiResult<T>.map(f: (T) -> R): ApiResult<R> =
    when (this) {
        is ApiResult.Ok -> ApiResult.Ok(f(value), requestId)
        is ApiResult.Err -> this
    }

inline fun <T> ApiResult<T>.onOk(f: (T) -> Unit): ApiResult<T> {
    if (this is ApiResult.Ok) f(value)
    return this
}

inline fun <T> ApiResult<T>.onErr(f: (TaldroError) -> Unit): ApiResult<T> {
    if (this is ApiResult.Err) f(error)
    return this
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`:

```kotlin
package com.taldro.app.net

/** One failing field of a 422 `validation_failed`; `field` is what `<screen>.fieldError.<field>` is keyed by. */
data class FieldError(val field: String, val message: String)

/**
 * Every error the app can see (spec 6.7). `code` is the API `code`, or `network` / `timeout` / `overflow` for the
 * client-side ones, and is what every `*.errorCode` node renders, so flows assert on codes and never on copy.
 */
sealed interface TaldroError {
    val status: Int?
    val message: String
    val requestId: String?
    val code: String

    data class Unauthorized(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "unauthorized"
    }

    data class InvalidCredentials(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "invalid_credentials"
    }

    data class Forbidden(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "forbidden"
    }

    data class NotFound(
        val resource: String?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "not_found"
    }

    data class Timeout(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "timeout"
    }

    data class EmailTaken(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "email_taken"
    }

    data class TagTaken(
        val tag: String,
        val itemId: String,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "tag_taken"
    }

    data class Cycle(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "cycle"
    }

    data class LastOwner(
        val inventoryIds: List<String>,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "last_owner"
    }

    data class NotTrashed(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "not_trashed"
    }

    data class InviteExpired(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "invite_expired"
    }

    data class PayloadTooLarge(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "payload_too_large"
    }

    data class UnsupportedMedia(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "unsupported_media_type"
    }

    data class Validation(
        val fields: List<FieldError>,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "validation_failed"
    }

    data class BadRequest(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "bad_request"
    }

    /** 500 `internal`, 503 `unavailable`, an unknown code and an unparsable body. */
    data class Server(
        override val status: Int,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String
            get() = when (status) {
                500 -> "internal"
                503 -> "unavailable"
                else -> "server"
            }
    }

    data class Network(val cause: Throwable) : TaldroError {
        override val status: Int? get() = null
        override val message: String get() = cause.message ?: "No connection"
        override val requestId: String? get() = null
        override val code: String get() = "network"
    }

    /** Client only: the scan channel was full (spec 5.6). */
    data object Overflow : TaldroError {
        override val status: Int? get() = null
        override val message: String get() = "Too many scans at once"
        override val requestId: String? get() = null
        override val code: String get() = "overflow"
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt`:

```kotlin
package com.taldro.app.net

import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The `{ "error": { code, message, details, request_id } }` envelope of API section 8 turned into a `TaldroError`
 * (spec 6.7). An unparsable body is `Server(status)`; a timeout anywhere in the cause chain is `Timeout`; anything
 * else thrown by the engine is `Network`. `call {}` and `raw {}` rethrow `CancellationException` before they get here.
 */
object ErrorParser {
    /** The `details.resource` value `api/openapi.json` enumerates for an inventory; read in this task (spec 6.8). */
    const val RESOURCE_INVENTORY: String = "inventory"

    private const val GENERIC = "Something went wrong"
    private const val TIMED_OUT = "The server took too long"
    private const val MAX_CAUSE_DEPTH = 8

    private val reader =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    @Suppress("CyclomaticComplexMethod")
    fun parse(status: Int, body: String?, requestId: String?): TaldroError {
        val envelope = body
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { reader.parseToJsonElement(it) }.getOrNull() }
            ?.let { it as? JsonObject }
            ?.get("error") as? JsonObject
        val code = envelope?.string("code") ?: return TaldroError.Server(status, GENERIC, requestId)
        val message = envelope.string("message") ?: code
        val id = envelope.string("request_id") ?: requestId
        val details = envelope["details"]
        return when (code) {
            "unauthorized" -> TaldroError.Unauthorized(status, message, id)
            "invalid_credentials" -> TaldroError.InvalidCredentials(status, message, id)
            "forbidden" -> TaldroError.Forbidden(status, message, id)
            "not_found" -> TaldroError.NotFound(details.string("resource"), status, message, id)
            "timeout" -> TaldroError.Timeout(status, message, id)
            "email_taken" -> TaldroError.EmailTaken(status, message, id)
            "tag_taken" ->
                TaldroError.TagTaken(
                    tag = details.string("tag").orEmpty(),
                    itemId = details.string("item_id").orEmpty(),
                    status = status,
                    message = message,
                    requestId = id,
                )
            "cycle" -> TaldroError.Cycle(status, message, id)
            "last_owner" -> TaldroError.LastOwner(details.strings("inventory_ids"), status, message, id)
            "not_trashed" -> TaldroError.NotTrashed(status, message, id)
            "invite_expired" -> TaldroError.InviteExpired(status, message, id)
            "payload_too_large" -> TaldroError.PayloadTooLarge(status, message, id)
            "unsupported_media_type" -> TaldroError.UnsupportedMedia(status, message, id)
            "validation_failed" -> TaldroError.Validation(details.fieldErrors(), status, message, id)
            "bad_request" -> TaldroError.BadRequest(status, message, id)
            else -> TaldroError.Server(status, message, id)
        }
    }

    fun fromThrowable(t: Throwable): TaldroError =
        if (t.isTimeout()) TaldroError.Timeout(null, t.message ?: TIMED_OUT, null) else TaldroError.Network(t)

    private fun Throwable.isTimeout(): Boolean {
        var cause: Throwable? = this
        var depth = 0
        while (cause != null && depth < MAX_CAUSE_DEPTH) {
            if (cause is HttpRequestTimeoutException ||
                cause is SocketTimeoutException ||
                cause is ConnectTimeoutException
            ) {
                return true
            }
            cause = cause.cause
            depth += 1
        }
        return false
    }

    private fun JsonElement?.string(name: String): String? =
        ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull

    private fun JsonElement?.strings(name: String): List<String> =
        ((this as? JsonObject)?.get(name) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()

    private fun JsonElement?.fieldErrors(): List<FieldError> =
        (this as? JsonArray)
            ?.mapNotNull { entry ->
                val field = entry.string("field") ?: return@mapNotNull null
                FieldError(field, entry.string("message").orEmpty())
            }
            .orEmpty()
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/PatchBody.kt`:

```kotlin
package com.taldro.app.net

import com.taldro.app.api.generated.models.UpdateItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** The fields of the item write model whose JSON null is a write, not an omission (API section 9). */
enum class NullableField(val json: String) {
    PARENT_ID("parent_id"),
    IMAGE("image"),
}

/**
 * `write` encoded with unset fields omitted (the client's `Json` has `explicitNulls = false`), plus `nulls` written
 * as JSON null. `null` for `name`, `description`, `quantity`, `tags` or `properties` is a 422 and is never sent.
 */
fun patchBody(json: Json, write: UpdateItem, nulls: Set<NullableField> = emptySet()): JsonObject =
    JsonObject(json.encodeToJsonElement(write).jsonObject + nulls.associate { it.json to JsonNull })
```

If Spike A's third test failed, the generated write model is not all-nullable and 11.6's second fallback applies: keep the enum, and add this overload beside the one above, which `ItemRepository` (task 6) then calls with named fields.

```kotlin
/** Fallback of spec 11.6 when the generated write model is not all-nullable: still no hand-written DTO. */
fun patchBody(fields: Map<String, kotlinx.serialization.json.JsonElement>, nulls: Set<NullableField>): JsonObject =
    JsonObject(fields + nulls.associate { it.json to JsonNull })
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`:

```kotlin
package com.taldro.app.net

import com.taldro.app.api.generated.apis.AccountApi
import com.taldro.app.api.generated.apis.AuthApi
import com.taldro.app.api.generated.apis.InventoriesApi
import com.taldro.app.api.generated.apis.InvitesApi
import com.taldro.app.api.generated.apis.ItemsApi
import com.taldro.app.api.generated.apis.LookupApi
import com.taldro.app.api.generated.apis.MembersApi
import com.taldro.app.api.generated.apis.TrashApi
import com.taldro.app.api.generated.infrastructure.HttpResponse
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * The one HTTP client (spec 6.1). `baseUrl` holds an origin; this class appends `/api/v1/`, so every path the specs
 * write ("inventories/{inv}/items") is used relative and unchanged. `http` is shared with Coil from task 6.
 */
class TaldroClient(
    private val baseUrl: StateFlow<String>,
    private val token: () -> String?,
    engine: HttpClientEngine,
    debug: Boolean,
) {
    /** The one Json instance; `patchBody` and every decode below use it. */
    val json: Json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    val http: HttpClient =
        HttpClient(engine) {
            expectSuccess = false
            install(ContentNegotiation) { json(this@TaldroClient.json) }
            install(HttpTimeout) {
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
            }
            // GET only, one retry, no back-off: every write goes through the serial pipeline and must not double.
            install(HttpRequestRetry) {
                maxRetries = 1
                retryOnExceptionIf { request, _ -> request.method == HttpMethod.Get }
                delayMillis { 0 }
            }
            defaultRequest {
                url(apiRoot() + "/")
                accept(ContentType.Application.Json)
                token()?.let { bearerAuth(it) }
            }
            if (debug) {
                install(Logging) {
                    level = LogLevel.INFO
                    sanitizeHeader { header -> header.equals(HttpHeaders.Authorization, ignoreCase = true) }
                }
            }
        }

    // The origin, not apiRoot(): every generated operation's path literal already starts with /api/v1 (step 3).
    val apis: GeneratedApis = GeneratedApis(http) { origin() }

    /** Assigned by `AppGraph` once `Session` exists; breaks the Session ↔ client cycle (spec 11.4). */
    var onUnauthorized: () -> Unit = {}

    /** One generated operation, mapped to `ApiResult`. `auth = false` for login, register and the invite preview. */
    @Suppress("TooGenericExceptionCaught")
    suspend fun <T> call(
        auth: Boolean = true,
        block: suspend GeneratedApis.() -> HttpResponse<T>,
    ): ApiResult<T> {
        if (auth && token() == null) return signedOut()
        return try {
            val response = apis.block()
            val requestId = response.response.headers[REQUEST_ID]
            if (response.success) {
                ApiResult.Ok(response.body(), requestId)
            } else {
                failed(response.response.status.value, response.response.bodyAsText(), requestId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            ApiResult.Err(ErrorParser.fromThrowable(failure))
        }
    }

    /** One hand-built request, for the `JsonObject` patch bodies of spec 6.1 and whatever the generator cannot say. */
    @Suppress("TooGenericExceptionCaught")
    suspend fun <T> raw(
        block: suspend HttpClient.() -> io.ktor.client.statement.HttpResponse,
        decode: KSerializer<T>,
        auth: Boolean = true,
    ): ApiResult<T> {
        if (auth && token() == null) return signedOut()
        return try {
            val response = http.block()
            val requestId = response.headers[REQUEST_ID]
            val body = response.bodyAsText()
            if (response.status.isSuccess()) {
                // A 204 has no body; `Unit.serializer()` reads the empty object.
                ApiResult.Ok(json.decodeFromString(decode, body.ifBlank { "{}" }), requestId)
            } else {
                failed(response.status.value, body, requestId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            ApiResult.Err(ErrorParser.fromThrowable(failure))
        }
    }

    /** `https://host`, read on every request so a change at sign-in takes effect immediately. */
    private fun origin(): String = baseUrl.value.trimEnd('/')

    /**
     * `https://host/api/v1`, the base of `raw {}`'s relative paths. The generated apis do **not** get this: their
     * operation paths come from `api/openapi.json`, whose keys already carry the prefix, so they take `origin()`.
     */
    private fun apiRoot(): String = origin() + API_PREFIX

    private fun failed(status: Int, body: String?, requestId: String?): ApiResult.Err {
        val error = ErrorParser.parse(status, body, requestId)
        if (error is TaldroError.Unauthorized) onUnauthorized()
        return ApiResult.Err(error)
    }

    /** A call racing a sign-out never leaves the device and never re-enters the hook (spec 6.1). */
    private fun signedOut(): ApiResult.Err =
        ApiResult.Err(TaldroError.Unauthorized(null, "Signed out", null))

    companion object {
        const val API_PREFIX = "/api/v1"
        private const val REQUEST_ID = "x-request-id"
        private const val REQUEST_TIMEOUT_MS = 30_000L
        private const val CONNECT_TIMEOUT_MS = 10_000L
    }
}

/**
 * One property per OpenAPI tag, each built on access so a base-URL change reaches the next call. `baseUrl` is the
 * **origin** (`https://host`): the generated operations' paths come straight from `api/openapi.json`, whose keys
 * already carry `/api/v1`, so a prefixed base would request `…/api/v1/api/v1/…`. The class names are the
 * generator's, recorded in this task; where they differ from these eight, the generator is right. The `/me` routes
 * are tagged `account`, so the class is `AccountApi` with `me()` and the property is `account`, not `me: MeApi`.
 */
class GeneratedApis(
    private val http: HttpClient,
    private val baseUrl: () -> String,
) {
    val auth: AuthApi get() = AuthApi(baseUrl(), http)
    val account: AccountApi get() = AccountApi(baseUrl(), http)
    val inventories: InventoriesApi get() = InventoriesApi(baseUrl(), http)
    val members: MembersApi get() = MembersApi(baseUrl(), http)
    val invites: InvitesApi get() = InvitesApi(baseUrl(), http)
    val items: ItemsApi get() = ItemsApi(baseUrl(), http)
    val trash: TrashApi get() = TrashApi(baseUrl(), http)
    val lookup: LookupApi get() = LookupApi(baseUrl(), http)
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/HttpEngine.kt`:

```kotlin
package com.taldro.app.platform

import io.ktor.client.engine.HttpClientEngine

/** The engine `TaldroClient` runs on: OkHttp on Android, Darwin when the iOS port lands (spec 7.4). */
expect fun httpEngine(): HttpClientEngine
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/HttpEngine.android.kt`:

```kotlin
package com.taldro.app.platform

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp

actual fun httpEngine(): HttpClientEngine = OkHttp.create()
```

Create `app/shared/src/iosMain/kotlin/com/taldro/app/platform/HttpEngine.ios.kt`:

```kotlin
package com.taldro.app.platform

import io.ktor.client.engine.HttpClientEngine

/**
 * The Darwin engine arrives with the iOS port (spec 7.5). The actual exists now only because an `expect` must be
 * implemented for every declared target, which is what keeps `:shared:compileCommonMainKotlinMetadata` honest; v1 ships no
 * iOS binary, so nothing calls it. See "Plan defects found" 3.
 */
actual fun httpEngine(): HttpClientEngine =
    throw NotImplementedError("The Darwin engine arrives with the iOS port (spec 7.5)")
```

Edit `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` — the `engine` parameter and the two properties take the positions the plan's `di` section fixes:

```kotlin
package com.taldro.app.di

import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroClient
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope

/**
 * Everything by constructor, in the order of the plan's "Shared interfaces > di" section, with no lateinit and no
 * lazy proxy. Task 1 held the three values the shell needs; task 2 adds the engine, `BaseUrl` and `TaldroClient`.
 * Every later task inserts its parameters and properties at the position that section fixes (tokenStore, clock: 3;
 * scanner, codeScanner, haptics: 5; imageLoaderFactory: 6) and the order never changes afterwards.
 */
class AppGraph(
    engine: HttpClientEngine,
    val scope: CoroutineScope,
    val debug: Boolean,
    val forceNoIndex: Boolean,
) {
    val baseUrl: BaseUrl = BaseUrl()

    /**
     * The token is read at request time, never captured: task 3 replaces this lambda with
     * `{ session.current.value?.token }` and assigns `client.onUnauthorized` as the last statement of `init`.
     */
    val client: TaldroClient = TaldroClient(baseUrl.value, { null }, engine, debug)
}
```

Edit `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` — add `import com.taldro.app.platform.httpEngine` and the one argument:

```kotlin
    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built ?: AppGraph(
                engine = httpEngine(),
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
            ).also { built = it }
        }
```

- [ ] **Step 9: Run the tests until green**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest
grep -ho 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*"' shared/build/test-results/testDebugUnitTest/*.xml
cd ..
```

Expected: `BUILD SUCCESSFUL` and five lines — `tests="4" skipped="0" failures="0"` (`FakeTaldroServerTest`), `tests="11" skipped="0" failures="0"` (`ErrorParserTest`), `tests="5" skipped="0" failures="0"` (`PatchBodyTest`), `tests="15" skipped="0" failures="0"` (`TaldroClientTest`) and `tests="3" skipped="0" failures="0"` (task 1's `TagsTest`).

Then the whole module, including the shell task 1 built and the iOS compile that keeps `commonMain` portable:

```bash
cd app
./gradlew --no-daemon :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest \
  :shared:compileCommonMainKotlinMetadata :androidApp:assembleDebug
cd ..
```

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 10: Only when Spike A rejected the generated apis — `net/Requests.kt`**

Skip this step entirely when step 4 was green; it is spec 11.6's first fallback. It drops `apis` and `call {}` from `TaldroClient` (delete both, and the eight generated imports, and the `GeneratedApis` class, and the `a_generated_operation_runs_through_call` test) and puts one hand-written Ktor request per endpoint of API section 7 over the shared `http`. Request bodies are `JsonObject`, so no DTO is written; responses still decode through `raw {}` with the generated model serializers, which keeps the no-hand-written-DTOs rule.

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/Requests.kt`:

```kotlin
package com.taldro.app.net

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.JsonObject

/**
 * One request per endpoint the app uses (spec 4.10), over `TaldroClient.http`, which already carries the origin,
 * the `/api/v1` prefix and the bearer token. Used with `TaldroClient.raw`:
 *     client.raw({ item(inv, id) }, ItemDetail.serializer())
 * Spec 11.6's fallback for the generated `*Api` classes; the generated models stay the only response types.
 */
private fun String.segment(): String = encodeURLPathPart()

private suspend fun HttpClient.jsonPost(path: String, body: JsonObject?): HttpResponse =
    post(path) {
        contentType(ContentType.Application.Json)
        if (body != null) setBody(body)
    }

private suspend fun HttpClient.jsonPatch(path: String, body: JsonObject): HttpResponse =
    patch(path) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

// account and auth
suspend fun HttpClient.register(body: JsonObject): HttpResponse = jsonPost("auth/register", body)

suspend fun HttpClient.login(body: JsonObject): HttpResponse = jsonPost("auth/login", body)

suspend fun HttpClient.logout(): HttpResponse = jsonPost("auth/logout", null)

suspend fun HttpClient.me(): HttpResponse = get("me")

suspend fun HttpClient.updateMe(body: JsonObject): HttpResponse = jsonPatch("me", body)

suspend fun HttpClient.changePassword(body: JsonObject): HttpResponse = jsonPost("me/password", body)

suspend fun HttpClient.tokens(): HttpResponse = get("me/tokens")

suspend fun HttpClient.revokeToken(id: String): HttpResponse = delete("me/tokens/${id.segment()}")

// lookup
suspend fun HttpClient.lookupEverywhere(tag: String): HttpResponse = get("lookup/${tag.segment()}")

suspend fun HttpClient.lookupHere(inv: String, tag: String): HttpResponse =
    get("inventories/${inv.segment()}/lookup/${tag.segment()}")

// inventories, members, invites
suspend fun HttpClient.inventories(): HttpResponse = get("inventories")

suspend fun HttpClient.createInventory(body: JsonObject): HttpResponse = jsonPost("inventories", body)

suspend fun HttpClient.members(inv: String): HttpResponse = get("inventories/${inv.segment()}/members")

suspend fun HttpClient.setMemberRole(inv: String, user: String, body: JsonObject): HttpResponse =
    jsonPatch("inventories/${inv.segment()}/members/${user.segment()}", body)

suspend fun HttpClient.removeMember(inv: String, user: String): HttpResponse =
    delete("inventories/${inv.segment()}/members/${user.segment()}")

suspend fun HttpClient.invites(inv: String): HttpResponse = get("inventories/${inv.segment()}/invites")

suspend fun HttpClient.createInvite(inv: String, body: JsonObject): HttpResponse =
    jsonPost("inventories/${inv.segment()}/invites", body)

suspend fun HttpClient.revokeInvite(inv: String, id: String): HttpResponse =
    delete("inventories/${inv.segment()}/invites/${id.segment()}")

suspend fun HttpClient.invitePreview(code: String): HttpResponse = get("invites/${code.segment()}")

suspend fun HttpClient.acceptInvite(code: String): HttpResponse = jsonPost("invites/${code.segment()}/accept", null)

// items
suspend fun HttpClient.items(
    inv: String,
    parent: String? = null,
    q: String? = null,
    limit: Int? = null,
    cursor: String? = null,
): HttpResponse =
    get("inventories/${inv.segment()}/items") {
        parent?.let { parameter("parent", it) }
        q?.let { parameter("q", it) }
        limit?.let { parameter("limit", it) }
        cursor?.let { parameter("cursor", it) }
    }

suspend fun HttpClient.createItem(inv: String, body: JsonObject): HttpResponse =
    jsonPost("inventories/${inv.segment()}/items", body)

suspend fun HttpClient.item(inv: String, id: String): HttpResponse =
    get("inventories/${inv.segment()}/items/${id.segment()}")

suspend fun HttpClient.patchItem(inv: String, id: String, body: JsonObject): HttpResponse =
    jsonPatch("inventories/${inv.segment()}/items/${id.segment()}", body)

suspend fun HttpClient.trashItem(inv: String, id: String): HttpResponse =
    delete("inventories/${inv.segment()}/items/${id.segment()}")

suspend fun HttpClient.restoreItem(inv: String, id: String): HttpResponse =
    jsonPost("inventories/${inv.segment()}/items/${id.segment()}/restore", null)

suspend fun HttpClient.itemImage(inv: String, id: String, thumb: Boolean = false): HttpResponse =
    get("inventories/${inv.segment()}/items/${id.segment()}/image") {
        if (thumb) parameter("size", "thumb")
    }

// trash
suspend fun HttpClient.trash(inv: String): HttpResponse = get("inventories/${inv.segment()}/trash")

suspend fun HttpClient.purge(inv: String, id: String): HttpResponse =
    delete("inventories/${inv.segment()}/trash/${id.segment()}")

suspend fun HttpClient.emptyTrash(inv: String): HttpResponse = delete("inventories/${inv.segment()}/trash")
```

Replace the `a_generated_operation_runs_through_call` test in `TaldroClientTest` with:

```kotlin
    @Test
    fun a_hand_written_request_runs_through_raw() = runTest {
        val server = FakeTaldroServer()
        server.respond("GET", "/me", 200, USER)
        val result = client(server).raw({ me() }, JsonObject.serializer())
        assertIs<ApiResult.Ok<*>>(result)
        assertEquals("/me", server.requests.single().path)
    }
```

Rerun step 9. The PR then says, in one line, that the generated `*Api` classes go unused and that tasks 3–13 call `raw {}` with these functions instead of `call {}`.

- [ ] **Step 11: The freshness check in pre-push and CI**

Edit `lefthook.yml`, adding to `pre-push.jobs` after `openapi-fresh`:

```yaml
    - name: app-client-fresh
      glob: "{api/openapi.json,app/shared/**}"
      run: scripts/app-client.sh check
```

Edit `.github/workflows/ci.yml`, inserting into the `app` job between the "ktlint and detekt" step and "Unit tests" (the step overrides the job's `working-directory: app`, because the script resolves everything from the repository root):

```yaml
      - name: Generated client is fresh
        working-directory: ${{ github.workspace }}
        run: scripts/app-client.sh check
```

```bash
lefthook install
scripts/app-client.sh check
mise run app:client:check
```

Expected: both print `app-client: the committed client matches api/openapi.json`. Prove the check actually fails on drift:

```bash
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
printf '\n// drift\n' >> $GEN/models/ItemDto.kt
scripts/app-client.sh check; echo "exit $?"
git checkout -- $GEN/models/ItemDto.kt
```

Expected: a unified diff of `ItemDto.kt`, then `app-client: the committed client is stale: run 'mise run app:client' and commit the result` and `exit 1`.

- [ ] **Step 12: Lint and commit**

```bash
cd app
./gradlew --no-daemon ktlintFormat ktlintCheck detekt
cd ..
```

Expected: `BUILD SUCCESSFUL`; `ktlintFormat` must leave no change behind in `api/generated` — the ktlint filter and the detekt exclusion task 1 configured keep the generated directory out of both.

```bash
git status --short
git add app/shared app/androidApp
git commit -m "feat(app): TaldroClient, patch bodies, error mapping and the HTTP engine seam"
git add lefthook.yml .github/workflows/ci.yml
git commit -m "ci: check the generated client for drift in pre-push and the app job"
```

- [ ] **Step 13: Gate**

The gate of the task index, executed and pasted into the PR description:

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.net.*'
grep -ho 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.net.*.xml
cd ..
mise run app:client:check
mise run app:lint
mise run app:test
```

Expected: `BUILD SUCCESSFUL`; three lines `tests="11" …`, `tests="5" …`, `tests="15" …` all with `failures="0"`; `app-client: the committed client matches api/openapi.json`; `app:lint` and `app:test` ending `BUILD SUCCESSFUL`.

```bash
git push -u origin app-02-generated-client
gh pr create --title "feat(app): generated client, TaldroClient, patch bodies" --body-file - <<'EOF'
## What
Task 2 of docs/superpowers/plans/2026-09-11-taldro-app: the Kotlin client generated from `api/openapi.json` and committed, `mise run app:client` / `app:client:check` with the check in the pre-push hook and the CI `app` job, and the `net` layer — `TaldroClient` (`json`, `http`, `apis`, `call {}`, `raw {}`, `onUnauthorized`), `PatchBody`, `ApiResult`, `TaldroError`, `ErrorParser`, `BaseUrl`, `expect fun httpEngine()` with the OkHttp actual — plus `FakeTaldroServer` v1 (canned bodies and fault injection) and `app/e2e/verify-lookup-encoding.sh`.

## Verified
- `./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.net.*'` — ErrorParserTest 11, PatchBodyTest 5, TaldroClientTest 15, 0 failures
- `mise run app:client:check` — clean; drift detected when a generated file is touched by hand
- `mise run app:lint` (ktlint, detekt, verifyReleaseManifest, compileCommonMainKotlinMetadata) and `mise run app:test` — BUILD SUCCESSFUL
- CI `app` job green on this PR, with the new "Generated client is fresh" step

## Spike (spec 11.6)
| Assumption | Result | Consequence |
|---|---|---|
| generated `ApiClient` over an external `HttpClient`, non-2xx exposed | <fill in> | <GeneratedApis kept / Requests.kt> |
| the generated operation paths carry `/api/v1`, so the apis take the origin | <fill in, the path the spike recorded> | <GeneratedApis(origin) / GeneratedApis(apiRoot())> |
| PATCH write model all-nullable with `null` defaults (`UpdateItem`) | <fill in> | <patchBody(UpdateItem) / patchBody(Map)> |
| QR payload round-trips through `GET /lookup/{tag}` | <fill in> | <none / ask the API for `GET /lookup?tag=`> |
| `POST .../items/{id}/restore` returns the restored `ItemDto` | <fill in> | <none / restore re-fetches> |
| `POST /invites/{code}/accept` returns `InventorySummary` | <fill in> | <none / ask the API> |
| `GET .../items/{id}` succeeds on a trashed item | <fill in> | <none / feed the trashed variant from the listing> |
| `details.resource` distinguishes the inventory | <fill in, the exact value> | `ErrorParser.RESOURCE_INVENTORY` |

Generated names recorded for tasks 3–13: `<apis/*, models/*>`; anything differing from the plan's names is listed here and the plan follows this list. Already known and shipped as such: the `/me` routes are tagged `account`, so the class is `AccountApi` with `me()` and `GeneratedApis.account` (the README's `me: MeApi` is corrected), and the item write side is two schemas, `CreateItem` and `UpdateItem`, so `patchBody` takes `UpdateItem` and there is no `ItemWrite`.

## Left out
The repositories, `Session` and the token store (task 3); the caches, index, resolver and the full `FakeTaldroServer` model (tasks 4 and 6); Coil's use of `http` (task 6). The physical NFC read path stays untested (no phone).

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks --watch
```

Expected: `gh pr checks` ends with `app` passing beside the existing jobs. The task is done when the `app` job is green on the PR and the spike table is filled in.

## Plan defects found

1. **No task makes the Android SDK location explicit.** `ANDROID_HOME` is not exported by any shell profile on this machine, `app/local.properties` is gitignored, and a task runs in a fresh worktree, so every Gradle invocation after task 1's would fail with "SDK location not found". Task 1 relies on `$ANDROID_HOME` being set (its step 1 and `lib.sh`'s `sdk_root`). This task writes `app/local.properties` in step 1 and the README's "Conventions for every task" should say so once, for every Gradle-running task, rather than each task rediscovering it.
2. **`call {}` and `raw {}` cannot express an unauthenticated call.** The README's signatures are `call(block)` and `raw(block, decode)`, while spec 6.1 requires an authenticated call with a null token to short-circuit without a request — and `POST /auth/login`, `POST /auth/register` and `GET /invites/{code}` are unauthenticated and must still go out (spec 4.1, 4.2). This task adds a defaulted `auth: Boolean = true` — the spelling `03-session-signin.md` (step 1's grep, and lines 1372, 1384, 1402) and `04-inventories.md` (line 1211) are already written against, and which `04-inventories.md`'s own plan-defect 6 asks task 2 to pin — placed so both README call shapes still compile (`call(auth = false) { … }`, `raw({ … }, X.serializer(), auth = false)`). The README's `net` block should carry the parameter.
3. **`iosMain` cannot stay empty once an `expect` exists.** The Global Constraints and spec 7.5 say `iosMain` is empty in v1, but `expect fun httpEngine()` in `commonMain` must be implemented for `iosArm64` and `iosSimulatorArm64`, and task 1 put `:shared:compileCommonMainKotlinMetadata` into `app:lint`, the CI `app` job and every gate. This task adds `iosMain/…/HttpEngine.ios.kt` with an actual that throws; tasks 3, 5 and 12 will have to do the same for `tokenStore()`, `haptics()`, `openNfcSystemSettings()`, `openAppSystemSettings()`, `deviceModel()`, `KeepScreenOn`, `rememberImageSource()` and `compressForUpload`. The README should say "iosMain holds the not-implemented actual of every seam" instead of "empty".
4. **`FakeTaldroServer`'s declared constructor needs a task 3 type.** The Test harness interface declares `class FakeTaldroServer(val clock: FakeClock = FakeClock())`, but `FakeClock` implements `AppClock` from `platform/Clock.kt`, which the README assigns to task 3 — and task 2 is the task that ships `FakeTaldroServer`. This task ships `FakeTaldroServer()` with no clock (v1 answers from canned bodies and needs no timestamps); task 3 adds the parameter when it adds `AppClock` and `FakeClock`, and task 6 starts using it for the model. The Test harness interface should mark the `clock` parameter "(task 3)".
5. **The CI `app` job's freshness step needs the repository root.** The README's task index puts `app:client:check` in the CI `app` job, whose `defaults.run.working-directory` task 1 set to `app`; the check reads `api/openapi.json` and writes nothing, so it only works from the root. This task's step overrides `working-directory`; the README's CI line should mention it, as should any later task that adds a root-relative step to that job.
6. **Nothing in the plan states that app task 2 waits for the API plan's OpenAPI task.** The README's dependency line is "1 → 2 → 3 → 4" and only the "Staging versus a local API" convention hints that `api/openapi.json` and a running API must exist first. `api/openapi.json` is absent from `main` on 2026-09-11. The dependency line should read "1 → 2 (also needs `api/openapi.json` on `main` and a reachable API) → 3 → 4".
7. **The README's `GeneratedApis` block is wrong twice.** It writes `val me: MeApi`, but every `/me` route is tagged `account` with the handler `me` (API plan `03-auth.md` lines 846–927), so the generator emits `AccountApi.me()`; `03-session-signin.md` (lines 15, 743, 1093, 1399) and `04-inventories.md` (line 1354) already consume `GeneratedApis.account` and `account.me()`, so the Global Constraint "the generator is right" has to be applied here rather than deferred, or tasks 3, 4 and 13 will not compile against task 2. And the block does not say what `baseUrl: () -> String` holds: it must be the **origin**, because utoipa emits the mounted path and the API plan's contract test (`11-openapi-metrics.md`) asserts the document's keys are `/api/v1/me`, `/api/v1/auth/register`, … — a prefixed base would request `…/api/v1/api/v1/…`. Only `TaldroClient.http`'s `defaultRequest` (and `Requests.kt`) take `apiRoot()`. The README's `net` block should read `val account: AccountApi` and name the parameter `origin: () -> String`.
8. **The README's `ItemWrite` does not exist; the API declares two item write schemas.** `POST /inventories/{inv}/items` declares `request_body = CreateItem` (API plan `06-items.md` line 584) and `PATCH …/items/{id}` declares `request_body = UpdateItem` (`07-items-update.md` line 217), which is spec 11.6's "one schema, or a separate patch schema" branch resolved: it is two. `patchBody` therefore takes `UpdateItem`, and `06-index-cache-repos.md` already consumes `patchBody(json, write, nulls)` with `UpdateItem` and `ItemRepository.create(body: CreateItem)`. The Global Constraints' list of generated types and the Shared-interfaces `patchBody` signature should both drop `ItemWrite` for `CreateItem` and `UpdateItem`.
