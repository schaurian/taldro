package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.auth.SessionNotice
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.TaldroMark
import com.taldro.app.vm.SignInViewModel

/** Spec 4.1. The only screen that shows the server URL, and the only one reachable without a token. */
@Composable
fun SignInScreen(
    viewModel: SignInViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    // Edge-to-edge, like every other screen: `statusBarsPadding` because the server-URL field is the first
    // child and ran under the status bar, `navigationBarsPadding` because **Register** is the last one and sat
    // in the gesture strip. Both outside `verticalScroll`, so they bound the viewport rather than scrolling
    // away with the content; `imePadding` shrinks that same viewport so the keyboard cannot cover the field
    // it opened for.
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(Tags.SIGNIN_ROOT)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The mark and the wordmark together, centred: the pairing the web's signed-out screens and the
        // signed-in header use. The first screen sets the look for every client. The mark is decorative
        // here, the wordmark carries the name.
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TaldroMark(Modifier.size(width = 64.dp, height = 40.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                text = "taldro",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = (-0.02).em,
            )
        }
        if (notice is SessionNotice.SignedOut) {
            Text(text = "Signed out — your token was revoked", style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedTextField(
            value = state.baseUrl,
            onValueChange = viewModel::setBaseUrl,
            label = { Text("Server") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_BASE_URL),
        )
        OutlinedTextField(
            value = state.email,
            onValueChange = viewModel::setEmail,
            label = { Text("Email") },
            isError = "email" in state.fieldErrors,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_EMAIL),
        )
        state.fieldErrors["email"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
        OutlinedTextField(
            value = state.password,
            onValueChange = viewModel::setPassword,
            label = { Text("Password") },
            isError = "password" in state.fieldErrors,
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_PASSWORD),
        )
        state.fieldErrors["password"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
        Button(
            onClick = viewModel::submit,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_SUBMIT),
        ) {
            Text("Sign in")
        }
        TextButton(
            onClick = viewModel::toggleRegister,
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER_TOGGLE),
        ) {
            Text(if (state.registering) "I already have an account" else "Have an invite?")
        }
        if (state.registering) {
            OutlinedTextField(
                value = state.inviteCode,
                onValueChange = viewModel::setInviteCode,
                label = { Text("Invite code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_INVITE_CODE),
            )
            state.inviteMessage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(Tags.SIGNIN_INVITE_PREVIEW),
                )
            }
            OutlinedTextField(
                value = state.displayName,
                onValueChange = viewModel::setDisplayName,
                label = { Text("Your name") },
                isError = "display_name" in state.fieldErrors,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_DISPLAY_NAME),
            )
            state.fieldErrors["display_name"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
            Button(
                onClick = viewModel::register,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER),
            ) {
                Text("Register")
            }
        }
        state.errorMessage?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(Tags.SIGNIN_ERROR),
            )
            Text(
                text = state.error?.code.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag(Tags.SIGNIN_ERROR_CODE),
            )
        }
        if (state.busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_PROGRESS))
        }
    }
}
