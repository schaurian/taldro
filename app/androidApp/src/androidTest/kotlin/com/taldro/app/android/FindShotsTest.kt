package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.screens.FindActions
import com.taldro.app.ui.screens.FindPanel
import com.taldro.app.ui.screens.LookupPanel
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.FindUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The six surfaces of find by photo, light and dark, from FIXED state: no view model, no server, no provider,
 * and no AI action spent to produce any of them. Evidence, not assertions -- the words are
 * `AiCopyMappingTest`'s and the states are `FindStateTest`'s and `FindPanelTest`'s.
 *
 * The rows are the web's (`docs/superpowers/specs/web-parity-shots/FP0*-web-*.png`), so the pair can be put
 * side by side. Written into the debug app's `files/brand-screenshots`, read back with
 * `adb exec-out run-as com.taldro.app.debug cat files/brand-screenshots/<name>.png`.
 *
 * **It runs in a `connectedDebugAndroidTest` of its own, AFTER the Maestro flows**: every flow launches with
 * `clearState: true`, which is `pm clear` on the app and takes this directory with it. The PNGs are pulled
 * before any further connected run, because `connectedDebugAndroidTest` uninstalls the app it tested.
 */
@RunWith(AndroidJUnit4::class)
class FindShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val dark = mutableStateOf(false)
    private val state = mutableStateOf<FindUiState?>(null)

    /** FP01: the look-up panel with the **AI photo** option and its one-line hint. */
    @Test
    fun fp01Option() {
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                Frame {
                    LookupPanel(
                        onSubmit = {},
                        onCamera = {},
                        onClose = {},
                        onDirtyChanged = {},
                        aiFind = true,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.FIND_OPTION).assertExists()
        both("FP01")
    }

    /** FP02: the find working -- the photograph on screen and the action saying what it is doing. */
    @Test
    fun fp02Working() = surface("FP02", FindSamples.working())

    /** FP03: **Looks like: Bohrmaschine**, one row, and **Not it?** closed over the other two. */
    @Test
    fun fp03Sure() = surface("FP03", FindSamples.sure())

    /** FP04: **Could be one of these**, two rows in the API's order, nothing claimed about either. */
    @Test
    fun fp04Maybe() = surface("FP04", FindSamples.maybe())

    /** FP05: **Nothing you have matches**, the named body, and the way forward. */
    @Test
    fun fp05None() = surface("FP05", FindSamples.none())

    /** FP06: a refusal -- the plan's own sentence where the action is, with **See your plan**. */
    @Test
    fun fp06Refused() = surface("FP06", FindSamples.refused())

    private fun surface(
        row: String,
        fixed: FindUiState,
    ) {
        setSurface(fixed)
        both(row)
    }

    private fun setSurface(fixed: FindUiState) {
        state.value = fixed
        compose.setContent {
            // The signed-in graph provides this, and FP06 is a capture OF it: a plan refusal carries
            // **See your plan** where the reader's own plan is the lever.
            CompositionLocalProvider(LocalOpenPlan provides {}) {
                TaldroTheme(darkTheme = dark.value) {
                    Frame {
                        state.value?.let {
                            FindPanel(
                                state = it,
                                actions = FindActions(),
                                imageSource = FindSamples.NO_CAMERA,
                                codeScanner = null,
                                onDirtyChanged = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The screen the surface floats over, so the scrim in the capture dims something real. */
    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) { content() }
    }

    private fun both(row: String) {
        compose.runOnIdle { dark.value = false }
        compose.waitForIdle()
        save("$row-android-light")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        save("$row-android-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
