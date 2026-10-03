package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.Role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.InventoryPickSheet
import com.taldro.app.ui.screens.PurchaseActions
import com.taldro.app.ui.screens.PurchaseSection
import com.taldro.app.ui.screens.ReceiptActions
import com.taldro.app.ui.screens.ReceiptBody
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * RC01-RC05 of receipt intake (#377) on Android, light and dark, composed from FIXED state (`ReceiptSamples`): no
 * view model, no server. The rows are the web's (`docs/superpowers/specs/web-parity-shots/RC0*-web-*.png`): the
 * review, **Not added** open, the totals warning, an item's **Purchase** with its receipt, and -- where the web
 * shows its paste box -- the share target's **Which inventory?**.
 *
 * Written into the debug app's `files/brand-screenshots` and read back with
 * `adb exec-out run-as com.taldro.app.debug cat files/brand-screenshots/<name>.png` in the same build-host call,
 * AFTER the Maestro flows (`launchApp { clearState }` would take the directory with it).
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class ReceiptShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val dark = mutableStateOf(false)

    @Test
    fun rc01TheReview() = shot("RC01", null) { ReceiptBody(ReceiptSamples.review(), ReceiptActions()) }

    @Test
    fun rc02NotAddedOpen() =
        shot("RC02", Tags.RECEIPT_NOT_ADDED) {
            ReceiptBody(ReceiptSamples.review().copy(showNotAdded = true), ReceiptActions())
        }

    @Test
    fun rc03TheTotalsWarning() =
        shot("RC03", null) { ReceiptBody(ReceiptSamples.review(totalsAgree = false), ReceiptActions()) }

    @Test
    fun rc04ThePurchaseSection() =
        shot("RC04", null) {
            Surface {
                Column(Modifier.padding(16.dp)) {
                    PurchaseSection(ReceiptSamples.PURCHASE, true, true, false, null, 24, true, PurchaseActions())
                }
            }
        }

    @Test
    fun rc05WhichInventory() =
        shot("RC05", null) {
            val choices =
                listOf("Home", "Werkstatt").map {
                    InventorySummary(
                        createdAt = STAMP,
                        id = it,
                        itemCount = 3,
                        name = it,
                        role = Role.EDITOR,
                        updatedAt = STAMP,
                    )
                }
            Surface { InventoryPickSheet(choices, preselected = "Werkstatt", onPick = {}, onCancel = {}) }
        }

    private fun shot(
        name: String,
        scrollTo: String?,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { TaldroTheme(darkTheme = dark.value) { content() } }
        compose.waitForIdle()
        // The review is a LazyColumn: a row below the fold is not composed until the list scrolls to it.
        scrollTo?.let { compose.onNodeWithTag(Tags.RECEIPT_LIST).performScrollToNode(hasTestTag(it)) }
        save("$name-android-light")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        save("$name-android-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        val STAMP: Instant = Instant.parse("2026-01-01T00:00:00Z")
    }
}
