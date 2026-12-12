package com.taldro.app.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.Role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.InviteCard
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * An open invite, as the web's invites page draws it (design review r2, P1-5): the link, **Copy link** and its QR,
 * for the person standing next to you. The app had the code, **Copy** (of the code) and **Share**, and no QR.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class InviteCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val copied = mutableListOf<String>()
    private val shared = mutableListOf<String>()

    private fun invite(url: String?) =
        InviteDto(
            code = "5NC4Y8VTAZ",
            createdAt = Instant.parse("2026-12-12T10:00:00Z"),
            id = "inv-1",
            role = Role.EDITOR,
            uses = 1,
            maxUses = 5,
            url = url,
        )

    private fun show(invite: InviteDto) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                InviteCard(
                    invite = invite,
                    inventoryName = "Home",
                    busy = false,
                    onCopy = { copied += it },
                    onShare = { shared += it },
                    onRevoke = { },
                )
            }
        }
    }

    /**
     * MUTATION (must-run): copy `invite.code` instead of `invitePayload(invite)` -> the clipboard gets the code
     * and the first assertion fails. MUTATION: drop the `QrImage` -> the QR node is missing and this fails.
     */
    @Test
    fun aLinkIsShownCopiedSharedAndDrawnAsAQr() {
        val link = "https://staging.taldro.com/invite/5NC4Y8VTAZ"
        show(invite(link))
        compose.onNodeWithTag(Tags.membersInviteLink("inv-1")).assertTextEquals(link)
        compose.onNodeWithTag(Tags.membersInviteCopy("inv-1")).performClick()
        assertEquals(listOf(link), copied)
        compose.onNodeWithText("Copy link").assertExists()
        compose.onNodeWithTag(Tags.membersInviteShare("inv-1")).performClick()
        assertEquals(listOf(link), shared)
        val qr = compose.onNodeWithTag(Tags.membersInviteQr("inv-1")).fetchSemanticsNode()
        assertEquals(
            listOf("QR code for the invite to Home"),
            qr.config[SemanticsProperties.ContentDescription],
        )
        compose.onNodeWithText("Can edit · 1 of 5 uses · never expires").assertExists()
    }

    /** A server without a public UI URL: the code is what there is to hand out, and a code in a QR opens nothing. */
    @Test
    fun withoutALinkTheCodeIsCopiedAndThereIsNoQr() {
        show(invite(null))
        compose.onNodeWithText("Copy code").performClick()
        assertEquals(listOf("5NC4Y8VTAZ"), copied)
        compose.onNodeWithTag(Tags.membersInviteQr("inv-1")).assertDoesNotExist()
        compose.onNodeWithTag(Tags.membersInviteLink("inv-1")).assertDoesNotExist()
    }
}
