package com.taldro.app.android

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.api.generated.models.Role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.InventoryPickSheet
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.ReceiptCopy
import com.taldro.app.vm.ReceiptLimits
import com.taldro.app.vm.ShareRefusal
import com.taldro.app.vm.SharedReceipt
import com.taldro.app.vm.sharedReceipt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The share target (#377, Task 21): each MIME type reaches the receipt screen as the right kind of source, a
 * share over the limits is refused on the phone, two writable inventories ask which, and the alias says
 * `ReceiptCopy.SHARE` word for word.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class ShareTargetTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun composeResources() = installComposeResourcesContext()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val identity: suspend (ByteArray, Int, Int) -> ByteArray = { b, _, _ -> b }

    private fun streamed(
        type: String,
        bytes: ByteArray,
    ): Intent {
        val file = File(context.cacheDir, "shared-${type.replace('/', '-')}").apply { writeBytes(bytes) }
        return Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file))
    }

    private fun kindOf(intent: Intent): ReceiptSource.Kind? {
        val input = ShareIntents.read(context, intent) ?: return null
        val shared = runBlocking { sharedReceipt(input.bytes, input.text, identity) }
        return (shared as? SharedReceipt.Ready)?.source?.kind
    }

    @Test
    fun each_mime_type_becomes_its_kind_of_source() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2)
        assertEquals(ReceiptSource.Kind.IMAGE, kindOf(streamed("image/png", png)))
        assertEquals(ReceiptSource.Kind.PDF, kindOf(streamed("application/pdf", "%PDF-1.4 x".encodeToByteArray())))
        val text = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Bestellung 4711")
        assertEquals(ReceiptSource.Kind.TEXT, kindOf(text))
        assertNull("not a share", ShareIntents.read(context, Intent(Intent.ACTION_VIEW)))
    }

    /** Over 20 000 characters: refused here, nothing sent. */
    @Test
    fun text_over_the_limit_is_refused_locally() {
        val long = "x".repeat(ReceiptLimits.TEXT_MAX_CHARS + 1)
        val input =
            ShareIntents.read(
                context,
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, long),
            )!!
        assertEquals(
            SharedReceipt.Refused(ShareRefusal.TOO_LONG),
            runBlocking {
                sharedReceipt(input.bytes, input.text, identity)
            },
        )
    }

    /** A stream past the read limit is never read whole: refused with nothing in memory beyond the cap. */
    @Test
    fun a_stream_over_the_limit_is_refused_locally() {
        val input = ShareIntents.read(context, streamed("application/pdf", ByteArray(ShareIntents.READ_LIMIT + 1)))!!
        assertTrue(input.overLimit)
        assertNull(input.bytes)
    }

    @Test
    fun the_alias_says_the_web_s_words() {
        assertEquals(ReceiptCopy.SHARE, context.getString(R.string.receipt_share))
    }

    /** Two writable inventories: **Which inventory?**, the last used selected, and confirm hands it back. */
    @Test
    fun two_inventories_ask_which_with_the_last_used_selected() {
        val picked = mutableListOf<String>()
        val at = Instant.parse("2026-10-01T00:00:00Z")
        val choices =
            listOf("Home", "Werkstatt").map {
                InventorySummary(createdAt = at, id = it, itemCount = 0, name = it, role = Role.EDITOR, updatedAt = at)
            }
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                InventoryPickSheet(choices, preselected = "Werkstatt", onPick = { picked += it }, onCancel = {})
            }
        }
        compose.onNodeWithText(ReceiptCopy.WHICH_INVENTORY).assertExists()
        compose.onNodeWithTag(Tags.sharePickRow(1)).assertIsSelected()
        compose.onNodeWithTag(Tags.SHARE_PICK_CONFIRM).performClick()
        assertEquals(listOf("Werkstatt"), picked)
    }
}
