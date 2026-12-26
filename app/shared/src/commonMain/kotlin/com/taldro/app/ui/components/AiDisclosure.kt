package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy

/**
 * Who does the AI, in one quiet line beside the control that sends to it (review #5): `ui/web/src/ai/AiDisclosure.tsx`.
 * The consent dialog asks once; this says it every time. On an operator's own endpoint ([generic]) it neither
 * names nor links Anthropic.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun AiDisclosure(
    generic: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
) {
    val uri = LocalUriHandler.current
    // The operator's AI section; none named, no link -- never taldro.com's, which speaks for taldro.com only.
    val link = LocalServerLegal.current.aiPrivacyUrl
    FlowRow(
        modifier.testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            AiCopy.disclosure(generic),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // On the link's baseline row rather than at the top of a 48 dp touch target (seen on the emulator).
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        if (!generic && link != null) {
            TaldroTextButton(
                onClick = { uri.openUri(link) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.testTag("$tag.link"),
            ) {
                Text(
                    AiCopy.DISCLOSURE_LINK,
                    style = MaterialTheme.typography.bodySmall,
                    textDecoration = TextDecoration.Underline,
                )
            }
        }
    }
}
