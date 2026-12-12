package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.SessionNotice
import com.taldro.app.net.OriginKind
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorRequestId
import com.taldro.app.ui.components.LegalLinks
import com.taldro.app.ui.components.TaldroMark
import com.taldro.app.ui.components.ToggleRow
import com.taldro.app.vm.SignInMode
import com.taldro.app.vm.SignInUiState
import com.taldro.app.vm.SignInViewModel

/**
 * Everything this screen can do, as plain lambdas, so the composable below can be driven from an instrumented
 * test without a view model, a graph or an engine. The stateful overload is the only place that knows about
 * [SignInViewModel].
 */
@Suppress("LongParameterList") // One lambda per control; a data class of lambdas is the same list with a name.
class SignInActions(
    val setBaseUrl: (String) -> Unit,
    val setPlainHttpAccepted: (Boolean) -> Unit,
    val setEmail: (String) -> Unit,
    val setPassword: (String) -> Unit,
    val setDisplayName: (String) -> Unit,
    val setInviteCode: (String) -> Unit,
    val submit: () -> Unit,
    val register: () -> Unit,
    val toggleRegister: () -> Unit,
    val openForgot: () -> Unit,
    val closeForgot: () -> Unit,
    val sendReset: () -> Unit,
)

/** Spec 4.1. The only screen that shows the server URL, and the only one reachable without a token. */
@Composable
fun SignInScreen(
    viewModel: SignInViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    // The one ask this screen makes of `GET /server`, made when the screen appears rather than when its view
    // model is built: `BaseUrl` starts at its default, so an ask from the constructor would put an anonymous
    // request in front of every cold start and every SignIn test.
    LaunchedEffect(Unit) { viewModel.refreshCapability() }
    SignInScreen(
        state = state,
        notice = notice,
        actions =
            SignInActions(
                setBaseUrl = viewModel::setBaseUrl,
                setPlainHttpAccepted = viewModel::setPlainHttpAccepted,
                setEmail = viewModel::setEmail,
                setPassword = viewModel::setPassword,
                setDisplayName = viewModel::setDisplayName,
                setInviteCode = viewModel::setInviteCode,
                submit = viewModel::submit,
                register = viewModel::register,
                toggleRegister = viewModel::toggleRegister,
                openForgot = viewModel::openForgot,
                closeForgot = viewModel::closeForgot,
                sendReset = viewModel::sendReset,
            ),
        modifier = modifier,
    )
}

/**
 * The screen itself, over state and lambdas.
 *
 * Three modes share one column (`SignInMode`). **Forgot** is a mode rather than a dialog because the address
 * field is the same field: a person who mistyped their password already has their address in it, and a dialog
 * would ask for it again. In that mode the password field, **Sign in** and the register toggle are not
 * composed at all -- none of the three means anything while the subject is "which mailbox is yours".
 *
 * Nothing is drawn greyed: "Forgot password?" is shown until `GET /server` says `email: false`, and then it is
 * gone ([AuthCapability.offersReset]; review r2 -- a slow or failed answer used to leave an empty gap where
 * the link belongs). Its PLACE is kept either way ([ForgotLinkPlace]), because the answer arrives after the
 * first frame and a link that came or went would move the controls below it out from under a thumb already
 * on its way.
 */
@Composable
fun SignInScreen(
    state: SignInUiState,
    notice: SessionNotice?,
    actions: SignInActions,
    modifier: Modifier = Modifier,
) {
    // Edge-to-edge, like every other screen: `statusBarsPadding` because the mark is the first child and ran
    // under the status bar, `navigationBarsPadding` because **Register** is the last one and sat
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
                color = MaterialTheme.colorScheme.onSurface,
                letterSpacing = (-0.02).em,
            )
        }
        if (notice is SessionNotice.SignedOut) {
            Text(
                text = AuthCopy.signedOutNotice(notice.reason),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(Tags.SIGNIN_NOTICE),
            )
        }
        if (state.mode == SignInMode.Forgot) {
            ModeHeading(AuthCopy.FORGOT_TITLE)
            Text(text = AuthCopy.FORGOT_BODY, style = MaterialTheme.typography.bodyMedium)
        }
        if (state.mode == SignInMode.Register) ModeHeading(AuthCopy.REGISTER_TITLE)
        OutlinedTextField(
            shape = MaterialTheme.shapes.medium,
            value = state.email,
            onValueChange = actions.setEmail,
            label = { Text("Email") },
            isError = "email" in state.fieldErrors,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_EMAIL),
        )
        state.fieldErrors["email"]?.let { FieldErrorLine(it) }
        when (state.mode) {
            SignInMode.SignIn -> PasswordAndChoices(state, actions)
            SignInMode.Register -> RegisterFields(state, actions)
            SignInMode.Forgot -> ForgotControls(state, actions)
        }
        SignInMessage(state)
        if (state.busy) {
            AccountProgressBar(progress = null, modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_PROGRESS))
        }
        ServerChoice(state, actions)
        // Last, under everything a thumb is aiming for: the privacy policy the store asks to be reachable
        // before an account exists.
        LegalLinks(Modifier.align(Alignment.CenterHorizontally))
    }
}

/**
 * The Server field, behind "Use another server" (review r2): the staging or production address was the first thing
 * a new person saw, above their own email. Most people never change it, so it sits at the foot of every mode as
 * one link, and the field opens in its place.
 *
 * It opens by itself wherever hiding it would hide a problem: an address that does not parse, or a plain `http`
 * one, whose warning and switch ([PlainHttpNotice]) are the only way past [SignInViewModel.applyBaseUrl]'s refusal.
 */
@Composable
private fun ServerChoice(
    state: SignInUiState,
    actions: SignInActions,
) {
    var opened by rememberSaveable { mutableStateOf(false) }
    if (opened || state.originKind != OriginKind.Encrypted) {
        OutlinedTextField(
            shape = MaterialTheme.shapes.medium,
            value = state.baseUrl,
            onValueChange = actions.setBaseUrl,
            label = { Text(AuthCopy.SERVER_LABEL) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_BASE_URL),
        )
        PlainHttpNotice(state, actions)
    } else {
        TextButton(
            shape = MaterialTheme.shapes.medium,
            onClick = { opened = true },
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_USE_ANOTHER_SERVER),
        ) {
            Text(AuthCopy.USE_ANOTHER_SERVER)
        }
    }
}

/**
 * What the Server field's own address is, where that is worth saying out loud.
 *
 * The Android manifest permits cleartext (`network_security_config.xml` says why), so a plain `http` address
 * is the app's decision now rather than the platform's: on a private network it is offered behind this switch,
 * and anywhere else it is refused with no switch to find. Nothing is drawn for `https`, which is the ordinary
 * case and needs no commentary, and nothing is drawn while the field does not parse -- half of "http://" is
 * not an opinion about anything.
 */
@Composable
private fun PlainHttpNotice(
    state: SignInUiState,
    actions: SignInActions,
) {
    when (state.originKind) {
        OriginKind.PlainOnAPrivateNetwork -> {
            Text(
                text = AuthCopy.PLAIN_HTTP_WARNING,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag(Tags.SIGNIN_PLAIN_HTTP_WARNING),
            )
            ToggleRow(
                label = AuthCopy.PLAIN_HTTP_CONFIRM,
                checked = state.plainHttpAccepted,
                onCheckedChange = actions.setPlainHttpAccepted,
                tag = Tags.SIGNIN_PLAIN_HTTP,
                labelStyle = LocalTextStyle.current,
            )
        }
        // No switch, on purpose: there is no version of this the app will do, so offering a control would be
        // offering something that does not exist.
        OriginKind.PlainOnThePublicInternet ->
            Text(
                text = AuthCopy.PLAIN_HTTP_REFUSED,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag(Tags.SIGNIN_PLAIN_HTTP_WARNING),
            )
        OriginKind.Encrypted, null -> Unit
    }
}

/** A mode's own heading (forgot, register), above the address field the mode acts on. */
@Composable
private fun ModeHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
}

/** The password field, in the sign-in mode and the register mode; [imeAction] is where the keyboard goes next. */
@Composable
private fun PasswordField(
    state: SignInUiState,
    actions: SignInActions,
    imeAction: ImeAction,
) {
    OutlinedTextField(
        shape = MaterialTheme.shapes.medium,
        value = state.password,
        onValueChange = actions.setPassword,
        label = { Text("Password") },
        isError = "password" in state.fieldErrors,
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_PASSWORD),
    )
    state.fieldErrors["password"]?.let { FieldErrorLine(it) }
}

/**
 * The sign-in mode's password, **Sign in**, the reset link and the register toggle. The register mode has none
 * of the last three (review r2, P1-2): two calls to action and two ways back on one form was the problem, so
 * that mode ends on **Create account** and one link back, as the web's `RegisterPage` does.
 */
@Composable
private fun PasswordAndChoices(
    state: SignInUiState,
    actions: SignInActions,
) {
    PasswordField(state, actions, ImeAction.Done)
    Button(
        onClick = actions.submit,
        enabled = !state.busy,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_SUBMIT),
    ) {
        Text("Sign in")
    }
    // Hidden, not disabled, once the server has SAID it sends no mail: there is nothing behind it but a 503.
    if (state.capability.offersReset) {
        TextButton(
            shape = MaterialTheme.shapes.medium,
            onClick = actions.openForgot,
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_FORGOT),
        ) {
            Text(AuthCopy.FORGOT_LINK)
        }
    } else {
        ForgotLinkPlace()
    }
    TextButton(
        shape = MaterialTheme.shapes.medium,
        onClick = actions.toggleRegister,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER_TOGGLE),
    ) {
        Text(
            // An open instance does not ask "Have an invite?" -- that question has a wrong premise there. An
            // UNANSWERED server keeps the wording this app already shipped.
            if (state.capability.registration == Registration.OPEN) {
                AuthCopy.REGISTER_TOGGLE_OPEN
            } else {
                AuthCopy.REGISTER_TOGGLE_INVITE
            },
        )
    }
}

/**
 * Where "Forgot password?" goes while it is not there: the same link, measured the same way, drawn at alpha 0,
 * disabled, and with its semantics cleared, so no finger, screen reader or test can find it.
 *
 * WHY THE PLACE IS KEPT. `GET /server` answers a second or two after this screen is first drawn, and the link
 * used to arrive then -- composed between **Sign in** and the register toggle, pushing the toggle 60 dp down and
 * taking the exact place it had left. A thumb already on its way to "Have an invite?" landed on "Forgot
 * password?": nightly `20260922T071633Z` located the toggle at [63,1129][1017,1255], tapped (540,1192) at
 * 09:23:43.165, and staging answered `GET /server` at 09:23:43.164; the run ended on "Reset your password".
 * With the place kept, nothing that is on screen before the answer moves when it lands in the sign-in mode. A
 * twin rather than a fixed-height spacer, so the height is the link's at any font scale.
 *
 * Nothing is drawn greyed and nothing is offered where the server sends no mail: the rule on [SignInScreen]
 * holds. What such a server gets is the link's height of empty space above the toggle.
 */
@Composable
private fun ForgotLinkPlace() {
    Box(modifier = Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics {}) {
        TextButton(
            onClick = {},
            enabled = false,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(AuthCopy.FORGOT_LINK)
        }
    }
}

/**
 * The register mode below the address, in the web's order (`RegisterPage.tsx`): the password and its rule, the
 * display name, the invite code with the note about this server, **Create account**, and one link back. The
 * web's "Name for this device" and "Stay signed in" have no counterpart here on purpose: the app names its token
 * after the device itself (`tokenName`) and a phone stays signed in until it signs out.
 */
@Composable
private fun RegisterFields(
    state: SignInUiState,
    actions: SignInActions,
) {
    PasswordField(state, actions, ImeAction.Next)
    Text(
        text = AuthCopy.PASSWORD_RULE,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(Tags.SIGNIN_PASSWORD_RULE),
    )
    OutlinedTextField(
        shape = MaterialTheme.shapes.medium,
        value = state.displayName,
        onValueChange = actions.setDisplayName,
        label = { Text(AuthCopy.DISPLAY_NAME_LABEL) },
        isError = "display_name" in state.fieldErrors,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_DISPLAY_NAME),
    )
    state.fieldErrors["display_name"]?.let { FieldErrorLine(it) }
    OutlinedTextField(
        shape = MaterialTheme.shapes.medium,
        value = state.inviteCode,
        onValueChange = actions.setInviteCode,
        label = { Text(AuthCopy.INVITE_CODE_LABEL) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_INVITE_CODE),
    )
    // Which kind of server this is, in a sentence. Without it a refused **Create account** is a dead end:
    // the reader cannot tell "type a code" from "this server is broken".
    state.capability.registration?.let { mode ->
        Text(
            text =
                if (mode == Registration.INVITE) {
                    AuthCopy.INVITE_REQUIRED_NOTE
                } else {
                    AuthCopy.INVITE_OPTIONAL_NOTE
                },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(Tags.SIGNIN_INVITE_NOTE),
        )
    }
    state.inviteMessage?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(Tags.SIGNIN_INVITE_PREVIEW),
        )
    }
    Button(
        shape = MaterialTheme.shapes.medium,
        onClick = actions.register,
        // Never off for a missing code. An `invite` server refuses one with 403 for every account but the
        // very first on an empty instance -- and that first one is exactly the account a freshly self-hosted
        // server exists to take, so the button that would have blocked it is gone and the 403 answers, as the
        // copy under the code field already says it does.
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER),
    ) {
        Text(AuthCopy.REGISTER_SUBMIT)
    }
    // The one way back, under the form like the web's line. It keeps the toggle's tag: it is the same switch.
    TextButton(
        shape = MaterialTheme.shapes.medium,
        onClick = actions.toggleRegister,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER_TOGGLE),
    ) {
        Text(AuthCopy.REGISTER_BACK)
    }
}

/** The forgot mode's own two controls, below the address field they act on. */
@Composable
private fun ForgotControls(
    state: SignInUiState,
    actions: SignInActions,
) {
    Button(
        shape = MaterialTheme.shapes.medium,
        onClick = actions.sendReset,
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_FORGOT_SUBMIT),
    ) {
        Text(AuthCopy.FORGOT_SUBMIT)
    }
    TextButton(
        shape = MaterialTheme.shapes.medium,
        onClick = actions.closeForgot,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_FORGOT_BACK),
    ) {
        Text(AuthCopy.FORGOT_BACK)
    }
}

/** The one line the screen ends on, and which of the two nodes it lands on. */
@Composable
private fun SignInMessage(state: SignInUiState) {
    // A 202 is a SUCCESS, and it gets a node of its own rather than the error line's: the sentence is the
    // same one every refusal lands on, so a flow that asserted on `signin.error` could not tell "a mail is
    // on its way" from "too many requests from here", and neither could a person reading it in red.
    if (state.forgotSent) {
        Text(text = state.errorMessage.orEmpty(), modifier = Modifier.testTag(Tags.SIGNIN_FORGOT_SENT))
        Text(text = AuthCopy.LINK_OPENS_IN_BROWSER, style = MaterialTheme.typography.bodySmall)
    } else {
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
            ErrorRequestId(state.error?.requestId, Tags.SIGNIN_ERROR)
        }
    }
}

/** A field's refusal under it (spec section 4, Invalid input): the message in `--destructive`, in words. */
@Composable
private fun FieldErrorLine(message: String) {
    Text(text = message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
}
