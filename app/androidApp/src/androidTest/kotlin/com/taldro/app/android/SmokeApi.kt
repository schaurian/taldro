package com.taldro.app.android

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred

/**
 * The smallest API the smoke test needs: sign in, one inventory, an empty index, and a global lookup that
 * knows nothing — which is what makes the broadcast resolve as `Resolved.Unknown` (spec 9.3).
 */
object SmokeApi {
    const val INVENTORY_ID = "11111111-1111-7111-8111-111111111111"
    const val USER_ID = "22222222-2222-7222-8222-222222222222"

    private val json = headersOf("Content-Type", ContentType.Application.Json.toString())

    /**
     * Holds the create POST open until the test completes it, so a case can look at the sheet while its own
     * write is still running. Null — the default — answers at once. Cleared in `@After`.
     */
    @Volatile
    var createGate: CompletableDeferred<Unit>? = null

    /**
     * What `GET /inventories` answers. The default is the one inventory, which lands sign-in straight on Scan;
     * `BackTargetsTest` sets `[]` so the app has nothing to select and holds Inventories on top with no back
     * target. Cleared in `@After`.
     */
    @Volatile
    var inventoriesOverride: String? = null

    private val user =
        """{"id":"$USER_ID","email":"smoke@taldro.test","display_name":"Smoke",
           |"created_at":"2026-09-11T00:00:00Z"}
        """.trimMargin().replace("\n", "")

    private val inventory =
        """{"id":"$INVENTORY_ID","name":"Smoke","role":"owner","item_count":0,
           |"created_at":"2026-09-11T00:00:00Z","updated_at":"2026-09-11T00:00:00Z"}
        """.trimMargin()
            .replace("\n", "")

    fun engine(): MockEngine =
        MockEngine { request ->
            val path = request.url.encodedPath.substringAfter("/api/v1")
            when {
                path == "/auth/login" ->
                    respond("""{"token":"tal_smoke","user":$user}""", HttpStatusCode.OK, json)
                path == "/me" -> respond(user, HttpStatusCode.OK, json)
                path == "/inventories" -> respond(inventoriesOverride ?: "[$inventory]", HttpStatusCode.OK, json)
                // Settings lists tokens, Members lists members and invites: empty lists keep those screens
                // free of error banners, so a test about their headers sees only the headers.
                path == "/me/tokens" || path.endsWith("/members") || path.endsWith("/invites") ||
                    path.endsWith("/trash") -> respond("[]", HttpStatusCode.OK, json)
                path.endsWith("/items") && request.method == HttpMethod.Post -> {
                    // This API creates nothing; the 500 is enough to finish the row, and the gate is what lets
                    // a test see the sheet mid-write.
                    createGate?.await()
                    respond("{}", HttpStatusCode.InternalServerError, json)
                }
                path.endsWith("/items") ->
                    respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, json)
                path.startsWith("/lookup/") -> respond("""{"matches":[]}""", HttpStatusCode.OK, json)
                else -> respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, json)
            }
        }
}
