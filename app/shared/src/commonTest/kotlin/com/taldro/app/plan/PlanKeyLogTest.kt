package com.taldro.app.plan

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.PLAN_KEY
import com.taldro.app.fake.body
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.teamsPlan
import com.taldro.app.net.TaldroClient
import io.ktor.client.plugins.logging.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The key reaches no log line (plans plan, decided question 8). The debug build installs Ktor's `Logging`, and a
 * level that logs bodies would print the key into logcat on every redemption, where any app with log access on
 * a debug device -- and every bug report -- reads it.
 */
class PlanKeyLogTest {
    /**
     * **MUST-RUN mutation MB3.**
     * Mutation: `level = LogLevel.BODY` in `TaldroClient`'s `Logging` -> the request body `{"key":"taldro-plan-v1…"}`
     * is logged and the second assertion fails. Nothing else logs a body: `INFO` writes the request line and the
     * status only, and the key is never in a URL (`PlanRepositoryTest` pins that).
     */
    @Test
    fun a_redemption_logs_no_key() =
        runTest {
            val server = FakeTaldroServer()
            val owner = server.addUser("owner@taldro.test")
            val lines = mutableListOf<String>()
            val client =
                TaldroClient(
                    baseUrl = MutableStateFlow("https://api.example.test"),
                    token = { owner.token },
                    engine = server.engine,
                    debug = true,
                    logger =
                        object : Logger {
                            override fun log(message: String) {
                                lines += message
                            }
                        },
                )
            val plans = PlanRepository(client)
            server.respond("POST", "/me/plan/redeem", 200, teamsPlan().body())
            plans.redeem(PlanKey(PLAN_KEY))
            server.fail("POST", "/me/plan/redeem", 409, "conflict", details = planRefusalDetails("plan_key_claimed"))
            plans.redeem(PlanKey(PLAN_KEY))

            assertTrue(lines.isNotEmpty(), "the debug client logs nothing, so this test would prove nothing")
            assertTrue(lines.none { PLAN_KEY in it }, "a log line carried the key: ${lines.filter { PLAN_KEY in it }}")
        }
}
