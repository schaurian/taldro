package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.taldro.app.auth.AuthCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.vm.EMAIL_PASSWORD_FIELD
import com.taldro.app.vm.SettingsUiState

/**
 * Settings › *Your account*, the email half: whether the address is confirmed, a **Resend** while it is not,
 * and the two boxes that change it.
 *
 * The state is a WORD, never a colour alone -- "Confirmed" / "Not confirmed yet" -- because a person who
 * cannot tell teal from grey still has to be able to answer "why did my reset mail never arrive".
 *
 * Both boxes are required before **Change email** is live: the API refuses an address with no password with a
 * 401 it has already spent an argon2 verify on, and a button that is off says so before the tap. The
 * confirmation sentence stays on screen rather than fading, because it says the address has NOT moved yet --
 * the most important sentence on this block, and the one somebody looking away would miss.
 */
@Composable
fun EmailBlock(
    state: SettingsUiState,
    onNewEmail: (String) -> Unit,
    onPassword: (String) -> Unit,
    onSubmit: () -> Unit,
    onResend: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = if (state.emailVerified) AuthCopy.EMAIL_VERIFIED else AuthCopy.EMAIL_UNVERIFIED,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(Tags.SETTINGS_EMAIL_STATE),
        )
        // The same `Verification` object the banner reads, so the two cannot disagree: a Resend here is the
        // banner's Resend, and a server with no mail offers neither.
        if (state.verification.show) {
            TextButton(
                onClick = onResend,
                enabled = !state.verification.busy,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_EMAIL_RESEND),
            ) { Text(AuthCopy.RESEND) }
        }
    }
    FieldLabel(AuthCopy.NEW_EMAIL_LABEL)
    OutlinedTextField(
        value = state.newEmail,
        onValueChange = onNewEmail,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().labelled(AuthCopy.NEW_EMAIL_LABEL).testTag(Tags.SETTINGS_NEW_EMAIL),
    )
    EmailFieldError(state, "new_email")
    FieldLabel(AuthCopy.EMAIL_PASSWORD_LABEL)
    OutlinedTextField(
        value = state.emailPassword,
        onValueChange = onPassword,
        // Not "Current password": the password block above already carries that label, and two fields with
        // one accessible name on one screen is ambiguous for a reader and for `onNodeWithText`.
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        visualTransformation = PasswordVisualTransformation(),
        modifier =
            Modifier
                .fillMaxWidth()
                .labelled(AuthCopy.EMAIL_PASSWORD_LABEL)
                .testTag(Tags.SETTINGS_EMAIL_PASSWORD),
    )
    Text(
        text = AuthCopy.CHANGE_EMAIL_WHY,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    EmailFieldError(state, EMAIL_PASSWORD_FIELD)
    state.emailNotice?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(Tags.SETTINGS_EMAIL_NOTICE),
        )
    }
    // Outlined: Settings has one filled primary, Sign out (spec section 3).
    OutlinedButton(
        onClick = onSubmit,
        enabled = state.emailDirty && !state.emailBusy,
        shape = MaterialTheme.shapes.medium,
        border = accountOutlineBorder(enabled = state.emailDirty && !state.emailBusy),
        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_EMAIL_SAVE),
    ) { Text(AuthCopy.CHANGE_EMAIL) }
}

/** `SettingsScreen`'s own `FieldError` is private to that file; this is the same rendering for this block. */
@Composable
private fun EmailFieldError(
    state: SettingsUiState,
    field: String,
) {
    val message = state.fieldErrors[field] ?: return
    Text(
        message,
        Modifier.testTag(Tags.settingsFieldError(field)),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}
