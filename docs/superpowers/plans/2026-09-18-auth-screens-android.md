# taldro auth on Android: password reset by mail, email verification and change, registration mode, API tokens — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the Android app every auth surface the spec's *Clients* section assigns to it, against the API that is already on `main`. The app learns to ask `GET /api/v1/server` and to hide what the server cannot do: **Forgot password?** appears on sign-in only where mail is configured, and answers with the one sentence that never says whether an account exists; **Register** requires an invite code where `registration` is `invite` and offers one where it is `open`; Settings → *Your account* shows the signed-in address with its verified or unverified state, a **Resend** and a **Change email** that costs the current password, and a banner rides on Home for as long as the address is unconfirmed; Settings → *Devices and tokens* shows every token's kind, expiry and read-only flag, and gains **Create token**, whose secret is shown exactly once, behind `FLAG_SECURE`, copied with one tap and never printed anywhere. Every rate limit and every refusal is answered with one plain sentence from a single copy object the web lane matches word for word. The mailed links stay on the web — the app claims no new app-link path. The shared code compiles for the Apple targets; no iOS work is done.

**Architecture:** One new seam and one new copy object carry the whole feature. `com.taldro.app.net.ServerCapabilities` asks `GET /api/v1/server` once per origin and publishes `AuthCapability(email, registration)` as a `StateFlow`; it is built by `AppGraph` and asked explicitly — by `SignInViewModel` when the server field settles, by `MainNavHost` once a session exists, by `SettingsViewModel` when Settings opens — never from a constructor, because `LastBaseUrlTest` pins that a boot with no session sends no request. `com.taldro.app.auth.AuthCopy` is every word these surfaces say, in one object, so the web client's copy file has exactly one counterpart to diff against. `com.taldro.app.auth.Verification` is the one place that decides whether the unverified banner is on screen and what a **Resend** answers; Home and Settings both read it, so the two can never disagree. `SignInViewModel` gains a third mode (`Forgot`) beside sign-in and register and keeps its existing shape. The token block leaves `SettingsViewModel` — which is 677 lines and would trip detekt's `LargeClass` — for its own `TokensViewModel`, which owns the list, the revoke and the create; `SettingsScreen` composes both view models and forwards one event (`TokensStale`) after a password change, which is the coupling that used to be an internal call. `TaldroError` gains `Forbidden.reason`, `Server.reason`, `Gone` and `TokenNameTaken`; `ErrorParser` learns the four arms. Nothing else in the app changes.

**Tech Stack:** Kotlin 2.x Multiplatform, Compose Multiplatform 1.9 (androidx.navigation typed routes, `androidx.lifecycle` ViewModels), Ktor client + kotlinx.serialization, the committed OpenAPI-generated client under `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`, `kotlinx.datetime.Instant`; ktlint + detekt (`app/config/detekt/detekt.yml`, max line length 120, `maxIssues: 0`); `kotlin.test` with the `FakeTaldroServer` MockEngine for unit tests; `androidx.compose.ui.test` with JUnit4 for the instrumented tests; Maestro for the e2e flows.

**Spec:** `docs/superpowers/specs/2026-09-16-auth-email-tokens-design.md`, sections *Configuration*, *Registration*, *Password reset*, *Email verification and change*, *API tokens*, *Rate limits*, *Clients* (the **Android** list is the requirements list), *Security notes*, *Testing*. The contract as built: `api/openapi.json` and the generated client on `main` (`AuthApi.forgot/verify/reset/register`, `AccountApi.changeEmail/resendVerification/createToken/listTokens/revokeToken`, `ServerApi.serverInfo`, `TokenDto`, `TokenKind`, `CreateTokenRequest`, `CreatedTokenDto`, `ServerInfo`, `Registration`, `UserDto.emailVerifiedAt`). Where the spec and the built API differ, the API wins; the differences are listed under *Decided questions*.

---

## Exact copy

Every string a person can read on these surfaces, in `com.taldro.app.auth.AuthCopy` and nowhere else. The web lane ships the identical strings from its own copy file; this table is what the two are diffed on. `{…}` is an interpolation, not a placeholder to fill in.

| Constant | String |
|---|---|
| `FORGOT_LINK` | `Forgot password?` |
| `FORGOT_TITLE` | `Reset your password` |
| `FORGOT_BODY` | `Enter the address you sign in with. We will send a link to choose a new password.` |
| `FORGOT_SUBMIT` | `Send the link` |
| `FORGOT_BACK` | `Back to sign in` |
| `FORGOT_SENT` | `If that address has an account, a mail is on its way.` |
| `LINK_OPENS_IN_BROWSER` | `The link opens taldro in your browser.` |
| `REGISTER_TOGGLE_INVITE` | `Have an invite?` |
| `REGISTER_TOGGLE_OPEN` | `Create an account` |
| `REGISTER_BACK` | `I already have an account` |
| `REGISTER_SUBMIT` | `Register` |
| `INVITE_REQUIRED_NOTE` | `This server is invite-only. You need a code from someone who is already here.` |
| `INVITE_OPTIONAL_NOTE` | `Anyone can register here. With a code you join that inventory; without one you get one of your own.` |
| `INVITE_CODE_LABEL` | `Invite code` |
| `INVITE_CODE_NEEDED` | `Invite code needed` |
| `REGISTRATION_CLOSED` | `This server is invite-only. Ask for a code from someone who is already here.` |
| `EMAIL_VERIFIED` | `Verified` |
| `EMAIL_UNVERIFIED` | `Not verified yet` |
| `verifyBanner(email)` | `Verify your email — we sent a link to {email}` |
| `RESEND` | `Resend` |
| `RESEND_SENT` | `Sent. Open the link in the mail; it opens taldro in your browser.` |
| `CHANGE_EMAIL` | `Change email` |
| `NEW_EMAIL_LABEL` | `New email address` |
| `CURRENT_PASSWORD_LABEL` | `Current password` |
| `CHANGE_EMAIL_SUBMIT` | `Send confirmation` |
| `changeEmailSent(email)` | `Check {email} for the confirmation link. Your address changes only when you open it.` |
| `EMAIL_TAKEN` | `That address already has an account.` |
| `EMAIL_SAME` | `That is already your address.` |
| `EMAIL_INVALID` | `That does not look like an email address.` |
| `PASSWORD_WRONG` | `That password is wrong` |
| `MAIL_OFF` | `This server does not send mail.` |
| `rateLimited(null)` | `Too many tries. Wait a minute and try again.` |
| `rateLimited(1)` | `Too many tries. Try again in 1 second.` |
| `rateLimited(n)` | `Too many tries. Try again in {n} seconds.` |
| `NO_CONNECTION` | `No connection` |
| `TIMEOUT` | `The server took too long` |
| `SIGNED_OUT` | `You are signed out. Sign in again.` |
| `SOMETHING_WENT_WRONG` | `Something went wrong` |
| `TOKENS_HEADING` | `Devices and tokens` |
| `TOKENS_INTRO` | `A sign-in is a device. An API token is a named key for a script; it acts as you.` |
| `BADGE_THIS_DEVICE` | `This device` |
| `BADGE_API_TOKEN` | `API token` |
| `BADGE_READ_ONLY` | `read-only` |
| `EXPIRES_NEVER` | `never expires` |
| `CREATE_TOKEN` | `Create token` |
| `TOKEN_NAME_LABEL` | `Name` |
| `TOKEN_EXPIRY_LABEL` | `Expires` |
| `EXPIRY_NEVER` | `Never` |
| `EXPIRY_30` | `30 days` |
| `EXPIRY_90` | `90 days` |
| `EXPIRY_365` | `1 year` |
| `READ_ONLY_LABEL` | `Read-only` |
| `READ_ONLY_HELP` | `A read-only token can look at everything and change nothing.` |
| `TOKEN_CREATED` | `Copy it now. This is the only time it is shown.` |
| `COPY` | `Copy` |
| `COPIED` | `Copied` |
| `TOKEN_DONE` | `Done` |
| `TOKEN_NAME_REQUIRED` | `Give the token a name.` |
| `TOKEN_NAME_TAKEN` | `You already have a token with that name.` |
| `SESSION_REQUIRED` | `Only a signed-in device can create a token.` |
| `REVOKE` | `Revoke` |
| `SIGN_OUT` | `Sign out` |

`BADGE_THIS_DEVICE`, `REVOKE` and `SIGN_OUT` are today's literals in `SettingsScreen.kt`, moved into the object unchanged; `CURRENT_PASSWORD_LABEL` is today's literal in the password block, and the password block is switched to read it so the two password fields cannot drift apart.

---

## Coordinator rulings — these win over the task text below

*(The planner left this section for the coordinator. 2026-09-18.)*

1. **The web's wording is the reference** (the spec says so, and the two plans were written in parallel and
   drifted). Wherever a concept exists on both clients, `AuthCopy` carries the web's string, character for
   character, taken from the *Exact copy* table of `2026-09-18-auth-screens-web.md` and, once it exists, from
   `ui/web/src/auth/copy.ts`. This overrides this plan's own table and every literal in its tests. The mapping:

   | This plan's constant | Use the web's |
   |---|---|
   | `FORGOT_BODY` | `FORGOT_BODY` |
   | `FORGOT_SENT` | `MAIL_ON_ITS_WAY` (already identical) |
   | `INVITE_REQUIRED_NOTE`, `INVITE_OPTIONAL_NOTE`, `REGISTRATION_CLOSED` | `INVITE_REQUIRED`, `INVITE_OPTIONAL`, `REGISTRATION_CLOSED` |
   | `EMAIL_VERIFIED`, `EMAIL_UNVERIFIED` | `EMAIL_CONFIRMED` ("Confirmed"), `EMAIL_UNCONFIRMED` ("Not confirmed yet") |
   | `RESEND_SENT` | `RESEND_DONE`; `LINK_OPENS_IN_BROWSER` stays a separate second line on Android |
   | `CHANGE_EMAIL_SUBMIT` | the button reads `CHANGE_EMAIL` ("Change email") |
   | `changeEmailSent(email)` | `changeEmailSent` ("Check {email} for a link. Your address changes when you open it.") |
   | `CURRENT_PASSWORD_LABEL` (on the email block) | `EMAIL_PASSWORD_LABEL` ("Confirm with your password"), with `CHANGE_EMAIL_WHY` under it |
   | `EMAIL_TAKEN`, `PASSWORD_WRONG`, `MAIL_OFF` | `EMAIL_TAKEN`, `WRONG_PASSWORD`, `MAIL_OFF` |
   | `rateLimited(n)` | two sentences as on the web: `mailRateLimited` for a resend or change-email cooldown, `tooManyAttempts` for the per-IP limit |
   | `TOKENS_INTRO`, `READ_ONLY_HELP` | `TOKENS_BODY`, `TOKEN_READ_ONLY_HELP` |
   | `BADGE_READ_ONLY` | "Read-only" (capital R) |
   | `EXPIRY_NEVER`, `EXPIRY_30`, `EXPIRY_90`, `EXPIRY_365` | "never", "in 30 days", "in 90 days", "in a year" |
   | `COPIED` | "Token copied."; add `COPY_FAILED` with the web's sentence |
   | (missing) | add `TOKEN_READ_ONLY_REFUSED` with the web's sentence for 403 `token_read_only` |

   The one allowed difference is the platform's own noun: where the web says "browser", Android says "device"
   (`SESSION_REQUIRED`). Strings that exist only on Android (`FORGOT_BACK`, `LINK_OPENS_IN_BROWSER`, the register
   toggle, the existing connection and timeout lines) stay as this plan has them.
2. **`ServerCapabilities` lives in `app/shared/src/commonMain/kotlin/com/taldro/app/net/`**, as this plan says. The
   AI slice's Android plan names `…/ai/ServerCapabilities.kt`; the same lane builds both and creates the file in
   `net/` from the start, carrying both the `ai` and the `auth` half.
3. **This plan runs after the AI slice on the same lane**, never beside it: both change `SettingsScreen`,
   `SettingsViewModel`, `TaldroNavHost` and the capability seam.

## Global Constraints

- **The API is already on `main`.** Before Task 1, confirm on `main`: `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/apis/AuthApi.kt` has `forgot`, `reset`, `verify`; `apis/AccountApi.kt` has `changeEmail`, `resendVerification`, `createToken`, `listTokens`, `revokeToken`; `apis/ServerApi.kt` has `serverInfo`; `models/ServerInfo.kt`, `models/Registration.kt`, `models/TokenKind.kt`, `models/CreateTokenRequest.kt`, `models/CreatedTokenDto.kt`, `models/ForgotRequest.kt`, `models/ChangeEmailRequest.kt` exist; `models/TokenDto.kt` carries `kind`, `expiresAt`, `readOnly`; `models/UserDto.kt` carries `emailVerifiedAt`. One command: `git grep -n "fun forgot\|fun changeEmail\|fun createToken\|fun serverInfo\|emailVerifiedAt\|val readOnly" origin/main -- app/shared/src/commonMain/kotlin/com/taldro/app/api/generated`. **This plan never runs `mise run app:client` and never edits a generated file.**
- The generated shapes this plan consumes, exactly as they are on `main`:
  - `ServerApi.serverInfo(): HttpResponse<ServerInfo>`; `ServerInfo(email: Boolean, registration: Registration, version: String)`; `Registration.OPEN` / `Registration.INVITE`.
  - `AuthApi.forgot(forgotRequest: ForgotRequest): HttpResponse<Unit>`; `ForgotRequest(email: String)`.
  - `AccountApi.resendVerification(): HttpResponse<Unit>`.
  - `AccountApi.changeEmail(changeEmailRequest: ChangeEmailRequest): HttpResponse<Unit>`; `ChangeEmailRequest(currentPassword: String, newEmail: String)`.
  - `AccountApi.createToken(createTokenRequest: CreateTokenRequest): HttpResponse<CreatedTokenDto>`; `CreateTokenRequest(name: String, expiresInDays: Long? = null, readOnly: Boolean? = null)`; `CreatedTokenDto(createdAt, id, kind, name, readOnly, token, expiresAt)`.
  - `TokenDto(createdAt, current, id, name, expiresAt: Instant?, kind: TokenKind?, lastUsedAt: Instant?, readOnly: Boolean?)` — the last four are nullable in the document, so the app treats an absent `kind` as `SESSION` and an absent `readOnly` as `false`.
  - `UserDto.emailVerifiedAt: Instant?` — `null` until the link is used; always set on a server without mail.
  - Errors, from `api/src/error.rs` and `api/openapi.json`: `403 forbidden` + `details.reason` `registration_closed` | `session_required` | `token_read_only`; `409 email_taken`; `409 token_name_taken` (+ `details.reason` the same string); `410 gone` + `details.reason` `token_expired` | `token_used`; `410 invite_expired`; `429 rate_limited` + `details.retry_after_seconds`; `503 unavailable` + `details.reason` `email_disabled`; `401 unauthorized` + `details.reason` `token_expired`.
- **Nothing heavy runs on the workstation.** Every Gradle gate runs on the build host: `git push`, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`, and read the `EXIT=` line. Only `git`, `gh` and editors run locally.
- **Emulator runs take the build host exclusively and one at a time.** `app/e2e/run.sh` takes `/tmp/taldro-e2e.lock` itself — **never wrap it in `flock`**, that deadlocks silently for the whole timeout (see the block comment at the top of `app/e2e/run.sh`). A bare `connectedDebugAndroidTest` is not run in this plan: every instrumented step goes through `run.sh`, which boots the AVD, installs and runs the whole instrumented suite as its step 2. A lane may `adb kill-server` only for a hang it can see is its own run.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Never copy a tree back from the build host — the only binaries that come back are the ten named screenshot PNGs, base64 through `w0-build`'s stdout. Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only `app/` and `docs/` paths and no `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/` file.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and quotes the assertion text it must break; the PR body says which mutations were run.
- **Android and web say the same words.** Every string a person can read on these surfaces lives in `com.taldro.app.auth.AuthCopy` and nowhere else; the web lane ships the identical strings from its own copy file. The *Exact copy* table above is the diff surface.
- **The secret is never logged.** `TokenSecret` is a value class whose `toString()` cannot print it, because `SettingsUiState` and `TokensUiState` are `data class`es and a crash dump, a Compose inspector or a stray `println` prints those. `TaldroClient` installs Ktor `Logging` at `LogLevel.INFO` in debug builds, which logs the request line and the status and no body — that stays as it is, and the value class is what makes the rule hold whatever anyone adds later.
- **iOS is parked.** The shared code must compile for the Apple targets — `:shared:compileKotlinIosArm64` and `:shared:compileKotlinIosSimulatorArm64`, which CI's `app` job runs and `mise run app:check` does not, so every gate step names them explicitly beside `mise run app:check`. The one new `expect` (`SecureSurface`) gets its `iosMain` actual. No simulator is booted and no iOS flow is added.
- Test tags follow `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`: `<screen>.<element>[.<qualifier>]`, lower camel after the dot, every constant appended to `Tags.all` (`TagsTest.everyConstantFollowsTheConvention` and `noConstantIsDuplicated` are the gate), qualified tags built by functions and left out of `all`.
- Design tokens and components only: `ui/theme/Color.kt`, `ExtendedColors.kt`, `Type.kt`, and the components in `ui/components/` — `ErrorBanner`, `HoldToConfirm`, `ScreenHeader`, `ThumbBar`, `PRIMARY_TARGET_DP` (56) / `SECONDARY_TARGET_DP` (48) / `COMPACT_TARGET_DP` (34). No new colour is invented; state is never carried by colour alone — every badge is a word.
- PRs against `main`, conventional titles, squash merge, merge gate `gh pr checks <url> --watch --fail-fast` in the foreground. Four PRs, each leaving `main` green.

---

## Which auth surfaces the app gets, and which deliberately stay on the web

The spec's *Clients* section gives the web five pages and the app four surfaces. These are the five the mails and the API can reach, read before anything was designed:

| Surface | Where it lives | In the app? |
|---|---|---|
| **Forgot password** — address in, one uniform sentence out | Sign-in screen, third mode beside sign-in and register | **Yes.** `POST /auth/forgot`. Hidden entirely when `GET /server` says `email: false`. |
| **Register** — invite code required or offered per `registration` | Sign-in screen, register mode | **Yes.** The mode decides whether the code field is required and which explanatory line stands under it. |
| **Account** — address, verified state, **Resend**, **Change email**, the banner | Settings › *Your account*, and a banner on Home | **Yes.** `POST /me/verification/resend`, `POST /me/email`. |
| **Devices and tokens** — the list with kind / expiry / read-only, **Create token**, the secret once | Settings › *Devices and tokens* | **Yes.** `GET/POST/DELETE /me/tokens`. |
| **`/reset?token=…` and `/verify?token=…`** — the pages the three mails link to | `TALDRO_PUBLIC_UI_URL` in the browser | **No.** See below. |

**The mailed links open the web page, and the app claims no app-link path for them.** Four reasons, in order of weight:

1. The spec puts it in *Non-goals*, as an owner decision: *"Deep links from a mail into the Android app. Links open the web app; it works on every device."* The spec's Android list says the same thing in the Account bullet: *"the confirmation link opens the web page in the browser"*.
2. **Android claims nothing today.** `app/androidApp/src/main/AndroidManifest.xml` has exactly two intent filters — `MAIN`/`LAUNCHER` and `android.nfc.action.TECH_DISCOVERED` — and no `https` filter at all; the only URL the app answers is the debug scheme `taldro-debug://scan` (`app/androidApp/src/debug/AndroidManifest.xml`). `ui/server` serves `/.well-known/apple-app-site-association` with the single component `/t/*` (`ui/server/src/assets.rs`, pinned by `ui/server/tests/aasa.rs`) and serves **no** `/.well-known/assetlinks.json` at all. Making `/verify` and `/reset` open the app would mean a new UI-server route carrying the release signing certificate's SHA-256 and a widening of the claimed pattern — `ui/` and `deploy/` work, which this lane's PR diff is not allowed to contain.
3. **Widening the verified paths would hurt the case the reset exists for.** A phone *without* taldro installed is unaffected either way: the browser opens the page, which is what it does today. A phone *with* taldro installed would have `/reset?token=…` handed to the app by the OS — and a password reset is precisely the moment when the app cannot help, because the person cannot sign in. They would land in an app that has no reset form and no session, having been taken out of the browser that could have finished the job. The same link opened on a desktop still works, which is the asymmetry that makes the bug hard to see and easy to ship.
4. **Nothing is lost.** The three surfaces the app does own are the three that need a session or a keyboard on the phone. The app's job at the link is to hand off cleanly, and it says so: `AuthCopy.LINK_OPENS_IN_BROWSER` — *"The link opens taldro in your browser."* — stands under the forgot confirmation, under a **Resend** and under a **Change email**.

`/t/*` therefore stays the only pattern any taldro client claims, on either platform, and `ui/server/tests/aasa.rs` keeps passing untouched.

**Consequence for the error table.** `410 gone` (`token_expired` / `token_used`) and `409 email_taken` on `POST /auth/verify` are answers only the web can receive. Task 1 maps `gone` anyway, and *only* maps it: the parser's job is to turn the API's code into a named error rather than into `TaldroError.Server`, whose `code` renders the word "server" on every `*.errorCode` node — the exact hole `NotFound.reason` and `NumberRetired` were added to close. It is mapped, tested and rendered nowhere, and that is stated in the PR body so nobody looks for the screen.

---

## Decided questions

Where the spec and the API as built differ, the API wins. These are the differences and the calls made on them.

1. **Verify and reset stay on the web** (see the section above). The spec's *Non-goals* already said so; this plan adds the technical argument and the promise not to widen `/t/*`.
2. **`registration: open` now means "a Home of your own", not "as today".** `api/src/auth/handlers.rs` resolves `(None, Registration::Open) => create_home(...)` with the comment *"Read literally, the design's `open`: as today would make the two modes differ only in the status of one refusal… Accepted by the owner, 2026-09-16."* So on an `open` server the invite code is genuinely optional and registering without one is a supported path, which is why the toggle reads **Create an account** there and **Have an invite?** on an `invite` server.
3. **A missing invite code on an `invite` server is `403 forbidden` with `details.reason = "registration_closed"`, not a `422` on the `invite_code` field.** `SignInViewModel.inviteMessage` maps a 422 carrying an `invite_code` field to "Invite code needed" today; that arm is kept (an older API and a genuinely malformed code still produce it) and the 403 arm is added beside it.
4. **An empty instance always bootstraps, in both modes.** The API refuses `(None, Registration::Invite)` only when `count(users) > 0`. The app therefore never disables **Register** outright on an `invite` server — it requires a code and explains why, and a first user with no code gets the 403 sentence rather than a dead button. That is the one case where requiring the field locally would be wrong, so the field is required by the *button's enabled state* only when `registration == INVITE`, and the 403 is still mapped.
5. **`POST /me/tokens`'s 403 carries `details.reason = "session_required"`.** The spec names no reason. The app renders `AuthCopy.SESSION_REQUIRED`.
6. **`409 token_name_taken` carries both a `code` and a `details.reason` of the same string.** The app branches on the `code`, which is what `ErrorParser` already does for every other 409.
7. **`POST /auth/forgot` can answer `429`.** The spec says *"Always `202 accepted`… whether or not the address exists"*, and the handler's own doc says *"a cooldown that answered 429 here would say the address exists"* — but `state.ip_limiter.hit(&ip.0)?` runs **before** the address is even parsed, so the per-IP limiter can refuse the request without revealing anything. The app answers `429` with `AuthCopy.rateLimited(...)` and `202` with `AuthCopy.FORGOT_SENT`, and never with anything in between.
8. **`POST /auth/forgot` can answer `503 unavailable` with `details.reason = "email_disabled"`** — the first line of the handler. That is only reachable when the capability is stale (the operator turned mail off since the app asked), so the app maps it (`AuthCopy.MAIL_OFF`) rather than assuming the hidden button is enough.
9. **`POST /me/email` answers `401 invalid_credentials` for a wrong password and `422` on `new_email` for a malformed one or for the account's own address.** The app refuses *its own* address locally, before any request: the check is a string comparison the client can make, and spending an argon2 run and a mail slot to be told something the app already knows is waste. The remaining `422` on `new_email` therefore renders `AuthCopy.EMAIL_INVALID`.
10. **`401 unauthorized` with `details.reason = "token_expired"` is not mapped.** The app's own bearer is a `session` token, which the API never gives an `expires_at`; an expired-token 401 is unreachable from this client and `Session`'s existing `onUnauthorized` sign-out is the right answer to every 401 it can see. `Unauthorized` gains no `reason` field.
11. **`403 forbidden` with `details.reason = "token_read_only"` is mapped but has no screen either.** The app never authenticates with an API token; the reason is carried on `Forbidden.reason` because that field is being added anyway for `registration_closed` and `session_required`, and a reason that is parsed costs nothing while a reason that is dropped costs a reparse later.
12. **`TokenDto.kind`, `expiresAt`, `lastUsedAt` and `readOnly` are nullable in the document** while the API always sends the first and the last. The app reads an absent `kind` as `TokenKind.SESSION` and an absent `readOnly` as `false` — the values the migration defaulted the existing rows to — so a server one release behind renders as it did before rather than as a blank row.
13. **`expires_in_days` is bounded 1…3650 by the schema.** The app offers four presets (never / 30 / 90 / 365) and sends nothing else, so the bound cannot be reached from the app; a `422` on the field is still rendered, because the API is the authority.
14. **The unverified banner lives on Home, not on every screen.** The web's *"verification banner on every page"* is a layout the app does not have — it has one never-popped base (`ScanRoute` → `HomeScreen`) that every other destination is pushed over. The banner sits there and in Settings › *Your account*, which is the app's equivalent of "you cannot miss it", and both read the same `Verification` object.
15. **The token block moves to its own view model.** `SettingsViewModel.kt` is 677 lines; detekt's `LargeClass` (default threshold 600, `maxIssues: 0`) would refuse the additions. `TokensViewModel` takes the list, the revoke and the create; the one call that crossed the boundary — `savePassword`'s refetch, because the server revoked every other token — becomes `SettingsEvent.TokensStale`, which `SettingsScreen` forwards.

---

## File structure

Every path is relative to the repository root.

**Created**

- `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCapability.kt` — `AuthCapability`, `ServerInfo.toAuthCapability()`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt` — the `GET /api/v1/server` seam. **Only when the AI lane has not already created it under `com/taldro/app/ai/`; see Task 1 Step 0.**
- `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt` — every word, and the four failure mappers.
- `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Verification.kt` — `VerificationState`, `Verification`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/auth/TokenSecret.kt` — the value class that cannot print itself.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/TokenLine.kt` — `tokenBadges`, `tokenSubtitle`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/TokensViewModel.kt` — the list, the revoke and the create.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/VerificationBanner.kt`
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/EmailBlock.kt`
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/TokensBlock.kt`
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SecureSurface.kt` — `expect fun SecureSurface()`.
- `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SecureSurface.android.kt` — `FLAG_SECURE`.
- `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SecureSurface.ios.kt` — the documented no-op.
- `app/shared/src/commonTest/kotlin/com/taldro/app/net/ServerCapabilitiesTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/auth/AuthCopyTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/auth/VerificationTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInForgotTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsEmailTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/TokensViewModelTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/TokenLineTest.kt`
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SignInAuthSurfacesTest.kt`
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AccountEmailTest.kt`
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/TokensBlockTest.kt`
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SecureSurfaceTest.kt`
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AuthShotsTest.kt`
- `app/e2e/flows/16-forgot-password.yaml`, `app/e2e/flows/17-api-token.yaml`
- `docs/brand/screenshots/android-signin-forgot-{light,dark}.png`, `android-signin-invite-{light,dark}.png`, `android-account-email-{light,dark}.png`, `android-tokens-{light,dark}.png`, `android-token-secret-{light,dark}.png`

**Modified**

- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt` — `Forbidden.reason`, `Server.reason`, `Gone`, `TokenNameTaken`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt` — the four arms.
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt` — `GeneratedApis.server`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` — `capabilities`, `verification`, `tokensViewModel()`, the two view-model factories.
- `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Session.kt` — `refreshUser()`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt` — `forgot`, `resendVerification`, `changeEmail`, `createToken`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt` — `SignInMode`, the capability, forgot.
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt` — the email block; the token block removed.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt`
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt`, `ui/screens/ScanScreen.kt`, `ui/nav/TaldroNavHost.kt` — the banner and the second view model.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` — the new tags.
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt` — `GET /server`, `POST /auth/forgot`, the anonymous list.
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt` — `tokenBody` gains three fields; `createdTokenBody`.
- `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`, `vm/SignInViewModelTest.kt`, `vm/SettingsViewModelTest.kt`, `ui/TagsTest.kt` — appended or adjusted.
- `app/e2e/seed.sh`, `app/e2e/run.sh` — `E2E_SERVER_EMAIL`, `E2E_REGISTRATION`, the usage text.
- `docs/brand/validation.md` — the new captures.

## Conventions for every task

- **Branches:** Tasks 1–2 → `feat/app-server-capability-and-auth-copy` (PR 1). Tasks 3–4 → `feat/app-forgot-password-and-registration-mode` (PR 2). Tasks 5–6 → `feat/app-account-email-and-verification` (PR 3). Tasks 7–9 → `feat/app-api-tokens-and-e2e` (PR 4). Task 10 is the gate. Start a PR's first task with `git switch main && git pull && git switch -c <branch>`; a continuing task stays on the branch.
- **TDD exactly as written:** the failing test first, run it on the build host and see it fail for the stated reason, implement, run again, then the mutation, then the commit. Test code here is complete; adjust only what does not compile.
- **Unit tests:** `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'` after `git push`.
- **Instrumented tests and flows:** `w0-build <branch> 'app/e2e/run.sh --flows <n>; echo "EXIT=$?"'` — `run.sh` boots the AVD, installs, runs the whole instrumented suite, then the named flow. One at a time on the host; never under `flock`.
- **Lint and the Apple compile:** `w0-build <branch> 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'`.
- Doc comments in this codebase explain *why*, at length, and name the defect they prevent. Keep that voice.

---

## Task 1: `GET /server`, the auth capability, and the four error shapes

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCapability.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt` *(conditional, see Step 0)*, `app/shared/src/commonTest/kotlin/com/taldro/app/net/ServerCapabilitiesTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt` (append), `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt`
- Branch: `feat/app-server-capability-and-auth-copy` — **opens PR 1**

**Interfaces:**
- Produces `com.taldro.app.auth.AuthCapability(val email: Boolean, val registration: Registration?)` with `AuthCapability.UNKNOWN`, and `fun ServerInfo.toAuthCapability(): AuthCapability`.
- Produces `class ServerCapabilities(client: TaldroClient, baseUrl: BaseUrl)` with `val auth: StateFlow<AuthCapability>` and `suspend fun refresh(force: Boolean = false)`.
- Produces `AppGraph.capabilities: ServerCapabilities`.
- Produces `TaldroError.Forbidden(status, message, requestId, reason: String? = null)`, `TaldroError.Server(status, message, requestId, reason: String? = null)`, `TaldroError.Gone(reason: String?, status, message, requestId)`, `TaldroError.TokenNameTaken(status, message, requestId)`.
- Produces `GeneratedApis.server: ServerApi`.
- Produces `FakeTaldroServer.setServer(registration: String, email: Boolean)`.
- Consumes the generated `ServerApi.serverInfo()`, `ServerInfo`, `Registration`.

- [ ] **Step 0: Decide where `ServerCapabilities` lives**

Run: `git switch main && git pull && git switch -c feat/app-server-capability-and-auth-copy`, then

```bash
git grep -ln "class ServerCapabilities" -- app/shared/src/commonMain
git grep -n "val server: ServerApi" -- app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt
git grep -n "val reason: String? = null" -- app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt
```

- No `ServerCapabilities` anywhere → **branch A**: create `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt` exactly as Step 3 writes it.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/ServerCapabilities.kt` exists (the AI lane landed first) → **branch B**: do **not** move it. Add the four members Step 3 marks `// branch B: add to the existing class` to that file, change the test's import to `com.taldro.app.ai.ServerCapabilities`, and leave the AI lane's `ai` property, its KDoc and its tests untouched.
- `GeneratedApis.server` present → skip that hunk of Step 3. `TaldroError.Forbidden` already carrying a `reason` → skip that hunk and the matching `ErrorParser` arm, and drop `a_forbidden_keeps_the_reason_the_auth_routes_send` from Step 1 (the AI lane's own case already covers the field; keep the two auth reasons as extra assertions appended to *its* case).

Record the branch taken in the PR body. Nothing else in this plan changes between A and B.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/net/ServerCapabilitiesTest.kt`:

```kotlin
package com.taldro.app.net

import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCapability
import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `GET /api/v1/server` is the route that decides which auth controls exist at all. These tests are about
 * the seam, not about a screen: what it publishes before anybody asks, when it asks again, and what it
 * does when it cannot ask.
 */
class ServerCapabilitiesTest {
    private lateinit var sh: TestGraph

    @AfterTest
    fun tearDown() {
        if (::sh.isInitialized) sh.close()
    }

    /**
     * Before anything is asked the app holds [AuthCapability.UNKNOWN], and that is not a placeholder: it is
     * the state in which "Forgot password?" is composed nowhere and the invite field is optional -- which is
     * exactly the screen this app shipped before this plan. A default of `email = true` would draw a link
     * that answers 503.
     * Mutation: start `mutableAuth` at `AuthCapability(email = true, registration = null)` -> the first
     * assertion fails.
     */
    @Test
    fun nothing_is_offered_before_the_server_has_been_asked() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            assertEquals(AuthCapability.UNKNOWN, sh.graph.capabilities.auth.value)
            assertTrue(sh.server.calls().isEmpty(), "asking is explicit; construction asks nothing")
        }

    /**
     * The document's three values become the two the app uses. `version` is deliberately dropped: Settings
     * renders the APP's version, and a second version string on the same screen is a question, not an answer.
     * Mutation: read `email = false` in `toAuthCapability` -> the `email` assertion fails.
     */
    @Test
    fun the_server_document_becomes_the_capability() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.server.setServer(registration = "invite", email = true)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertEquals(
                AuthCapability(email = true, registration = Registration.INVITE),
                sh.graph.capabilities.auth.value,
            )
        }

    /**
     * A second screen on the same server does not ask again -- the answer is configuration, and one anonymous
     * round trip per origin is the budget. `force` is for the server field on sign-in, which is where a person
     * points the app somewhere new.
     * Mutation: drop the `origin == asked` guard -> `assertEquals(1, ...)` reads 2.
     */
    @Test
    fun the_same_origin_is_asked_once_and_force_asks_again() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertEquals(1, sh.server.calls().count { it == "GET /server" })
            sh.graph.capabilities.refresh(force = true)
            advanceUntilIdle()
            assertEquals(2, sh.server.calls().count { it == "GET /server" })
        }

    /**
     * With no origin there is nothing to ask. `BaseUrl` starts empty, and a request to a relative URL from a
     * cold start would be the one request `LastBaseUrlTest` asserts a session-less boot never makes.
     * Mutation: remove `if (origin.isEmpty()) return` -> `assertTrue(sh.server.calls().isEmpty())` fails.
     */
    @Test
    fun an_empty_origin_is_not_asked_at_all() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.graph.capabilities.refresh(force = true)
            advanceUntilIdle()
            assertTrue(sh.server.calls().isEmpty(), "there is no server to ask yet")
        }

    /**
     * A server that cannot be asked offers nothing. Not an error banner, not a retry loop, and above all not a
     * remembered "yes" from the last server: the safe half of "hide what the server cannot do" is the half
     * that has to hold when the network is the thing that is missing. `asked` is cleared with it, so the next
     * attempt is a real one.
     * Mutation: leave `mutableAuth.value` alone in the `Err` arm -> the second assertion still reads `email = true`.
     */
    @Test
    fun a_server_that_cannot_be_asked_offers_nothing() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.server.setServer(registration = "open", email = true)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertTrue(sh.graph.capabilities.auth.value.email)
            sh.server.failNetwork("GET", "/server")
            sh.graph.capabilities.refresh(force = true)
            advanceUntilIdle()
            assertEquals(AuthCapability.UNKNOWN, sh.graph.capabilities.auth.value)
        }
}
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`:

```kotlin
    /**
     * Three of the API's 403s differ only in `details.reason` (`api/src/error.rs`: `RegistrationClosed`,
     * `SessionRequired`, `TokenReadOnly` all answer `forbidden`). Without the field a client can say "you may
     * not" and nothing more, and "this server is invite-only" is the one 403 in this app a person can act on.
     * Mutation: drop `reason = details.string("reason")` from the `"forbidden"` arm -> the first
     * `assertEquals("registration_closed", ...)` fails.
     */
    @Test
    fun a_forbidden_keeps_the_reason_the_auth_routes_send() {
        val closed =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"registration_closed"}"""), null)
        assertIs<TaldroError.Forbidden>(closed)
        assertEquals("registration_closed", closed.reason)
        val session =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"session_required"}"""), null)
        assertEquals("session_required", assertIs<TaldroError.Forbidden>(session).reason)
        val readOnly =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"token_read_only"}"""), null)
        assertEquals("token_read_only", assertIs<TaldroError.Forbidden>(readOnly).reason)
        assertNull(assertIs<TaldroError.Forbidden>(ErrorParser.parse(403, envelope("forbidden", "no"), null)).reason)
    }

    /**
     * `503 unavailable` is two different facts sharing one code: "this server sends no mail" and "the database
     * is at capacity". Only `details.reason` tells them apart, and only the first is something to say out loud
     * -- the second is a wait. `Server` keeps its status and its `code`, so nothing that already matches on
     * `TaldroError.Server` changes behaviour; the reason is a new, defaulted field beside them.
     * Mutation: remove the `"unavailable"` arm -> `assertEquals("email_disabled", ...)` reads null.
     */
    @Test
    fun an_unavailable_keeps_the_reason_that_says_mail_is_off() {
        val off = ErrorParser.parse(503, envelope("unavailable", "no mail", """{"reason":"email_disabled"}"""), null)
        assertIs<TaldroError.Server>(off)
        assertEquals("email_disabled", off.reason)
        assertEquals("unavailable", off.code)
        val busy = ErrorParser.parse(503, envelope("unavailable", "at capacity"), null)
        assertNull(assertIs<TaldroError.Server>(busy).reason)
        assertEquals("unavailable", busy.code)
    }

    /**
     * `410 gone` is the reset and verify pages' answer for a link that expired or was already used. No screen
     * in THIS app can receive it -- the mails open the web (plan, "Which auth surfaces") -- and it is mapped
     * anyway: an unmapped code falls to `TaldroError.Server`, whose `code` renders the word "server" on every
     * `*.errorCode` node, which is the hole `NotFound.reason` and `NumberRetired` exist to close.
     * Mutation: remove the `"gone"` arm -> `assertIs<TaldroError.Gone>` fails with a `TaldroError.Server`.
     */
    @Test
    fun a_gone_keeps_the_reason_that_says_expired_or_used() {
        val expired = ErrorParser.parse(410, envelope("gone", "that link", """{"reason":"token_expired"}"""), null)
        assertIs<TaldroError.Gone>(expired)
        assertEquals("token_expired", expired.reason)
        assertEquals("gone", expired.code)
        val used = ErrorParser.parse(410, envelope("gone", "that link", """{"reason":"token_used"}"""), null)
        assertEquals("token_used", assertIs<TaldroError.Gone>(used).reason)
        // 410 invite_expired keeps its own variant: it is a different fact with a different sentence.
        assertIs<TaldroError.InviteExpired>(ErrorParser.parse(410, envelope("invite_expired", "used up"), null))
    }

    /**
     * `409 token_name_taken` is the only refusal `POST /me/tokens` has that a person can fix, and fixing it
     * means typing another name -- so it has to reach the name field rather than the screen's error line.
     * Mutation: remove the `"token_name_taken"` arm -> `assertIs<TaldroError.TokenNameTaken>` fails.
     */
    @Test
    fun a_token_name_taken_is_its_own_error() {
        val taken =
            ErrorParser.parse(409, envelope("token_name_taken", "in use", """{"reason":"token_name_taken"}"""), null)
        assertIs<TaldroError.TokenNameTaken>(taken)
        assertEquals("token_name_taken", taken.code)
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push -u origin feat/app-server-capability-and-auth-copy`, then

`w0-build feat/app-server-capability-and-auth-copy 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.net.*"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: capabilities`, `Unresolved reference: AuthCapability`, `Unresolved reference: setServer`, `Unresolved reference: Gone`, `Unresolved reference: TokenNameTaken`, and `Cannot access 'reason'` on `Forbidden` and on `Server`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCapability.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.api.generated.models.Registration
import com.taldro.app.api.generated.models.ServerInfo

/**
 * What `GET /api/v1/server` says this server's accounts can do, as the app uses it. Two values out of the
 * document's three: `version` is dropped because Settings already renders the APP's version, and two version
 * strings on one screen is a question rather than an answer.
 *
 * [UNKNOWN] is what the app holds before it has asked and after an ask that failed. It is deliberately the
 * SHYEST reading, not a neutral one: no mail means no "Forgot password?" and no "Resend", and a null
 * registration mode means the invite field is offered rather than required. That is precisely the sign-in
 * screen this app shipped before this plan, so "we have not asked yet" renders as "nothing new", which is the
 * only honest rendering of not knowing.
 */
data class AuthCapability(
    val email: Boolean,
    val registration: Registration?,
) {
    /** True only where the server SAID it is invite-only; an unanswered server never makes a field required. */
    val inviteRequired: Boolean get() = registration == Registration.INVITE

    companion object {
        val UNKNOWN: AuthCapability = AuthCapability(email = false, registration = null)
    }
}

fun ServerInfo.toAuthCapability(): AuthCapability =
    AuthCapability(email = email, registration = registration)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt` *(branch A; in branch B add the members marked below to the existing `com/taldro/app/ai/ServerCapabilities.kt` and create nothing)*:

```kotlin
package com.taldro.app.net

import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.toAuthCapability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * `GET /api/v1/server`, and what the app draws from it.
 *
 * The route is anonymous, so it works before a session exists as well as after, and it is asked EXPLICITLY --
 * by `SignInViewModel` when the server field settles, by `MainNavHost` once a session is composed, by
 * `SettingsViewModel` when Settings opens -- and never from `AppGraph.init`. `LastBaseUrlTest` asserts that a
 * boot with no session sends no request at all, and one fired at construction would break that for every test
 * in the suite as well as for every cold start of the app.
 *
 * [asked] is the ORIGIN the published answer is about, not a boolean: a sign-in against another server, or a
 * debug build pointed somewhere new, makes the answer stale without any caller noticing.
 *
 * This class is shared with the AI Android lane, which adds `ai: StateFlow<AiCapability>` beside [auth] and
 * one line to [refresh]. Whichever lane lands first owns the file and the second extends it in place; it is
 * never moved, because moving it would rewrite the other lane's plan text for no gain.
 */
class ServerCapabilities(
    private val client: TaldroClient,
    private val baseUrl: BaseUrl,
) {
    // branch B: add these two lines to the existing class
    private val mutableAuth = MutableStateFlow(AuthCapability.UNKNOWN)
    val auth: StateFlow<AuthCapability> = mutableAuth.asStateFlow()

    private var asked: String? = null

    /** [force] re-asks whatever was asked before: the sign-in server field is where a person points elsewhere. */
    suspend fun refresh(force: Boolean = false) {
        val origin = baseUrl.value.value
        // Nothing to ask. `BaseUrl` starts empty and stays empty until a stored origin, a launch extra or the
        // sign-in field names one.
        if (origin.isEmpty()) return
        if (!force && origin == asked) return
        when (val result = client.call(auth = false) { server.serverInfo() }) {
            is ApiResult.Ok -> {
                // branch B: add this line beside the existing `mutable.value = result.value.ai.toCapability()`
                mutableAuth.value = result.value.toAuthCapability()
                asked = origin
            }
            // Nothing drawn, nothing reported, nothing remembered. There is no screen for "the server did not
            // say whether it sends mail", and the honest rendering of not knowing is the rendering of no.
            is ApiResult.Err -> {
                // branch B: add this line beside the existing `mutable.value = AiCapability.NONE`
                mutableAuth.value = AuthCapability.UNKNOWN
                asked = null
            }
        }
    }
}
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, import `com.taldro.app.api.generated.apis.ServerApi` and add to `GeneratedApis`, beside `auth` and `account` *(skip if the AI lane already added it)*:

```kotlin
    /** `GET /api/v1/server`, anonymous: `ServerCapabilities` is its only caller (`auth = false`). */
    val server: ServerApi get() = ServerApi(baseUrl(), http)
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`, `Forbidden` and `Server` each gain a defaulted last field, and two variants are added:

```kotlin
    data class Forbidden(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
        /**
         * `details.reason`. Three of the API's 403s share the `forbidden` code and differ only here
         * (`api/src/error.rs`): `registration_closed` when an invite-only server refuses a registration with no
         * code, `session_required` when an API token tries to mint a token, `token_read_only` when a read-only
         * token attempts anything but GET or HEAD. The first is the one 403 in this app a person can act on.
         * Last, with a default, so every existing positional construction still reads.
         */
        val reason: String? = null,
    ) : TaldroError {
        override val code: String get() = "forbidden"
    }
```

```kotlin
    /**
     * `410 gone`: a mail link that expired (`token_expired`) or was already used (`token_used`). No surface in
     * the Android app can receive this -- the three mails link to the web (`api/src/mail/link.rs`) and this app
     * claims no app-link path for `/verify` or `/reset`. It is named anyway, because an unmapped code becomes
     * `Server`, whose `code` is the word "server", and that is what every `*.errorCode` node would render.
     */
    data class Gone(
        val reason: String?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "gone"
    }

    /** `409 token_name_taken`: the account already has an API token with this name (names are unique per user). */
    data class TokenNameTaken(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "token_name_taken"
    }
```

```kotlin
    /** 500 `internal`, 503 `unavailable`, an unknown code and an unparsable body. */
    data class Server(
        override val status: Int,
        override val message: String,
        override val requestId: String?,
        /**
         * `details.reason` on a 503. `unavailable` is two facts under one code: `email_disabled` -- this server
         * sends no mail, which is a sentence worth saying -- and the database or the password-hash budget being
         * at capacity, which is a wait. Only this field separates them. Defaulted and last so that every `is
         * TaldroError.Server` branch in the app keeps matching exactly what it matched before.
         */
        val reason: String? = null,
    ) : TaldroError {
        override val code: String
            get() =
                when (status) {
                    500 -> "internal"
                    503 -> "unavailable"
                    else -> "server"
                }
    }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt`, the `"forbidden"` arm is replaced and three arms are added inside the same `when`:

```kotlin
            "forbidden" -> TaldroError.Forbidden(status, message, id, reason = details.string("reason"))
            "gone" -> TaldroError.Gone(details.string("reason"), status, message, id)
            "token_name_taken" -> TaldroError.TokenNameTaken(status, message, id)
            "unavailable" -> TaldroError.Server(status, message, id, reason = details.string("reason"))
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, after `val client`:

```kotlin
    /**
     * What this server offers. Built here so one instance is shared by sign-in, the verification banner and
     * Settings; it asks nothing until somebody calls `refresh()` (see its KDoc for why that matters).
     */
    val capabilities: ServerCapabilities = ServerCapabilities(client, baseUrl)
```

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt`, the model learns the two anonymous routes this plan needs it to answer honestly. Add the field and the setter beside `retiredNumbers`:

```kotlin
    private var serverRegistration = "open"
    private var serverEmail = true

    /**
     * What `GET /server` answers. The default is the local compose stack: open registration with the mail sink
     * on. A test that wants a private instance, or one with no mail, says so in one line.
     */
    fun setServer(
        registration: String = serverRegistration,
        email: Boolean = serverEmail,
    ) {
        serverRegistration = registration
        serverEmail = email
    }

    private fun serverJson(): JsonObject =
        buildJsonObject {
            put("version", "0.11.0")
            put("registration", serverRegistration)
            put("email", serverEmail)
        }
```

extend the `anonymous` predicate in `route`:

```kotlin
        val anonymous =
            (s.size == 2 && s[0] == "auth" && (s[1] == "register" || s[1] == "login" || s[1] == "forgot")) ||
                s == listOf("server") ||
                (req.method == "GET" && s.size == 2 && s[0] == "invites")
```

and add the two arms at the head of the `when`, above `s == listOf("auth", "register")`:

```kotlin
            s == listOf("server") && req.method == "GET" ->
                json(HttpStatusCode.OK, serverJson(), req.requestId)
            // The uniform answer IS the rule (design, "Password reset"): 202 whether or not the address has an
            // account, is verified, or was even parsable. A fake that answered 404 for an unknown address
            // would let a client ship the leak this endpoint exists to prevent. A test that wants the 429 or
            // the 503 registers a `fail(...)` for them.
            s == listOf("auth", "forgot") && req.method == "POST" ->
                json(HttpStatusCode.Accepted, null, req.requestId)
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-server-capability-and-auth-copy 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.net.*"; echo "EXIT=$?"'`

Expected: `EXIT=0`, the five `ServerCapabilitiesTest` cases and the whole of `ErrorParserTest` green, `TaldroClientTest` and `LastBaseUrlTest` still green.

- [ ] **Step 5: The mutations**

Run each, see red, revert.

1. Start `ServerCapabilities.mutableAuth` at `AuthCapability(email = true, registration = null)` → `nothing_is_offered_before_the_server_has_been_asked` fails on `assertEquals(AuthCapability.UNKNOWN, sh.graph.capabilities.auth.value)`.
2. Drop the `origin == asked` guard in `refresh` → `the_same_origin_is_asked_once_and_force_asks_again` fails on `assertEquals(1, sh.server.calls().count { it == "GET /server" })`.
3. Remove `if (origin.isEmpty()) return` → `an_empty_origin_is_not_asked_at_all` fails on `assertTrue(sh.server.calls().isEmpty(), "there is no server to ask yet")`.
4. Leave `mutableAuth.value` alone in `refresh`'s `Err` arm → `a_server_that_cannot_be_asked_offers_nothing` fails on `assertEquals(AuthCapability.UNKNOWN, sh.graph.capabilities.auth.value)`.
5. Remove `reason = details.string("reason")` from the `"forbidden"` arm → `a_forbidden_keeps_the_reason_the_auth_routes_send` fails on `assertEquals("registration_closed", closed.reason)`.
6. Remove the `"unavailable"` arm → `an_unavailable_keeps_the_reason_that_says_mail_is_off` fails on `assertEquals("email_disabled", off.reason)`.
7. Remove the `"gone"` arm → `a_gone_keeps_the_reason_that_says_expired_or_used` fails on `assertIs<TaldroError.Gone>(expired)`.
8. Remove the `"token_name_taken"` arm → `a_token_name_taken_is_its_own_error` fails on `assertIs<TaldroError.TokenNameTaken>(taken)`.
9. Make the fake's `/auth/forgot` arm answer `notFound("user", req.requestId)` → `ServerCapabilitiesTest` stays green and Task 3's `an_unknown_address_gets_the_same_sentence_as_a_known_one` goes red; record this one as *deferred to Task 3*, and run it there.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCapability.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/net/ServerCapabilitiesTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt
git commit -m "feat(app): read the server's registration mode and mail setting, and name four auth errors"
```

*(In branch B the first path is omitted and `app/shared/src/commonMain/kotlin/com/taldro/app/ai/ServerCapabilities.kt` is staged in its place.)*

---

## Task 2: `AuthCopy` — every word, once

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/auth/AuthCopyTest.kt`
- Branch: `feat/app-server-capability-and-auth-copy` (continues Task 1)

**Interfaces:**
- Produces `object AuthCopy` with every constant of the *Exact copy* table, plus `fun verifyBanner(email: String): String`, `fun changeEmailSent(email: String): String`, `fun rateLimited(seconds: Long?): String`, `fun mailFailure(error: TaldroError): String`, `fun forgotFailure(error: TaldroError): String`, `fun changeEmailFailure(error: TaldroError): String`, `fun createTokenFailure(error: TaldroError): String`, and `const val REASON_EMAIL_DISABLED`, `REASON_REGISTRATION_CLOSED`, `REASON_SESSION_REQUIRED`.
- Consumes `TaldroError` and `TaldroError.Forbidden.reason` / `Server.reason` from Task 1.

- [ ] **Step 1: The failing test**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/auth/AuthCopyTest.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.net.FieldError
import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every string an auth surface can show, pinned character for character.
 *
 * This file exists because the web client ships the same sentences from its own copy file and the two are
 * written by two different lanes. A test that merely asserted "some message appears" would let the two drift
 * into two products, and the drift would be invisible on either one alone. The plan's "Exact copy" table is
 * the diff surface; this test is what stops the Kotlin side moving away from it.
 */
class AuthCopyTest {
    @Test
    fun the_sign_in_strings_are_exactly_the_spec_s() {
        assertEquals("Forgot password?", AuthCopy.FORGOT_LINK)
        assertEquals("Reset your password", AuthCopy.FORGOT_TITLE)
        assertEquals(
            "Enter the address you sign in with. We will send a link to choose a new password.",
            AuthCopy.FORGOT_BODY,
        )
        assertEquals("Send the link", AuthCopy.FORGOT_SUBMIT)
        assertEquals("Back to sign in", AuthCopy.FORGOT_BACK)
        assertEquals("If that address has an account, a mail is on its way.", AuthCopy.FORGOT_SENT)
        assertEquals("The link opens taldro in your browser.", AuthCopy.LINK_OPENS_IN_BROWSER)
    }

    @Test
    fun the_registration_strings_say_which_kind_of_server_this_is() {
        assertEquals("Have an invite?", AuthCopy.REGISTER_TOGGLE_INVITE)
        assertEquals("Create an account", AuthCopy.REGISTER_TOGGLE_OPEN)
        assertEquals("I already have an account", AuthCopy.REGISTER_BACK)
        assertEquals("Register", AuthCopy.REGISTER_SUBMIT)
        assertEquals("Invite code", AuthCopy.INVITE_CODE_LABEL)
        assertEquals("Invite code needed", AuthCopy.INVITE_CODE_NEEDED)
        assertEquals(
            "This server is invite-only. You need a code from someone who is already here.",
            AuthCopy.INVITE_REQUIRED_NOTE,
        )
        assertEquals(
            "Anyone can register here. With a code you join that inventory; without one you get one of your own.",
            AuthCopy.INVITE_OPTIONAL_NOTE,
        )
        assertEquals(
            "This server is invite-only. Ask for a code from someone who is already here.",
            AuthCopy.REGISTRATION_CLOSED,
        )
    }

    /**
     * The banner is the spec's own sentence, em dash included, with the address in it: "we sent a link" with
     * no address beside it is a sentence a person cannot check against their inbox.
     * Mutation: drop the interpolation -> the assertion reads "Verify your email — we sent a link to ".
     */
    @Test
    fun the_verification_strings_name_the_address() {
        assertEquals("Verify your email — we sent a link to k@example.com", AuthCopy.verifyBanner("k@example.com"))
        assertEquals("Resend", AuthCopy.RESEND)
        assertEquals("Sent. Open the link in the mail; it opens taldro in your browser.", AuthCopy.RESEND_SENT)
        assertEquals("Verified", AuthCopy.EMAIL_VERIFIED)
        assertEquals("Not verified yet", AuthCopy.EMAIL_UNVERIFIED)
    }

    @Test
    fun the_email_change_strings_say_when_the_address_actually_moves() {
        assertEquals("Change email", AuthCopy.CHANGE_EMAIL)
        assertEquals("New email address", AuthCopy.NEW_EMAIL_LABEL)
        assertEquals("Current password", AuthCopy.CURRENT_PASSWORD_LABEL)
        assertEquals("Send confirmation", AuthCopy.CHANGE_EMAIL_SUBMIT)
        assertEquals(
            "Check k@example.com for the confirmation link. Your address changes only when you open it.",
            AuthCopy.changeEmailSent("k@example.com"),
        )
        assertEquals("That address already has an account.", AuthCopy.EMAIL_TAKEN)
        assertEquals("That is already your address.", AuthCopy.EMAIL_SAME)
        assertEquals("That does not look like an email address.", AuthCopy.EMAIL_INVALID)
        assertEquals("That password is wrong", AuthCopy.PASSWORD_WRONG)
    }

    /**
     * One second, not seconds. A `"Try again in ${n} seconds."` for every n was the first sketch, and the
     * resend cooldown's last second is exactly the moment somebody is watching the sentence.
     * Mutation: drop the `seconds == 1L` branch -> the "in 1 second" assertion fails.
     */
    @Test
    fun the_rate_limit_sentence_counts_in_the_singular_at_one() {
        assertEquals("Too many tries. Try again in 1 second.", AuthCopy.rateLimited(1))
        assertEquals("Too many tries. Try again in 45 seconds.", AuthCopy.rateLimited(45))
        assertEquals("Too many tries. Wait a minute and try again.", AuthCopy.rateLimited(null))
        // Zero is a header that already elapsed, not a count: the sentence has to stay actionable.
        assertEquals("Too many tries. Wait a minute and try again.", AuthCopy.rateLimited(0))
    }

    /**
     * Every failure a mail-triggering call can answer, in one place, because "answer every rate limit and
     * error with a plain sentence" is a rule about the SET being complete. A `when` with no `else` would be
     * the compiler's version of this test; `TaldroError` is a sealed interface with twenty variants and most
     * of them cannot happen here, so the set is pinned by enumeration instead.
     * Mutation: fold the `email_disabled` branch into the generic one -> the MAIL_OFF assertion reads
     * "Something went wrong".
     */
    @Test
    fun every_mail_failure_gets_its_own_sentence() {
        assertEquals(
            "Too many tries. Try again in 60 seconds.",
            AuthCopy.mailFailure(TaldroError.RateLimited(60, 429, "slow down", null)),
        )
        assertEquals(
            "This server does not send mail.",
            AuthCopy.mailFailure(TaldroError.Server(503, "no mail", null, reason = "email_disabled")),
        )
        assertEquals(
            "Something went wrong",
            AuthCopy.mailFailure(TaldroError.Server(503, "at capacity", null)),
        )
        assertEquals("No connection", AuthCopy.mailFailure(TaldroError.Network(RuntimeException("down"))))
        assertEquals("The server took too long", AuthCopy.mailFailure(TaldroError.Timeout(null, "slow", null)))
        assertEquals(
            "You are signed out. Sign in again.",
            AuthCopy.mailFailure(TaldroError.Unauthorized(401, "gone", null)),
        )
        assertEquals("Something went wrong", AuthCopy.mailFailure(TaldroError.BadRequest(400, "eh", null)))
    }

    /**
     * Change email adds three answers of its own on top of the mail set, and each is a different thing to do
     * next: use another address, type the password again, or check the spelling.
     * Mutation: remove the `EmailTaken` branch -> the first assertion reads "Something went wrong".
     */
    @Test
    fun change_email_adds_its_own_three_answers() {
        assertEquals(
            "That address already has an account.",
            AuthCopy.changeEmailFailure(TaldroError.EmailTaken(409, "taken", null)),
        )
        assertEquals(
            "That password is wrong",
            AuthCopy.changeEmailFailure(TaldroError.InvalidCredentials(401, "no", null)),
        )
        assertEquals(
            "That does not look like an email address.",
            AuthCopy.changeEmailFailure(
                TaldroError.Validation(listOf(FieldError("new_email", "is not an email")), 422, "check", null),
            ),
        )
        assertEquals(
            "Too many tries. Try again in 12 seconds.",
            AuthCopy.changeEmailFailure(TaldroError.RateLimited(12, 429, "wait", null)),
        )
    }

    /**
     * `POST /me/tokens` answers two refusals nothing else does, and both name something the reader controls:
     * the name, or which credential they are holding.
     * Mutation: drop the `session_required` check and answer on the bare `Forbidden` -> the SESSION_REQUIRED
     * assertion reads "Something went wrong".
     */
    @Test
    fun creating_a_token_has_its_own_two_refusals() {
        assertEquals(
            "You already have a token with that name.",
            AuthCopy.createTokenFailure(TaldroError.TokenNameTaken(409, "taken", null)),
        )
        assertEquals(
            "Only a signed-in device can create a token.",
            AuthCopy.createTokenFailure(TaldroError.Forbidden(403, "no", null, reason = "session_required")),
        )
        assertEquals(
            "must be 1 to 64 characters",
            AuthCopy.createTokenFailure(
                TaldroError.Validation(listOf(FieldError("name", "must be 1 to 64 characters")), 422, "x", null),
            ),
        )
        assertEquals("No connection", AuthCopy.createTokenFailure(TaldroError.Network(RuntimeException("down"))))
    }

    @Test
    fun the_token_strings_say_that_the_secret_is_shown_once() {
        assertEquals("Devices and tokens", AuthCopy.TOKENS_HEADING)
        assertEquals(
            "A sign-in is a device. An API token is a named key for a script; it acts as you.",
            AuthCopy.TOKENS_INTRO,
        )
        assertEquals("This device", AuthCopy.BADGE_THIS_DEVICE)
        assertEquals("API token", AuthCopy.BADGE_API_TOKEN)
        assertEquals("read-only", AuthCopy.BADGE_READ_ONLY)
        assertEquals("never expires", AuthCopy.EXPIRES_NEVER)
        assertEquals("Create token", AuthCopy.CREATE_TOKEN)
        assertEquals("Name", AuthCopy.TOKEN_NAME_LABEL)
        assertEquals("Expires", AuthCopy.TOKEN_EXPIRY_LABEL)
        assertEquals("Never", AuthCopy.EXPIRY_NEVER)
        assertEquals("30 days", AuthCopy.EXPIRY_30)
        assertEquals("90 days", AuthCopy.EXPIRY_90)
        assertEquals("1 year", AuthCopy.EXPIRY_365)
        assertEquals("Read-only", AuthCopy.READ_ONLY_LABEL)
        assertEquals("A read-only token can look at everything and change nothing.", AuthCopy.READ_ONLY_HELP)
        assertEquals("Copy it now. This is the only time it is shown.", AuthCopy.TOKEN_CREATED)
        assertEquals("Copy", AuthCopy.COPY)
        assertEquals("Copied", AuthCopy.COPIED)
        assertEquals("Done", AuthCopy.TOKEN_DONE)
        assertEquals("Give the token a name.", AuthCopy.TOKEN_NAME_REQUIRED)
        assertEquals("Revoke", AuthCopy.REVOKE)
        assertEquals("Sign out", AuthCopy.SIGN_OUT)
    }
}
```

- [ ] **Step 2: Run it, see it fail**

Run: `git push`, then

`w0-build feat/app-server-capability-and-auth-copy 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.auth.AuthCopyTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: AuthCopy`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.net.TaldroError

/**
 * Every word the auth surfaces say, in one object.
 *
 * The web client ships the identical strings from its own copy file, written by a different lane; the plan's
 * "Exact copy" table is what the two are diffed on and `AuthCopyTest` is what stops this side moving. Screens
 * never write one of these strings inline -- a literal on a screen is a string the web lane cannot see.
 *
 * The four `*Failure` functions are the whole of "every rate limit and every error is answered with a plain
 * sentence": each API call has exactly one of them, and the sentence for a given error is decided here rather
 * than in a view model, so two surfaces cannot say two different things about the same 429.
 */
@Suppress("TooManyFunctions")
object AuthCopy {
    // --- details.reason values, spelled once (api/src/error.rs) ---
    const val REASON_EMAIL_DISABLED: String = "email_disabled"
    const val REASON_REGISTRATION_CLOSED: String = "registration_closed"
    const val REASON_SESSION_REQUIRED: String = "session_required"

    // --- sign-in and forgot ---
    const val FORGOT_LINK: String = "Forgot password?"
    const val FORGOT_TITLE: String = "Reset your password"
    const val FORGOT_BODY: String =
        "Enter the address you sign in with. We will send a link to choose a new password."
    const val FORGOT_SUBMIT: String = "Send the link"
    const val FORGOT_BACK: String = "Back to sign in"

    /**
     * The one sentence `POST /auth/forgot` is allowed to produce. It is the same for an address with a verified
     * account, an address with an unverified one, an unknown address and a string that is not an address at
     * all, because the API answers 202 to all four -- and a client that said anything more precise would leak
     * exactly what that 202 exists to hide.
     */
    const val FORGOT_SENT: String = "If that address has an account, a mail is on its way."

    /** Under every "a mail is on its way": the app does not open these links (plan, "Which auth surfaces"). */
    const val LINK_OPENS_IN_BROWSER: String = "The link opens taldro in your browser."

    // --- registration ---
    const val REGISTER_TOGGLE_INVITE: String = "Have an invite?"
    const val REGISTER_TOGGLE_OPEN: String = "Create an account"
    const val REGISTER_BACK: String = "I already have an account"
    const val REGISTER_SUBMIT: String = "Register"
    const val INVITE_CODE_LABEL: String = "Invite code"
    const val INVITE_CODE_NEEDED: String = "Invite code needed"
    const val INVITE_REQUIRED_NOTE: String =
        "This server is invite-only. You need a code from someone who is already here."
    const val INVITE_OPTIONAL_NOTE: String =
        "Anyone can register here. With a code you join that inventory; without one you get one of your own."
    const val REGISTRATION_CLOSED: String =
        "This server is invite-only. Ask for a code from someone who is already here."

    // --- verification ---
    const val EMAIL_VERIFIED: String = "Verified"
    const val EMAIL_UNVERIFIED: String = "Not verified yet"
    const val RESEND: String = "Resend"
    const val RESEND_SENT: String = "Sent. Open the link in the mail; it opens taldro in your browser."

    /** The spec's own sentence, em dash and address included. */
    fun verifyBanner(email: String): String = "Verify your email — we sent a link to $email"

    // --- email change ---
    const val CHANGE_EMAIL: String = "Change email"
    const val NEW_EMAIL_LABEL: String = "New email address"
    const val CURRENT_PASSWORD_LABEL: String = "Current password"
    const val CHANGE_EMAIL_SUBMIT: String = "Send confirmation"
    const val EMAIL_TAKEN: String = "That address already has an account."
    const val EMAIL_SAME: String = "That is already your address."
    const val EMAIL_INVALID: String = "That does not look like an email address."
    const val PASSWORD_WRONG: String = "That password is wrong"

    fun changeEmailSent(email: String): String =
        "Check $email for the confirmation link. Your address changes only when you open it."

    // --- the shared failures ---
    const val MAIL_OFF: String = "This server does not send mail."
    const val NO_CONNECTION: String = "No connection"
    const val TIMEOUT: String = "The server took too long"
    const val SIGNED_OUT: String = "You are signed out. Sign in again."
    const val SOMETHING_WENT_WRONG: String = "Something went wrong"

    /**
     * `details.retry_after_seconds`, or nothing when the API did not say. Zero is treated as "did not say":
     * the header is whole seconds and a limiter that has just elapsed reports 0, which as a sentence would
     * read "try again in 0 seconds" -- true, useless, and the reader taps again and is refused.
     */
    fun rateLimited(seconds: Long?): String =
        when {
            seconds == null || seconds <= 0 -> "Too many tries. Wait a minute and try again."
            seconds == 1L -> "Too many tries. Try again in 1 second."
            else -> "Too many tries. Try again in $seconds seconds."
        }

    // --- tokens ---
    const val TOKENS_HEADING: String = "Devices and tokens"
    const val TOKENS_INTRO: String =
        "A sign-in is a device. An API token is a named key for a script; it acts as you."
    const val BADGE_THIS_DEVICE: String = "This device"
    const val BADGE_API_TOKEN: String = "API token"
    const val BADGE_READ_ONLY: String = "read-only"
    const val EXPIRES_NEVER: String = "never expires"
    const val CREATE_TOKEN: String = "Create token"
    const val TOKEN_NAME_LABEL: String = "Name"
    const val TOKEN_EXPIRY_LABEL: String = "Expires"
    const val EXPIRY_NEVER: String = "Never"
    const val EXPIRY_30: String = "30 days"
    const val EXPIRY_90: String = "90 days"
    const val EXPIRY_365: String = "1 year"
    const val READ_ONLY_LABEL: String = "Read-only"
    const val READ_ONLY_HELP: String = "A read-only token can look at everything and change nothing."
    const val TOKEN_CREATED: String = "Copy it now. This is the only time it is shown."
    const val COPY: String = "Copy"
    const val COPIED: String = "Copied"
    const val TOKEN_DONE: String = "Done"
    const val TOKEN_NAME_REQUIRED: String = "Give the token a name."
    const val TOKEN_NAME_TAKEN: String = "You already have a token with that name."
    const val SESSION_REQUIRED: String = "Only a signed-in device can create a token."
    const val REVOKE: String = "Revoke"
    const val SIGN_OUT: String = "Sign out"

    /**
     * Every failure the four mail-triggering calls share -- forgot, resend, change email, register. A 503 is
     * two facts under one code and only `reason` separates them: `email_disabled` is a sentence, everything
     * else on a 503 is a wait and gets the generic line.
     */
    fun mailFailure(error: TaldroError): String =
        when {
            error is TaldroError.RateLimited -> rateLimited(error.retryAfterSeconds)
            error is TaldroError.Server && error.reason == REASON_EMAIL_DISABLED -> MAIL_OFF
            error is TaldroError.Network -> NO_CONNECTION
            error is TaldroError.Timeout -> TIMEOUT
            error is TaldroError.Unauthorized -> SIGNED_OUT
            else -> SOMETHING_WENT_WRONG
        }

    /** `POST /auth/forgot` adds nothing of its own: every other answer is the uniform 202. */
    fun forgotFailure(error: TaldroError): String = mailFailure(error)

    /** `POST /me/email` adds the three answers only it can give. */
    fun changeEmailFailure(error: TaldroError): String =
        when {
            error is TaldroError.EmailTaken -> EMAIL_TAKEN
            error is TaldroError.InvalidCredentials -> PASSWORD_WRONG
            error is TaldroError.Validation && error.fields.any { it.field == "new_email" } -> EMAIL_INVALID
            else -> mailFailure(error)
        }

    /**
     * `POST /me/tokens` sends no mail, so it shares only the transport failures. A 422 renders the API's own
     * field message: the bounds (1-64 characters, 1-3650 days) are the server's and quoting them here would
     * be a second copy of a number that lives in `api/src/auth/tokens.rs`.
     */
    fun createTokenFailure(error: TaldroError): String =
        when {
            error is TaldroError.TokenNameTaken -> TOKEN_NAME_TAKEN
            error is TaldroError.Forbidden && error.reason == REASON_SESSION_REQUIRED -> SESSION_REQUIRED
            error is TaldroError.Validation ->
                error.fields
                    .filter { it.message.isNotBlank() }
                    .joinToString("; ") { it.message }
                    .ifBlank { SOMETHING_WENT_WRONG }
            error is TaldroError.Network -> NO_CONNECTION
            error is TaldroError.Timeout -> TIMEOUT
            error is TaldroError.Unauthorized -> SIGNED_OUT
            else -> SOMETHING_WENT_WRONG
        }
}
```

- [ ] **Step 4: Run it, see it pass**

Run: `git push`, then

`w0-build feat/app-server-capability-and-auth-copy 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:testDebugUnitTest :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'`

Expected: `EXIT=0`, the eight `AuthCopyTest` cases green, the whole shared suite green, ktlint and detekt clean, both Apple targets compiled.

- [ ] **Step 5: The mutations**

1. Drop the `$email` interpolation from `verifyBanner` → `the_verification_strings_name_the_address` fails on `assertEquals("Verify your email — we sent a link to k@example.com", AuthCopy.verifyBanner("k@example.com"))`.
2. Delete the `seconds == 1L` branch of `rateLimited` → `the_rate_limit_sentence_counts_in_the_singular_at_one` fails on `assertEquals("Too many tries. Try again in 1 second.", AuthCopy.rateLimited(1))`.
3. Change `seconds <= 0` to `seconds < 0` → the same case fails on `assertEquals("Too many tries. Wait a minute and try again.", AuthCopy.rateLimited(0))`.
4. Remove the `email_disabled` branch from `mailFailure` → `every_mail_failure_gets_its_own_sentence` fails on `assertEquals("This server does not send mail.", ...)`.
5. Remove the `EmailTaken` branch from `changeEmailFailure` → `change_email_adds_its_own_three_answers` fails on `assertEquals("That address already has an account.", ...)`.
6. Remove the `reason == REASON_SESSION_REQUIRED` check from `createTokenFailure` → `creating_a_token_has_its_own_two_refusals` fails on `assertEquals("Only a signed-in device can create a token.", ...)`.

- [ ] **Step 6: Commit and open PR 1**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/auth/AuthCopyTest.kt
git commit -m "feat(app): one copy object for every auth sentence"
git push
gh pr create --title "feat(app): read GET /server and hold every auth sentence in one object" --fill
gh pr diff <n> --name-only     # only app/shared paths; no api/generated file
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: which branch of Task 1 Step 0 was taken and why; that `ServerCapabilities` is shared with the AI lane and is never moved; that `gone` and `token_read_only` are mapped and rendered nowhere, with the reason; the mutations run (Task 1 items 1–8, Task 2 items 1–6, with Task 1 item 9 deferred to Task 3); that no screen changes in this PR.

---

## Task 3: Forgot password and the registration mode in `SignInViewModel`

**Files:**
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInForgotTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt` (the `viewModel(g)` builder)
- Branch: `feat/app-forgot-password-and-registration-mode` — **opens PR 2**

**Interfaces:**
- Produces `enum class SignInMode { SignIn, Register, Forgot }` in `com.taldro.app.vm`.
- Produces `SignInUiState(..., val mode: SignInMode = SignInMode.SignIn, val capability: AuthCapability = AuthCapability.UNKNOWN, val forgotSent: Boolean = false)` with `val registering: Boolean get() = mode == SignInMode.Register`.
- Produces `SignInViewModel(account, session, baseUrl, tokenName, capabilities: ServerCapabilities)` with `fun openForgot()`, `fun closeForgot()`, `fun sendReset()`, and the unchanged `toggleRegister()`, `submit()`, `register()`.
- Produces `AccountRepository.forgot(email: String): ApiResult<Unit>`.
- Consumes `ServerCapabilities.auth`, `AuthCopy`, `TaldroError.Forbidden.reason`.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInForgotTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCopy
import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Sign-in's two new jobs: asking the server what it can do, and the forgot-password mode.
 *
 * The uniform answer is the subject of half this file. `POST /auth/forgot` answers 202 for an address with a
 * verified account, an address with an unverified one, an unknown address and a string that is not an address
 * -- and the screen has to be unable to tell them apart, because that indistinguishability IS the feature.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SignInForgotTest {
    private val base = "https://staging.api.taldro.com"
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(g: TestGraph) =
        SignInViewModel(
            account = g.account,
            session = g.session,
            baseUrl = g.graph.baseUrl,
            tokenName = "Pixel 6 (taldro)",
            capabilities = g.graph.capabilities,
        )

    private suspend fun TestScope.settled(
        vm: SignInViewModel,
        done: (SignInUiState) -> Boolean,
    ) {
        advanceUntilIdle()
        vm.state.first(done)
        advanceUntilIdle()
    }

    /**
     * Typing an address into the server field settles and then asks, once, on the debounce the invite preview
     * already uses. A request per keystroke against a half-typed origin would be a request per keystroke
     * against somebody else's server.
     * Mutation: ask in `setBaseUrl` without the delay -> `assertEquals(1, ...)` reads 4.
     */
    @Test
    fun the_server_is_asked_once_after_the_address_settles() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.setServer(registration = "invite", email = true)
            val vm = viewModel(g)
            listOf("https:", "https://stag", "https://staging.api.taldro.com/", base).forEach(vm::setBaseUrl)
            advanceTimeBy(PREVIEW_DEBOUNCE_MS + 1)
            settled(vm) { it.capability.email }
            assertEquals(1, g.server.calls().count { it == "GET /server" })
            assertEquals(Registration.INVITE, vm.state.value.capability.registration)
            g.close()
        }

    /**
     * A server with no mail offers no reset, and the state says so rather than the screen deciding. There is
     * nothing on the other side of that button but a 503, and a button that can only fail is worse than none.
     * Mutation: publish `AuthCapability(email = true, ...)` in the Err/absent case -> `assertFalse` fails.
     */
    @Test
    fun a_server_without_mail_offers_no_reset() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.setServer(registration = "open", email = false)
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            advanceTimeBy(PREVIEW_DEBOUNCE_MS + 1)
            settled(vm) { it.capability.registration != null }
            assertFalse(vm.state.value.capability.email, "no mail, no reset")
            g.close()
        }

    /**
     * The whole of the reset the app performs: one `POST /auth/forgot` carrying the trimmed address, and one
     * sentence. Nothing is navigated, nothing is stored, and no token is touched -- the link goes to a mailbox
     * and opens the web (plan, "Which auth surfaces").
     * Mutation: send `entered.email` untrimmed -> `assertEquals("k@example.com", ...)` reads " k@example.com ".
     */
    @Test
    fun sending_a_reset_posts_the_trimmed_address_once_and_says_the_one_sentence() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            vm.openForgot()
            vm.setEmail("  k@example.com  ")
            vm.sendReset()
            settled(vm) { it.forgotSent }
            assertEquals(1, g.server.calls().count { it == "POST /auth/forgot" })
            assertEquals(
                "k@example.com",
                g.server.requests
                    .first { it.path == "/auth/forgot" }
                    .body!!
                    .jsonObject["email"]!!
                    .jsonPrimitive.content,
            )
            assertEquals(AuthCopy.FORGOT_SENT, vm.state.value.errorMessage)
            assertTrue(vm.state.value.forgotSent)
            g.close()
        }

    /**
     * The same sentence for an address nobody has. The fake answers 202 for every address because the API
     * does; a fake that 404'd an unknown one would let a client ship the enumeration leak this endpoint exists
     * to prevent, which is why Task 1's mutation 9 is run here.
     * Mutation: make `FakeTaldroServer`'s `/auth/forgot` arm answer `notFound("user", ...)` -> the second
     * `assertEquals(AuthCopy.FORGOT_SENT, ...)` reads "Something went wrong".
     */
    @Test
    fun an_unknown_address_gets_the_same_sentence_as_a_known_one() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.addUser("known@taldro.test")
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            vm.openForgot()
            vm.setEmail("known@taldro.test")
            vm.sendReset()
            settled(vm) { it.forgotSent }
            val forKnown = vm.state.value.errorMessage
            vm.closeForgot()
            vm.openForgot()
            vm.setEmail("nobody@taldro.test")
            vm.sendReset()
            settled(vm) { it.forgotSent }
            assertEquals(AuthCopy.FORGOT_SENT, forKnown)
            assertEquals(AuthCopy.FORGOT_SENT, vm.state.value.errorMessage)
            g.close()
        }

    /**
     * The two answers a forgot CAN carry, and neither of them says anything about the address: a per-IP
     * limiter that refused before the body was parsed, and a server whose mail was switched off after the app
     * asked. Both are about the server, which is why they may be said out loud.
     * Mutation: route the 429 through the generic `else` of `mailFailure` -> the first assertion reads
     * "Something went wrong".
     */
    @Test
    fun a_rate_limited_or_mail_less_forgot_says_which_of_the_two_it_was() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            vm.openForgot()
            vm.setEmail("k@example.com")
            g.server.fail(
                "POST",
                "/auth/forgot",
                429,
                "rate_limited",
                details = kotlinx.serialization.json.buildJsonObject {
                    kotlinx.serialization.json.put(this, "retry_after_seconds", 42)
                },
            )
            vm.sendReset()
            settled(vm) { it.errorMessage != null }
            assertEquals(AuthCopy.rateLimited(42), vm.state.value.errorMessage)
            assertFalse(vm.state.value.forgotSent, "a refusal is not a confirmation")

            g.server.fail(
                "POST",
                "/auth/forgot",
                503,
                "unavailable",
                details = kotlinx.serialization.json.buildJsonObject {
                    kotlinx.serialization.json.put(this, "reason", AuthCopy.REASON_EMAIL_DISABLED)
                },
            )
            vm.sendReset()
            settled(vm) { it.errorMessage == AuthCopy.MAIL_OFF }
            assertEquals(AuthCopy.MAIL_OFF, vm.state.value.errorMessage)
            g.close()
        }

    /**
     * An invite-only server refuses a registration with no code as `403 forbidden` + reason
     * `registration_closed` (`api/src/auth/handlers.rs`), NOT as a 422 on the field -- which is what the
     * screen's only mapping expected before this task, so the refusal rendered as the bare word "forbidden".
     * Mutation: drop the `REASON_REGISTRATION_CLOSED` arm -> the assertion reads "Something went wrong".
     */
    @Test
    fun an_invite_only_server_says_so_when_it_refuses_a_registration() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.setServer(registration = "invite", email = true)
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            advanceTimeBy(PREVIEW_DEBOUNCE_MS + 1)
            settled(vm) { it.capability.registration != null }
            vm.toggleRegister()
            vm.setEmail("b@example.com")
            vm.setPassword("correct horse")
            vm.setDisplayName("B")
            g.server.fail(
                "POST",
                "/auth/register",
                403,
                "forbidden",
                details = kotlinx.serialization.json.buildJsonObject {
                    kotlinx.serialization.json.put(this, "reason", AuthCopy.REASON_REGISTRATION_CLOSED)
                },
            )
            vm.register()
            settled(vm) { it.errorMessage != null }
            assertEquals(AuthCopy.REGISTRATION_CLOSED, vm.state.value.errorMessage)
            assertTrue(vm.state.value.capability.inviteRequired)
            g.close()
        }

    /**
     * Leaving the forgot mode clears its confirmation. The sentence is about the tap that produced it, and a
     * screen that still read "a mail is on its way" after Back would be claiming a mail this session never
     * asked for.
     * Mutation: drop `forgotSent = false` from `closeForgot` -> `assertFalse` fails.
     */
    @Test
    fun leaving_the_forgot_mode_clears_its_sentence() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            vm.openForgot()
            vm.setEmail("k@example.com")
            vm.sendReset()
            settled(vm) { it.forgotSent }
            vm.closeForgot()
            assertEquals(SignInMode.SignIn, vm.state.value.mode)
            assertFalse(vm.state.value.forgotSent)
            assertEquals(null, vm.state.value.errorMessage)
            g.close()
        }
}
```

Change the one builder in `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt`:

```kotlin
    private fun viewModel(g: TestGraph) =
        SignInViewModel(
            account = g.account,
            session = g.session,
            baseUrl = g.graph.baseUrl,
            tokenName = tokenName,
            capabilities = g.graph.capabilities,
        )
```

- [ ] **Step 2: Run them, see them fail**

Run: `git switch main && git pull && git switch -c feat/app-forgot-password-and-registration-mode && git push -u origin feat/app-forgot-password-and-registration-mode`, then

`w0-build feat/app-forgot-password-and-registration-mode 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.SignIn*"; echo "EXIT=$?"'`

Expected: compilation fails — `No value passed for parameter 'capabilities'`, `Unresolved reference: openForgot`, `Unresolved reference: sendReset`, `Unresolved reference: forgotSent`, `Unresolved reference: SignInMode`, `Unresolved reference: capability`. `EXIT=1`.

- [ ] **Step 3: Implement**

In `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt`, beside `login`:

```kotlin
    /**
     * `POST /auth/forgot` (design, "Password reset"). Anonymous, and answered 202 whatever the address is --
     * so an `Ok` here means "the request was accepted", never "a mail was sent" and never "that account
     * exists". The caller has exactly one sentence for it.
     */
    suspend fun forgot(email: String): ApiResult<Unit> =
        client.call(auth = false) { auth.forgot(ForgotRequest(email = email)) }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt`:

```kotlin
/** The three things this one screen is (spec 4.1 plus the design's "Password reset"). */
enum class SignInMode { SignIn, Register, Forgot }
```

`SignInUiState` gains three fields and keeps `registering` as a derived value, so every existing reader — the screen, `SignInViewModelTest`, the flows — is unchanged:

```kotlin
data class SignInUiState(
    val baseUrl: String = "",
    val email: String = "",
    val password: String = "",
    val mode: SignInMode = SignInMode.SignIn,
    val inviteCode: String = "",
    val displayName: String = "",
    val invitePreview: InvitePreview? = null,
    val inviteMessage: String? = null,
    val busy: Boolean = false,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
    val fieldErrors: Map<String, String> = emptyMap(),
    /** What `GET /server` said; [AuthCapability.UNKNOWN] until it has answered (see its KDoc). */
    val capability: AuthCapability = AuthCapability.UNKNOWN,
    /** A `POST /auth/forgot` came back 202. Only ever true in [SignInMode.Forgot]. */
    val forgotSent: Boolean = false,
) {
    /** Kept as a derived value so every existing reader of the old boolean is unchanged. */
    val registering: Boolean get() = mode == SignInMode.Register

    /** `invite` and a blank code: the API would refuse, and the button says so by being off. */
    val registerBlocked: Boolean get() = capability.inviteRequired && inviteCode.isBlank()
}
```

The constructor takes the seam, and a second debounced job watches the server field:

```kotlin
class SignInViewModel(
    private val account: AccountRepository,
    private val session: Session,
    private val baseUrl: BaseUrl,
    private val tokenName: String,
    private val capabilities: ServerCapabilities,
) : ViewModel() {
    private val _state = MutableStateFlow(SignInUiState(baseUrl = baseUrl.value.value))
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    val notice: StateFlow<SessionNotice?> = session.notice

    private var previewJob: Job? = null
    private var capabilityJob: Job? = null

    init {
        // The remembered origin (spec 4.1's third arm) is already in `BaseUrl` when this screen composes, so
        // the first ask needs no keystroke: "Forgot password?" is on screen before the person touches
        // anything. With no remembered origin `refresh` returns without a request.
        viewModelScope.launch { askServer() }
    }

    fun setBaseUrl(value: String) {
        _state.update { it.copy(baseUrl = value, error = null, errorMessage = null) }
        // Debounced exactly like the invite preview, and for the same reason: one request when the address
        // stops moving, not one per keystroke against whatever half-typed host that spelled.
        capabilityJob?.cancel()
        capabilityJob =
            viewModelScope.launch {
                delay(PREVIEW_DEBOUNCE_MS)
                askServer(force = true)
            }
    }

    /**
     * Writes the typed origin into [BaseUrl] and asks. SILENTLY: `applyBaseUrl` raises "That server address
     * isn't valid" on the screen, which is right for a tapped Sign in and wrong for a pause halfway through
     * typing "https://". An origin that does not parse simply is not asked about.
     */
    private suspend fun askServer(force: Boolean = false) {
        if (baseUrl.set(_state.value.baseUrl.trim()).isFailure) return
        capabilities.refresh(force = force)
        _state.update { it.copy(capability = capabilities.auth.value) }
    }
```

`toggleRegister` moves between two modes and the two new functions define the third:

```kotlin
    fun toggleRegister() {
        _state.update {
            it.copy(
                mode = if (it.mode == SignInMode.Register) SignInMode.SignIn else SignInMode.Register,
                error = null,
                errorMessage = null,
                fieldErrors = emptyMap(),
                forgotSent = false,
            )
        }
    }

    /** Reached from the "Forgot password?" link, which is composed only where `capability.email` is true. */
    fun openForgot() {
        _state.update {
            it.copy(
                mode = SignInMode.Forgot,
                error = null,
                errorMessage = null,
                fieldErrors = emptyMap(),
                forgotSent = false,
            )
        }
    }

    fun closeForgot() {
        _state.update {
            it.copy(mode = SignInMode.SignIn, error = null, errorMessage = null, forgotSent = false)
        }
    }

    /**
     * `POST /auth/forgot`, and then one sentence.
     *
     * [SignInUiState.errorMessage] carries the confirmation as well as the refusals, so the screen has one
     * node to render and the flows one id to assert on; [SignInUiState.forgotSent] is what tells them apart,
     * because a screen that styled "a mail is on its way" as an error would be lying about a success. Nothing
     * is navigated and nothing is stored: the link is in a mailbox and opens the web.
     */
    fun sendReset() {
        val entered = _state.value
        if (entered.busy) return
        viewModelScope.launch {
            if (!applyBaseUrl()) return@launch
            _state.update { it.copy(busy = true, error = null, errorMessage = null, forgotSent = false) }
            when (val result = account.forgot(entered.email.trim())) {
                is ApiResult.Ok ->
                    _state.update {
                        it.copy(busy = false, forgotSent = true, errorMessage = AuthCopy.FORGOT_SENT)
                    }
                is ApiResult.Err ->
                    _state.update {
                        it.copy(
                            busy = false,
                            forgotSent = false,
                            error = result.error,
                            errorMessage = AuthCopy.forgotFailure(result.error),
                        )
                    }
            }
        }
    }
```

and `message` gains the one arm the new API answer needs, above the existing ones:

```kotlin
    private fun message(
        error: TaldroError,
        code: String,
    ): String =
        inviteMessage(error, code) ?: when {
            // `api/src/auth/handlers.rs`: an invite-only instance that already has users refuses a code-less
            // registration with THIS, not with a 422 on `invite_code`. Before this arm it rendered as the bare
            // word "forbidden", which tells a newcomer nothing they can act on.
            error is TaldroError.Forbidden && error.reason == AuthCopy.REASON_REGISTRATION_CLOSED ->
                AuthCopy.REGISTRATION_CLOSED
            error is TaldroError.InvalidCredentials -> "Email or password is wrong"
            error is TaldroError.EmailTaken -> "That email is already registered"
            error is TaldroError.Validation -> unrenderedFields(error) ?: error.message
            error is TaldroError.Network -> AuthCopy.NO_CONNECTION
            error is TaldroError.Timeout -> AuthCopy.TIMEOUT
            error is TaldroError.Server -> GENERIC + requestIdSuffix(error)
            else -> GENERIC
        }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`:

```kotlin
    fun signInViewModel(): SignInViewModel =
        SignInViewModel(
            account = account,
            session = session,
            baseUrl = baseUrl,
            tokenName = "${deviceModel()} (taldro)",
            capabilities = capabilities,
        )
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-forgot-password-and-registration-mode 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.SignIn*" --tests "com.taldro.app.net.*"; echo "EXIT=$?"'`

Expected: `EXIT=0`, the seven `SignInForgotTest` cases green and every existing `SignInViewModelTest` case still green.

- [ ] **Step 5: The mutations**

1. Move the `capabilities.refresh` call out of the debounce and into `setBaseUrl`'s body → `the_server_is_asked_once_after_the_address_settles` fails on `assertEquals(1, g.server.calls().count { it == "GET /server" })`.
2. In `ServerCapabilities.refresh`'s `Err` arm, set `mutableAuth.value = AuthCapability(email = true, registration = null)` → `a_server_without_mail_offers_no_reset` fails on `assertFalse(vm.state.value.capability.email, "no mail, no reset")`.
3. Send `entered.email` without `.trim()` in `sendReset` → `sending_a_reset_posts_the_trimmed_address_once_and_says_the_one_sentence` fails on `assertEquals("k@example.com", …)`.
4. **Task 1 mutation 9, run here.** Make `FakeTaldroServer`'s `/auth/forgot` arm answer `notFound("user", req.requestId)` when no user has that address → `an_unknown_address_gets_the_same_sentence_as_a_known_one` fails on the second `assertEquals(AuthCopy.FORGOT_SENT, vm.state.value.errorMessage)`.
5. Set `forgotSent = true` in `sendReset`'s `Err` arm → `a_rate_limited_or_mail_less_forgot_says_which_of_the_two_it_was` fails on `assertFalse(vm.state.value.forgotSent, "a refusal is not a confirmation")`.
6. Remove the `REASON_REGISTRATION_CLOSED` arm from `message` → `an_invite_only_server_says_so_when_it_refuses_a_registration` fails on `assertEquals(AuthCopy.REGISTRATION_CLOSED, vm.state.value.errorMessage)`.
7. Drop `forgotSent = false` from `closeForgot` → `leaving_the_forgot_mode_clears_its_sentence` fails on `assertFalse(vm.state.value.forgotSent)`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInForgotTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt
git commit -m "feat(app): forgot password and the server's registration mode on sign-in"
```

---

## Task 4: The sign-in surfaces

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SignInAuthSurfacesTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AuthShotsTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, `docs/brand/validation.md`
- Branch: `feat/app-forgot-password-and-registration-mode` (continues Task 3)

**Interfaces:**
- Produces `Tags.SIGNIN_FORGOT` = `"signin.forgot"`, `SIGNIN_FORGOT_SUBMIT` = `"signin.forgotSubmit"`, `SIGNIN_FORGOT_BACK` = `"signin.forgotBack"`, `SIGNIN_FORGOT_SENT` = `"signin.forgotSent"`, `SIGNIN_INVITE_NOTE` = `"signin.inviteNote"`, all appended to `Tags.all`.
- Produces a stateless overload `@Composable fun SignInScreen(state: SignInUiState, notice: SessionNotice?, actions: SignInActions, modifier: Modifier = Modifier)` and `class SignInActions(val setBaseUrl: (String) -> Unit, val setEmail: (String) -> Unit, val setPassword: (String) -> Unit, val setDisplayName: (String) -> Unit, val setInviteCode: (String) -> Unit, val submit: () -> Unit, val register: () -> Unit, val toggleRegister: () -> Unit, val openForgot: () -> Unit, val closeForgot: () -> Unit, val sendReset: () -> Unit)`; the existing `SignInScreen(viewModel, modifier)` delegates to it.
- Consumes `AuthCopy`, `SignInUiState`, `SignInMode`.

- [ ] **Step 1: The failing tests**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`:

```kotlin
    /** The auth lane, sign-in half: the reset mode and the line that says which kind of server this is. */
    @Test
    fun theAuthLaneComposesTheForgotModeAndTheInviteNote() {
        assertEquals("signin.forgot", Tags.SIGNIN_FORGOT)
        assertEquals("signin.forgotSubmit", Tags.SIGNIN_FORGOT_SUBMIT)
        assertEquals("signin.forgotBack", Tags.SIGNIN_FORGOT_BACK)
        assertEquals("signin.forgotSent", Tags.SIGNIN_FORGOT_SENT)
        assertEquals("signin.inviteNote", Tags.SIGNIN_INVITE_NOTE)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.SIGNIN_FORGOT,
                    Tags.SIGNIN_FORGOT_SUBMIT,
                    Tags.SIGNIN_FORGOT_BACK,
                    Tags.SIGNIN_FORGOT_SENT,
                    Tags.SIGNIN_INVITE_NOTE,
                ),
            ),
        )
    }
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SignInAuthSurfacesTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.AuthCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.SignInActions
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SignInMode
import com.taldro.app.vm.SignInUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sign-in's three modes on a device, and the one rule that matters most: a control the server cannot honour
 * is HIDDEN, never disabled (app spec 3.2). A greyed "Forgot password?" on a mail-less instance would be a
 * promise the operator never made.
 */
@RunWith(AndroidJUnit4::class)
class SignInAuthSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val taps = mutableListOf<String>()

    private fun actions() =
        SignInActions(
            setBaseUrl = {},
            setEmail = {},
            setPassword = {},
            setDisplayName = {},
            setInviteCode = {},
            submit = {},
            register = { taps += "register" },
            toggleRegister = { taps += "toggleRegister" },
            openForgot = { taps += "openForgot" },
            closeForgot = { taps += "closeForgot" },
            sendReset = { taps += "sendReset" },
        )

    private fun show(state: SignInUiState) {
        val live = mutableStateOf(state)
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SignInScreen(state = live.value, notice = null, actions = actions())
            }
        }
    }

    /**
     * Mutation: drop the `if (state.capability.email)` guard around the link -> `assertDoesNotExist` fails
     * with "Failed: assertDoesNotExist… signin.forgot".
     */
    @Test
    fun theForgotLinkIsAbsentWithoutMailAndPresentWithIt() {
        show(SignInUiState(capability = AuthCapability.UNKNOWN))
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertDoesNotExist()
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SignInScreen(
                    state = SignInUiState(capability = AuthCapability(email = true, registration = null)),
                    notice = null,
                    actions = actions(),
                )
            }
        }
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.FORGOT_LINK).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).performClick()
        assertEquals(listOf("openForgot"), taps)
    }

    /**
     * The forgot mode is a mode, not a dialog: the password field, the Sign in button and the register toggle
     * are gone while it is on, because none of them means anything in it.
     * Mutation: keep composing the password field in `SignInMode.Forgot` -> the `signin.password`
     * `assertDoesNotExist` fails.
     */
    @Test
    fun theForgotModeShowsOnlyTheAddressAndItsTwoControls() {
        show(
            SignInUiState(
                mode = SignInMode.Forgot,
                capability = AuthCapability(email = true, registration = null),
            ),
        )
        compose.onNodeWithText(AuthCopy.FORGOT_TITLE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.FORGOT_BODY).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_EMAIL).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT_SUBMIT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT_BACK).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER_TOGGLE).assertDoesNotExist()
    }

    /**
     * The confirmation has its own node, so a flow can assert on the SUCCESS without matching the node that
     * also carries every refusal. Both render the same text field; only this one appears on a 202.
     * Mutation: render `FORGOT_SENT` on `signin.error` alone -> `signin.forgotSent` does not exist.
     */
    @Test
    fun theUniformSentenceLandsOnItsOwnNode() {
        show(
            SignInUiState(
                mode = SignInMode.Forgot,
                forgotSent = true,
                errorMessage = AuthCopy.FORGOT_SENT,
                capability = AuthCapability(email = true, registration = null),
            ),
        )
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT_SENT).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.FORGOT_SENT).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.LINK_OPENS_IN_BROWSER).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_ERROR).assertDoesNotExist()
    }

    /**
     * An invite-only server says so and turns Register off until a code is typed; an open one says the other
     * thing and leaves Register on. The note is the difference a person can act on -- without it, a disabled
     * button is a dead end.
     * Mutation: use `INVITE_OPTIONAL_NOTE` for both -> the `INVITE_REQUIRED_NOTE` assertion fails.
     */
    @Test
    fun theInviteFieldIsRequiredOnlyWhereTheServerSaidInvite() {
        show(
            SignInUiState(
                mode = SignInMode.Register,
                capability = AuthCapability(email = true, registration = Registration.INVITE),
            ),
        )
        compose.onNodeWithTag(Tags.SIGNIN_INVITE_NOTE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.INVITE_REQUIRED_NOTE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER).assertIsNotEnabled()

        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SignInScreen(
                    state =
                        SignInUiState(
                            mode = SignInMode.Register,
                            capability = AuthCapability(email = true, registration = Registration.OPEN),
                        ),
                    notice = null,
                    actions = actions(),
                )
            }
        }
        compose.onNodeWithText(AuthCopy.INVITE_OPTIONAL_NOTE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER).assertIsEnabled()
    }

    /**
     * The toggle names what the server actually offers. "Have an invite?" on an open instance is a question
     * with a wrong premise: you do not need one.
     * Mutation: hard-code `REGISTER_TOGGLE_INVITE` -> the `REGISTER_TOGGLE_OPEN` assertion fails.
     */
    @Test
    fun theRegisterToggleNamesWhatThisServerOffers() {
        show(SignInUiState(capability = AuthCapability(email = false, registration = Registration.OPEN)))
        compose.onNodeWithText(AuthCopy.REGISTER_TOGGLE_OPEN).assertIsDisplayed()
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SignInScreen(
                    state = SignInUiState(capability = AuthCapability(false, Registration.INVITE)),
                    notice = null,
                    actions = actions(),
                )
            }
        }
        compose.onNodeWithText(AuthCopy.REGISTER_TOGGLE_INVITE).assertIsDisplayed()
        // Unknown: the screen this app shipped before the capability existed.
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SignInScreen(state = SignInUiState(), notice = null, actions = actions())
            }
        }
        compose.onNodeWithText(AuthCopy.REGISTER_TOGGLE_INVITE).assertIsDisplayed()
    }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AuthShotsTest.kt` with the sign-in half (Tasks 6 and 8 append their own cases to this file):

```kotlin
package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.AuthCopy
import com.taldro.app.ui.screens.SignInActions
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SignInMode
import com.taldro.app.vm.SignInUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Light and dark captures of every surface this lane adds, saved the way `BrandMarkTest` saves its own --
 * `compose.onRoot().captureToImage()` into the debug app's `files/brand-screenshots`. They are evidence for
 * `docs/brand/validation.md`, not assertions: nothing in the repository compares them, and a diff is read by
 * a person.
 */
@RunWith(AndroidJUnit4::class)
class AuthShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun noActions() =
        SignInActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    @Test
    fun the_forgot_mode_is_captured_light_and_dark() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                SignInScreen(
                    state =
                        SignInUiState(
                            baseUrl = "https://ui.taldro.com",
                            email = "k@example.com",
                            mode = SignInMode.Forgot,
                            forgotSent = true,
                            errorMessage = AuthCopy.FORGOT_SENT,
                            capability = AuthCapability(email = true, registration = Registration.INVITE),
                        ),
                    notice = null,
                    actions = noActions(),
                )
            }
        }
        save("android-signin-forgot-light")
        compose.runOnIdle { dark.value = true }
        save("android-signin-forgot-dark")
    }

    @Test
    fun the_invite_only_register_form_is_captured_light_and_dark() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                SignInScreen(
                    state =
                        SignInUiState(
                            baseUrl = "https://ui.taldro.com",
                            email = "k@example.com",
                            displayName = "Kim",
                            mode = SignInMode.Register,
                            capability = AuthCapability(email = true, registration = Registration.INVITE),
                        ),
                    notice = null,
                    actions = noActions(),
                )
            }
        }
        save("android-signin-invite-light")
        compose.runOnIdle { dark.value = true }
        save("android-signin-invite-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push`, then

`w0-build feat/app-forgot-password-and-registration-mode 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `TagsTest.theAuthLaneComposesTheForgotModeAndTheInviteNote` fails with `Unresolved reference: SIGNIN_FORGOT`, and `compileDebugAndroidTestKotlin` fails with `Unresolved reference: SignInActions` and `None of the following functions can be called with the arguments supplied` for `SignInScreen`. `EXIT=1`.

- [ ] **Step 3: Implement**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, after `SIGNIN_PROGRESS`:

```kotlin
    /** "Forgot password?" — composed only where `GET /server` said `email: true` (design, "Clients"). */
    const val SIGNIN_FORGOT = "signin.forgot"
    const val SIGNIN_FORGOT_SUBMIT = "signin.forgotSubmit"
    const val SIGNIN_FORGOT_BACK = "signin.forgotBack"

    /**
     * The uniform 202 sentence. Its OWN node, not [SIGNIN_ERROR]: both render a line of text, and a flow that
     * asserted on the error node could not tell "a mail is on its way" from "too many tries".
     */
    const val SIGNIN_FORGOT_SENT = "signin.forgotSent"

    /** Says whether a code is needed here — the line that stops a disabled Register from being a dead end. */
    const val SIGNIN_INVITE_NOTE = "signin.inviteNote"
```

and the same five names appended to `all`.

Rewrite `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt` around a stateless body. The existing entry point keeps its signature:

```kotlin
/**
 * The eleven things sign-in can do, as one parameter. A stateless `SignInScreen` is what lets the instrumented
 * tests and the screenshot captures compose the three modes without a view model, a graph or a fake server --
 * the shape `HubScreen` already uses for the same reason.
 */
class SignInActions(
    val setBaseUrl: (String) -> Unit,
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
    SignInScreen(
        state = state,
        notice = notice,
        actions =
            SignInActions(
                setBaseUrl = viewModel::setBaseUrl,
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
```

The stateless body keeps the existing `Column`, its three insets, the mark row and the notice line verbatim, and branches on the mode. Inside the `Column`, after the server field:

```kotlin
        OutlinedTextField(
            value = state.email,
            onValueChange = actions.setEmail,
            label = { Text("Email") },
            isError = "email" in state.fieldErrors,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_EMAIL),
        )
        state.fieldErrors["email"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }

        if (state.mode == SignInMode.Forgot) {
            // The reset mode composes NEITHER the password field nor Sign in nor the register toggle: none of
            // them means anything here, and a password field on a "I cannot sign in" screen is the control a
            // person will type into and then wonder why nothing happened.
            Text(AuthCopy.FORGOT_TITLE, style = MaterialTheme.typography.titleMedium)
            Text(
                AuthCopy.FORGOT_BODY,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = actions.sendReset,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_FORGOT_SUBMIT),
            ) { Text(AuthCopy.FORGOT_SUBMIT) }
            TextButton(
                onClick = actions.closeForgot,
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_FORGOT_BACK),
            ) { Text(AuthCopy.FORGOT_BACK) }
            if (state.forgotSent) {
                Text(
                    text = state.errorMessage ?: AuthCopy.FORGOT_SENT,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(Tags.SIGNIN_FORGOT_SENT),
                )
                Text(
                    text = AuthCopy.LINK_OPENS_IN_BROWSER,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            OutlinedTextField(
                value = state.password,
                onValueChange = actions.setPassword,
                label = { Text(AuthCopy.CURRENT_PASSWORD_LABEL.let { "Password" }) },
                isError = "password" in state.fieldErrors,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_PASSWORD),
            )
            state.fieldErrors["password"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
            Button(
                onClick = actions.submit,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_SUBMIT),
            ) { Text("Sign in") }
            // HIDDEN, not disabled (app spec 3.2): a server with no mail has nothing behind this link but a
            // 503, and a greyed control is a promise the operator never made.
            if (state.capability.email) {
                TextButton(
                    onClick = actions.openForgot,
                    modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_FORGOT),
                ) { Text(AuthCopy.FORGOT_LINK) }
            }
            TextButton(
                onClick = actions.toggleRegister,
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER_TOGGLE),
            ) {
                Text(
                    when {
                        state.registering -> AuthCopy.REGISTER_BACK
                        // An "open" server does not need an invite, so asking whether you have one is a
                        // question with a wrong premise. Unknown falls to the invite wording, which is the
                        // word this screen shipped with.
                        state.capability.registration == Registration.OPEN -> AuthCopy.REGISTER_TOGGLE_OPEN
                        else -> AuthCopy.REGISTER_TOGGLE_INVITE
                    },
                )
            }
            if (state.registering) RegisterFields(state, actions)
        }
        state.errorMessage?.takeIf { !state.forgotSent }?.let { message -> ErrorLines(state, message) }
        if (state.busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_PROGRESS))
        }
```

`RegisterFields` is the existing register block with the note and the enabled rule added:

```kotlin
@Composable
private fun ColumnScope.RegisterFields(
    state: SignInUiState,
    actions: SignInActions,
) {
    OutlinedTextField(
        value = state.inviteCode,
        onValueChange = actions.setInviteCode,
        label = { Text(AuthCopy.INVITE_CODE_LABEL) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_INVITE_CODE),
    )
    // The line that keeps a disabled Register from being a dead end: it says what this particular server
    // wants. `null` -- nobody asked yet -- composes nothing, which is the screen as it was.
    state.capability.registration?.let { mode ->
        Text(
            text = if (mode == Registration.INVITE) AuthCopy.INVITE_REQUIRED_NOTE else AuthCopy.INVITE_OPTIONAL_NOTE,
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
    OutlinedTextField(
        value = state.displayName,
        onValueChange = actions.setDisplayName,
        label = { Text("Your name") },
        isError = "display_name" in state.fieldErrors,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_DISPLAY_NAME),
    )
    state.fieldErrors["display_name"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
    Button(
        onClick = actions.register,
        // Off, not hidden: unlike the forgot link this control is the whole point of the mode, and the note
        // above says exactly what to type to switch it on. The API is still the authority -- the first user of
        // an empty instance registers with no code in either mode -- so the 403 is mapped as well.
        enabled = !state.busy && !state.registerBlocked,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER),
    ) { Text(AuthCopy.REGISTER_SUBMIT) }
}
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-forgot-password-and-registration-mode 'app/e2e/run.sh --flows 01,02,12; echo "EXIT=$?"'`

Expected: `EXIT=0`. Step 2 of `run.sh` runs the whole instrumented suite, so the five `SignInAuthSurfacesTest` cases and the two `AuthShotsTest` cases are in it; flows 01, 02 and 12 prove that the rebuilt sign-in screen still signs in, still registers with an invite and still signs out, with every existing `signin.*` id where it was.

Then bring the four PNGs back:

```
w0-build feat/app-forgot-password-and-registration-mode 'for n in android-signin-forgot-light android-signin-forgot-dark android-signin-invite-light android-signin-invite-dark; do echo "== $n"; adb exec-out run-as com.taldro.app.debug cat files/brand-screenshots/$n.png | base64 -w0; echo; done; echo "EXIT=$?"'
```

and write each decoded blob to `docs/brand/screenshots/<name>.png` locally.

- [ ] **Step 5: The mutations**

1. Drop the `if (state.capability.email)` guard around the forgot link → `theForgotLinkIsAbsentWithoutMailAndPresentWithIt` fails on `compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertDoesNotExist()`.
2. Compose the password field in `SignInMode.Forgot` too → `theForgotModeShowsOnlyTheAddressAndItsTwoControls` fails on `compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).assertDoesNotExist()`.
3. Render `FORGOT_SENT` on `Tags.SIGNIN_ERROR` instead of `Tags.SIGNIN_FORGOT_SENT` → `theUniformSentenceLandsOnItsOwnNode` fails on `compose.onNodeWithTag(Tags.SIGNIN_FORGOT_SENT).assertIsDisplayed()`.
4. Use `INVITE_OPTIONAL_NOTE` for both registration modes → `theInviteFieldIsRequiredOnlyWhereTheServerSaidInvite` fails on `compose.onNodeWithText(AuthCopy.INVITE_REQUIRED_NOTE).assertIsDisplayed()`.
5. Drop `&& !state.registerBlocked` from the Register button → the same case fails on `compose.onNodeWithTag(Tags.SIGNIN_REGISTER).assertIsNotEnabled()`.
6. Hard-code `AuthCopy.REGISTER_TOGGLE_INVITE` on the toggle → `theRegisterToggleNamesWhatThisServerOffers` fails on `compose.onNodeWithText(AuthCopy.REGISTER_TOGGLE_OPEN).assertIsDisplayed()`.
7. Remove `Tags.SIGNIN_FORGOT` from `Tags.all` → `TagsTest.theAuthLaneComposesTheForgotModeAndTheInviteNote` fails on the `assertTrue(Tags.all.containsAll(...))`.

- [ ] **Step 6: Commit and open PR 2**

Add to `docs/brand/validation.md`, under the screenshots paragraph:

```
`screenshots/android-signin-forgot-{light,dark}.png` and `android-signin-invite-{light,dark}.png` come from
`AuthShotsTest` on the emulator (auth lane, 2026-09-18): the password-reset mode with its uniform sentence, and
the register form against an invite-only server. Like the other Android captures they are composed from fixed
state, so they need no account and no data.
```

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SignInAuthSurfacesTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AuthShotsTest.kt \
        docs/brand/screenshots/android-signin-forgot-light.png \
        docs/brand/screenshots/android-signin-forgot-dark.png \
        docs/brand/screenshots/android-signin-invite-light.png \
        docs/brand/screenshots/android-signin-invite-dark.png \
        docs/brand/validation.md
git commit -m "feat(app): a reset mode on sign-in and a register form that says what the server wants"
git push
gh pr create --title "feat(app): forgot password and registration mode on sign-in" --fill
gh pr diff <n> --name-only     # only app/ and docs/ paths; no api/generated file
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: that the uniform sentence is the feature and has its own node so no flow can accidentally assert on a refusal instead; that the forgot link is hidden and the Register button disabled, and why the two differ; that flows 01, 02 and 12 were run against the rebuilt screen; the mutations run (Task 3 items 1–7, Task 4 items 1–7); the `EXIT=` lines.

---

## Task 5: The verification state and the account email operations

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Verification.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/auth/VerificationTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsEmailTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Session.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt`
- Branch: `feat/app-account-email-and-verification` — **opens PR 3**

**Interfaces:**
- Produces `data class VerificationState(val show: Boolean, val email: String, val busy: Boolean, val notice: String?)` with `VerificationState.HIDDEN`.
- Produces `class Verification(session: Session, account: AccountRepository, capabilities: ServerCapabilities, scope: CoroutineScope)` with `val state: StateFlow<VerificationState>` and `fun resend()`.
- Produces `Session.refreshUser(): ApiResult<UserDto>`.
- Produces `AccountRepository.resendVerification(): ApiResult<Unit>` and `AccountRepository.changeEmail(newEmail: String, currentPassword: String): ApiResult<Unit>`.
- Produces `AppGraph.verification: Verification`.
- Produces `SettingsUiState.emailVerified: Boolean`, `newEmail: String`, `emailPassword: String`, `emailBusy: Boolean`, `emailNotice: String?`, `verification: VerificationState`, and `SettingsViewModel.setNewEmail`, `setEmailPassword`, `changeEmail`, `resendVerification`.
- Produces `userBody(..., emailVerifiedAt: String?)` in the test fixtures.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/auth/VerificationTest.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One object decides whether the app is nagging about an unconfirmed address, and both places that nag read
 * it -- the banner on Home and the block in Settings. Two owners would be two answers, and the banner would
 * outlive the Resend that fixed it on one screen but not the other.
 */
class VerificationTest {
    private lateinit var sh: TestGraph

    @AfterTest
    fun tearDown() {
        if (::sh.isInitialized) sh.close()
    }

    private suspend fun signedIn(
        g: TestGraph,
        verified: Boolean,
        email: Boolean = true,
    ) {
        g.server.setServer(registration = "open", email = email)
        val user = g.server.addUser("k@example.com", verified = verified)
        val home = g.server.addInventory("Home", user)
        g.graph.baseUrl.set("https://api.example")
        g.graph.capabilities.refresh()
        g.signedIn(user, home.id)
        advanceUntilIdle()
    }

    /**
     * Three conditions, and all three have to hold: a session, an unconfirmed address, and a server that
     * sends mail. A banner with a Resend on a mail-less instance would offer a button whose only possible
     * answer is 503.
     * Mutation: drop `cap.email &&` from the `show` expression -> the third assertion fails.
     */
    @Test
    fun the_banner_needs_a_session_an_unverified_address_and_a_server_with_mail() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            assertFalse(sh.graph.verification.state.value.show, "no session, no banner")
            signedIn(sh, verified = false)
            sh.graph.verification.state.first { it.show }
            assertEquals("k@example.com", sh.graph.verification.state.value.email)
            sh.close()

            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = false, email = false)
            advanceUntilIdle()
            assertFalse(sh.graph.verification.state.value.show, "no mail on this server, no banner")
        }

    /**
     * A confirmed address shows nothing. `email_verified_at` is non-null on every account of a server with no
     * mail as well (the migration and `register` both set it), so this is the same rule seen from the other
     * side.
     * Mutation: read `user.emailVerifiedAt != null` -> `assertFalse` fails.
     */
    @Test
    fun a_verified_address_is_not_nagged_about() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = true)
            advanceUntilIdle()
            assertFalse(sh.graph.verification.state.value.show)
        }

    /**
     * A Resend is one request and one sentence, and then a `GET /me`: the API answers 202 whether it sent
     * anything or not ("or the address was already verified and nothing was sent"), so the only way the app
     * finds out that somebody opened the link on another device is to ask.
     * Mutation: drop the `session.refreshUser()` call -> `assertEquals(1, ... "GET /me")` reads 0.
     */
    @Test
    fun a_resend_sends_once_says_so_and_then_asks_who_we_are() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = false)
            sh.graph.verification.state.first { it.show }
            sh.server.respond("POST", "/me/verification/resend", 202, null)
            sh.server.clearRequests()
            sh.graph.verification.resend()
            sh.graph.verification.state.first { it.notice != null }
            advanceUntilIdle()
            assertEquals(1, sh.server.calls().count { it == "POST /me/verification/resend" })
            assertEquals(1, sh.server.calls().count { it == "GET /me" })
            assertEquals(AuthCopy.RESEND_SENT, sh.graph.verification.state.value.notice)
            assertFalse(sh.graph.verification.state.value.busy)
        }

    /**
     * The cooldown is the answer a Resend gets most often -- sixty seconds between two mails to one address --
     * and the number is the whole content of the message. "Something went wrong" there would send a person
     * tapping again immediately, which is the one thing that cannot work.
     * Mutation: route `RateLimited` through `mailFailure`'s generic `else` -> the assertion reads
     * "Something went wrong".
     */
    @Test
    fun a_resend_inside_the_cooldown_says_how_long_is_left() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = false)
            sh.graph.verification.state.first { it.show }
            sh.server.fail(
                "POST",
                "/me/verification/resend",
                429,
                "rate_limited",
                details = kotlinx.serialization.json.buildJsonObject {
                    kotlinx.serialization.json.put(this, "retry_after_seconds", 37)
                },
            )
            sh.graph.verification.resend()
            sh.graph.verification.state.first { it.notice != null }
            assertEquals(AuthCopy.rateLimited(37), sh.graph.verification.state.value.notice)
            assertTrue(sh.graph.verification.state.value.show, "a refused resend leaves the banner up")
        }

    /**
     * Two taps are one request. The button is in a banner that rides on every Home, so it is the easiest
     * control in the app to hit twice, and every extra hit spends a per-IP mail slot.
     * Mutation: remove the `if (busy.value) return` guard -> `assertEquals(1, ...)` reads 2.
     */
    @Test
    fun a_second_tap_while_the_first_is_in_flight_sends_nothing() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = false)
            sh.graph.verification.state.first { it.show }
            val gate = sh.server.gate("POST", "/me/verification/resend", exact = true)
            sh.server.respond("POST", "/me/verification/resend", 202, null)
            sh.server.clearRequests()
            sh.graph.verification.resend()
            gate.arrived.await()
            sh.graph.verification.resend()
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, sh.server.calls().count { it == "POST /me/verification/resend" })
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsEmailTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.auth.AuthCopy
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.fieldDetails
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Settings' email block: the verified state, the address change, and the four answers `POST /me/email` can
 * give that are worth different sentences.
 */
class SettingsEmailTest {
    private fun settings(g: TestGraph) =
        SettingsViewModel(
            session = g.session,
            account = g.graph.account,
            inventories = g.graph.inventories,
            exports = g.graph.exports,
            active = g.active,
            preferences = g.graph.preferences,
            verification = g.graph.verification,
            capabilities = g.graph.capabilities,
            baseUrl = g.graph.baseUrl,
            version = "1.4.0",
            scope = g.scope,
        )

    private suspend fun ready(
        g: TestGraph,
        verified: Boolean,
    ): SettingsViewModel {
        g.server.setServer(registration = "open", email = true)
        val owner = g.server.addUser("owner@taldro.test", verified = verified)
        val home = g.server.addInventory("Home", owner)
        g.graph.baseUrl.set("https://api.example")
        g.signedIn(owner, home.id)
        val vm = settings(g)
        advanceUntilIdle()
        vm.state.first { it.email.isNotEmpty() }
        advanceUntilIdle()
        return vm
    }

    /**
     * The address has been on this screen since the redesign; what it never said is whether it WORKS. Without
     * the state, "Your account" heads a block that cannot tell a person why their reset mail never arrived.
     * Mutation: hard-code `emailVerified = true` -> the first assertion fails.
     */
    @Test
    fun the_block_says_whether_the_address_is_confirmed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val unverified = ready(g, verified = false)
            assertFalse(unverified.state.value.emailVerified)
            assertTrue(unverified.state.value.verification.show)
            g.close()

            val h = TestGraph(scheduler = testScheduler)
            val verified = ready(h, verified = true)
            assertTrue(verified.state.value.emailVerified)
            assertFalse(verified.state.value.verification.show)
            h.close()
        }

    /**
     * One `POST /me/email` carrying the trimmed, lowercased address and the password verbatim, and a sentence
     * that says the address has NOT changed yet -- because it has not, and will not until the link in the
     * mail is opened. Both fields are cleared: the password especially, which must not sit in a data class
     * after the request that needed it.
     * Mutation: keep `emailPassword` after the Ok -> `assertEquals("", ...)` fails.
     */
    @Test
    fun a_change_sends_the_address_and_the_password_once_and_says_it_has_not_moved_yet() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            g.server.respond("POST", "/me/email", 202, null)
            g.server.clearRequests()
            vm.setNewEmail("  New@Example.COM ")
            vm.setEmailPassword("correct horse")
            vm.changeEmail()
            vm.state.first { it.emailNotice != null }
            advanceUntilIdle()
            val body = g.server.requests.first { it.path == "/me/email" }.body!!.jsonObject
            assertEquals("new@example.com", body["new_email"]!!.jsonPrimitive.content)
            assertEquals("correct horse", body["current_password"]!!.jsonPrimitive.content)
            assertEquals(AuthCopy.changeEmailSent("new@example.com"), vm.state.value.emailNotice)
            assertEquals("", vm.state.value.emailPassword)
            assertEquals("", vm.state.value.newEmail)
            g.close()
        }

    /**
     * The one refusal the app makes itself. `POST /me/email` answers 422 for the account's own address, and
     * getting there costs an argon2 run on the server and one of the caller's per-IP mail slots -- for an
     * answer a string comparison already knows.
     * Mutation: drop the local check -> `assertTrue(g.server.calls().none { ... })` fails.
     */
    @Test
    fun changing_to_the_address_you_already_have_never_leaves_the_device() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            g.server.clearRequests()
            vm.setNewEmail("  Owner@Taldro.test ")
            vm.setEmailPassword("correct horse")
            vm.changeEmail()
            advanceUntilIdle()
            assertTrue(g.server.calls().none { it == "POST /me/email" }, "the app already knows this answer")
            assertEquals(AuthCopy.EMAIL_SAME, vm.state.value.fieldErrors["new_email"])
            g.close()
        }

    /**
     * The three answers that are worth three sentences: somebody else has that address, the password is
     * wrong, and the address is malformed. Each names a different next action, which is the whole test.
     * Mutation: answer every failure with `AuthCopy.SOMETHING_WENT_WRONG` -> the first assertion fails.
     */
    @Test
    fun every_refusal_gets_the_sentence_that_says_what_to_do_next() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            vm.setNewEmail("taken@example.com")
            vm.setEmailPassword("correct horse")

            g.server.fail("POST", "/me/email", 409, "email_taken")
            vm.changeEmail()
            vm.state.first { it.emailNotice != null || it.fieldErrors.isNotEmpty() }
            assertEquals(AuthCopy.EMAIL_TAKEN, vm.state.value.fieldErrors["new_email"])

            vm.setNewEmail("taken@example.com")
            vm.setEmailPassword("wrong")
            g.server.fail("POST", "/me/email", 401, "invalid_credentials")
            vm.changeEmail()
            vm.state.first { it.fieldErrors.containsKey("current_password") }
            assertEquals(AuthCopy.PASSWORD_WRONG, vm.state.value.fieldErrors["current_password"])

            vm.setNewEmail("not-an-address")
            vm.setEmailPassword("correct horse")
            g.server.fail(
                "POST",
                "/me/email",
                422,
                "validation_failed",
                details = fieldDetails("new_email" to "is not an email"),
            )
            vm.changeEmail()
            vm.state.first { it.fieldErrors["new_email"] == AuthCopy.EMAIL_INVALID }
            assertEquals(AuthCopy.EMAIL_INVALID, vm.state.value.fieldErrors["new_email"])
            g.close()
        }

    /**
     * A wrong password on `POST /me/email` and a wrong password on `DELETE /me` are the same API answer on two
     * different fields, and the busy flag is what tells them apart. Before the email block there were two
     * senders and one flag; there are three now, and this is the case that stops the refusal landing under
     * the wrong box.
     * Mutation: remove the `emailBusy` arm from `withError` -> the assertion reads null and
     * `fieldErrors["current_password"]` holds "Current password is wrong" instead.
     */
    @Test
    fun a_wrong_password_lands_under_the_box_that_sent_it() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, verified = true)
            vm.setNewEmail("new@example.com")
            vm.setEmailPassword("wrong")
            g.server.fail("POST", "/me/email", 401, "invalid_credentials")
            vm.changeEmail()
            vm.state.first { it.fieldErrors.isNotEmpty() }
            assertEquals(AuthCopy.PASSWORD_WRONG, vm.state.value.fieldErrors["current_password"])
            assertEquals(null, vm.state.value.fieldErrors["password"])
            g.close()
        }
}
```

Extend `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt`'s `userBody` and add the fake-user flag:

```kotlin
fun userBody(
    id: String,
    email: String,
    displayName: String = email.substringBefore('@'),
    emailVerifiedAt: String? = ACCOUNT_TS,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("email", email)
        put("display_name", displayName)
        put("created_at", ACCOUNT_TS)
        put("email_verified_at", if (emailVerifiedAt == null) JsonNull else JsonPrimitive(emailVerifiedAt))
    }
```

and in `FakeTaldroServer`: `FakeUser` gains `val verified: Boolean`, `addUser(..., verified: Boolean = true)` passes it, and `userJson` emits `email_verified_at` as `ACCOUNT_TS` or `JsonNull` accordingly — defaulting to verified, because that is what every account on a mail-less server and every pre-existing account is, and because no test written before this lane meant to describe an unconfirmed one.

- [ ] **Step 2: Run them, see them fail**

Run: `git switch main && git pull && git switch -c feat/app-account-email-and-verification && git push -u origin feat/app-account-email-and-verification`, then

`w0-build feat/app-account-email-and-verification 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.auth.VerificationTest" --tests "com.taldro.app.vm.SettingsEmailTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: verification`, `Unresolved reference: setNewEmail`, `Unresolved reference: emailVerified`, `No value passed for parameter 'verification'`, `Unresolved reference: verified` on `addUser`. `EXIT=1`.

- [ ] **Step 3: Implement**

In `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Session.kt`, beside `refreshInventories`:

```kotlin
    /**
     * `GET /me`, republished. Never under the mutex, for the same reason [refreshInventories] is not: it is a
     * network call and nothing else needs to be serialised behind it.
     *
     * The app needs this because `email_verified_at` changes OUTSIDE the app: the link is opened in a browser,
     * possibly on another device, and nothing tells the phone. Every action that could have moved it -- a
     * resend, an email change, opening Settings -- asks again afterwards, which is the only way the banner
     * ever comes down.
     */
    suspend fun refreshUser(): ApiResult<UserDto> =
        client.call { account.me() }.onOk { fresh -> _user.value = fresh }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt`:

```kotlin
    /**
     * `POST /me/verification/resend`. Answered 202 whether a mail went out or the address was already
     * verified, so an `Ok` is "accepted", never "sent". Subject to the per-address cooldown and the per-IP
     * limit, both of which answer 429 with `details.retry_after_seconds`.
     */
    suspend fun resendVerification(): ApiResult<Unit> = client.call { account.resendVerification() }

    /**
     * `POST /me/email`. The login address changes only when the link in the mail to the NEW address is used,
     * so a 202 here is a mail, not a move. The current password is required so that a stolen session cannot
     * re-home the account (design, "Security notes").
     */
    suspend fun changeEmail(
        newEmail: String,
        currentPassword: String,
    ): ApiResult<Unit> =
        client.call {
            account.changeEmail(ChangeEmailRequest(currentPassword = currentPassword, newEmail = newEmail))
        }
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Verification.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.net.ApiResult
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.repo.AccountRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Whether the app is asking about an unconfirmed address, and what the last **Resend** answered.
 *
 * [show] is the AND of three facts, and all three matter: a session (there is no address without one), an
 * address the API says is unconfirmed (`email_verified_at == null`), and a server that sends mail -- because
* **Resend** on a mail-less instance is a button whose only possible answer is 503.
 *
 * One object, two readers: the banner on Home and the block in Settings. Two owners would be two answers, and
 * the banner would outlive the Resend that fixed it on one screen but not on the other.
 */
data class VerificationState(
    val show: Boolean,
    val email: String,
    val busy: Boolean,
    val notice: String?,
) {
    companion object {
        val HIDDEN: VerificationState =
            VerificationState(show = false, email = "", busy = false, notice = null)
    }
}

class Verification(
    private val session: Session,
    private val account: AccountRepository,
    capabilities: ServerCapabilities,
    private val scope: CoroutineScope,
) {
    private val busy = MutableStateFlow(false)
    private val notice = MutableStateFlow<String?>(null)

    val state: StateFlow<VerificationState> =
        combine(session.user, capabilities.auth, busy, notice) { user, capability, working, line ->
            VerificationState(
                show = capability.email && user != null && user.emailVerifiedAt == null,
                email = user?.email.orEmpty(),
                busy = working,
                notice = line,
            )
        }.stateIn(scope, SharingStarted.Eagerly, VerificationState.HIDDEN)

    /**
     * One `POST /me/verification/resend`, one sentence, then one `GET /me`.
     *
     * The refetch is not housekeeping. The API answers 202 whether it sent a mail or found the address already
     * verified, and the link is opened in a BROWSER -- possibly on another device -- so nothing tells the
     * phone that the banner can come down. Asking afterwards is the only way it ever does.
     *
     * The guard is not housekeeping either: this button rides on every Home, it is the easiest control in the
     * app to hit twice, and each extra hit spends one of the instance's per-IP mail slots.
     */
    fun resend() {
        if (busy.value) return
        scope.launch {
            busy.value = true
            notice.value = null
            val line =
                when (val result = account.resendVerification()) {
                    is ApiResult.Ok -> AuthCopy.RESEND_SENT
                    is ApiResult.Err -> AuthCopy.mailFailure(result.error)
                }
            session.refreshUser()
            busy.value = false
            notice.value = line
        }
    }
}
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, after `val session` (it reads `session`, which is built last):

```kotlin
    /**
     * The unverified-address banner and its Resend, shared by Home and Settings. Built after `session`
     * because it reads `session.user`; it sends nothing until something taps Resend.
     */
    val verification: Verification = Verification(session, account, capabilities, scope)
```

and:

```kotlin
    fun settingsViewModel(): SettingsViewModel =
        SettingsViewModel(
            session = session,
            account = account,
            inventories = inventories,
            exports = exports,
            active = activeInventory,
            preferences = preferences,
            verification = verification,
            capabilities = capabilities,
            baseUrl = baseUrl,
            version = appVersion(),
            clock = clock,
        )
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `SettingsUiState` gains six fields (and loses the three token fields in Task 7):

```kotlin
    /** `UserDto.email_verified_at != null`. Null means the link has not been opened yet. */
    val emailVerified: Boolean = true,
    val newEmail: String = "",
    val emailPassword: String = "",
    val emailBusy: Boolean = false,
    /** What the last change-email or resend said; it STAYS, because a line that fades cannot be read twice. */
    val emailNotice: String? = null,
    /** The shared banner state, so the block and Home cannot disagree (see [Verification]). */
    val verification: VerificationState = VerificationState.HIDDEN,
```

with `val emailDirty: Boolean get() = newEmail.isNotBlank() && emailPassword.isNotEmpty()` and `emailBusy` added to the `busy` expression. The constructor takes `verification: Verification` and `capabilities: ServerCapabilities`; `init` gains two lines:

```kotlin
        // Settings is where a person goes after the operator has changed something, and it is the one screen
        // that renders both halves of the capability. `refresh()` is a no-op for an origin already asked.
        work.launch { capabilities.refresh() }
        work.launch { verification.state.collect { v -> mutable.update { it.copy(verification = v) } } }
```

the `Ambient` combine gains `verified = user?.emailVerifiedAt != null` and writes `emailVerified = ambient.verified`, and four members are added:

```kotlin
    fun setNewEmail(value: String) {
        mutable.update { it.copy(newEmail = value, emailNotice = null, fieldErrors = it.fieldErrors - "new_email") }
    }

    fun setEmailPassword(value: String) {
        mutable.update {
            it.copy(emailPassword = value, emailNotice = null, fieldErrors = it.fieldErrors - "current_password")
        }
    }

    /** The banner's Resend and the block's Resend are the same call on the same object (see [Verification]). */
    fun resendVerification() = verification.resend()

    /**
     * `POST /me/email`. The address does not move here -- it moves when the link in the mail to the new
     * address is opened, in a browser -- so the sentence says so and the block stays where it is.
     *
     * The local equality check is the one refusal this app makes itself. The API answers the same case with a
     * 422, but getting there costs the server an argon2 verify and the caller one of their per-IP mail slots,
     * for an answer a string comparison already holds.
     */
    fun changeEmail() {
        val snapshot = mutable.value
        if (snapshot.emailBusy || !snapshot.emailDirty) return
        val target = snapshot.newEmail.trim().lowercase()
        if (target == snapshot.email.trim().lowercase()) {
            mutable.update { it.copy(fieldErrors = it.fieldErrors + ("new_email" to AuthCopy.EMAIL_SAME)) }
            return
        }
        work.launch {
            mutable.update {
                it.copy(
                    emailBusy = true,
                    emailNotice = null,
                    error = null,
                    errorMessage = null,
                    fieldErrors = it.fieldErrors - "new_email" - "current_password",
                )
            }
            when (val result = account.changeEmail(target, snapshot.emailPassword)) {
                is ApiResult.Ok ->
                    mutable.update {
                        it.copy(
                            emailBusy = false,
                            // Both boxes are cleared, and the password box above all: it is a field of a data
                            // class that a crash dump or a Compose inspector prints in full.
                            newEmail = "",
                            emailPassword = "",
                            emailNotice = AuthCopy.changeEmailSent(target),
                        )
                    }
                is ApiResult.Err -> mutable.update { it.withEmailError(result.error) }
            }
        }
    }

    /**
     * `POST /me/email`'s four refusals, each on the box that can fix it. A screen-level error line would put
     * "that password is wrong" as far from the password box as the layout allows.
     */
    private fun SettingsUiState.withEmailError(error: TaldroError): SettingsUiState {
        val sentence = AuthCopy.changeEmailFailure(error)
        val field =
            when {
                error is TaldroError.InvalidCredentials -> "current_password"
                error is TaldroError.EmailTaken -> "new_email"
                error is TaldroError.Validation && error.fields.any { it.field == "new_email" } -> "new_email"
                else -> null
            }
        return if (field != null) {
            copy(emailBusy = false, error = error, fieldErrors = fieldErrors + (field to sentence))
        } else {
            // A 429 or a 503 is about the server, not about either box; it goes on the block's own line.
            copy(emailBusy = false, error = error, emailNotice = sentence)
        }
    }
```

`withError`'s `InvalidCredentials` arm gains the third sender, so a wrong password lands under the box that sent it:

```kotlin
            is TaldroError.InvalidCredentials ->
                copy(
                    error = error,
                    errorMessage = null,
                    // Three senders of a password now -- `DELETE /me`, `POST /me/password`, `POST /me/email` --
                    // and only one can be in flight. The busy flag says which box the refusal belongs to;
                    // without the `emailBusy` arm an email change's 401 landed under the password block.
                    fieldErrors =
                        fieldErrors +
                            when {
                                deleteAccountBusy -> "password" to "That password is wrong"
                                emailBusy -> "current_password" to AuthCopy.PASSWORD_WRONG
                                else -> "current_password" to "Current password is wrong"
                            },
                )
```

and `MAPPED_FIELDS` gains `"new_email"`.

Finally, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt`'s `settings(g)` builder takes the two new arguments, exactly as `SettingsEmailTest.settings` above.

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-account-email-and-verification 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest; echo "EXIT=$?"'`

Expected: `EXIT=0` — the five `VerificationTest` cases, the five `SettingsEmailTest` cases and every existing `SettingsViewModelTest` and `SessionTest` case green.

- [ ] **Step 5: The mutations**

1. Drop `capability.email &&` from `Verification`'s `show` → `the_banner_needs_a_session_an_unverified_address_and_a_server_with_mail` fails on `assertFalse(sh.graph.verification.state.value.show, "no mail on this server, no banner")`.
2. Invert the null test to `user.emailVerifiedAt != null` → `a_verified_address_is_not_nagged_about` fails on `assertFalse(sh.graph.verification.state.value.show)`.
3. Remove the `session.refreshUser()` call from `resend` → `a_resend_sends_once_says_so_and_then_asks_who_we_are` fails on `assertEquals(1, sh.server.calls().count { it == "GET /me" })`.
4. Remove the `if (busy.value) return` guard → `a_second_tap_while_the_first_is_in_flight_sends_nothing` fails on `assertEquals(1, sh.server.calls().count { it == "POST /me/verification/resend" })`.
5. Hard-code `emailVerified = true` in the `Ambient` update → `the_block_says_whether_the_address_is_confirmed` fails on `assertFalse(unverified.state.value.emailVerified)`.
6. Drop the local equality check from `changeEmail` → `changing_to_the_address_you_already_have_never_leaves_the_device` fails on `assertTrue(g.server.calls().none { it == "POST /me/email" }, "the app already knows this answer")`.
7. Keep `emailPassword` on the `Ok` arm → `a_change_sends_the_address_and_the_password_once_and_says_it_has_not_moved_yet` fails on `assertEquals("", vm.state.value.emailPassword)`.
8. Remove the `emailBusy` arm from `withError`'s `InvalidCredentials` → `a_wrong_password_lands_under_the_box_that_sent_it` fails on `assertEquals(AuthCopy.PASSWORD_WRONG, vm.state.value.fieldErrors["current_password"])`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/auth/Verification.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/auth/Session.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/auth/VerificationTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsEmailTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt
git commit -m "feat(app): the unverified-address state, Resend and Change email"
```

---

## Task 6: The account surfaces

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/VerificationBanner.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/EmailBlock.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AccountEmailTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`, `ui/screens/HomeScreen.kt`, `ui/screens/ScanScreen.kt`, `ui/nav/TaldroNavHost.kt`, `ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AuthShotsTest.kt`, `docs/brand/validation.md`
- Branch: `feat/app-account-email-and-verification` (continues Task 5)

**Interfaces:**
- Produces `Tags.HOME_VERIFY_BANNER` = `"home.verifyBanner"`, `HOME_VERIFY_RESEND` = `"home.verifyResend"`, `HOME_VERIFY_NOTICE` = `"home.verifyNotice"`, `SETTINGS_EMAIL_STATE` = `"settings.emailState"`, `SETTINGS_EMAIL_RESEND` = `"settings.emailResend"`, `SETTINGS_EMAIL_NOTICE` = `"settings.emailNotice"`, `SETTINGS_NEW_EMAIL` = `"settings.newEmail"`, `SETTINGS_EMAIL_PASSWORD` = `"settings.emailPassword"`, `SETTINGS_EMAIL_SAVE` = `"settings.emailSave"`, all appended to `Tags.all`.
- Produces `@Composable fun VerificationBanner(state: VerificationState, onResend: () -> Unit, bannerTag: String, resendTag: String, noticeTag: String, modifier: Modifier = Modifier)`.
- Produces `@Composable fun ColumnScope.EmailBlock(state: SettingsUiState, onNewEmail: (String) -> Unit, onPassword: (String) -> Unit, onSubmit: () -> Unit, onResend: () -> Unit)`.
- Modifies `HomeScreen(..., verification: VerificationState, onResendVerification: () -> Unit, ...)` and `ScanScreen(..., verification: VerificationState = VerificationState.HIDDEN, onResendVerification: () -> Unit = {}, ...)`.

- [ ] **Step 1: The failing tests**

Append to `TagsTest`:

```kotlin
    /** The auth lane, account half: the banner on Home and the email block in Settings. */
    @Test
    fun theAuthLaneComposesTheVerificationBannerAndTheEmailBlock() {
        assertEquals("home.verifyBanner", Tags.HOME_VERIFY_BANNER)
        assertEquals("home.verifyResend", Tags.HOME_VERIFY_RESEND)
        assertEquals("home.verifyNotice", Tags.HOME_VERIFY_NOTICE)
        assertEquals("settings.emailState", Tags.SETTINGS_EMAIL_STATE)
        assertEquals("settings.emailResend", Tags.SETTINGS_EMAIL_RESEND)
        assertEquals("settings.emailNotice", Tags.SETTINGS_EMAIL_NOTICE)
        assertEquals("settings.newEmail", Tags.SETTINGS_NEW_EMAIL)
        assertEquals("settings.emailPassword", Tags.SETTINGS_EMAIL_PASSWORD)
        assertEquals("settings.emailSave", Tags.SETTINGS_EMAIL_SAVE)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.HOME_VERIFY_BANNER,
                    Tags.HOME_VERIFY_RESEND,
                    Tags.HOME_VERIFY_NOTICE,
                    Tags.SETTINGS_EMAIL_STATE,
                    Tags.SETTINGS_EMAIL_RESEND,
                    Tags.SETTINGS_EMAIL_NOTICE,
                    Tags.SETTINGS_NEW_EMAIL,
                    Tags.SETTINGS_EMAIL_PASSWORD,
                    Tags.SETTINGS_EMAIL_SAVE,
                ),
            ),
        )
    }
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AccountEmailTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.VerificationState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.VerificationBanner
import com.taldro.app.ui.screens.EmailBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The two places the app says "confirm your address", on a device. Both read one `VerificationState`, so
 * this file is also the proof that neither invents a rule of its own.
 */
@RunWith(AndroidJUnit4::class)
class AccountEmailTest {
    @get:Rule
    val compose = createComposeRule()

    private val taps = mutableListOf<String>()

    private fun banner(state: VerificationState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                VerificationBanner(
                    state = state,
                    onResend = { taps += "resend" },
                    bannerTag = Tags.HOME_VERIFY_BANNER,
                    resendTag = Tags.HOME_VERIFY_RESEND,
                    noticeTag = Tags.HOME_VERIFY_NOTICE,
                )
            }
        }
    }

    private fun block(state: SettingsUiState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Column {
                    EmailBlock(
                        state = state,
                        onNewEmail = {},
                        onPassword = {},
                        onSubmit = { taps += "submit" },
                        onResend = { taps += "resend" },
                    )
                }
            }
        }
    }

    /**
     * A hidden state composes nothing at all -- not a collapsed row, not an empty Surface. Home's layout is a
     * column of measured children and a zero-height placeholder is still a child.
     * Mutation: return an empty `Surface` instead of returning early -> `assertDoesNotExist` fails.
     */
    @Test
    fun aHiddenBannerComposesNothing() {
        banner(VerificationState.HIDDEN)
        compose.onNodeWithTag(Tags.HOME_VERIFY_BANNER).assertDoesNotExist()
        compose.onNodeWithTag(Tags.HOME_VERIFY_RESEND).assertDoesNotExist()
    }

    /**
     * The banner names the address, because "we sent a link" with no address beside it cannot be checked
     * against an inbox -- and the address on file may be the typo that caused the whole problem.
     * Mutation: render `AuthCopy.verifyBanner("")` -> the `onNodeWithText` for the full sentence fails.
     */
    @Test
    fun theBannerNamesTheAddressAndOffersResend() {
        banner(VerificationState(show = true, email = "k@example.com", busy = false, notice = null))
        compose.onNodeWithTag(Tags.HOME_VERIFY_BANNER).assertIsDisplayed()
        compose.onNodeWithText("Verify your email — we sent a link to k@example.com").assertIsDisplayed()
        compose.onNodeWithTag(Tags.HOME_VERIFY_RESEND).assertIsEnabled().performClick()
        assertEquals(listOf("resend"), taps)
    }

    /**
     * While a resend is in flight the button is OFF, not hidden: it is the control the person just pressed,
     * and removing it under their thumb is the flicker that makes people press twice.
     * Mutation: ignore `state.busy` on the button -> `assertIsNotEnabled` fails.
     */
    @Test
    fun theResendIsDisabledWhileItIsInFlightAndItsAnswerIsShown() {
        banner(VerificationState(show = true, email = "k@example.com", busy = true, notice = null))
        compose.onNodeWithTag(Tags.HOME_VERIFY_RESEND).assertIsNotEnabled()
        banner(
            VerificationState(show = true, email = "k@example.com", busy = false, notice = AuthCopy.rateLimited(37)),
        )
        compose.onNodeWithTag(Tags.HOME_VERIFY_NOTICE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.rateLimited(37)).assertIsDisplayed()
    }

    /**
     * The block says the state in WORDS, not by colour alone (app spec: state is never carried by colour).
     * Mutation: render only a coloured dot -> both `onNodeWithText` assertions fail.
     */
    @Test
    fun theBlockSaysVerifiedOrNotInWords() {
        block(SettingsUiState(email = "k@example.com", emailVerified = true))
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_STATE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.EMAIL_VERIFIED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_RESEND).assertDoesNotExist()

        block(
            SettingsUiState(
                email = "k@example.com",
                emailVerified = false,
                verification = VerificationState(show = true, email = "k@example.com", busy = false, notice = null),
            ),
        )
        compose.onNodeWithText(AuthCopy.EMAIL_UNVERIFIED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_RESEND).assertIsDisplayed()
    }

    /**
     * Send confirmation needs both boxes. An address with no password is a request the API refuses with a 401
     * after spending an argon2 run, and the button being off says so before the tap.
     * Mutation: drop `state.emailDirty` from the enabled expression -> `assertIsNotEnabled` fails.
     */
    @Test
    fun sendConfirmationNeedsTheAddressAndThePassword() {
        block(SettingsUiState(email = "k@example.com", emailVerified = true, newEmail = "new@example.com"))
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_SAVE).assertIsNotEnabled()
        block(
            SettingsUiState(
                email = "k@example.com",
                emailVerified = true,
                newEmail = "new@example.com",
                emailPassword = "correct horse",
            ),
        )
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_SAVE).assertIsEnabled().performClick()
        assertEquals(listOf("submit"), taps)
    }

    /**
     * The confirmation says the address has NOT moved yet, and stays on screen. A sentence that faded would
     * be unreadable by anyone who looked away, and unassertable by a flow.
     * Mutation: render `emailNotice` in a snackbar-like transient -> `assertIsDisplayed` fails after idle.
     */
    @Test
    fun theConfirmationSaysTheAddressHasNotMovedYet() {
        block(
            SettingsUiState(
                email = "k@example.com",
                emailVerified = true,
                emailNotice = AuthCopy.changeEmailSent("new@example.com"),
            ),
        )
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_NOTICE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.changeEmailSent("new@example.com")).assertIsDisplayed()
    }
}
```

Append two cases to `AuthShotsTest`:

```kotlin
    @Test
    fun the_account_email_block_is_captured_light_and_dark() {
        val dark = mutableStateOf(false)
        val state =
            SettingsUiState(
                email = "k@example.com",
                savedDisplayName = "Kim",
                emailVerified = false,
                newEmail = "new@example.com",
                emailPassword = "••••••••",
                verification =
                    VerificationState(show = true, email = "k@example.com", busy = false, notice = null),
            )
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                Column {
                    VerificationBanner(
                        state = state.verification,
                        onResend = {},
                        bannerTag = Tags.HOME_VERIFY_BANNER,
                        resendTag = Tags.HOME_VERIFY_RESEND,
                        noticeTag = Tags.HOME_VERIFY_NOTICE,
                    )
                    EmailBlock(state = state, onNewEmail = {}, onPassword = {}, onSubmit = {}, onResend = {})
                }
            }
        }
        save("android-account-email-light")
        compose.runOnIdle { dark.value = true }
        save("android-account-email-dark")
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push`, then

`w0-build feat/app-account-email-and-verification 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `TagsTest.theAuthLaneComposesTheVerificationBannerAndTheEmailBlock` fails with `Unresolved reference: HOME_VERIFY_BANNER`, and the androidTest compile fails with `Unresolved reference: VerificationBanner` and `Unresolved reference: EmailBlock`. `EXIT=1`.

- [ ] **Step 3: Implement**

Add the nine constants to `Tags` (and to `all`), each with the KDoc that says what it is for; then create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/VerificationBanner.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.VerificationState

/**
 * "Verify your email — we sent a link to k@example.com", with **Resend**.
 *
 * It composes NOTHING when [VerificationState.show] is false -- not a collapsed row, not an empty `Surface`.
 * Home is a column of measured children and a zero-height placeholder is still a child; the banner has to be
 * absent rather than invisible.
 *
 * The tags are parameters because the same component is composed on two screens, and a tag names the screen
 * it is on (`<screen>.<element>`): one constant on both would give a Maestro `id:` two matches whenever
 * Settings is open over Home.
 */
@Composable
fun VerificationBanner(
    state: VerificationState,
    onResend: () -> Unit,
    bannerTag: String,
    resendTag: String,
    noticeTag: String,
    modifier: Modifier = Modifier,
) {
    if (!state.show) return
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth().testTag(bannerTag),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = AuthCopy.verifyBanner(state.email),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onResend,
                    // Off, not gone: this is the control the person just pressed, and removing it under a
                    // thumb is the flicker that makes people press twice -- which spends a mail slot.
                    enabled = !state.busy,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(resendTag),
                ) { Text(AuthCopy.RESEND) }
            }
            state.notice?.let {
                Text(text = it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag(noticeTag))
            }
        }
    }
}
```

`app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/EmailBlock.kt` renders the address, the state word, a **Resend** when the banner state says so, the two boxes, their field errors and the notice — with `enabled = state.emailDirty && !state.emailBusy` on `Tags.SETTINGS_EMAIL_SAVE`, the state word on `Tags.SETTINGS_EMAIL_STATE` reading `AuthCopy.EMAIL_VERIFIED` or `AuthCopy.EMAIL_UNVERIFIED`, the boxes on `Tags.SETTINGS_NEW_EMAIL` and `Tags.SETTINGS_EMAIL_PASSWORD` (the second with `PasswordVisualTransformation()`), `FieldError(state, "new_email")` and `FieldError(state, "current_password")` under them, and `state.emailNotice` on `Tags.SETTINGS_EMAIL_NOTICE`.

`SettingsScreen`'s `AccountBlock` calls `EmailBlock(state, vm::setNewEmail, vm::setEmailPassword, vm::changeEmail, vm::resendVerification)` immediately after the address line and before the display-name divider, so the block reads top-down: who you are, whether that works, how to change it. `AuthCopy.CURRENT_PASSWORD_LABEL` replaces the literal in the password block.

`HomeScreen` gains `verification: VerificationState` and `onResendVerification: () -> Unit` and composes the banner between the notice line and `SearchField`, padded `horizontal = GUTTER_DP.dp`; `ScanScreen` gains the same two parameters (defaulted, so `ScanScreen`'s other callers are unchanged) and forwards them; `MainNavHost` collects `graph.verification.state` beside `notice` and passes them, and adds `LaunchedEffect(graph) { graph.capabilities.refresh() }` — **only if the AI lane has not already added that line**.

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-account-email-and-verification 'app/e2e/run.sh --flows 01,12; echo "EXIT=$?"'`

Expected: `EXIT=0`; the instrumented suite includes the six `AccountEmailTest` cases and the new `AuthShotsTest` case, and flows 01 and 12 prove Home still works with a banner on it (the seeded user registers against `@taldro.test`, so on a staging with mail the banner **is** on screen during every e2e run — which is exactly the arrangement worth proving).

Bring back `android-account-email-light.png` and `android-account-email-dark.png` with the same base64 command as Task 4.

- [ ] **Step 5: The mutations**

1. Return an empty `Surface` from `VerificationBanner` instead of returning early → `aHiddenBannerComposesNothing` fails on `compose.onNodeWithTag(Tags.HOME_VERIFY_BANNER).assertDoesNotExist()`.
2. Render `AuthCopy.verifyBanner("")` → `theBannerNamesTheAddressAndOffersResend` fails on `compose.onNodeWithText("Verify your email — we sent a link to k@example.com").assertIsDisplayed()`.
3. Drop `enabled = !state.busy` from the Resend button → `theResendIsDisabledWhileItIsInFlightAndItsAnswerIsShown` fails on `compose.onNodeWithTag(Tags.HOME_VERIFY_RESEND).assertIsNotEnabled()`.
4. Replace the state word with a coloured dot → `theBlockSaysVerifiedOrNotInWords` fails on `compose.onNodeWithText(AuthCopy.EMAIL_VERIFIED).assertIsDisplayed()`.
5. Drop `state.emailDirty` from the Send-confirmation enabled expression → `sendConfirmationNeedsTheAddressAndThePassword` fails on `compose.onNodeWithTag(Tags.SETTINGS_EMAIL_SAVE).assertIsNotEnabled()`.
6. Remove `Tags.HOME_VERIFY_BANNER` from `Tags.all` → `TagsTest.theAuthLaneComposesTheVerificationBannerAndTheEmailBlock` fails on the `assertTrue(Tags.all.containsAll(...))`.

- [ ] **Step 6: Commit and open PR 3**

Add the account captures to `docs/brand/validation.md` in the same voice as Task 4's paragraph, then:

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/VerificationBanner.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/EmailBlock.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AccountEmailTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AuthShotsTest.kt \
        docs/brand/screenshots/android-account-email-light.png \
        docs/brand/screenshots/android-account-email-dark.png \
        docs/brand/validation.md
git commit -m "feat(app): the verification banner, Resend and Change email in Settings"
git push
gh pr create --title "feat(app): email verification state, Resend and Change email" --fill
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: that one `Verification` object owns the rule and two screens read it; that the banner is absent rather than invisible; that `changeEmail` refuses the account's own address locally and why; that the mailed confirmation link opens the web, with the copy that says so; the mutations run (Task 5 items 1–8, Task 6 items 1–6); the `EXIT=` lines.

---

## Task 7: Tokens — kind, expiry, read-only, and creation

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/auth/TokenSecret.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/TokenLine.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/TokensViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/TokenLineTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/TokensViewModelTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt`
- Branch: `feat/app-api-tokens-and-e2e` — **opens PR 4**

**Interfaces:**
- Produces `@JvmInline value class TokenSecret(private val value: String)` with `fun reveal(): String` and an overridden `toString()`.
- Produces `fun tokenBadges(token: TokenDto): List<String>` and `fun tokenSubtitle(token: TokenDto, now: Instant = Clock.System.now()): String` in `com.taldro.app.ui.text`.
- Produces `enum class TokenExpiry(val days: Long?, val label: String) { Never(null, AuthCopy.EXPIRY_NEVER), Days30(30, AuthCopy.EXPIRY_30), Days90(90, AuthCopy.EXPIRY_90), Year(365, AuthCopy.EXPIRY_365) }`.
- Produces `data class TokensUiState(val tokens: List<TokenDto>, val loading: Boolean, val busyTokenId: String?, val creating: Boolean, val name: String, val expiry: TokenExpiry, val readOnly: Boolean, val createBusy: Boolean, val secret: TokenSecret?, val secretName: String, val copied: Boolean, val nameError: String?, val error: TaldroError?, val errorMessage: String?)`.
- Produces `class TokensViewModel(account: AccountRepository, session: Session, scope: CoroutineScope? = null)` with `refresh()`, `revoke(id)`, `openCreate()`, `cancelCreate()`, `setName(String)`, `setExpiry(TokenExpiry)`, `setReadOnly(Boolean)`, `create()`, `markCopied()`, `dismissSecret()`, `clearError()`.
- Produces `AccountRepository.createToken(name: String, expiresInDays: Long?, readOnly: Boolean): ApiResult<CreatedTokenDto>`.
- Produces `SettingsEvent.TokensStale`; `SettingsUiState` loses `tokens`, `tokensLoading`, `busyTokenId`, and `SettingsViewModel` loses `refreshTokens()` and `revokeToken(id)`.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/TokenLineTest.kt`, which pins the row's two lines as pure functions:

```kotlin
package com.taldro.app.ui.text

import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.TokenKind
import com.taldro.app.auth.AuthCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * A token row says three things a person acts on -- which credential this is, whether it can write, and when
 * it stops working -- and says all three in WORDS. The API made all three visible in this release; before it,
 * a row could only be dated.
 */
class TokenLineTest {
    private val now = Instant.parse("2026-09-18T12:00:00Z")

    private fun token(
        kind: TokenKind? = TokenKind.SESSION,
        current: Boolean = false,
        readOnly: Boolean? = false,
        expiresAt: Instant? = null,
        lastUsedAt: Instant? = null,
    ) = TokenDto(
        createdAt = now - 30.days,
        current = current,
        id = "t-1",
        name = "phone",
        expiresAt = expiresAt,
        kind = kind,
        lastUsedAt = lastUsedAt,
        readOnly = readOnly,
    )

    /**
     * Mutation: return `emptyList()` for an api token -> the second assertion fails.
     */
    @Test
    fun the_badges_name_what_the_credential_is_and_what_it_may_do() {
        assertEquals(listOf(AuthCopy.BADGE_THIS_DEVICE), tokenBadges(token(current = true)))
        assertEquals(listOf(AuthCopy.BADGE_API_TOKEN), tokenBadges(token(kind = TokenKind.API)))
        assertEquals(
            listOf(AuthCopy.BADGE_API_TOKEN, AuthCopy.BADGE_READ_ONLY),
            tokenBadges(token(kind = TokenKind.API, readOnly = true)),
        )
        assertEquals(emptyList(), tokenBadges(token()))
    }

    /**
     * `kind` and `read_only` are nullable in the document while the API always sends them. A server one
     * release behind therefore renders as it did before this feature -- a session that can write -- rather
     * than as a blank row or, worse, as an API token.
     * Mutation: treat a null `kind` as `TokenKind.API` -> `assertEquals(emptyList(), ...)` fails.
     */
    @Test
    fun a_token_from_an_older_server_reads_as_the_session_it_is() {
        assertEquals(emptyList(), tokenBadges(token(kind = null, readOnly = null)))
    }

    /**
     * The subtitle dates the row and says when it stops working. "never expires" is stated rather than left
     * out: an absent expiry and an expiry nobody rendered look identical.
     * Mutation: drop the `?: AuthCopy.EXPIRES_NEVER` -> the first assertion loses its last clause.
     */
    @Test
    fun the_subtitle_dates_the_row_and_names_its_expiry() {
        assertEquals(
            "last used 2 days ago · added 19 Aug · never expires",
            tokenSubtitle(token(lastUsedAt = now - 2.days), now),
        )
        assertEquals(
            "added 19 Aug · expires in 6 days",
            tokenSubtitle(token(expiresAt = now + 6.days), now),
        )
        // A token past its expiry is not listed by the API, but a clock that is behind can show one.
        assertEquals(
            "added 19 Aug · expires yesterday",
            tokenSubtitle(token(expiresAt = now - 1.days), now),
        )
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/TokensViewModelTest.kt`. Its cases, each with the mutation named in the KDoc:

- `the_list_shows_both_kinds_with_their_expiry_and_flag` — `GET /me/tokens` canned with a session row and an API row carrying `kind`, `expires_at` and `read_only`, asserting the decoded `TokenDto`s reach the state intact. *Mutation: drop `readOnly` from `createdTokenBody`'s sibling `tokenBody` and the assertion `assertEquals(true, state.tokens[1].readOnly)` fails.*
- `creating_a_token_sends_the_name_the_days_and_the_flag_once` — asserts the `POST /me/tokens` body is `{"name":"backup","expires_in_days":90,"read_only":true}` and that `expires_in_days` is **absent** for `TokenExpiry.Never`. *Mutation: send `expiresInDays = 0` for Never → `assertFalse(body.containsKey("expires_in_days"))` fails.*
- `the_secret_is_published_once_and_is_gone_the_moment_it_is_dismissed` — after `create()`, `state.secret!!.reveal()` is the canned token and `state.secretName` is the name; after `dismissSecret()`, `state.secret` is null; a `refresh()` afterwards never brings it back, because `GET /me/tokens` has no such field. *Mutation: keep `secret` on `dismissSecret` → `assertNull(vm.state.value.secret)` fails.*
- `the_secret_never_prints_itself` — `assertEquals("TokenSecret(hidden)", TokenSecret("tal_abc").toString())` and `assertFalse(vm.state.value.toString().contains("tal_abc"))` after a create. *Mutation: delete the `toString()` override → the first assertion reads `TokenSecret(value=tal_abc)` and the second fails too.*
- `a_blank_name_never_leaves_the_device` — `create()` with a blank name records no request and sets `nameError` to `AuthCopy.TOKEN_NAME_REQUIRED`. *Mutation: remove the guard → `assertTrue(g.server.calls().none { it == "POST /me/tokens" })` fails.*
- `a_duplicate_name_lands_on_the_name_box_and_the_panel_stays_open` — `fail(..., 409, "token_name_taken")`; `nameError == AuthCopy.TOKEN_NAME_TAKEN`, `creating` still true, `name` unchanged. *Mutation: close the panel on any error → `assertTrue(vm.state.value.creating)` fails.*
- `an_api_token_cannot_mint_a_token_and_is_told_why` — `fail(..., 403, "forbidden", details = {"reason":"session_required"})`; `errorMessage == AuthCopy.SESSION_REQUIRED`. *Mutation: drop the reason check → the assertion reads "Something went wrong".*
- `revoking_the_current_row_signs_out_and_revoking_another_refetches` — the `current` row calls `session.signOut`, another row issues one `DELETE` and one `GET /me/tokens`. *Mutation: treat `current` like any other row → `assertEquals(null, g.session.current.value)` fails.*

Extend `AccountBodies.kt`:

```kotlin
@Suppress("LongParameterList")
fun tokenBody(
    id: String,
    name: String,
    current: Boolean,
    lastUsedAt: String? = null,
    kind: String = "session",
    expiresAt: String? = null,
    readOnly: Boolean = false,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("name", name)
        put("created_at", ACCOUNT_TS)
        put("last_used_at", if (lastUsedAt == null) JsonNull else JsonPrimitive(lastUsedAt))
        put("current", current)
        put("kind", kind)
        put("expires_at", if (expiresAt == null) JsonNull else JsonPrimitive(expiresAt))
        put("read_only", readOnly)
    }

/** `POST /me/tokens`'s 201. The only body in the whole API that carries a bearer in plain text. */
fun createdTokenBody(
    id: String,
    name: String,
    token: String,
    expiresAt: String? = null,
    readOnly: Boolean = false,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("name", name)
        put("token", token)
        put("kind", "api")
        put("created_at", ACCOUNT_TS)
        put("expires_at", if (expiresAt == null) JsonNull else JsonPrimitive(expiresAt))
        put("read_only", readOnly)
    }
```

`SettingsViewModelTest`'s `a_password_change_reports_its_field_error_and_a_success_refetches_the_token_list` is rewritten as `a_password_change_reports_its_field_error_and_says_the_token_list_is_stale`: it collects `vm.events` and asserts `SettingsEvent.TokensStale` is emitted on the 204, and drops the `settingsWithTokens` helper and the two `vm.state.value.tokens` assertions, which now belong to `TokensViewModelTest`.

- [ ] **Step 2: Run them, see them fail**

Run: `git switch main && git pull && git switch -c feat/app-api-tokens-and-e2e && git push -u origin feat/app-api-tokens-and-e2e`, then

`w0-build feat/app-api-tokens-and-e2e 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.TokensViewModelTest" --tests "com.taldro.app.ui.text.TokenLineTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: TokensViewModel`, `Unresolved reference: TokenSecret`, `Unresolved reference: tokenBadges`, `Unresolved reference: TokenExpiry`. `EXIT=1`.

- [ ] **Step 3: Implement**

`TokenSecret.kt`:

```kotlin
package com.taldro.app.auth

import kotlin.jvm.JvmInline

/**
 * The one bearer the API ever puts in a response body (`CreatedTokenDto.token`), wrapped so that it cannot
 * print itself.
 *
 * This is not decoration. The secret is held in a `data class` UI state, and a `data class` prints every field
 * in its generated `toString()` -- which is what a crash report, the Compose layout inspector, a `println`
 * during a debugging session and any future logging of the state would all reach for. The value class costs
 * nothing at runtime and makes "never logged" a property of the type rather than a rule people remember.
 *
 * [reveal] is the only way out, and it has exactly two callers: the clipboard and the one `Text` that shows
 * the secret. Both are on a surface that carries `FLAG_SECURE`.
 */
@JvmInline
value class TokenSecret(
    private val value: String,
) {
    fun reveal(): String = value

    override fun toString(): String = "TokenSecret(hidden)"
}
```

`TokenLine.kt`:

```kotlin
package com.taldro.app.ui.text

import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.TokenKind
import com.taldro.app.auth.AuthCopy
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * What a row says about itself, in words.
 *
 * `kind` and `read_only` are `required: false` in the document while the API always sends them, so an absent
 * one is a GAP rather than a state and takes the value migration 0003 gave the existing rows: a session that
 * may write. Reading an absent `kind` as an API token would relabel every row of a server one release behind.
 */
fun tokenBadges(token: TokenDto): List<String> =
    buildList {
        when {
            token.current -> add(AuthCopy.BADGE_THIS_DEVICE)
            token.kind == TokenKind.API -> add(AuthCopy.BADGE_API_TOKEN)
        }
        if (token.readOnly == true) add(AuthCopy.BADGE_READ_ONLY)
    }

/**
 * "last used 2 minutes ago · added 14 Mar · expires in 6 days". The expiry clause is always present: an absent
 * expiry and an expiry nobody rendered look exactly alike, and "never expires" is the fact a person checking
 * a long-lived script key came to the screen for.
 */
fun tokenSubtitle(
    token: TokenDto,
    now: Instant = Clock.System.now(),
): String =
    listOfNotNull(
        token.lastUsedAt?.let { "last used ${formatRelative(it, now)}" },
        "added ${formatDate(token.createdAt, now)}",
        token.expiresAt?.let { "expires ${formatRelative(it, now)}" } ?: AuthCopy.EXPIRES_NEVER,
    ).joinToString(" · ")
```

`AccountRepository.createToken`:

```kotlin
    /**
     * `POST /me/tokens`. The 201 carries the secret and nothing else ever will -- `GET /me/tokens` has no such
     * field and the API stores only a hash. Only a SESSION may call this (403 `session_required` otherwise):
     * a token that could mint tokens would be a token that cannot be revoked.
     */
    suspend fun createToken(
        name: String,
        expiresInDays: Long?,
        readOnly: Boolean,
    ): ApiResult<CreatedTokenDto> =
        client.call {
            account.createToken(
                CreateTokenRequest(name = name, expiresInDays = expiresInDays, readOnly = readOnly),
            )
        }
```

`TokensViewModel.kt` holds the list, the revoke (with the `current` → `session.signOut` rule lifted verbatim from `SettingsViewModel`), and the create panel. `create()` trims the name, refuses a blank one locally with `AuthCopy.TOKEN_NAME_REQUIRED`, sends `expiry.days` (null for `Never`, so the field is omitted), publishes `TokenSecret(created.token)` with `secretName = created.name`, clears the panel's inputs and refetches the list; every failure goes through `AuthCopy.createTokenFailure`, with `TokenNameTaken` landing on `nameError` and leaving `creating` true so the name can be corrected in place.

`SettingsViewModel` drops `tokens`, `tokensLoading`, `busyTokenId`, `refreshTokens()` and `revokeToken(id)`; `busy` loses those two terms; `savePassword`'s success emits `SettingsEvent.TokensStale` instead of calling `refreshTokens()`:

```kotlin
sealed interface SettingsEvent {
    data object Left : SettingsEvent

    /**
     * `POST /me/password` revoked every other token, so the list on the screen below is stale. An EVENT and
     * not a call: the list lives in `TokensViewModel` now (`SettingsViewModel` was 677 lines and detekt's
     * `LargeClass` threshold is 600), and one screen forwarding one event is a visible seam where a
     * cross-view-model call would have been an invisible one.
     */
    data object TokensStale : SettingsEvent
}
```

`AppGraph.tokensViewModel(): TokensViewModel = TokensViewModel(account = account, session = session)`.

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-api-tokens-and-e2e 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest; echo "EXIT=$?"'` → `EXIT=0`, the three `TokenLineTest` cases, the eight `TokensViewModelTest` cases and the whole adjusted `SettingsViewModelTest` green.

- [ ] **Step 5: The mutations**

Run the eight named in the KDocs of Step 1 plus:

9. Read a null `TokenDto.kind` as `TokenKind.API` in `tokenBadges` → `a_token_from_an_older_server_reads_as_the_session_it_is` fails on `assertEquals(emptyList(), tokenBadges(token(kind = null, readOnly = null)))`.
10. Drop the `?: AuthCopy.EXPIRES_NEVER` from `tokenSubtitle` → `the_subtitle_dates_the_row_and_names_its_expiry` fails on `assertEquals("last used 2 days ago · added 19 Aug · never expires", …)`.
11. Delete `TokenSecret.toString()` → `the_secret_never_prints_itself` fails on `assertEquals("TokenSecret(hidden)", TokenSecret("tal_abc").toString())`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/auth/TokenSecret.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/TokenLine.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/vm/TokensViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/TokenLineTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/TokensViewModelTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsViewModelTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/AccountBodies.kt
git commit -m "feat(app): API tokens with kind, expiry and read-only, and a secret that cannot print itself"
```

---

## Task 8: The token surfaces and `FLAG_SECURE`

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SecureSurface.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SecureSurface.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/SecureSurface.ios.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/TokensBlock.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/TokensBlockTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SecureSurfaceTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`, `ui/nav/TaldroNavHost.kt`, `ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AuthShotsTest.kt`, `docs/brand/validation.md`
- Branch: `feat/app-api-tokens-and-e2e` (continues Task 7)

**Interfaces:**
- Produces `@Composable expect fun SecureSurface()` and its two actuals.
- Produces `Tags.SETTINGS_TOKEN_CREATE` = `"settings.tokenCreate"`, `SETTINGS_TOKEN_NAME` = `"settings.tokenName"`, `SETTINGS_TOKEN_READ_ONLY` = `"settings.tokenReadOnly"`, `SETTINGS_TOKEN_SUBMIT` = `"settings.tokenSubmit"`, `SETTINGS_TOKEN_CANCEL` = `"settings.tokenCancel"`, `SETTINGS_TOKEN_SECRET` = `"settings.tokenSecret"`, `SETTINGS_TOKEN_SECRET_COPY` = `"settings.tokenSecretCopy"`, `SETTINGS_TOKEN_SECRET_DONE` = `"settings.tokenSecretDone"`, `SETTINGS_TOKEN_ERROR` = `"settings.tokenError"`, all in `Tags.all`; plus the builders `settingsTokenExpiry(expiry: TokenExpiry): String` = `"settings.tokenExpiry.${expiry.wire}"` and `settingsTokenBadges(tokenId: String): String` = `"settings.tokenBadges.$tokenId"`, both out of `all`.
- Produces `@Composable fun ColumnScope.TokensBlock(state: TokensUiState, vm: TokensViewModel, clipboard: ClipboardManager)`.
- Modifies `SettingsScreen(vm, tokens: TokensViewModel, onBack, onHub, onMembers, onSwitch, onLeft, modifier, section)`.

- [ ] **Step 1: The failing tests**

Append the tag case to `TagsTest` in the shape of Tasks 4 and 6.

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SecureSurfaceTest.kt`:

```kotlin
package com.taldro.app.android

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.platform.SecureSurface
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The secret must not reach a screenshot, a screen recording or the Recents thumbnail. On Android that is one
 * window flag, and this is the test that it is actually set -- and, just as importantly, CLEARED: a window
 * left secure would silently break every screenshot the rest of the app takes, including `BrandMarkTest`.
 */
@RunWith(AndroidJUnit4::class)
class SecureSurfaceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun flag(): Int =
        compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE

    /**
     * Mutation: drop the `onDispose { window.clearFlags(FLAG_SECURE) }` -> the third assertion reads
     * FLAG_SECURE and every later screenshot in the suite comes back black.
     */
    @Test
    fun the_window_is_secure_only_while_the_surface_is_composed() {
        val secret = mutableStateOf(false)
        compose.setContent { if (secret.value) SecureSurface() }
        compose.waitForIdle()
        assertEquals(0, flag())
        compose.runOnIdle { secret.value = true }
        compose.waitForIdle()
        assertEquals(WindowManager.LayoutParams.FLAG_SECURE, flag())
        compose.runOnIdle { secret.value = false }
        compose.waitForIdle()
        assertEquals(0, flag())
    }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/TokensBlockTest.kt` with five cases:

- `everyRowNamesItsKindItsExpiryAndItsFlag` — a session row, an API row with an expiry, and a read-only API row; asserts `settingsTokenBadges(id)` carries the words `API token` and `read-only`, and that the subtitle text includes `never expires` / `expires in 6 days`. *Mutation: render only `token.name` on a row → `compose.onNodeWithText("read-only").assertIsDisplayed()` fails.*
- `theCreatePanelOffersTheFourExpiriesAndTheReadOnlySwitch` — taps `settings.tokenCreate`, asserts the four `settingsTokenExpiry(...)` nodes, the switch and the help line `AuthCopy.READ_ONLY_HELP`. *Mutation: drop the `Year` preset → `compose.onNodeWithTag(Tags.settingsTokenExpiry(TokenExpiry.Year)).assertIsDisplayed()` fails.*
- `theSecretIsShownOnceWithACopyControlAndTheWarning` — state carrying a `TokenSecret`; asserts `settings.tokenSecret` shows the value, `AuthCopy.TOKEN_CREATED` is on screen, **Copy** puts the value on the clipboard and the label becomes `AuthCopy.COPIED`. *Mutation: render `state.secret.toString()` instead of `.reveal()` → `compose.onNodeWithText("tal_abcdefgh").assertIsDisplayed()` fails with `TokenSecret(hidden)` on screen.*
- `dismissingTheSecretRemovesItAndTheListIsBackWithoutIt` — after `settings.tokenSecretDone`, `settings.tokenSecret` does not exist and neither does any node whose text is the secret. *Mutation: leave the secret node composed under the list → `compose.onNodeWithTag(Tags.SETTINGS_TOKEN_SECRET).assertDoesNotExist()` fails.*
- `theSecretPanelIsTheOnlyOneThatIsSecured` — asserts that the `SecureSurface()` call sits inside the `state.secret != null` branch by composing the block with and without a secret inside a `createAndroidComposeRule<ComponentActivity>` and reading the flag. *Mutation: hoist `SecureSurface()` to the block's top level → the no-secret assertion `assertEquals(0, flag())` fails.*

Append the two token captures to `AuthShotsTest` (`android-tokens-{light,dark}` from the list with all three row kinds, `android-token-secret-{light,dark}` from the create panel with the secret shown).

- [ ] **Step 2: Run them, see them fail**

`w0-build feat/app-api-tokens-and-e2e 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `TagsTest` fails on `Unresolved reference: SETTINGS_TOKEN_CREATE`; the androidTest compile fails on `Unresolved reference: SecureSurface` and `Unresolved reference: TokensBlock`. `EXIT=1`.

- [ ] **Step 3: Implement**

```kotlin
// app/shared/src/commonMain/kotlin/com/taldro/app/platform/SecureSurface.kt
package com.taldro.app.platform

import androidx.compose.runtime.Composable

/**
 * While this is composed, the window may not be captured: no screenshot, no screen recording, no Recents
 * thumbnail. Composed by exactly one caller -- the panel that shows a freshly created API token, which is the
 * only place in this app where a live bearer is ever on screen.
 *
 * It is scoped to the SURFACE and not to the screen, and it is cleared on dispose, because a window left
 * secure breaks every later capture in the process -- `BrandMarkTest`'s among them, which would come back
 * black with no explanation.
 *
 * Where the platform cannot do this, the actual is a documented no-op rather than an error: refusing to
 * compose the panel would be refusing to show a person the token they just asked for.
 */
@Composable
expect fun SecureSurface()
```

The Android actual finds the Activity by unwrapping `LocalContext.current`'s `ContextWrapper` chain and sets and clears `WindowManager.LayoutParams.FLAG_SECURE` in a `DisposableEffect(Unit)`; the iOS actual is an empty body whose KDoc records that UIKit has no per-window equivalent, that `UIScreen.isCaptured` observes rather than prevents, and that iOS is parked at the owner's request.

`TokensBlock.kt` renders, in order: `AuthCopy.TOKENS_INTRO`; the rows (each with `Tags.settingsToken(id)`, the name, `tokenBadges` on `Tags.settingsTokenBadges(id)`, `tokenSubtitle`, and the existing `HoldToConfirm` labelled `AuthCopy.SIGN_OUT` or `AuthCopy.REVOKE`); then either the secret panel, or the create panel, or the **Create token** button — never two of the three, because the secret is the answer to the panel and the panel is the answer to the button. The secret panel opens with `SecureSurface()`, then the value on `Tags.SETTINGS_TOKEN_SECRET` in `MaterialTheme.typography.tagMono`, `AuthCopy.TOKEN_CREATED`, **Copy** (`clipboard.setText(AnnotatedString(secret.reveal()))`, label `AuthCopy.COPIED` once tapped) and **Done**.

`SettingsScreen` takes `tokens: TokensViewModel`, collects its state, renames the group heading to `AuthCopy.TOKENS_HEADING`, replaces `DeviceBlock` with `TokensBlock`, and extends its existing event collector:

```kotlin
    LaunchedEffect(vm, tokens) {
        vm.events.collect { event ->
            when (event) {
                is SettingsEvent.Left -> onLeft()
                // The password change revoked every other token; the list below is a screenshot of a moment
                // that has passed.
                is SettingsEvent.TokensStale -> tokens.refresh()
            }
        }
    }
```

`MainNavHost`'s `composable<SettingsRoute>` passes `tokens = viewModel { graph.tokensViewModel() }`.

- [ ] **Step 4: Run them, see them pass**

`w0-build feat/app-api-tokens-and-e2e 'app/e2e/run.sh --flows 12; echo "EXIT=$?"'` → `EXIT=0`; the instrumented suite carries `SecureSurfaceTest`, the five `TokensBlockTest` cases and the four new `AuthShotsTest` captures, and flow 12 proves Settings still opens and signs out with the block replaced. Bring back the four PNGs.

- [ ] **Step 5: The mutations**

The five named in Step 1, plus:

6. Remove the `onDispose { window.clearFlags(FLAG_SECURE) }` → `the_window_is_secure_only_while_the_surface_is_composed` fails on the final `assertEquals(0, flag())`, and — as the KDoc predicts — every screenshot captured after it in the same run comes back black, which is the second, louder signal.
7. Hoist `SecureSurface()` out of the `state.secret != null` branch → `theSecretPanelIsTheOnlyOneThatIsSecured` fails on `assertEquals(0, flag())`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/platform/SecureSurface.kt \
        app/shared/src/androidMain/kotlin/com/taldro/app/platform/SecureSurface.android.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/platform/SecureSurface.ios.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/TokensBlock.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/TokensBlockTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SecureSurfaceTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AuthShotsTest.kt \
        docs/brand/screenshots/android-tokens-light.png \
        docs/brand/screenshots/android-tokens-dark.png \
        docs/brand/screenshots/android-token-secret-light.png \
        docs/brand/screenshots/android-token-secret-dark.png \
        docs/brand/validation.md
git commit -m "feat(app): create an API token and show its secret once, behind FLAG_SECURE"
```

---

## Task 9: The two Maestro flows

**Files:**
- Create: `app/e2e/flows/16-forgot-password.yaml`, `app/e2e/flows/17-api-token.yaml`
- Modify: `app/e2e/seed.sh`, `app/e2e/run.sh`
- Branch: `feat/app-api-tokens-and-e2e` (continues Task 8) — **closes PR 4**

**Interfaces:**
- Produces `E2E_SERVER_EMAIL` and `E2E_REGISTRATION` in `$OUT_DIR/env.pass1`, read from `GET /api/v1/server`.

**What these two flows do and do not cover.** Staging has real mail on and no flow can read a mailbox; no mailbox reader is invented here. Covered end to end: **Forgot password?** is on screen against a server with mail, the reset mode opens, an address is submitted and the **uniform sentence** comes back from the real API; a real API token is **created** against staging, its secret is **shown exactly once**, the row appears with its kind, expiry and read-only badges, and the token is **revoked**. Not covered, deliberately and permanently: that a mail was actually sent, that it arrived, what is in it, that the link works, and anything behind `/verify` or `/reset` — those are web surfaces (plan, "Which auth surfaces") and the API lane's own tests cover them with Mailpit. The spec's flow 16 sketch has the harness fetch a Mailpit link and drive the emulator's browser; that half is dropped, because staging sends through a real relay and there is no sink to read.

- [ ] **Step 1: The failing flows**

`16-forgot-password.yaml` launches with `clearState: true`, waits for `signin.root`, gates its body on `${E2E_SERVER_EMAIL}` being `true` via `runFlow: when: true: ...` with one loud `- evalScript: ${console.log('flow 16 SKIPPED: this server sends no mail')}` in the other arm, taps `signin.forgot`, waits for `signin.forgotSubmit`, types `no-such-${RUN_ID}@taldro.invalid` into `signin.email`, hides the keyboard, taps `signin.forgotSubmit`, and asserts `signin.forgotSent` with `text: "If that address has an account, a mail is on its way."` inside an `extendedWaitUntil` of 40 000 ms. Its header comment records that `.invalid` is RFC 2606 reserved so no account can ever exist there and no relay can ever deliver, and that the run spends one per-IP mail slot.

`17-api-token.yaml` runs `subflows/sign-in.yaml`, taps `home.hub` → `hub.settings`, scrolls to `settings.tokenCreate`, taps it, types `e2e-${RUN_ID}` into `settings.tokenName`, taps `settings.tokenExpiry.d30` and `settings.tokenReadOnly`, taps `settings.tokenSubmit`, asserts `settings.tokenSecret` and the text `Copy it now. This is the only time it is shown.`, taps `settings.tokenSecretCopy`, taps `settings.tokenSecretDone`, asserts `settings.tokenSecret` is gone, asserts the new row's badges node shows `API token` and `read-only`, then holds `settings.tokenRevoke.*` to confirm and asserts the row is gone. It cleans up after itself because token names are unique per user and a leftover would make the next run's create answer 409.

- [ ] **Step 2: Run them, see them fail**

`w0-build feat/app-api-tokens-and-e2e 'app/e2e/run.sh --flows 16,17; echo "EXIT=$?"'`

Expected: flow 16 fails immediately — `${E2E_SERVER_EMAIL}` is undefined, so Maestro has no `-e` flag for it and the `when:` expression is never true, and the flow completes having asserted nothing, which `run.sh` reports as a pass. That is the wrong kind of green, so the real expectation for this step is flow **17** failing at `extendedWaitUntil: visible: id: "settings.tokenCreate"` if any of Task 8 is missing on the branch, and flow 16 logging the SKIP line. `EXIT` is non-zero only for 17.

- [ ] **Step 3: Seed the two facts**

In `app/e2e/seed.sh`'s `pass1`, before the env block:

```bash
  local server
  server="$(api GET /server -)"
```

and inside the block:

```bash
    echo "E2E_SERVER_EMAIL=$(printf '%s' "$server" | jq -r .email)"
    echo "E2E_REGISTRATION=$(printf '%s' "$server" | jq -r .registration)"
```

with the comment that flow 16 reads the first to decide whether it has anything to assert, and that the second is written for the register flows to use next. The header's `Environment:` line is unchanged (nothing new is required of the operator).

In `app/e2e/run.sh`'s `usage` heredoc, the Environment paragraph gains:

```
Flow 16 asks the target instance for a password-reset mail for an address under the reserved TLD
`.invalid`, so no account can exist and no relay can deliver. It still spends ONE of the instance's
per-IP mail slots (TALDRO_MAIL_IP_LIMIT, default 10/1h): more than ten full-suite runs from the same
egress IP inside an hour will make it fail with `rate_limited`, which is an answer, not a flake.
It is skipped, with one loud line, on an instance whose GET /server reports "email": false.
```

- [ ] **Step 4: Run them, see them pass**

`w0-build feat/app-api-tokens-and-e2e 'app/e2e/run.sh --flows 16,17; echo "EXIT=$?"'` → `EXIT=0`, the log reading `selected 2 flow file(s): 16-forgot-password.yaml,17-api-token.yaml` and `step 4: pass 1 (2 flow file(s))` green. Then the whole set once, to prove the two new flows cost the others nothing:

`w0-build feat/app-api-tokens-and-e2e 'app/e2e/run.sh; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. Hard-code `E2E_SERVER_EMAIL=false` in `env.pass1` → flow 16 logs `flow 16 SKIPPED: this server sends no mail` and asserts nothing; flip it back and confirm the assertion runs. This is the gate's own proof.
2. Remove the `if (state.capability.email)` guard from `SignInScreen` and point the emulator at an instance with `email: false` (or temporarily seed `E2E_SERVER_EMAIL=true` against one) → flow 16 fails at `extendedWaitUntil: visible: id: "signin.forgotSubmit"` after the tap, because the API answers 503 and the sentence never arrives.
3. In `TokensViewModel.dismissSecret`, leave `secret` in place → flow 17 fails at `assertNotVisible: id: "settings.tokenSecret"`, which is the flow's whole reason for existing: the secret is shown once.

- [ ] **Step 6: Commit and open PR 4**

```bash
git add app/e2e/flows/16-forgot-password.yaml \
        app/e2e/flows/17-api-token.yaml \
        app/e2e/seed.sh app/e2e/run.sh
git commit -m "test(app): end-to-end forgot-password and API-token flows against staging"
git push
gh pr create --title "feat(app): API tokens with kind, expiry and read-only, and the auth e2e flows" --fill
gh pr diff <n> --name-only     # only app/ and docs/ paths; no .env.e2e, no credential
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: exactly what the two flows assert and — explicitly — what they never assert and why (no mailbox reader, no mailed link, nothing behind `/verify` or `/reset`); that flow 16 uses a `.invalid` address and spends one per-IP mail slot per run; that flow 17 revokes what it creates because token names are unique per user; that the token block moved to its own view model and why (detekt `LargeClass`, threshold 600, `SettingsViewModel.kt` at 677 lines); the mutations run (Task 7 items 1–11, Task 8 items 1–7, Task 9 items 1–3); the `EXIT=` lines.

---

## Task 10: The whole gate, and the PR checklist

**Files:** none new; this task runs everything and fixes what it finds.
- Branch: `chore/app-auth-gate` (only if something needs fixing; otherwise no PR)

- [ ] **Step 1: The Kotlin gate**

Run: `git switch main && git pull && git push`, then

`w0-build main 'mise run app:client:check && mise run app:check; echo "EXIT=$?"'`

Expected: the committed client is not stale (this lane changed no generated file at all); ktlint and detekt clean with `maxIssues: 0` — in particular `LargeClass` on `SettingsViewModel`, which is why the token block moved; `bash e2e/test-lib.sh` green; `:shared:testDebugUnitTest`, `:androidApp:testDebugUnitTest` and `:androidApp:testReleaseUnitTest` green with `ServerCapabilitiesTest`, `AuthCopyTest`, `VerificationTest`, `SignInForgotTest`, `SettingsEmailTest`, `TokensViewModelTest`, `TokenLineTest`, `TagsTest`, `SettingsViewModelTest`, `SignInViewModelTest` and `SessionTest` among them; `:shared:compileCommonMainKotlinMetadata`, `:androidApp:assembleDebug`, `:androidApp:verifyReleaseManifest` and `:androidApp:compileDebugAndroidTestKotlin` all through. `EXIT=0`.

- [ ] **Step 2: The two Apple compile tasks**

They are in CI's `app` job and **not** in `mise run app:check`, so they are named here explicitly:

`w0-build main 'cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0`.

This is the only iOS gate this lane owes: it proves `SecureSurface.ios.kt` exists and type-checks and that nothing in the new shared code reached for a JVM type. No simulator is booted, no iOS flow is added, and iOS stays parked.

- [ ] **Step 3: The manifest is untouched**

`git diff --stat main~4..main -- app/androidApp/src/main/AndroidManifest.xml ui/ deploy/` must print nothing. This lane claims no app-link path, adds no `/.well-known/assetlinks.json` and does not widen `/t/*`; `ui/server/tests/aasa.rs` is green because nothing touched it. If this command prints anything, the decision recorded under *Which auth surfaces* was broken somewhere and the PR that did it is the one to revert.

- [ ] **Step 4: The emulator**

`w0-build main 'app/e2e/run.sh; echo "EXIT=$?"'` → `EXIT=0`: the whole instrumented suite (`SignInAuthSurfacesTest`, `AccountEmailTest`, `TokensBlockTest`, `SecureSurfaceTest`, `AuthShotsTest`, and `BrandMarkTest` — which is the canary for a `FLAG_SECURE` left set) and every flow, `16-forgot-password` and `17-api-token` included. One run of the emulator at a time; `run.sh` takes `/tmp/taldro-e2e.lock` itself and is never wrapped in `flock`. If it hangs, the only adb this lane may kill is its own run's.

- [ ] **Step 5: The mutation pass**

For each "Mutation:" line in Tasks 1–9, apply it, run the named test on the build host, see red, revert. Record any test that stayed green — that is a test to fix before the release. The five that matter most and must be run whatever else is skipped:

- Task 4 mutation 1, the `capability.email` guard removed → `theForgotLinkIsAbsentWithoutMailAndPresentWithIt` fails on `compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertDoesNotExist()`. This is "hide what the server cannot do".
- Task 3 mutation 4, the fake's `/auth/forgot` answering `notFound` → `an_unknown_address_gets_the_same_sentence_as_a_known_one` fails on the second `assertEquals(AuthCopy.FORGOT_SENT, vm.state.value.errorMessage)`. This is "no account enumeration".
- Task 7 mutation 11, `TokenSecret.toString()` deleted → `the_secret_never_prints_itself` fails on `assertEquals("TokenSecret(hidden)", TokenSecret("tal_abc").toString())`. This is "never logged".
- Task 8 mutation 6, the `clearFlags(FLAG_SECURE)` on dispose removed → `the_window_is_secure_only_while_the_surface_is_composed` fails on the final `assertEquals(0, flag())`. This is "excluded from screenshots and recents, and only there".
- Task 9 mutation 3, the secret kept after `dismissSecret` → flow 17 fails at `assertNotVisible: id: "settings.tokenSecret"`. This is "shown exactly once".

- [ ] **Step 6: The spec sweep**

Walk the spec's *Clients* → **Android** list and tick every clause against a task:

| Clause | Where |
|---|---|
| Login: "Forgot password?" | Task 3 `openForgot`; Task 4 `Tags.SIGNIN_FORGOT`; `theForgotLinkIsAbsentWithoutMailAndPresentWithIt` |
| → email → the same "if that address…" state | Task 3 `sendReset`; `sending_a_reset_posts_the_trimmed_address_once_and_says_the_one_sentence`; flow 16 |
| hidden when the server has no mail | Task 1 `AuthCapability.UNKNOWN`; Task 4 mutation 1 |
| the uniform answer that never reveals whether an account exists | Task 3 `an_unknown_address_gets_the_same_sentence_as_a_known_one`; `AuthCopy.FORGOT_SENT` |
| the reset and verify surfaces | Decided as web-only; plan section "Which auth surfaces"; gate Step 3 |
| Register: invite code required per the server info | Task 3 `registerBlocked`; Task 4 `theInviteFieldIsRequiredOnlyWhereTheServerSaidInvite` |
| `registration: invite` vs `open` | Task 1 `AuthCapability.registration`; Task 4 `theRegisterToggleNamesWhatThisServerOffers`; `AuthCopy.REGISTRATION_CLOSED` |
| Settings → Account: email with verified/unverified state | Task 5 `emailVerified`; Task 6 `theBlockSaysVerifiedOrNotInWords` |
| **Resend** | Task 5 `Verification.resend`; Task 6 `theBannerNamesTheAddressAndOffersResend` |
| **Change email** (new address + current password) | Task 5 `changeEmail`; Task 6 `sendConfirmationNeedsTheAddressAndThePassword` |
| the verification banner while unverified | Task 5 `VerificationState.show`; Task 6 `aHiddenBannerComposesNothing` |
| Tokens/devices: the list gains kind / expiry / read-only | Task 7 `tokenBadges`, `tokenSubtitle`; Task 8 `everyRowNamesItsKindItsExpiryAndItsFlag` |
| Create token (name, expiry, read-only) | Task 7 `TokensViewModel.create`, `TokenExpiry`; Task 8 `theCreatePanelOffersTheFourExpiriesAndTheReadOnlySwitch` |
| shows the secret exactly once with a copy control and never again | Task 7 `the_secret_is_published_once_and_is_gone_the_moment_it_is_dismissed`; Task 8 `theSecretIsShownOnceWithACopyControlAndTheWarning`; flow 17 |
| never logged | Task 7 `TokenSecret`; `the_secret_never_prints_itself` |
| excluded from screenshots/recents where the platform allows | Task 8 `SecureSurface`; `SecureSurfaceTest` |
| every rate limit and error answered with a plain sentence | Task 2 `mailFailure`, `changeEmailFailure`, `createTokenFailure`, `rateLimited`; `AuthCopyTest` |
| wording shared through the copy tables | Task 2 `AuthCopy`; the plan's "Exact copy" table |
| the error-code table gains the new `details.reason` values | Task 1 `Forbidden.reason`, `Server.reason`, `Gone`, `TokenNameTaken`; `ErrorParserTest` |
| unit tests with the fake server for every surface and every error | Tasks 1, 2, 3, 5, 7 |
| Compose UI tests for the new screens | Tasks 4, 6, 8 |
| screenshots light and dark for every new surface | Tasks 4, 6, 8; `docs/brand/validation.md` |
| iOS: shared code compiles for the Apple targets, every `expect` has its actual | `SecureSurface.ios.kt`; gate Step 2 |

**PR checklist** (every PR of this plan):
- Conventional title with the `app` scope; the body says what the task does, the command run and its `EXIT=` line, which mutations were run, and what is deliberately left out.
- **No generated file in the diff.** `gh pr diff <n> --name-only | grep api/generated` must print nothing; `mise run app:client:check` is green because this lane regenerates nothing.
- `gh pr diff <n> --name-only` shows only `app/` and `docs/` paths — no `api/`, no `ui/`, no `deploy/`. In particular no `AndroidManifest.xml` and no `.well-known` route: the mailed links stay on the web.
- No secret in the diff: `git diff --cached | grep -i -E 'tal_[A-Za-z0-9]|api[_-]?key|password|secret'` — the only allowed matches are the variable and constant NAMES (`TokenSecret`, `emailPassword`, `SETTINGS_EMAIL_PASSWORD`, `E2E_PASSWORD`, `current_password`), never a value; `.env.e2e` is gitignored and stays out.
- Every new `Tags` constant is in `Tags.all` and `TagsTest` is green; every new `expect` has its `iosMain` actual and both Apple compile tasks pass.
- Every user-visible string added in the PR is in `AuthCopy` and in the plan's *Exact copy* table; if the table changed, say so in the body so the web lane re-diffs.
- `gh pr checks <url> --watch --fail-fast` green in the foreground, then `gh pr merge --squash`. Never push to `main`.

---

### Critical Files for Implementation

- `app/shared/src/commonMain/kotlin/com/taldro/app/auth/AuthCopy.kt` (new — every sentence, and the four failure mappers the web lane diffs against)
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt` (new — the `GET /server` seam, shared with the AI lane and never moved)
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt` (the third mode, the capability, the registration-mode refusal)
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/TokensViewModel.kt` (new — the list, the create, and the secret that exists for one dismissal)
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt` (the account block, the token block, and the one event that crosses between two view models)