package com.taldro.app.android

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.Registration
import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.Role
import com.taldro.app.ui.components.LocateLine
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.HomeList
import com.taldro.app.ui.screens.HubScreen
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.screens.SignInActions
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.screens.TrashScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.HomeRow
import com.taldro.app.vm.HomeUiState
import com.taldro.app.vm.HubUiState
import com.taldro.app.vm.PlanUiState
import com.taldro.app.vm.SignInUiState
import com.taldro.app.vm.TrashUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Review images, not assertions about a design: each main screen over fixed state, once light and once dark,
 * written to `androidApp/build/screens/<name>-{light,dark}.png`. Run alone with
 * `./gradlew :androidApp:testDebugUnitTest --tests '*ScreenShotsTest*'`. The only check is that both files exist
 * and are not empty, so a screen that stops composing fails here rather than leaving a stale picture behind.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h860dp-xhdpi")
class ScreenShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)

    private fun shoot(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize().testTag(SHOT), color = MaterialTheme.colorScheme.background) {
                    content()
                }
            }
        }
        save("$name-light")
        compose.runOnIdle { dark = true }
        compose.waitForIdle()
        save("$name-dark")
    }

    private fun save(file: String) {
        val bitmap = compose.onNodeWithTag(SHOT).captureByPixelCopy().asAndroidBitmap()
        val out = File(DIR, "$file.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("$out was not written", out.length() > 0)
    }

    private val removed = Clock.System.now() - 9.days

    private fun item(
        id: String,
        name: String,
        deleted: Boolean = false,
    ) = ItemDto(
        childCount = 0L,
        createdAt = Instant.fromEpochSeconds(0),
        description = "",
        id = id,
        inventoryId = "inv-1",
        name = name,
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = Instant.fromEpochSeconds(0),
        deletedAt = if (deleted) removed else null,
    )

    @Test
    fun signIn() =
        shoot("signin") {
            SignInScreen(
                state = SignInUiState(capability = AuthCapability(email = true, registration = Registration.INVITE)),
                notice = null,
                actions =
                    SignInActions(
                        setBaseUrl = {},
                        setPlainHttpAccepted = {},
                        setEmail = {},
                        setPassword = {},
                        setDisplayName = {},
                        setInviteCode = {},
                        submit = {},
                        register = {},
                        toggleRegister = {},
                        openForgot = {},
                        closeForgot = {},
                        sendReset = {},
                    ),
            )
        }

    @Test
    fun home() =
        shoot("home") {
            HomeList(
                state =
                    HomeUiState(
                        inventoryName = "Home",
                        hasInventory = true,
                        rows =
                            (1..8).map {
                                HomeRow(
                                    item = item("itm-$it", "Thing $it"),
                                    locate = LocateLine.TopLevel,
                                )
                            },
                    ),
                onOpen = {},
                onEnter = {},
                onLoadMore = {},
                onLookup = {},
            )
        }

    @Test
    fun hub() =
        shoot("hub") {
            HubScreen(
                state =
                    HubUiState(
                        inventoryName = "Home",
                        role = Role.OWNER,
                        itemCount = 247,
                        updatedAt = Clock.System.now() - 2.days,
                        trashCount = 12,
                        memberCount = 3,
                        inviteCount = 1,
                        inventoryCount = 3,
                    ),
                onBack = {},
                onEverything = {},
                onTrash = {},
                onPeople = {},
                onInvites = {},
                onSettings = {},
                onSwitch = {},
                onAccount = {},
            )
        }

    @Test
    fun trash() =
        shoot("trash") {
            TrashScreen(
                state =
                    TrashUiState(
                        entries =
                            listOf(
                                TrashEntry(contains = 4L, item = item("itm-1", "Box A", deleted = true)),
                                TrashEntry(contains = 0L, item = item("itm-2", "Cordless drill", deleted = true)),
                            ),
                        canEdit = true,
                        loaded = true,
                    ),
                onBack = {},
                onRestore = {},
                onPurge = {},
                onEmpty = {},
            )
        }

    @Test
    fun plan() =
        shoot("plan") {
            PlanScreen(
                state = PlanUiState(plan = PlanSamples.teams()),
                actions = PlanActions(onBack = {}, onRetry = {}),
                now = PlanSamples.NOW,
            )
        }

    @Test
    fun draft() =
        shoot("draft") {
            DraftForm(
                DraftUiState(
                    parentId = null,
                    stage = DraftStage.Editing,
                    photo = ByteArray(8),
                    name = "Cordless drill",
                    nameDrafted = true,
                    description = "Blue 18 V drill",
                    descriptionDrafted = true,
                    properties =
                        listOf(DraftProperty("brand", "Bosch", drafted = true), DraftProperty("note", "mine")),
                    suggestedTags = listOf("tool"),
                    canDraft = true,
                    myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 3),
                ),
                DraftFormActions(),
            )
        }

    private companion object {
        const val SHOT = "screen.shot"
        val DIR = File("build/screens")
    }
}
