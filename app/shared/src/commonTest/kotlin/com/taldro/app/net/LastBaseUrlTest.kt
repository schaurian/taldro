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
    fun the_origin_outlives_a_sign_out_and_the_next_process() =
        runTest {
            val remembered = LastBaseUrl.InMemory()
            val first = TestGraph(scheduler = testScheduler, lastBaseUrl = remembered)
            val owner = first.server.addUser("owner@taldro.test")
            val home = first.server.addInventory("Home", owner)
            assertTrue(
                first.graph.baseUrl
                    .set(SELF_HOSTED)
                    .isSuccess,
            )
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
            val restarted =
                TestGraph(scheduler = testScheduler, tokenStore = FakeTokenStore(), lastBaseUrl = remembered)
            assertEquals(RestoreResult.NoSession, restarted.graph.boot())

            assertEquals(SELF_HOSTED, restarted.graph.baseUrl.value.value, "SignIn prefills the last used origin (4.1)")
            assertEquals(emptyList(), restarted.server.calls(), "a boot with no session asks nothing")
            restarted.close()
        }
}
