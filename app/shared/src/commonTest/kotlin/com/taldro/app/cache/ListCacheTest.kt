package com.taldro.app.cache

import com.taldro.app.fake.FakeClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ListCacheTest {
    @Test
    fun a_miss_fetches_once_and_a_hit_within_ttl_does_not_fetch_again() =
        runTest {
            val clock = FakeClock()
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = clock)
            var fetches = 0

            val first =
                cache
                    .flow("children:root", 30.seconds) {
                        fetches++
                        listOf("a", "b")
                    }.toList()
            advanceUntilIdle()
            val second =
                cache
                    .flow("children:root", 30.seconds) {
                        fetches++
                        listOf("stale")
                    }.toList()

            assertEquals(1, fetches)
            assertEquals(listOf(Cached(listOf("a", "b"), clock.now(), stale = false)), first)
            assertEquals(listOf(Cached(listOf("a", "b"), clock.now(), stale = false)), second)
        }

    @Test
    fun a_stale_entry_is_emitted_first_and_then_refetched() =
        runTest {
            val clock = FakeClock()
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = clock)
            cache.flow("children:root", 30.seconds) { listOf("old") }.toList()
            advanceUntilIdle()
            val fetchedAt = clock.now()

            clock.advance(31.seconds)
            val emissions = cache.flow("children:root", 30.seconds) { listOf("new") }.toList()
            advanceUntilIdle()

            assertEquals(
                listOf(
                    Cached(listOf("old"), fetchedAt, stale = true),
                    Cached(listOf("new"), clock.now(), stale = false),
                ),
                emissions,
            )
            assertEquals(listOf("new"), cache.peek<List<String>>("children:root")?.value)
        }

    @Test
    fun a_zero_ttl_always_refetches() =
        runTest {
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
            var fetches = 0
            cache.flow(ListKeys.TRASH, Duration.ZERO) { fetches++ }.toList()
            advanceUntilIdle()
            val emissions = cache.flow(ListKeys.TRASH, Duration.ZERO) { fetches++ }.toList()
            assertEquals(2, fetches)
            assertEquals(2, emissions.size)
            assertTrue(emissions[0].stale)
            assertFalse(emissions[1].stale)
        }

    @Test
    fun invalidate_removes_every_key_with_the_prefix_and_nothing_else() =
        runTest {
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
            cache.put(ListKeys.children("a"), 1)
            cache.put(ListKeys.children("b"), 2)
            cache.put(ListKeys.INVENTORIES, 3)
            advanceUntilIdle()

            cache.invalidate(ListKeys.CHILDREN)
            advanceUntilIdle()

            assertEquals(setOf(ListKeys.INVENTORIES), cache.keys())
            assertNull(cache.peek<Int>(ListKeys.children("a")))
            assertEquals(3, cache.peek<Int>(ListKeys.INVENTORIES)?.value)
        }

    @Test
    fun eviction_is_by_write_recency_and_a_read_never_touches_it() =
        runTest {
            val cache = ListCache(StandardTestDispatcher(testScheduler), capacity = 2, clock = FakeClock())
            cache.put("a", 1)
            cache.put("b", 2)
            advanceUntilIdle()
            // reads of a: pure snapshot reads, they must not make `a` young
            repeat(5) { assertNotNull(cache.peek<Int>("a")) }
            cache.flow("a", 1.minutes) { 99 }.toList()
            cache.put("c", 3)
            advanceUntilIdle()
            assertEquals(setOf("b", "c"), cache.keys(), "the oldest write (a) goes, however often it was read")

            cache.put("b", 20)
            cache.put("d", 4)
            advanceUntilIdle()
            assertEquals(setOf("b", "d"), cache.keys(), "re-writing b made it the newest, so c went")
        }

    @Test
    fun put_replaces_an_entry_and_peek_reports_staleness_from_the_key_ttl() =
        runTest {
            val clock = FakeClock()
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = clock)
            cache.put(ListKeys.INVENTORIES, listOf("x"))
            advanceUntilIdle()
            assertEquals(false, cache.peek<List<String>>(ListKeys.INVENTORIES)?.stale)
            clock.advance(ListKeys.INVENTORIES_TTL)
            assertEquals(true, cache.peek<List<String>>(ListKeys.INVENTORIES)?.stale)
            cache.put(ListKeys.INVENTORIES, listOf("y"))
            advanceUntilIdle()
            assertEquals(
                Cached(listOf("y"), clock.now(), stale = false),
                cache.peek<List<String>>(ListKeys.INVENTORIES),
            )
        }

    @Test
    fun clear_empties_the_cache() =
        runTest {
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
            cache.put("a", 1)
            cache.put("b", 2)
            advanceUntilIdle()
            cache.clear()
            advanceUntilIdle()
            assertEquals(emptySet(), cache.keys())
        }

    @Test
    fun clear_except_keeps_that_one_entry_as_it_was() =
        runTest {
            val clock = FakeClock()
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = clock)
            cache.put(ListKeys.INVENTORIES, listOf("x"))
            cache.put(ListKeys.children("a"), 1)
            cache.put(ListKeys.TRASH, 2)
            advanceUntilIdle()
            val fetchedAt = clock.now()
            clock.advance(1.minutes)

            cache.clear(except = ListKeys.INVENTORIES)
            advanceUntilIdle()

            assertEquals(setOf(ListKeys.INVENTORIES), cache.keys())
            assertEquals(
                Cached(listOf("x"), fetchedAt, stale = false),
                cache.peek<List<String>>(ListKeys.INVENTORIES),
                "kept, not stored again: its fetch time stands (6.2 step 3)",
            )
        }

    @Test
    fun update_transforms_on_the_writer_so_a_queued_put_is_not_lost() =
        runTest {
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
            cache.put(ListKeys.INVENTORIES, listOf("a"))
            advanceUntilIdle()

            // Dispatched, not yet applied: this is what a refresh's put looks like from a caller's point of view.
            cache.put(ListKeys.INVENTORIES, listOf("a", "b"))
            assertEquals(
                listOf("a"),
                cache.peek<List<String>>(ListKeys.INVENTORIES)?.value,
                "peek is one dispatch behind, which is why read-modify-write off the writer loses entries",
            )
            cache.update<List<String>>(ListKeys.INVENTORIES) { cached -> cached?.plus("c") }
            advanceUntilIdle()

            assertEquals(
                listOf("a", "b", "c"),
                cache.peek<List<String>>(ListKeys.INVENTORIES)?.value,
                "the transform saw the writer's own entry, so the queued put survived (6.3)",
            )
        }

    @Test
    fun update_leaves_the_cache_alone_when_the_transform_answers_null() =
        runTest {
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())

            cache.update<List<String>>(ListKeys.INVENTORIES) { cached -> cached?.plus("x") }
            advanceUntilIdle()

            assertNull(cache.peek<List<String>>(ListKeys.INVENTORIES), "no entry is conjured out of a transform")
            assertEquals(emptySet(), cache.keys())
        }

    @Test
    fun mutations_dispatched_in_order_apply_in_order() =
        runTest {
            val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
            cache.put(ListKeys.INVENTORIES, 1)
            cache.clear()
            cache.put(ListKeys.INVENTORIES, 2)
            advanceUntilIdle()
            assertEquals(2, cache.peek<Int>(ListKeys.INVENTORIES)?.value, "a put dispatched after clear survives it")
        }

    @Test
    fun flow_collected_on_other_threads_while_the_writer_mutates_never_throws_or_loses_an_entry() =
        runTest(timeout = 60.seconds) {
            val writer = Dispatchers.Default.limitedParallelism(1)
            val cache = ListCache(writer, capacity = 10_000, clock = FakeClock())
            val readers =
                List(4) {
                    launch(Dispatchers.Default) {
                        repeat(2_000) { i ->
                            cache.flow("k${i % 50}", 1.minutes) { i }.toList()
                            cache.peek<Int>("k${i % 50}")
                            cache.keys()
                        }
                    }
                }
            val writerJob =
                launch(writer) {
                    repeat(2_000) { i ->
                        cache.put("w$i", i)
                        if (i % 10 == 0) cache.invalidate("w${i - 5}")
                    }
                }
            joinAll(*readers.toTypedArray(), writerJob)
            withContext(writer) { } // every dispatched mutation has run once this returns

            val expected = Bounded<String, Int>(10_000)
            repeat(2_000) { i ->
                expected.put("w$i", i)
                if (i % 10 == 0) {
                    expected
                        .snapshot()
                        .keys
                        .filter { it.startsWith("w${i - 5}") }
                        .forEach(expected::remove)
                }
            }
            val keys = cache.keys()
            assertEquals(expected.snapshot().keys, keys.filter { it.startsWith("w") }.toSet())
            assertEquals(50, keys.count { it.startsWith("k") })
        }
}
