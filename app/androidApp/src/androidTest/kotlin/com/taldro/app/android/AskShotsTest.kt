package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.TurnRole
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.components.LocateLine
import com.taldro.app.ui.screens.AskActions
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.HomeList
import com.taldro.app.ui.screens.ThreadsScreen
import com.taldro.app.ui.screens.VoiceState
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AskUiState
import com.taldro.app.vm.HomeRow
import com.taldro.app.vm.HomeUiState
import com.taldro.app.vm.ThreadRow
import com.taldro.app.vm.ThreadsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Light and dark captures of slice 2's three surfaces, saved the way `AiScreenshotTest` saves its own. They
 * are evidence for `docs/brand/validation.md`, not assertions: nothing in the repository compares them.
 *
 * Every case composes a STATELESS half from fixed state -- no view model, no server, no provider, no account
 * -- which is also the one place that proves each of these screens has such a half at all.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class AskShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions =
        AskActions(
            onBack = {},
            onTyped = {},
            onSend = {},
            onNewConversation = {},
            onThreads = {},
            onOpenItem = {},
        )

    /**
     * The ask screen with a conversation in it: a question, an answer, the items it is about, the counter and
     * the two header controls, with the microphone in the field.
     */
    @Test
    fun the_ask_screen_renders_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                AskScreen(
                    state =
                        AskUiState(
                            canAsk = true,
                            myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 11),
                            threadId = "t-1",
                            turns =
                                listOf(
                                    AskTurn("l-1", TurnRole.YOU, "where is the cordless drill?", emptyList()),
                                    AskTurn(
                                        "l-2",
                                        TurnRole.TALDRO,
                                        "It is in the cellar, in the red box on the middle shelf.",
                                        listOf(
                                            AskItem("i-1", "Cordless drill", listOf(PathEntry("p-1", "Cellar"))),
                                            AskItem("i-2", "Red box", listOf(PathEntry("p-1", "Cellar"))),
                                        ),
                                    ),
                                ),
                        ),
                    actions = actions,
                    voice = VoiceState(micAvailable = true),
                )
            }
        }
        save("android-ask-light")
        compose.runOnIdle { dark.value = true }
        save("android-ask-dark")
    }

    @Test
    fun the_conversations_list_renders_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                ThreadsScreen(
                    state =
                        ThreadsUiState(
                            loading = false,
                            rows =
                                listOf(
                                    ThreadRow("t-1", "Where is the cordless drill?", "Last used just now"),
                                    ThreadRow("t-2", "How many extension leads?", "Last used 2 days ago"),
                                    ThreadRow("t-3", "What is in the loft?", "Last used 3 weeks ago"),
                                ),
                        ),
                    onBack = {},
                    onOpen = {},
                    onDelete = {},
                    onDeleteAll = {},
                )
            }
        }
        save("android-threads-light")
        compose.runOnIdle { dark.value = true }
        save("android-threads-dark")
    }

    /**
     * Home mid-search: word matches, then "Also matching by meaning" with the mark on every row. It is the one
     * capture where the MARK has to be legible, because it is the whole of how that section says what it is.
     */
    @Test
    fun the_meaning_section_renders_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                HomeList(
                    state =
                        HomeUiState(
                            query = "something to make holes in a wall",
                            hasInventory = true,
                            smartSearch = true,
                            rows =
                                listOf(
                                    row("i-1", "Wall plugs"),
                                    row("i-2", "Masonry bits"),
                                ),
                            meaningRows =
                                listOf(
                                    row("i-9", "Cordless drill"),
                                    row("i-10", "Hammer drill"),
                                ),
                        ),
                    onOpen = {},
                    onEnter = {},
                    onLoadMore = {},
                    onLookup = {},
                )
            }
        }
        save("android-meaning-light")
        compose.runOnIdle { dark.value = true }
        save("android-meaning-dark")
    }

    private fun row(
        id: String,
        name: String,
    ) = HomeRow(
        item =
            ItemDto(
                childCount = 0,
                createdAt = AT,
                description = "",
                id = id,
                inventoryId = "inv-1",
                name = name,
                properties = emptyMap(),
                quantity = 1,
                tags = emptyList(),
                updatedAt = AT,
            ),
        locate = LocateLine.Chain("Cellar › Red box"),
    )

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-09-18T10:00:00Z")
    }
}
