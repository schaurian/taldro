package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ai.AiConsent
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.Tags
import kotlinx.coroutines.launch

/**
 * The question [AiConsent] asks the first time any AI feature is used (App Store 5.1.2(i)): what is sent, to
 * whom, what they keep, and the privacy policy -- then **Allow** or **Not now**. Composed once, at the root of
 * the signed-in graph, and drawn only while an AI action is waiting on the answer. Dismissing it is **Not now**.
 */
@Composable
fun AiConsentDialog(
    consent: AiConsent,
    generic: Boolean,
) {
    val what by consent.asking.collectAsStateWithLifecycle()
    val error by consent.error.collectAsStateWithLifecycle()
    val asking = what ?: return
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val privacyUrl = LocalServerLegal.current.privacyUrl
    AlertDialog(
        onDismissRequest = consent::notNow,
        modifier = Modifier.testTag(Tags.AI_CONSENT_DIALOG),
        // A dialog is a floating layer at the 16 radius (theme.md sections 2 and 7), never M3's 28.
        shape = MaterialTheme.shapes.large,
        title = { Text(AiCopy.CONSENT_TITLE) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(AiCopy.consentWhat(asking, generic), style = MaterialTheme.typography.bodyLarge)
                Text(
                    AiCopy.consentWho(generic),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (privacyUrl != null) {
                    TaldroTextButton(
                        onClick = { uri.openUri(privacyUrl) },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.testTag(Tags.AI_CONSENT_PRIVACY),
                    ) { Text(AiCopy.PRIVACY_POLICY, textDecoration = TextDecoration.Underline) }
                }
                if (error != null) {
                    Text(
                        AiCopy.CONSENT_FAILED,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TaldroTextButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        consent.allow()
                        busy = false
                    }
                },
                modifier = Modifier.testTag(Tags.AI_CONSENT_ALLOW),
            ) { Text(AiCopy.CONSENT_ALLOW) }
        },
        dismissButton = {
            TaldroTextButton(onClick = consent::notNow, modifier = Modifier.testTag(Tags.AI_CONSENT_NOT_NOW)) {
                Text(AiCopy.CONSENT_NOT_NOW)
            }
        },
    )
}
