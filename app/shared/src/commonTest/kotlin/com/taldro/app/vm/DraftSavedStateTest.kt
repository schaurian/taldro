package com.taldro.app.vm

import androidx.lifecycle.SavedStateHandle
import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * App sweep 2, #4: Android killed the app in the background and New item came back with its name (a route
 * seed) and nothing else -- the description and every property the person had typed were gone. The words now
 * live in the entry's `SavedStateHandle`; the photograph does not.
 *
 * The "process death" here is what Android does: the same handle contents handed to a NEW view model.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DraftSavedStateTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /**
     * Mutation (MUST-RUN, data): drop the collector that writes `SAVED_FIELDS` in `DraftViewModel.init` -> the
     * second view model opens with "Cordless" from the route and an empty description, and the description
     * assertion fails. Mutation: drop `restoreFields()` -> the same assertion fails.
     */
    @Test
    fun the_typed_words_survive_a_process_death_and_the_photo_does_not() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val owner = sh.server.addUser("owner@taldro.test")
            val home = sh.server.addInventory("Home", owner)
            sh.graph.baseUrl.set("https://api.example")
            sh.signedIn(owner, home.id)
            advanceUntilIdle()
            val saved = SavedStateHandle()
            val first =
                sh.graph.draftViewModel(
                    null,
                    manual = true,
                    name = "Cordless",
                    saved = saved,
                    compress = { bytes, _, _ -> bytes },
                )
            advanceUntilIdle()
            first.setName("Cordless drill")
            first.setDescription("Blue, 18 V, two batteries")
            first.addProperty()
            first.setPropertyKey(0, "brand")
            first.setPropertyValue(0, "Bosch")
            first.captured(ByteArray(16) { it.toByte() })
            advanceUntilIdle()

            val text = saved.get<String>(DraftViewModel.SAVED_FIELDS)
            assertTrue(text != null && "Bosch" in text, "the words are in the saved state: $text")

            // The kill: a new view model on the same saved state, seeded by the same route.
            val second =
                sh.graph.draftViewModel(
                    null,
                    manual = true,
                    name = "Cordless",
                    saved = SavedStateHandle(mapOf(DraftViewModel.SAVED_FIELDS to text)),
                    compress = { bytes, _, _ -> bytes },
                )
            advanceUntilIdle()
            val st = second.state.value
            assertEquals("Blue, 18 V, two batteries", st.description)
            assertEquals("Cordless drill", st.name, "the edited name beats the route's seed")
            assertEquals(listOf(DraftProperty("brand", "Bosch")), st.properties)
            assertNull(st.photo, "a photograph never goes into saved state")
            assertTrue(text!!.length < MAX_SAVED_CHARS, "small: words, not bytes (${text.length})")
            sh.close()
        }

    /**
     * A camera-first form killed after the person typed comes back on the FORM, not behind the viewfinder.
     * Mutation: drop the `stage = DraftStage.Editing` arm in `restoreFields` -> the stage is `Capturing` and
     * the first assertion fails.
     */
    @Test
    fun a_camera_first_form_with_saved_words_reopens_on_the_form() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val owner = sh.server.addUser("owner@taldro.test")
            val home = sh.server.addInventory("Home", owner)
            sh.graph.baseUrl.set("https://api.example")
            sh.signedIn(owner, home.id)
            advanceUntilIdle()
            val text = "{\"name\":\"Drill\",\"description\":\"Blue\"}"
            val vm =
                sh.graph.draftViewModel(
                    null,
                    saved = SavedStateHandle(mapOf(DraftViewModel.SAVED_FIELDS to text)),
                    compress = { bytes, _, _ -> bytes },
                )
            advanceUntilIdle()
            assertEquals(DraftStage.Editing, vm.state.value.stage)
            assertEquals("Blue", vm.state.value.description)
            val fresh = sh.graph.draftViewModel(null, compress = { bytes, _, _ -> bytes })
            advanceUntilIdle()
            assertEquals(DraftStage.Capturing, fresh.state.value.stage, "nothing saved: the camera, as before")
            sh.close()
        }

    private companion object {
        const val MAX_SAVED_CHARS = 1024
    }
}
