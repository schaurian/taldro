package com.taldro.app.vm

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Redesign 4.1 to 4.3: the sheet's headline. The place and the strip are read from the local `TagIndex`
 * snapshot with ZERO requests, and the three path states are kept apart — a chain, a skeleton, and the words
 * "Location not recorded" — where one nullable list used to render all three as the same blank line.
 *
 * The seeded shelf: `boxA` at the top level holds `boxB` and `itemC`; `boxB` holds `itemInB`; `itemA` and
 * `itemD` are at the top level; `trashed` is in the trash.
 */
class SheetPlaceTest {
    @BeforeTest
    fun main() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private class Ctx(
        val g: TestGraph,
        val s: Seeded,
    ) {
        val vm get() = g.graph.scanViewModel

        fun tagOf(item: ItemDto) =
            ScannedTag(
                item.tags
                    .firstOrNull()
                    .orEmpty(),
                ScanSource.NFC,
                g.clock.now(),
            )

        /** A settled `Here` sheet with NO server path yet: what the frame the sheet opens on actually holds. */
        fun here(item: ItemDto) =
            ScanState.Resolved(
                tagOf(item),
                Resolution.Here(tagOf(item).value, item, s.inventory, elsewhere = emptyList()),
            )

        fun trashed(item: ItemDto) =
            ScanState.Resolved(tagOf(item), Resolution.TrashedHere(tagOf(item).value, item, s.inventory))

        fun place(item: ItemDto) = vm.sheetFor(here(item))!!.place

        /** The same sheet after the single-item GET behind it came back an error (4.3). */
        fun placeAfterAFailedFetch(item: ItemDto) = vm.sheetFor(here(item).copy(pathUnavailable = true))!!.place

        fun strip(item: ItemDto) = vm.sheetFor(here(item))!!.strip
    }

    private suspend fun TestScope.ctx(forceNoIndex: Boolean = false): Ctx {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = forceNoIndex)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.server.clearRequests()
        return Ctx(g, s)
    }

    // --- 4.2: the chain comes from the index, on the frame the sheet opens, with no request ---

    @Test
    fun theChainIsReadFromTheIndexBeforeTheServerAnswersAndCostsNoRequest() =
        runTest {
            val c = ctx()
            val known = assertIs<SheetPath.Known>(c.place(c.s.itemInB))
            assertEquals(
                listOf(c.s.boxA.name, c.s.boxB.name),
                known.crumbs.map { it.name },
                "root first, the whole chain, not the one hop parentPath() used to walk",
            )
            assertEquals(
                listOf(c.s.boxA.id, c.s.boxB.id),
                known.crumbs.map { it.id },
                "each crumb carries its id, which is what makes it tappable",
            )
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
                "zero network calls (4.2)",
            )
        }

    /** The server's `path` wins outright once it lands, and it is what a crumb tap then names. */
    @Test
    fun theServersPathReplacesTheLocalOne() =
        runTest {
            val c = ctx()
            val fromServer =
                listOf(PathEntry(id = "other", name = "Somewhere else"))
            val place = c.vm.sheetFor(c.here(c.s.itemInB).copy(path = fromServer))!!.place
            assertEquals(SheetPath.Known(fromServer), place)
        }

    // --- 4.3: three states, never collapsed ---

    @Test
    fun anItemAtTheTopLevelIsKnownAndEmptyRatherThanUnknown() =
        runTest {
            val c = ctx()
            assertEquals(SheetPath.Known(emptyList()), c.place(c.s.itemA), "the sheet says 'Top level' in words")
        }

    @Test
    fun anItemTheIndexHasNotGotIsBuildingRatherThanBlank() =
        runTest {
            // `force_no_index` is 5.5's switch and the index stays Disabled for the whole session, so nothing
            // local can answer — but the single-item GET behind the sheet still will, and that is a skeleton.
            val c = ctx(forceNoIndex = true)
            assertEquals(SheetPath.Building, c.place(c.s.itemInB))
        }

    /**
     * The index holds the item but not its box — the cap, or a write-through that has not landed. An empty chain
     * from `TagIndex.path` is then NOT the top level: saying "Top level" would put the thing somewhere it is not.
     */
    @Test
    fun aChainTheIndexCannotCompleteIsBuildingRatherThanTopLevel() =
        runTest {
            val c = ctx()
            c.g.index.remove(c.s.boxB.id)
            assertEquals(SheetPath.Building, c.place(c.s.itemInB))
        }

    @Test
    fun aTrashedItemSaysItsLocationIsNotRecorded() =
        runTest {
            val c = ctx()
            val model = c.vm.sheetFor(c.trashed(c.s.trashed))!!
            assertEquals(SheetPath.NotRecorded, model.place)
            assertNull(model.strip, "a trashed box's contents went with it; there is nothing honest to show")
        }

    // --- 4.1, item 5: the place strip ---

    @Test
    fun aBoxShowsWhatIsInsideIt() =
        runTest {
            val c = ctx()
            val strip = c.strip(c.s.boxA)!!
            assertEquals("Inside this — 2", strip.heading)
            assertEquals(
                setOf(c.s.boxB.id, c.s.itemC.id),
                strip.tiles.map { it.itemId }.toSet(),
            )
            assertTrue(strip.tiles.none { it.scanned }, "nothing in a box is the box")
        }

    @Test
    fun anythingElseShowsWhatSharesItsBoxWithTheScannedOneFirst() =
        runTest {
            val c = ctx()
            val strip = c.strip(c.s.itemC)!!
            assertEquals("Also in ${c.s.boxA.name}", strip.heading)
            val first = strip.tiles.first()
            assertEquals(c.s.itemC.id, first.itemId, "the scanned one is first")
            assertTrue(first.scanned, "and it is the one that gets the ring and the 'this one' caption")
            assertTrue(strip.tiles.drop(1).none { it.scanned })
            assertTrue(strip.tiles.any { it.itemId == c.s.boxB.id }, "its sibling is in the strip")
        }

    @Test
    fun aTopLevelThingSharesTheTopLevel() =
        runTest {
            val c = ctx()
            val strip = c.strip(c.s.itemA)!!
            assertEquals("Also at the top level", strip.heading)
            assertEquals(c.s.itemA.id, strip.tiles.first().itemId)
            assertTrue(strip.tiles.any { it.itemId == c.s.boxA.id })
            assertTrue(
                strip.tiles.none { it.itemId == c.s.trashed.id },
                "the index holds no trashed items, so the strip cannot show one",
            )
        }

    /**
     * Created on another device a minute ago: this phone's index has its box's other contents but not the thing
     * itself. The lookup already said what it is, so the strip still shows the box, with the scanned thing first.
     */
    @Test
    fun aThingTheIndexHasNotGotStillShowsItsBoxWithItselfFirst() =
        runTest {
            val c = ctx()
            val fresh =
                c.g.server.addItem(c.s.inventory.id, "fresh drill", parentId = c.s.boxA.id, tags = listOf("t-fresh"))
            val strip = c.strip(fresh)!!
            assertEquals("Also in ${c.s.boxA.name}", strip.heading)
            assertEquals(fresh.id, strip.tiles.first().itemId)
            assertTrue(strip.tiles.first().scanned)
            val others =
                strip.tiles
                    .drop(1)
                    .map { it.itemId }
                    .toSet()
            assertEquals(setOf(c.s.boxB.id, c.s.itemC.id), others)
        }

    @Test
    fun thereIsNoStripWhenTheIndexCannotAnswer() =
        runTest {
            val c = ctx(forceNoIndex = true)
            assertNull(c.strip(c.s.itemC), "a heading over nothing is worse than no heading")
        }

    @Test
    fun theStripIsBoundedSoASheetNeverBuildsThousandsOfTiles() =
        runTest {
            val c = ctx()
            repeat(SheetStrip.MAX_TILES + 5) { n -> c.g.server.addItem(c.s.inventory.id, "flat $n") }
            c.g.index.rebuild()
            val strip = c.strip(c.s.itemA)!!
            assertEquals(SheetStrip.MAX_TILES, strip.tiles.size)
            assertTrue(strip.tiles.first().scanned, "and the scanned one is still the one that survived first")
        }

    /**
     * A skeleton is a promise that something is still coming. `ScanPipeline` dropped a failed `FetchPath` GET
     * in silence, so when that promise could not be kept the grey bars stayed for the life of the sheet — the
     * one state 4.3 exists to prevent, arrived at from the other side. Nothing is coming, so the sheet says so.
     */
    @Test
    fun aChainTheServerCannotAnswerStopsBeingASkeleton() =
        runTest {
            val c = ctx(forceNoIndex = true)
            assertEquals(SheetPath.Building, c.place(c.s.itemInB), "while the GET is still out, a skeleton")
            assertEquals(
                SheetPath.NotRecorded,
                c.placeAfterAFailedFetch(c.s.itemInB),
                "and once it has failed, words",
            )
        }

    /**
     * The review's surviving mutant: dropping `stripAround`'s own-id filter put the scanned thing in its own
     * strip TWICE — once as `self`, once as its own sibling — so the ring and the "this one" caption landed on
     * two tiles and one of them opened the sheet that was already open. A strip is a row of distinct things.
     */
    @Test
    fun theScannedThingIsInItsOwnStripExactlyOnce() =
        runTest {
            val c = ctx()
            val strip = c.strip(c.s.itemC)!!
            assertEquals(1, strip.tiles.count { it.itemId == c.s.itemC.id }, "the scanned thing appears once")
            assertEquals(strip.tiles.size, strip.tiles.distinctBy { it.itemId }.size, "and no tile is repeated")
            assertEquals(1, strip.tiles.count { it.scanned }, "exactly one tile wears the ring")
        }
}
