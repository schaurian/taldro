package com.taldro.app.ui.text

import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.TokenKind
import com.taldro.app.auth.AuthCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * A token row says three things a person acts on -- which credential this is, whether it can write, and when
 * it stops working -- and says all three in WORDS. The API made all three visible in this release; before it,
 * a row could only be dated.
 */
class TokenLineTest {
    private val now = Instant.parse("2026-09-18T12:00:00Z")

    private fun token(
        kind: TokenKind = TokenKind.SESSION,
        current: Boolean = false,
        readOnly: Boolean = false,
        expiresAt: Instant? = null,
        lastUsedAt: Instant? = null,
    ) = TokenDto(
        createdAt = now - 30.days,
        current = current,
        id = "t-1",
        name = "phone",
        expiresAt = expiresAt,
        kind = kind,
        lastUsedAt = lastUsedAt,
        readOnly = readOnly,
    )

    /**
     * Mutation: return `emptyList()` for an api token -> the second assertion fails.
     */
    @Test
    fun the_badges_name_what_the_credential_is_and_what_it_may_do() {
        assertEquals(listOf(AuthCopy.BADGE_THIS_DEVICE), tokenBadges(token(current = true)))
        assertEquals(listOf(AuthCopy.BADGE_API_TOKEN), tokenBadges(token(kind = TokenKind.API)))
        assertEquals(
            listOf(AuthCopy.BADGE_API_TOKEN, AuthCopy.BADGE_READ_ONLY),
            tokenBadges(token(kind = TokenKind.API, readOnly = true)),
        )
        assertEquals(emptyList(), tokenBadges(token()))
    }

    /**
     * The subtitle dates the row and says when it stops working. "never expires" is stated rather than left
     * out: an absent expiry and an expiry nobody rendered look identical.
     * Mutation: drop the `?: AuthCopy.EXPIRES_NEVER` -> the first assertion loses its last clause.
     */
    @Test
    fun the_subtitle_dates_the_row_and_names_its_expiry() {
        assertEquals(
            "last used 2 days ago · added 19 Aug · never expires",
            tokenSubtitle(token(lastUsedAt = now - 2.days), now),
        )
        assertEquals(
            "added 19 Aug · expires in 6 days",
            tokenSubtitle(token(expiresAt = now + 6.days), now),
        )
        // A token past its expiry is not listed by the API, but a clock that is behind can show one.
        assertEquals(
            "added 19 Aug · expires yesterday",
            tokenSubtitle(token(expiresAt = now - 1.days), now),
        )
    }
}
