package com.taldro.app.ui.text

import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.TokenKind
import com.taldro.app.auth.AuthCopy
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * What a row says about itself, in words.
 *
 * `kind` and `read_only` were `required: false` in the document while the web and Android fixtures caught up;
 * the API lane has since dropped that, so both are required and neither can be absent. The defaulting this
 * function used to do is gone with them -- a value that cannot be missing needs no reading of what a missing
 * one would have meant.
 */
fun tokenBadges(token: TokenDto): List<String> =
    buildList {
        when {
            token.current -> add(AuthCopy.BADGE_THIS_DEVICE)
            token.kind == TokenKind.API -> add(AuthCopy.BADGE_API_TOKEN)
        }
        if (token.readOnly) add(AuthCopy.BADGE_READ_ONLY)
    }

/**
 * "last used 2 minutes ago · added 14 Mar · expires in 6 days". The expiry clause is always present: an absent
 * expiry and an expiry nobody rendered look exactly alike, and "never expires" is the fact a person checking
 * a long-lived script key came to the screen for.
 */
fun tokenSubtitle(
    token: TokenDto,
    now: Instant = Clock.System.now(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
): String =
    listOfNotNull(
        token.lastUsedAt?.let { "last used ${formatRelative(it, now)}" },
        // A sign-in is dated to the minute: two from the same browser on one day were identical rows (review r1,
        // P3; the web's `tokenSubtitle`). A script key keeps its day.
        if (token.kind == TokenKind.API) {
            "added ${formatDate(token.createdAt, now, zone)}"
        } else {
            "signed in ${formatDateTime(token.createdAt, now, zone)}"
        },
        token.expiresAt?.let { "expires ${formatRelative(it, now)}" } ?: AuthCopy.EXPIRES_NEVER,
    ).joinToString(" · ")
