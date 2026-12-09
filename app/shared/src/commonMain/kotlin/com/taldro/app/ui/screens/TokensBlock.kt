package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.auth.AuthCopy
import com.taldro.app.platform.SecureSurface
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ROW_ACTION_MAX_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ToggleRow
import com.taldro.app.ui.text.tokenBadges
import com.taldro.app.ui.text.tokenSubtitle
import com.taldro.app.vm.TokenExpiry
import com.taldro.app.vm.TokensUiState

/**
 * Settings › *Devices and tokens*: the list, and the one place in this app where a live bearer is on screen.
 *
 * Exactly one of three things stands under the list at any moment -- the secret, the create panel, or the
 * **Create token** button -- because the secret is the answer to the panel and the panel is the answer to the
 * button, and two of them at once would ask a person to read the answer to a question they are still asking.
 */
@Suppress("LongParameterList") // One lambda per control; a data class of lambdas is the same list with a name.
class TokensActions(
    val revoke: (String) -> Unit,
    val openCreate: () -> Unit,
    val cancelCreate: () -> Unit,
    val setName: (String) -> Unit,
    val setExpiry: (TokenExpiry) -> Unit,
    val setReadOnly: (Boolean) -> Unit,
    val create: () -> Unit,
    val markCopied: () -> Unit,
    val dismissSecret: () -> Unit,
)

@Composable
fun TokensBlock(
    state: TokensUiState,
    actions: TokensActions,
    clipboard: ClipboardManager,
) {
    Text(
        AuthCopy.TOKENS_INTRO,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    state.tokens.forEach { token ->
        BlockDivider()
        TokenRow(token, busy = state.busyTokenId == token.id, onRevoke = { actions.revoke(token.id) })
    }
    BlockDivider()
    state.errorMessage?.let {
        Text(
            it,
            Modifier.testTag(Tags.SETTINGS_TOKEN_ERROR),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    when {
        state.secret != null -> SecretPanel(state, actions, clipboard)
        state.creating -> CreatePanel(state, actions)
        else ->
            OutlinedButton(
                onClick = actions.openCreate,
                shape = MaterialTheme.shapes.medium,
                border = accountOutlineBorder(),
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_TOKEN_CREATE),
            ) { Text(AuthCopy.CREATE_TOKEN) }
    }
}

/**
 * One credential. The name is the row's identity, the badges say what it IS and what it may do, and the
 * dimmed line dates it and says when it stops working -- all three in words, none of them in colour alone.
 */
@Composable
private fun TokenRow(
    token: TokenDto,
    busy: Boolean,
    onRevoke: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.settingsToken(token.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                token.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val badges = tokenBadges(token)
            if (badges.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag(Tags.settingsTokenBadges(token.id)),
                ) {
                    badges.forEach { badge ->
                        Surface(
                            // A `--muted` chip with `--foreground` text (spec section 5): `primaryContainer`
                            // is #333333 in dark, one step off the chip grey.
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text(
                                badge,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            Text(
                tokenSubtitle(token),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HoldToConfirm(
            label = if (token.current) AuthCopy.SIGN_OUT else AuthCopy.REVOKE,
            onConfirm = onRevoke,
            // BOUNDED, and that is load-bearing. `HoldToConfirm` fills its own width, and a `Row` measures an
            // unweighted child against the whole remaining width before it gives the weighted one what is
            // left -- so an unbounded hold control here takes the entire row and the text column beside it
            // measures at ZERO, wrapping the name one character to a line into a row two thousand pixels
            // tall with nothing legible in it. The old `SettingsScreen.DeviceBlock` had the same shape and
            // the same defect; `TokensBlockTest.everyRowNamesItsKindItsExpiryAndItsFlag` is what caught it.
            modifier = Modifier.widthIn(max = ROW_ACTION_MAX_DP.dp).testTag(Tags.settingsTokenRevoke(token.id)),
            enabled = !busy,
            destructive = true,
            dense = true,
        )
    }
}

@Composable
private fun CreatePanel(
    state: TokensUiState,
    actions: TokensActions,
) {
    Text(AuthCopy.CREATE_TOKEN_TITLE, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    FieldLabel(AuthCopy.TOKEN_NAME_LABEL)
    OutlinedTextField(
        value = state.name,
        onValueChange = actions.setName,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().labelled(AuthCopy.TOKEN_NAME_LABEL).testTag(Tags.SETTINGS_TOKEN_NAME),
    )
    Text(
        state.nameError ?: AuthCopy.TOKEN_NAME_HELP,
        style = MaterialTheme.typography.bodySmall,
        color =
            if (state.nameError != null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
    )
    Text(AuthCopy.TOKEN_EXPIRY_LABEL, style = MaterialTheme.typography.labelLarge)
    // Four presets and nothing else: `expires_in_days` is bounded 1…3650 by the schema, so a free number
    // field would offer a value the server refuses.
    TokenExpiry.entries.forEach { option ->
        TextButton(
            onClick = { actions.setExpiry(option) },
            shape = MaterialTheme.shapes.medium,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .testTag(Tags.settingsTokenExpiry(option)),
        ) {
            // The chosen one is named, not merely coloured: "Expires: never" reads the same to everybody.
            Text(if (state.expiry == option) "${AuthCopy.TOKEN_EXPIRY_LABEL}: ${option.label}" else option.label)
        }
    }
    ToggleRow(
        label = AuthCopy.READ_ONLY_LABEL,
        checked = state.readOnly,
        onCheckedChange = actions.setReadOnly,
        tag = Tags.SETTINGS_TOKEN_READ_ONLY,
        modifier = Modifier.fillMaxWidth(),
        labelFirst = true,
    )
    Text(
        AuthCopy.READ_ONLY_HELP,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = actions.create,
            enabled = state.canCreate,
            shape = MaterialTheme.shapes.medium,
            border = accountOutlineBorder(enabled = state.canCreate),
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_TOKEN_SUBMIT),
        ) { Text(AuthCopy.CREATE_TOKEN) }
        TextButton(
            onClick = actions.cancelCreate,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_TOKEN_CANCEL),
        ) { Text("Cancel") }
    }
}

/**
 * The secret, once.
 *
 * [SecureSurface] is composed HERE and nowhere above, so the window is secure for exactly as long as a bearer
 * is on screen: a whole screen marked secure would blank every screenshot of Settings, including the ones
 * `AuthShotsTest` takes of the block above.
 */
@Composable
private fun SecretPanel(
    state: TokensUiState,
    actions: TokensActions,
    clipboard: ClipboardManager,
) {
    val secret = state.secret ?: return
    SecureSurface()
    Text(AuthCopy.TOKEN_SECRET_LABEL, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    Text(state.secretName, style = MaterialTheme.typography.bodyMedium)
    Text(
        // `reveal()` has exactly two callers, this one and the clipboard below; the value class is what makes
        // every other path -- a crash dump, a `println`, the layout inspector -- print "TokenSecret(hidden)".
        secret.reveal(),
        Modifier.fillMaxWidth().testTag(Tags.SETTINGS_TOKEN_SECRET),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(AuthCopy.TOKEN_CREATED, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = {
                clipboard.setText(AnnotatedString(secret.reveal()))
                actions.markCopied()
            },
            shape = MaterialTheme.shapes.medium,
            border = accountOutlineBorder(),
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_TOKEN_SECRET_COPY),
        ) { Text(if (state.copied) AuthCopy.COPIED else AuthCopy.COPY) }
        TextButton(
            onClick = actions.dismissSecret,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_TOKEN_SECRET_DONE),
        ) { Text(AuthCopy.TOKEN_DONE) }
    }
}
