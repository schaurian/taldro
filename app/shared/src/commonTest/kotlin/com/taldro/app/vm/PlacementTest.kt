package com.taldro.app.vm

import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Placement
import com.taldro.app.api.generated.models.PlacementBox
import com.taldro.app.api.generated.models.PlacementRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The place as pure state: the same rules as the web's `place.ts`, on `DraftUiState`. */
class PlacementTest {
    private val box = PlacementBox(id = "box", name = "Video cables", path = listOf(PathEntry("g", "Garage")))
    private val likes = Placement(rule = PlacementRule.LIKES, likes = 7, of = 8, place = box)

    @Test
    fun a_suggestion_fills_an_open_place() {
        val st = DraftUiState(parentId = null).withSuggestion(likes)
        assertEquals("box", st.parentId)
        assertEquals("Video cables", st.placeName)
        assertEquals(listOf(PathEntry("g", "Garage")), st.placePath)
        assertEquals("7 of the 8 things most like this are in it", st.placeReason)
    }

    @Test
    fun a_top_suggestion_names_no_box_and_newest_says_so() {
        val top = DraftUiState(parentId = null).withSuggestion(Placement(rule = PlacementRule.TOP, likes = 2, of = 3))
        assertNull(top.parentId)
        assertNull(top.placeName)
        assertEquals("2 of the 3 things most like this are not in a box", top.placeReason)
        val newest =
            DraftUiState(
                parentId = null,
            ).withSuggestion(Placement(rule = PlacementRule.NEWEST, likes = 0, of = 0, place = box))
        assertEquals("The newest box in this inventory", newest.placeReason)
    }

    @Test
    fun a_pinned_place_ignores_a_suggestion() {
        val given = DraftUiState(parentId = "shelf", placePinned = true, placeFixed = true)
        assertEquals("shelf", given.withSuggestion(likes).parentId)
    }

    @Test
    fun a_choice_pins_the_place_and_drops_the_reason() {
        val chosen = DraftUiState(parentId = null).withSuggestion(likes).withChosenPlace(PlacePick(null, PlaceCopy.TOP))
        assertNull(chosen.parentId)
        assertNull(chosen.placeName)
        assertNull(chosen.placeReason)
        assertTrue(chosen.placePinned)
        assertNull(chosen.placePicker)
    }

    @Test
    fun fewer_than_three_characters_ask_nothing() {
        assertNull(placementBody("TV", "", emptyList()))
        val body = placementBody(" HDMI ", "2 m ", listOf(DraftProperty("brand", "Belkin"), DraftProperty(" ", "x")))
        assertEquals("HDMI", body?.name)
        assertEquals("2 m", body?.description)
        assertEquals(mapOf("brand" to "Belkin"), body?.properties)
    }
}
