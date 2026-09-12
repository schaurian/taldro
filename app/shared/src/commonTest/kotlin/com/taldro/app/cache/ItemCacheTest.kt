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
    fun apply_stores_the_item_and_get_is_a_snapshot_read() =
        runTest {
            val server = server()
            val owner = server.addUser("owner@taldro.test")
            val inventory = server.addInventory("Home", owner)
            val item = server.addItem(inventory.id, "drill")
            val cache = ItemCache(StandardTestDispatcher(testScheduler))

            assertNull(cache.get(item.id))
            cache.apply(item)
            assertEquals(item, cache.get(item.id))
            assertEquals(
                listOf(item.id),
                cache.items.value.keys
                    .toList(),
            )
        }

    @Test
    fun an_older_copy_never_replaces_a_newer_one_and_an_equal_timestamp_applies() =
        runTest {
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
    fun eviction_is_by_write_recency_and_reads_never_make_an_entry_young() =
        runTest {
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
    fun invalidate_drops_one_entry_and_clear_drops_all_of_them() =
        runTest {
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
    fun concurrent_pure_reads_leave_the_map_equal_to_a_sequential_replay() =
        runTest(timeout = 60.seconds) {
            val server = server()
            val owner = server.addUser("owner@taldro.test")
            val inventory = server.addInventory("Home", owner)
            val template = server.addItem(inventory.id, "template")
            val writer = Dispatchers.Default.limitedParallelism(1)
            val cache = ItemCache(writer, capacity = 512)
            val ids = List(2_000) { "i-$it" }

            val readers =
                List(4) {
                    launch(Dispatchers.Default) {
                        repeat(10_000) { n ->
                            cache.get(ids[n % ids.size])
                            cache.items.value.size
                        }
                    }
                }
            val writes =
                launch(writer) {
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
