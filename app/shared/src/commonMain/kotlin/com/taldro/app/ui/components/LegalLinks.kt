package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.taldro.app.net.ServerLegal
import com.taldro.app.ui.Tags

/**
 * Where the privacy policy lives: on the marketing site, readable without an account. The Play Store asks for
 * it to be reachable from inside the app, so both the sign-in screen and Settings' About carry this link -- the
 * same one the web shows under its signed-out panel and on its account page.
 *
 * The app is English-only (no localisation), so it links the English privacy page rather than `/datenschutz`.
 */
object Legal {
    const val PRIVACY = "Privacy"
    const val PRIVACY_URL = "https://taldro.com/privacy"
}

/**
 * The server's own links (`ServerCapabilities.legal`), provided by both nav hosts. Its default is
 * [ServerLegal.HOSTED], so a screen composed with no server -- a preview, a test -- links what the published app
 * links.
 */
val LocalServerLegal = compositionLocalOf { ServerLegal.HOSTED }

/**
 * The privacy policy link, opening the system browser; ink and underlined (theme.md section 4). The server's
 * policy when it named one; nothing when its operator named none, because taldro.com's does not speak for it.
 */
@Composable
fun LegalLinks(modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    val privacyUrl = LocalServerLegal.current.privacyUrl ?: return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TaldroTextButton(
            onClick = { uri.openUri(privacyUrl) },
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.LEGAL_PRIVACY),
        ) { Text(Legal.PRIVACY, textDecoration = TextDecoration.Underline) }
    }
}
