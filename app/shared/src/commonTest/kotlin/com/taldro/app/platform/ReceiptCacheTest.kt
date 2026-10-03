package com.taldro.app.platform

import com.taldro.app.auth.SignOutReason
import com.taldro.app.fake.FakeClock
import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * The receipt review cache (#377, spec flow step 6): the review and, with Keep, the document -- a card's last
 * digits, a delivery address -- deleted on save, on discard, on sign-out and after a day.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceiptCacheTest {
    /**
     * MAA3: after `signOut()` the cache directory holds no receipt file. Decisive: sign-out's
     * `parts.receiptCache?.clear()` is the only deleter outside save, discard and expiry, and none of those runs
     * here -- so the mutation "drop `receiptCache.clear()` from the sign-out wipe" leaves both files behind.
     */
    @Test
    fun sign_out_clears_the_receipt() =
        runTest {
            val sh = TestGraph(scheduler = testScheduler)
            val owner = sh.server.addUser("owner@taldro.test")
            val home = sh.server.addInventory("Home", owner)
            sh.graph.baseUrl.set("https://api.example")
            sh.signedIn(owner, home.id)
            advanceUntilIdle()
            sh.graph.receiptCache.put(home.id, """{"review":1}""", "%PDF-1.4".encodeToByteArray())
            assertEquals(2, sh.receiptFiles.files.size)
            sh.session.signOut(SignOutReason.UserRequested)
            advanceUntilIdle()
            assertTrue(sh.receiptFiles.files.isEmpty(), "left after sign-out: ${sh.receiptFiles.files.keys}")
            sh.close()
        }

    /** Older than a day: gone on the next look, and so is anything in the directory that is not ours. */
    @Test
    fun older_than_a_day_is_dropped() =
        runTest {
            val clock = FakeClock()
            val files = ReceiptFiles.InMemory()
            val cache = ReceiptCache(files, clock)
            cache.put("inv-1", "review", "doc".encodeToByteArray())
            files.write("stray.bin", ByteArray(1))
            clock.advance(23.hours)
            assertNotNull(cache.restore("inv-1"))
            clock.advance(2.hours)
            assertNull(cache.restore("inv-1"))
            assertTrue(files.files.isEmpty(), "left: ${files.files.keys}")
        }

    /** Saved or discarded: that inventory's files go and no other's; a new review replaces the old one. */
    @Test
    fun save_clears_it() =
        runTest {
            val files = ReceiptFiles.InMemory()
            val cache = ReceiptCache(files, FakeClock())
            cache.put("a-1-b", "first", null)
            cache.put("a-1-b", "second", "doc".encodeToByteArray())
            cache.put("other", "theirs", null)
            assertEquals("second", cache.restore("a-1-b")?.review)
            assertEquals("doc", cache.restore("a-1-b")?.source?.decodeToString())
            cache.drop("a-1-b")
            assertNull(cache.restore("a-1-b"))
            assertEquals("theirs", cache.restore("other")?.review)
        }
}
