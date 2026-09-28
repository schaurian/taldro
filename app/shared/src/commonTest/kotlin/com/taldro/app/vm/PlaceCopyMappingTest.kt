package com.taldro.app.vm

import com.taldro.app.api.generated.models.PathEntry
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every word of "where does this belong?" (#374), pinned character for character against the web's
 * `ui/web/src/routes/items/placeCopy.ts` -- THE table. If a string here has to change, it changes there
 * first, in the same wave.
 */
class PlaceCopyMappingTest {
    /** Mutation (MA3): change `PlaceCopy.LABEL` alone -> the first assertion fails. */
    @Test
    fun every_word_of_placement_is_the_web_s_word() {
        assertEquals("Goes in", PlaceCopy.LABEL)
        assertEquals("Top level", PlaceCopy.TOP)
        assertEquals("Change", PlaceCopy.CHANGE)
        assertEquals("The newest box in this inventory", PlaceCopy.NEWEST)
        assertEquals("Where does it go?", PlaceCopy.PICK_TITLE)
        assertEquals("Search for the destination", PlaceCopy.PICK_SEARCH)
        assertEquals("Put it here", PlaceCopy.PICK_CONFIRM)
        assertEquals("Cancel", PlaceCopy.PICK_CANCEL)
        assertEquals("7 of the 8 things most like this are in it", PlaceCopy.likes(7, 8))
        assertEquals("All 3 things most like this are in it", PlaceCopy.likes(3, 3))
        assertEquals("2 of the 3 things most like this are not in a box", PlaceCopy.topLikes(2, 3))
        assertEquals("All 4 things most like this are not in a box", PlaceCopy.topLikes(4, 4))
        assertEquals("3 of the 4 things most like this are in it", PlaceCopy.likes(3, 4))
        // #414: the nearest thing alone can decide -- `likes: 1, of: 2`, in the singular.
        // Mutation: drop the `likes == 1` branch of `PlaceCopy.likes` -> this line fails.
        assertEquals("The thing most like this is in it", PlaceCopy.likes(1, 2))
        assertEquals("The thing most like this is not in a box", PlaceCopy.topLikes(1, 2))
        assertEquals("Garage › Shelf 2", PlaceCopy.path(listOf(PathEntry("g", "Garage"), PathEntry("s", "Shelf 2"))))
        assertEquals("", PlaceCopy.path(emptyList()))
        assertEquals("Put it here — Shelf", PlaceCopy.pickConfirm("Shelf"))
        assertEquals("Put it here", PlaceCopy.pickConfirm(null))
    }
}
