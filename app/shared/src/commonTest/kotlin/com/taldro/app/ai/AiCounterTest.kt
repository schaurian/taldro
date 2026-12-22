package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.MyAi
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The line beside an AI action: the web's `aiCounter`, case for case. There are no paid plans (2026-12-22), so the
 * operator's taste cap is the only counter there is.
 */
class AiCounterTest {
    /**
     * A count down under `taste`, exhausted at zero; nothing at all under `all` or before `GET /me/ai` answered.
     * Mutation: `exhausted = false` always -> the second assertion fails.
     */
    @Test
    fun counts_the_taste_down_and_says_nothing_where_nothing_is_counted() {
        assertEquals(
            AiCounter("3 AI actions left", exhausted = false),
            AiCopy.aiCounter(MyAi(access = AiAccess.TASTE, tasteRemaining = 3)),
        )
        assertEquals(
            AiCounter("0 AI actions left", exhausted = true),
            AiCopy.aiCounter(MyAi(access = AiAccess.TASTE, tasteRemaining = 0)),
        )
        assertEquals(AiCopy.NO_COUNTER, AiCopy.aiCounter(MyAi(access = AiAccess.ALL)))
        assertEquals(AiCopy.NO_COUNTER, AiCopy.aiCounter(null))
    }
}
