package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ErrorLine
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.ExperimentalTime

/**
 * Evidence for #168, not assertions: the two shared error surfaces carrying a `request_id`, light and dark,
 * on the e2e AVD. [ErrorRequestIdTest] is what holds the rule.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class ErrorBannerShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shoot(
        name: String,
        content: @Composable () -> Unit,
    ) {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) { content() }
                }
            }
        }
        save("$name-light")
        compose.runOnIdle { dark.value = true }
        save("$name-dark")
    }

    /** The banner of Home, a Place, Item, the draft form, the Stow panel, the resolve sheet, Threads and Plan. */
    @Test
    fun the_banner_carries_the_request_id_in_both_themes() =
        shoot("android-error-banner-request-id") {
            ErrorBanner(
                error = TaldroError.Server(500, "Something went wrong", "req_01JB8QF2WQ4Z"),
                tag = Tags.HOME_ERROR,
                codeTag = Tags.HOME_ERROR_CODE,
                retryTag = Tags.HOME_ERROR_RETRY,
                onRetry = {},
            )
            CompositionLocalProvider(LocalOpenPlan provides {}) {
                ErrorBanner(
                    error =
                        TaldroError.PlanRefused(
                            PlanRefusal(PlanReason.ITEMS_EXCEEDED, limit = 2000L, used = 2000L),
                            403,
                            "limit",
                            "req_01JB8QF31M7H",
                        ),
                    tag = Tags.ITEM_ERROR,
                    codeTag = Tags.ITEM_ERROR_CODE,
                )
            }
        }

    /** The error line of Trash, Members, Settings and the Hub. */
    @Test
    fun the_error_line_carries_the_request_id_in_both_themes() =
        shoot("android-error-line-request-id") {
            ErrorLine(
                error = TaldroError.NotTrashed(409, "That item is not in the trash", "req_01JB8QF44K2P"),
                tag = Tags.TRASH_ERROR,
                codeTag = Tags.TRASH_ERROR_CODE,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            ErrorLine(
                error =
                    TaldroError.LastOwner(
                        listOf("inv_1"),
                        409,
                        "Make someone else an owner first",
                        "req_01JB8QF5P0XD",
                    ),
                tag = Tags.MEMBERS_ERROR,
                codeTag = Tags.MEMBERS_ERROR_CODE,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
