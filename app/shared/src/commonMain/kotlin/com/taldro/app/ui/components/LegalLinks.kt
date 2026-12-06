package com.taldro.app.ui.components

import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags

/**
 * Where the operator's legal notice and privacy policy live: on the marketing site, readable without an
 * account. The Play Store asks for the privacy policy to be reachable from inside the app, so both the sign-in
 * screen and Settings' About carry these two links -- the same two the web shows under its signed-out panel and
 * on its account page.
 *
 * The app is English-only (no localisation), so it links the English privacy page rather than `/datenschutz`.
 * The Impressum has one URL in both languages.
 */
object Legal {
    const val IMPRESSUM = "Impressum"
    const val PRIVACY = "Privacy"
    const val IMPRESSUM_URL = "https://taldro.com/impressum"
    const val PRIVACY_URL = "https://taldro.com/privacy"
}

/** The two links, side by side, each opening the system browser; ink and underlined (monochrome.md section 4). */
@Composable
fun LegalLinks(modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TaldroTextButton(
            onClick = { uri.openUri(Legal.IMPRESSUM_URL) },
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.LEGAL_IMPRESSUM),
        ) { Text(Legal.IMPRESSUM, textDecoration = TextDecoration.Underline) }
        TaldroTextButton(
            onClick = { uri.openUri(Legal.PRIVACY_URL) },
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.LEGAL_PRIVACY),
        ) { Text(Legal.PRIVACY, textDecoration = TextDecoration.Underline) }
    }
}
