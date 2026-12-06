package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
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

/** The privacy policy link, opening the system browser; ink and underlined (monochrome.md section 4). */
@Composable
fun LegalLinks(modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TaldroTextButton(
            onClick = { uri.openUri(Legal.PRIVACY_URL) },
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.LEGAL_PRIVACY),
        ) { Text(Legal.PRIVACY, textDecoration = TextDecoration.Underline) }
    }
}
