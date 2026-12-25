package com.taldro.app.vm

import com.taldro.app.auth.AuthCopy
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.fieldDetails
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Settings' email block: the verified state, the address change, and the four answers `POST /me/email` can
 * give that are worth different sentences.
 */
class SettingsEmailTest {
    private fun settings(g: TestGraph) =
        SettingsViewModel(
            session = g.session,
            account = g.graph.account,
            inventories = g.graph.inventories,
            exports = g.graph.exports,
            active = g.active,
            preferences = g.graph.preferences,
            ai = g.graph.aiRepo,
            verification = g.graph.verification,
            capabilities = g.graph.capabilities,
            baseUrl = g.graph.baseUrl,
            version = "1.4.0",
            scope = g.scope,
        )

    private suspend fun TestScope.ready(
        g: TestGraph,
        verified: Boolean,
    ): SettingsViewModel {
        g.server.setServer(registration = "open", email = true)
        val owner = g.server.addUser("owner@taldro.test", verified = verified)
        val home = g.server.addInventory("Home", owner)
        g.graph.baseUrl.set("https://api.example")
        g.signedIn(owner, home.id)
        val vm = settings(g)
        advanceUntilIdle()
        vm.state.first { it.email.isNotEmpty() }
        advanceUntilIdle()
        return vm
    }

    /**
     * The address has been on this screen since the redesign; what it never said is whether it WORKS. Without
     * the state, "Your account" heads a block that cannot tell a person why their reset mail never arrived.
     * Mutation: hard-code `emailVerified = true` -> the first assertion fails.
     */
    @Test
    fun the_block_says_whether_the_address_is_confirmed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val unverified = ready(g, verified = false)
            assertFalse(unverified.state.value.emailVerified)
            assertTrue(unverified.state.value.verification.show)
            g.close()

            val h = TestGraph(scheduler = testScheduler)
            val verified = ready(h, verified = true)
            assertTrue(verified.state.value.emailVerified)
            assertFalse(verified.state.value.verification.show)
            h.close()
        }

    /**
     * One `POST /me/email` carrying the trimmed, lowercased address and the password verbatim, and a sentence
     * that says the address has NOT changed yet -- because it has not, and will not until the link in the
     * mail is opened. Both fields are cleared: the password especially, which must not sit in a data class
     * after the request that needed it.
     * Mutation: keep `emailPassword` after the Ok -> `assertEquals("", ...)` fails.
     */
    @Test
    fun a_change_sends_the_address_and_the_password_once_and_says_it_has_not_moved_yet() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            g.server.respond("POST", "/me/email", 202, null)
            g.server.clearRequests()
            vm.setNewEmail("  New@Example.COM ")
            vm.setEmailPassword("correct horse")
            vm.changeEmail()
            vm.state.first { it.emailNotice != null }
            advanceUntilIdle()
            val body =
                g.server.requests
                    .first { it.path == "/me/email" }
                    .body!!
                    .jsonObject
            assertEquals("new@example.com", body["new_email"]!!.jsonPrimitive.content)
            assertEquals("correct horse", body["current_password"]!!.jsonPrimitive.content)
            assertEquals(AuthCopy.changeEmailSent("new@example.com"), vm.state.value.emailNotice)
            assertEquals("", vm.state.value.emailPassword)
            assertEquals("", vm.state.value.newEmail)
            g.close()
        }

    /**
     * The one refusal the app makes itself. `POST /me/email` answers 422 for the account's own address, and
     * getting there costs an argon2 run on the server and one of the caller's per-IP mail slots -- for an
     * answer a string comparison already knows.
     * Mutation: drop the local check -> `assertTrue(g.server.calls().none { ... })` fails.
     */
    @Test
    fun changing_to_the_address_you_already_have_never_leaves_the_device() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            g.server.clearRequests()
            vm.setNewEmail("  Owner@Taldro.test ")
            vm.setEmailPassword("correct horse")
            vm.changeEmail()
            advanceUntilIdle()
            assertTrue(g.server.calls().none { it == "POST /me/email" }, "the app already knows this answer")
            assertEquals(AuthCopy.EMAIL_SAME, vm.state.value.fieldErrors["new_email"])
            g.close()
        }

    /**
     * The three answers that are worth three sentences: somebody else has that address, the password is
     * wrong, and the address is malformed. Each names a different next action, which is the whole test.
     * Mutation: answer every failure with `AuthCopy.SOMETHING_WENT_WRONG` -> the first assertion fails.
     */
    @Test
    fun every_refusal_gets_the_sentence_that_says_what_to_do_next() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            vm.setNewEmail("taken@example.com")
            vm.setEmailPassword("correct horse")

            g.server.fail("POST", "/me/email", 409, "email_taken")
            vm.changeEmail()
            vm.state.first { it.emailNotice != null || it.fieldErrors.isNotEmpty() }
            assertEquals(AuthCopy.EMAIL_TAKEN, vm.state.value.fieldErrors["new_email"])

            vm.setNewEmail("taken@example.com")
            vm.setEmailPassword("wrong")
            g.server.fail("POST", "/me/email", 401, "invalid_credentials")
            vm.changeEmail()
            vm.state.first { it.fieldErrors.containsKey(EMAIL_PASSWORD_FIELD) }
            assertEquals(AuthCopy.PASSWORD_WRONG, vm.state.value.fieldErrors[EMAIL_PASSWORD_FIELD])

            vm.setNewEmail("not-an-address")
            vm.setEmailPassword("correct horse")
            g.server.fail(
                "POST",
                "/me/email",
                422,
                "validation_failed",
                details = fieldDetails("new_email" to "is not an email"),
            )
            vm.changeEmail()
            vm.state.first { it.fieldErrors["new_email"] == AuthCopy.EMAIL_INVALID }
            assertEquals(AuthCopy.EMAIL_INVALID, vm.state.value.fieldErrors["new_email"])
            g.close()
        }

    /**
     * A wrong password on `POST /me/email` and a wrong password on `DELETE /me` are the same API answer on two
     * different fields, and the busy flag is what tells them apart. Before the email block there were two
     * senders and one flag; there are three now, and this is the case that stops the refusal landing under
     * the wrong box.
     * Mutation: remove the `emailBusy` arm from `withError` -> the assertion reads
     * "Current password is wrong" instead of the email block's own sentence.
     */
    @Test
    fun a_wrong_password_lands_under_the_box_that_sent_it() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            vm.setNewEmail("new@example.com")
            vm.setEmailPassword("wrong")
            g.server.fail("POST", "/me/email", 401, "invalid_credentials")
            vm.changeEmail()
            vm.state.first { it.fieldErrors.isNotEmpty() }
            assertEquals(AuthCopy.PASSWORD_WRONG, vm.state.value.fieldErrors[EMAIL_PASSWORD_FIELD])
            assertEquals(null, vm.state.value.fieldErrors["password"])
            g.close()
        }

    /**
     * App sweep 2, #6: Change password's wrong current password appeared under Change email's box as well (one
     * shared `current_password` key), and the raw "invalid email or password" / `invalid_credentials` banner
     * sat on top of both.
     * Mutation: `"current_password"` for `EMAIL_PASSWORD_FIELD` in `withEmailError` -> after the email refusal
     * the password form's key is set too and the second `assertNull` fails.
     * Mutation: `bannerError` returns `error` for `InvalidCredentials` -> `assertNull(…bannerError)` fails.
     */
    @Test
    fun each_form_keeps_its_own_wrong_password_and_neither_raises_the_banner() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)

            g.server.fail("POST", "/me/password", 401, "invalid_credentials")
            vm.setCurrentPassword("wrong")
            vm.setNewPassword("a longer password")
            vm.savePassword()
            vm.state.first { it.fieldErrors.containsKey("current_password") }
            assertNull(vm.state.value.fieldErrors[EMAIL_PASSWORD_FIELD], "not under the email block's box")
            assertEquals(
                "invalid_credentials",
                vm.state.value.error
                    ?.code,
                "the error itself is kept",
            )
            assertNull(vm.state.value.bannerError, "said under the box, so not again at the top")

            vm.setCurrentPassword("")
            vm.setNewEmail("new@example.com")
            vm.setEmailPassword("wrong")
            g.server.fail("POST", "/me/email", 401, "invalid_credentials")
            vm.changeEmail()
            vm.state.first { it.fieldErrors.containsKey(EMAIL_PASSWORD_FIELD) }
            assertNull(vm.state.value.fieldErrors["current_password"], "not under Change password's box")
            assertNull(vm.state.value.bannerError)
            g.close()
        }

    /** A refusal that is about the server, not a box, still reaches the banner. */
    @Test
    fun a_server_error_still_raises_the_banner() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            g.server.fail("POST", "/me/password", 500, "internal")
            vm.setCurrentPassword("right")
            vm.setNewPassword("a longer password")
            vm.savePassword()
            vm.state.first { it.error != null }
            assertEquals(vm.state.value.error, vm.state.value.bannerError)
            g.close()
        }
}
