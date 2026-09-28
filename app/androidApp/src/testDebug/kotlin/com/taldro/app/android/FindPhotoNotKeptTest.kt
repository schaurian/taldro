package com.taldro.app.android

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.taldro.app.ai.FindHandoff
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.FindActions
import com.taldro.app.ui.screens.FindPanel
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * **MUST-RUN (privacy).** The photograph a find was made from reaches no saved state and no file.
 *
 * The web's twin is `csp-smoke`'s MF13, which looks in every place a BROWSER keeps anything. This is the
 * Android half, and it looks in the two this platform has: the saved instance state, which Android may write
 * to disk when the process is killed in the background, and the app's own storage.
 *
 * `PlanKeyNotKeptTest` is the precedent (#327), and the rule is the same one: a promise that something is not
 * kept is worth exactly as much as the test that goes and looks.
 */
@RunWith(RobolectricTestRunner::class)
class FindPhotoNotKeptTest {
    @get:Rule
    val compose = createComposeRule()

    private val marker = FindSamples.PHOTO.decodeToString()

    /**
     * The real surface, over a recording `SaveableStateRegistry`: an answer on screen, the photograph in the
     * state, a scroll so the registry has something of its own to save -- and the photograph in none of it.
     *
     * Mutation: hold the photograph in `rememberSaveable` in `FindPanel` (or carry it as an argument of
     * `DraftRoute`, which is the same write by another route) -> the marker is in `performSave()`'s map and
     * the last assertion fails. Nothing else writes this registry: the view model is not saveable state, and
     * `rememberScrollState` saves an Int, which is what makes the first assertion meaningful.
     */
    @Test
    fun the_photograph_is_in_no_saved_state() {
        val registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                TaldroTheme {
                    FindPanel(
                        state = FindSamples.sure(),
                        actions = FindActions(),
                        imageSource = FindSamples.NO_CAMERA,
                        codeScanner = null,
                        onDirtyChanged = {},
                    )
                }
            }
        }
        compose.onNodeWithTag(Tags.FIND_CREATE).performScrollTo()
        compose.waitForIdle()

        val saved = compose.runOnIdle { registry.performSave() }

        assertFalse("the surface saves nothing at all, so this test would prove nothing", saved.isEmpty())
        assertFalse(
            "the photograph reached the saved instance state: ${saved.keys}",
            saved.toString().contains(marker),
        )
    }

    /**
     * And no file. The hand-off is one in-memory slot, so a photograph that was handed over and never
     * collected leaves nothing behind on disk either -- and nothing survives the process that held it.
     *
     * Mutation: have `FindHandoff.hand` also write the bytes to `context.filesDir` -> this fails, naming the
     * file. Nothing else looks: no test in the suite reads the app's storage after a find.
     */
    @Test
    fun the_photograph_is_in_no_file() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val handoff = FindHandoff()
        handoff.hand("inv_1", FindSamples.draft("Bohrmaschine"), FindSamples.PHOTO)

        val roots =
            listOfNotNull(
                context.filesDir,
                context.cacheDir,
                context.noBackupFilesDir,
                context.getExternalFilesDir(null),
            )
        val leaked =
            roots
                .flatMap { root -> root.walkTopDown().filter { it.isFile }.toList() }
                .firstOrNull { it.holds(marker) }

        assertNull("the photograph was written to $leaked", leaked)
        // …and the slot itself is read once and then gone, so nothing is left holding it either.
        handoff.take("inv_1")
        assertNull(handoff.take("inv_1"))
    }

    /** Reads the file only when it is small enough to be a photograph's worth of bytes and no bigger. */
    private fun File.holds(needle: String): Boolean =
        runCatching { length() < MAX_SCANNED_BYTES && readBytes().decodeToString().contains(needle) }
            .getOrDefault(false)

    private companion object {
        const val MAX_SCANNED_BYTES = 8L * 1024 * 1024
    }
}
