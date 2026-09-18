# taldro Web — password reset, email verification and change, registration mode, API tokens — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the web SPA everything the spec's *Clients → Web* list asks for, against the API already merged on `main`: the three pages the mails link to (`/forgot`, `/reset?token=`, `/verify?token=`) with the token stripped out of the URL the moment it is read and never written to a log; a **Forgot password?** link on sign-in that does not exist on a server without mail; a register page that says what `registration: invite` means and marks the code required; an account page that shows whether the address is confirmed, resends the link and moves the account to a new address behind the current password; a verification banner on every signed-in page while the address is unconfirmed; a token list that shows kind, expiry and read-only, and a **Create token** dialog that shows the secret exactly once with a copy control — every refusal and every rate limit answered with one plain sentence, and the one sentence that never says whether an account exists.

**Architecture:** Two directories own this. `ui/web/src/auth/` gains the words (`copy.ts` — every user-visible string in one module, so the Android lane can be diffed against it line by line), the link-token rule (`linkToken.ts` — capture once, strip from the URL, never log), the five anonymous-or-authenticated mail calls (`useMail.ts`), and the three pages (`ForgotPage.tsx`, `ResetPage.tsx`, `VerifyPage.tsx`) inside the existing signed-out frame `components/AuthPanel.tsx`. `ui/web/src/routes/account/` gains the two surfaces that belong to an account rather than to a page (`EmailCard.tsx`, `CreateTokenDialog.tsx`). The server's capability document is *not* mail-specific and lives with the rest of the API layer as `src/api/useServerInfo.ts`, because `GET /api/v1/server` carries `registration`, `email` and — in the AI lane — `ai`; this plan and the AI lane both consume it and **whichever lands first creates it** (see *Decided questions* 1). The verification banner is one component mounted once, in `AppLayout` (`routes/inventories/routes.tsx`), beside the `?gone=` alert and the scope error banner that are already the app's "on every signed-in screen" slot. `ui/server` needs **no source change at all**: `/api/v1/auth/{forgot,reset,verify}` already match the proxy's `/api/v1/{*rest}` route, `proxy::authed` forwards with no `Authorization` when there is no cookie, and the CSRF layer accepts a same-origin `Origin` — Task 7 pins all three with a test so a later "tighten the proxy" change cannot break the pages a mail links to.

**Tech Stack:** TypeScript 5.9 (`strict`, `noUncheckedIndexedAccess`, `exactOptionalPropertyTypes`, `verbatimModuleSyntax`); React 19.2; `@mantine/core` 8.3.18 (`Alert`, `Badge`, `Button`, `Card`, `Code`, `Group`, `Modal`, `NativeSelect`, `Paper`, `PasswordInput`, `Stack`, `Switch`, `Text`, `TextInput`, `Title` — no new package, no icon library); `@tanstack/react-query` 5.90.12; `@tanstack/react-router` 1.133.15; `openapi-fetch` 0.14.1 over the generated `ui/web/src/api/schema.d.ts`; Vitest 3.2.4 + `@testing-library/react` 16.3.0 + `@testing-library/user-event` 14.6.1 + `@testing-library/jest-dom` 6.9.1 + MSW 2.12.4 on jsdom; Playwright (not a dependency — `PLAYWRIGHT_MODULE` points at a checkout that has it, exactly as `ui/web/scripts/brand-screenshots.mjs` does). Rust 1.94 edition 2024 for `ui/server`: axum 0.8, wiremock 0.6 in dev — one test file, no source change.

**Spec:** `docs/superpowers/specs/2026-09-16-auth-email-tokens-design.md` (sections *Configuration*, *Registration*, *Password reset*, *Email verification and change*, *API tokens*, *Rate limits*, *Clients → Web*, *Security notes*, *Testing*) over `docs/superpowers/specs/2026-09-12-taldro-web-design.md` (the web UI's design language, its one-live-region rule and its error-handling rule). The contract is `api/openapi.json` and the generated `ui/web/src/api/schema.d.ts` **on `main`** — where the spec and the built API disagree, the API wins and the difference is recorded in *Decided questions*.

---

## Exact copy

Every string below lives in exactly one module, `ui/web/src/auth/copy.ts`, and nowhere else. The Android plan is written in parallel from the same spec; its table is diffed against this one, character for character, before the second lane's last PR. `{…}` is an interpolation.

| Constant | String | Where it shows | Source |
|---|---|---|---|
| `MAIL_ON_ITS_WAY` | `If that address has an account, a mail is on its way.` | `/forgot`, after Send | spec, verbatim |
| `MAIL_OFF` | `This server does not send email.` | any `503 email_disabled` | new |
| `FORGOT_LINK` | `Forgot password?` | sign-in, under the password field | spec, verbatim |
| `FORGOT_TITLE` | `Reset your password` | `/forgot` | new |
| `FORGOT_BODY` | `Type the address you sign in with. If it has an account, we will send a link for choosing a new password.` | `/forgot` | new |
| `FORGOT_SUBMIT` | `Send the link` | `/forgot` | new |
| `FORGOT_SUBMIT_BUSY` | `Sending…` | `/forgot` | new |
| `FORGOT_MAIL_OFF` | `This server does not send email, so a password cannot be reset by mail. Ask whoever runs it.` | `/forgot` on a server with no mail | new |
| `RESET_TITLE` | `Choose a new password` | `/reset` | new |
| `RESET_SUBMIT` | `Set the password` | `/reset` | new |
| `RESET_SUBMIT_BUSY` | `Setting…` | `/reset` | new |
| `RESET_DONE` | `Your password is set. Every device that was signed in has been signed out.` | `/reset`, after 204 | spec (*reset revokes all tokens*) |
| `PASSWORD_RULE` | `8 to 128 characters.` | `/reset` | already in `RegisterPage` / `AccountPage` |
| `PASSWORD_MISMATCH` | `The two new passwords do not match.` | `/reset` | already in `AccountPage` |
| `NEW_PASSWORD_LABEL` | `New password` | `/reset` | already in `AccountPage` |
| `REPEAT_PASSWORD_LABEL` | `Repeat the new password` | `/reset` | already in `AccountPage` |
| `VERIFY_WORKING` | `Confirming your email address…` | `/verify`, while the POST is in flight | new |
| `VERIFY_DONE_TITLE` | `Email confirmed` | `/verify` | new |
| `VERIFY_DONE` | `Your email address is confirmed.` | `/verify` | new |
| `VERIFY_EMAIL_TAKEN` | `That address now belongs to another account, so your account keeps the one it had.` | `/verify`, 409 | new |
| `LINK_EXPIRED` | `That link has expired.` | `/reset`, `/verify`, 410 `token_expired` | new |
| `LINK_USED` | `That link has already been used.` | `/reset`, `/verify`, 410 `token_used` | new |
| `LINK_UNKNOWN` | `We do not know that link. Check that you copied the whole of it.` | `/reset`, `/verify`, 404 | new |
| `LINK_MISSING` | `This page opens from a link in an email. Open the link we sent you.` | `/reset`, `/verify` with no token | new |
| `ASK_AGAIN_RESET` | `Ask for a new link.` | `/reset`, links to `/forgot` | new |
| `ASK_AGAIN_VERIFY` | `Sign in and ask for a new one from your account.` | `/verify` | new |
| `CONTINUE` | `Continue to taldro` | `/verify` | new |
| `SIGN_IN` | `Sign in` | `/forgot`, `/reset` | already in `RegisterPage` |
| `INVITE_REQUIRED` | `This taldro is invite-only: you need a code from a member, unless you are the very first person here.` | register, `registration: invite` | new |
| `INVITE_OPTIONAL` | `Leave this empty unless somebody sent you a code.` | register, `registration: open` | new |
| `REGISTRATION_CLOSED` | `A code is required here. Ask somebody already on this taldro for one.` | register, 403 `registration_closed` | new |
| `EMAIL_TITLE` | `Email` | account | new |
| `EMAIL_CONFIRMED` | `Confirmed` | account | spec (*verified state*) |
| `EMAIL_UNCONFIRMED` | `Not confirmed yet` | account | spec (*unverified state*) |
| `RESEND` | `Resend` | account, banner | spec, verbatim |
| `RESEND_BUSY` | `Sending…` | account, banner | new |
| `RESEND_DONE` | `Sent. Open the link in the mail to confirm this address.` | account, banner | new |
| `CHANGE_EMAIL` | `Change email` | account | spec, verbatim |
| `CHANGE_EMAIL_BUSY` | `Sending…` | account | new |
| `NEW_EMAIL_LABEL` | `New email address` | account | new |
| `EMAIL_PASSWORD_LABEL` | `Confirm with your password` | account | new |
| `CHANGE_EMAIL_WHY` | `Your password, so a stolen session cannot move your account somewhere else.` | account | spec (*requires the current password*) |
| `EMAIL_TAKEN` | `That address already belongs to another account.` | account, 409 | new |
| `WRONG_PASSWORD` | `That is not your current password.` | account, 401 | already in `AccountPage` |
| `EMAIL_FIXED` | `This server does not send email, so the address cannot be changed here.` | account, mail off | new |
| `verifyBanner(email)` | `Verify your email — we sent a link to {email}` | every signed-in page while unconfirmed | spec, verbatim |
| `TOKENS_TITLE` | `Devices and tokens` | `/account/tokens` | new |
| `TOKENS_BODY` | `Every sign-in creates a token for that device. An API token is one you create yourself, for a script. Revoking either takes effect immediately.` | `/account/tokens` | new |
| `BADGE_THIS_DEVICE` | `This device` | token row | already in `TokensPage` |
| `BADGE_API_TOKEN` | `API token` | token row | spec (*kind*) |
| `BADGE_READ_ONLY` | `Read-only` | token row | spec (*read-only*) |
| `NEVER_EXPIRES` | `never expires` | token row | spec (*expiry*) |
| `CREATE_TOKEN` | `Create token` | `/account/tokens` | spec, verbatim |
| `CREATE_TOKEN_TITLE` | `Create an API token` | dialog | new |
| `CREATE_TOKEN_BUSY` | `Creating…` | dialog | new |
| `TOKEN_NAME_LABEL` | `Name` | dialog | spec (*name*) |
| `TOKEN_NAME_HELP` | `What it is for. 1 to 64 characters, and not a name you already use.` | dialog | new |
| `TOKEN_EXPIRY_LABEL` | `Expires` | dialog | spec (*expiry preset*) |
| `TOKEN_EXPIRY_NEVER` | `never` | dialog | spec, verbatim |
| `TOKEN_EXPIRY_30` | `in 30 days` | dialog | spec (*30 d*) |
| `TOKEN_EXPIRY_90` | `in 90 days` | dialog | spec (*90 d*) |
| `TOKEN_EXPIRY_365` | `in a year` | dialog | spec (*1 y*) |
| `TOKEN_READ_ONLY_LABEL` | `Read-only` | dialog | spec (*read-only switch*) |
| `TOKEN_READ_ONLY_HELP` | `A read-only token can read everything you can read, and change nothing.` | dialog | new |
| `TOKEN_SECRET_LABEL` | `Your new token` | dialog | new |
| `TOKEN_SECRET_ONCE` | `Copy it now. This is the only time it is shown.` | dialog | spec (*shown once … will not be shown again*) |
| `COPY` | `Copy` | dialog | new |
| `COPIED` | `Token copied.` | toast | new |
| `COPY_FAILED` | `Could not copy. Select the token and copy it by hand.` | toast | mirrors `InvitesPage` |
| `TOKEN_DONE` | `Done` | dialog | new |
| `TOKEN_NAME_TAKEN` | `You already have a token with that name.` | dialog, 409 | new |
| `TOKEN_READ_ONLY_REFUSED` | `This token is read-only. It can read, and nothing else.` | dialog, 403 `token_read_only` | new |
| `SESSION_REQUIRED` | `Only a signed-in browser can create a token. An API token cannot create another one.` | dialog, 403 `session_required` | new |
| `mailRateLimited(e)` | `A mail went out a moment ago. Try again in {n} seconds.` / `… in 1 second.` / `… Try again shortly.` | Resend, Change email, 429 | new |
| `tooManyAttempts(e)` | `Too many requests from here. Try again in {n} seconds.` / `… in 1 second.` / `… Try again shortly.` | `/forgot`, register, 429 | new |

---

## Coordinator rulings (2026-09-18) — these win over the task text below

1. **This plan's *Exact copy* table is the reference for both clients.** The Android plan carries a mapping onto
   it. A string changed here after the Android lane has started is a change to both, and the PR says so.
2. **This plan runs after the AI slice on the same web lane**, never beside it: both change the account page and
   `ui/web/src/api/useServerInfo.ts`.

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **The API is already on `main`.** Before Task 1 begins, `git show main:ui/web/src/api/schema.d.ts | grep -c '"/api/v1/auth/forgot"\|"/api/v1/auth/reset"\|"/api/v1/auth/verify"\|"/api/v1/me/email"\|"/api/v1/me/verification/resend"\|"/api/v1/server"'` must print `6`. `ui/web/src/api/schema.d.ts` is GENERATED by `mise run ui:client`, is committed, and is **never edited by hand** — no task of this plan regenerates or edits it, and no task of this plan touches anything under `api/` or `app/`.
- **Nothing heavy runs on the workstation.** Every `npm` and `cargo` gate runs on the build host: push the ref first, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`, and read the `EXIT=` line. Each `w0-build` command that runs anything under `ui/web` begins with `cd ui/web && npm ci`. `mise run ui:check` is the gate. Only `git`, `gh` and editors run locally.
- **Prettier is not installed on the workstation.** Formatting is done on the build host and only the named files come back, as a diff: `w0-build <ref> 'cd ui/web && npm ci && npx prettier --write <paths> && cd ../.. && git diff -- <paths>; echo "EXIT=$?"'`, then `git apply` that diff locally. Never copy a tree back from the build host; never `rsync`, `scp` or `tar` anything back.
- **Stage by explicit path.** Never `git add -A`, never `git add .`, never `git commit -a`. Every commit in this plan names its paths. Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only paths under `ui/` and `docs/`; anything else means the branch picked something up and the merge stops.
- **Every rule ships with a test that fails when the rule is removed.** Each task names the mutation and the assertion text it must break; run the mutation once, see red, revert. The PR body names every mutation that was run.
- **Android and web follow the same design guidelines and the same wording.** Every user-visible string of this feature is fixed in the table above and lives in `ui/web/src/auth/copy.ts`; no task writes one of them anywhere else, and Task 11's grep proves it.
- **Every API capability is reachable from every client.** The seven operations this plan consumes — `server_info`, `forgot`, `reset`, `verify`, `resend_verification`, `change_email`, `create_token` — are each reached from a control in the browser by the end of Task 9, and Task 11 names the test that reaches each.
- **The bearer lives only in the proxy's httpOnly cookie.** No token and no server state in page storage. This plan writes nothing at all to `localStorage` or `sessionStorage`; the new token secret lives in one component's React state and is dropped when its dialog closes.
- **A link token never survives in a URL and never reaches a log.** `useLinkToken` captures it on the first render and `history.replaceState`s it out of `window.location`; it is never a query key, never an argument to `console.*`, and never appended to a URL by this app — the API takes it in a JSON body, so no proxy or ingress access log records it.
- **Images stay plain `<img src>`.** `URL.createObjectURL` appears nowhere; the ESLint `no-restricted-properties` rule and the CSP's `img-src` without `blob:` both stay as they are. No task of this plan renders an image.
- **Accessibility.** A failure is `role="alert"` (the rule of `docs/superpowers/specs/2026-09-12-taldro-web-design.md`, implemented by `components/ErrorBanner.tsx`); a sentence that *replaces* content on a page already mounted — "If that address has an account…", "Sent. Open the link…" — is `role="status"`, following `TokensPage`'s own "That device was already signed out." precedent, and the app's single polite toast region is never speaking at the same time. The verification banner is `role="presentation"`, following the `?gone=` alert: it arrives with the page rather than changing it, and the shell's focus move into `<main>` puts it first. Nothing is carried by colour alone: every badge is a word. Both colour schemes are captured in Task 10.
- **The web test timeout is 20 s** (`ui/web/vitest.config.ts`); keep each test to one behaviour so a hang is a hang and not a budget.
- **PRs against `main`, conventional titles, squash merge.** `gh pr checks <url> --watch --fail-fast` runs in the foreground and is the merge gate (CLAUDE.md). Never push to `main`. Four PRs, each leaving `main` green.
- **Versions are pinned.** No task changes a version in `ui/web/package.json` or `ui/server/Cargo.toml`, and no task adds a dependency to either.

---

## File structure

Every path is relative to the repository root. The number is the task that creates or changes it.

**Created**

- `ui/web/src/api/useServerInfo.ts` — the `GET /api/v1/server` query, and the two derived answers the whole feature gates on. **Created only if the AI lane has not already created it** (1).
- `ui/web/src/api/useServerInfo.test.tsx` — the capability query, including that mail reads as *off* while it loads and after it fails (1).
- `ui/web/src/auth/copy.ts` — every user-visible string of this feature, and the five sentence-choosing functions (2).
- `ui/web/src/auth/copy.test.ts` — the singular/plural rate-limit lines and every branch of the three failure mappers (2).
- `ui/web/src/auth/linkToken.ts` — `validateToken`, `stripTokenFromUrl`, `useLinkToken` (3).
- `ui/web/src/auth/linkToken.test.tsx` — the token is captured once, removed from the URL, and never printed (3).
- `ui/web/src/auth/useMail.ts` — `useForgot`, `useReset`, `useVerify`, `useResendVerification`, `useChangeEmail` (3).
- `ui/web/src/auth/useMail.test.tsx` — each body, and what `verify` does to the cached session (3).
- `ui/web/src/auth/ForgotPage.tsx`, `ui/web/src/auth/ForgotPage.test.tsx` (4).
- `ui/web/src/auth/ResetPage.tsx`, `ui/web/src/auth/ResetPage.test.tsx` (5).
- `ui/web/src/auth/VerifyPage.tsx`, `ui/web/src/auth/VerifyPage.test.tsx` (6).
- `ui/web/src/components/VerifyBanner.tsx`, `ui/web/src/components/VerifyBanner.test.tsx` (8).
- `ui/web/src/routes/account/EmailCard.tsx`, `ui/web/src/routes/account/EmailCard.test.tsx` (8).
- `ui/web/src/routes/account/CreateTokenDialog.tsx`, `ui/web/src/routes/account/CreateTokenDialog.test.tsx` (9).
- `ui/web/src/lib/clipboard.ts` — the one `copyToClipboard`, moved out of `InvitesPage` so two screens share it (9).
- `ui/web/scripts/auth-screenshots.mjs` — the eight surfaces, light and dark, against the production bundle with fixture responses (10).
- `docs/superpowers/specs/web-parity-shots/auth-email-tokens.md` — what each capture shows and the command that produced it (10).
- `docs/superpowers/specs/web-parity-shots/E01-web-light.png` … `E08-web-dark.png` — sixteen PNGs (10).

**Modified**

- `ui/web/src/api/types.ts` — `ServerInfo`, `Registration`, `TokenKind`, `CreatedTokenDto` (1).
- `ui/web/src/api/queryKeys.ts` — `server()` (1).
- `ui/web/src/api/errors.ts` — `gone`, `rate_limited`, `token_name_taken` join `ERROR_CODES`; `fallbackCode` learns 410 and 429; their default messages; neither is retryable (1).
- `ui/web/src/api/errors.test.ts` — the 410/429 fallbacks, and one new test for the three codes this feature branches on (1).
- `ui/web/test/fixtures.ts` — `user` gains `email_verified_at`; `token()` gains `kind` / `expires_at` / `read_only`; `serverInfo()`, `unverified()`, `createdToken()` (1).
- `ui/web/test/handlers.ts` — `/server`, `/auth/forgot`, `/auth/reset`, `/auth/verify`, `/me/verification/resend`, `/me/email`, `POST /me/tokens` (1).
- `ui/web/test/renderWithRouter.tsx` — `PATHS` gains `/forgot`, `/reset`, `/verify` (4).
- `ui/web/src/routes/auth/routes.tsx` — `validateToken`, `forgotRoute`, `resetRoute`, `verifyRoute` (4, 5, 6).
- `ui/web/src/router.tsx` — three lines in `routeTree` (4, 5, 6).
- `ui/web/src/auth/SignInPage.tsx` — the **Forgot password?** link, absent on a server without mail (7).
- `ui/web/src/auth/SignInPage.test.tsx` — its `wrap` becomes `renderWithRouter`, plus the two new tests (7).
- `ui/web/src/auth/RegisterPage.tsx` — the invite field honours `registration` and answers `registration_closed` and `rate_limited` (7).
- `ui/web/src/auth/RegisterPage.test.tsx` — invite mode, open mode, the 403 and the 429 (7).
- `ui/server/tests/proxy.rs` — the three anonymous auth routes reach the API with no bearer and no cookie (7). **No `ui/server` source file changes.**
- `ui/web/src/routes/inventories/routes.tsx` — `<VerifyBanner />` as the first child of `<AppShell>` in `AppLayout` (8).
- `ui/web/src/routes/account/AccountPage.tsx` — `<EmailCard />` between the display-name card and the password card; the display-name note loses its "Your email cannot be changed." clause; the link to the token screen is renamed (8, 9).
- `ui/web/src/routes/account/AccountPage.test.tsx` — the email card is on the page, and nothing about mail is when the server has none (8).
- `ui/web/src/routes/account/useAccount.ts` — `useCreateToken` (9).
- `ui/web/src/routes/account/TokensPage.tsx` — the kind / expiry / read-only row, the **Create token** action, `tokenSubtitle` moves to `copy.ts` (9).
- `ui/web/src/routes/account/TokensPage.test.tsx` — the three new row facts and the dialog's place on the page (9).
- `ui/web/src/routes/invites/InvitesPage.tsx` — imports `copyToClipboard` from `@/lib/clipboard` instead of declaring it (9).
- `ui/web/scripts/csp-smoke.mjs` — the probe runs over four pages instead of one (10).

## Conventions for every task

- **Branch and PR split.** Tasks 1–3 share branch `feat/ui-auth-mail-foundations` and Task 3 opens **PR 1**. Tasks 4–7 share branch `feat/ui-auth-mail-pages` and Task 7 opens **PR 2**. Tasks 8–9 share branch `feat/ui-account-email-tokens` and Task 9 opens **PR 3**. Tasks 10–11 share branch `docs/ui-auth-captures` and Task 11 opens **PR 4**. Each branch starts from a freshly pulled `main`: `git switch main && git pull && git switch -c <branch>`. Tasks are sequential; each assumes the previous one is committed and pushed.
- **TDD exactly as written:** the failing test first, push, run it on the build host and see it fail for the stated reason, implement, push, run it again and see it pass, run the mutation and see red, revert the mutation, format, commit. Test code here is complete; adjust only what does not compile.
- **Commits** use conventional messages with scope `ui`: `feat(ui): …`, `test(ui): …`, `fix(ui): …`, `docs(ui): …`, `style(ui): …`. Every commit names its paths.
- **Running a test on the build host** is always: `git push -u origin <branch>` then `w0-build <branch> 'cd ui/web && npm ci && npx vitest run <paths>; echo "EXIT=$?"'`. For `ui/server`: `w0-build <branch> 'cd ui/server && cargo nextest run <filter>; echo "EXIT=$?"'`.
- **Paths.** `web/…` means `ui/web/src/…`; `test/…` means `ui/web/test/…`. Everything else is relative to the repository root.

## Decided questions

These eleven were open when the plan was written. They are decided; the reasoning is recorded here so it is not rediscovered.

### 1. Who owns `src/api/useServerInfo.ts`, this lane or the AI lane?

**Whichever lands on `main` first creates it; the second lane only appends.** `docs/superpowers/plans/2026-09-18-ai-slice1-web.md` Task 1 creates the same file for the same `GET /api/v1/server` document, because that document carries `ai` as well as `registration` and `email`. Task 1 below begins by checking `git show main:ui/web/src/api/useServerInfo.ts`:

- **If it does not exist:** create it with exactly the shape in Task 1's *Interfaces*, containing `useServerInfo`, `useMailEnabled` and `useRegistrationMode`, and add `server: () => ['server'] as const` to `qk`.
- **If it exists:** do **not** rewrite `useServerInfo` and do **not** re-add `qk.server()`. Append `useMailEnabled` and `useRegistrationMode` below whatever is there, and append the two `describe` blocks of Task 1's test file to the existing `useServerInfo.test.tsx`. If the existing `useServerInfo` lacks `staleTime: Infinity`, leave it alone — a per-session cache is a nicety, and a lane rewriting another lane's query options is how two lanes start fighting.

Either way the query is the *only* place the app asks whether this server sends mail: no component reads `ServerInfo` directly.

### 2. What does the app believe while `GET /server` is loading, or after it fails?

**"No mail", and "registration mode unknown".** Every screen's first paint happens before that query answers. `useMailEnabled()` returns `data?.email === true`, so loading and failure both read *false* — a **Forgot password?** link, a **Resend** button or a verification banner can therefore never flash onto a server that has none, which is the property the spec's "the clients hide those actions when `GET /api/v1/server` says so" is worth. `useRegistrationMode()` returns `data?.registration ?? null`, and `null` is a third state rather than a default: defaulting to `open` would print "Leave this empty unless somebody sent you a code" on an invite-only server, and defaulting to `invite` would tell the very first person on an empty instance that they need a code they cannot get. While it is `null` the register page renders the invite field with no hint at all and no required mark.

### 3. Where the spec and the built API differ, and how

Five differences; the API wins in all five, and the copy and the branching below follow the API.

1. **`403 forbidden` on register carries `details.reason = "registration_closed"`, and `404 not_found` is *no such invite code*** — the spec says the same, but it also says "missing or unknown code → 403 … when missing, 404 when unknown"; the built `register` additionally **bootstraps the first account of an empty instance without a code even in `invite` mode** (the operation's own description says so). The register page therefore marks the invite field `required` in invite mode but never blocks the submit — the form is `noValidate`, so `required` is an ARIA and visual mark only, and the very first person still gets through.
2. **The reset page's 410 carries `details.reason` `token_expired` or `token_used`, and the envelope code is `gone`** — the spec writes "`410 gone`" and the schema's `ErrorDetail` lists `gone` among the codes, but `gone` was **not** in `ui/web/src/api/errors.ts::ERROR_CODES`, so it fell through `fallbackCode(410)` to `bad_request`. Task 1 adds it. Same for `rate_limited` (429, fell to `bad_request`) and `token_name_taken` (409, fell to `bad_request`).
3. **`POST /me/tokens`'s 403 has two reasons, not one.** The spec names only "an API token may not mint tokens". The API declares `session_required` for that, and the read-only rule is enforced in the extractor before any handler, which produces `token_read_only`. Both get a sentence.
4. **`GET /me` may answer a `UserDto` with `email_verified_at` absent.** The field is `required = false` in the document *on purpose and temporarily*: `api/src/auth/dto.rs` says it is declared optional only so the committed web and Android test fixtures keep compiling, and that "the web and Android plans drop `required = false` once they carry them". This plan carries them (Task 1 puts the field on the `user` fixture and `kind`/`expires_at`/`read_only` on `token()`); **removing `required = false` and regenerating the schema is an API-lane follow-up and is not in this plan**, because no task here touches `api/`.
5. **`TokenDto.kind`, `expires_at` and `read_only` are optional in the generated type for the same reason.** The web reads them with the API's own defaults: absent `kind` is `'session'`, absent `read_only` is `false`, absent `expires_at` is no expiry.

### 4. Absent `email_verified_at`: verified or not?

**Absent reads as verified. Only an explicit `null` is unverified.** The banner is a nag on every signed-in page; showing it because a field was missing from a response is worse than not showing it, and the API never omits the field (see 3.4). It is written as `user.email_verified_at === null`, not `== null`, and the reason is at the call site. The banner is *additionally* gated on `useMailEnabled()`, so a server with no mail never nags even if a row somehow carried a null.

### 5. Does the proxy need a change for `/auth/forgot`, `/auth/reset` and `/auth/verify`?

**No, and Task 7 proves it rather than asserting it.** `ui/server/src/lib.rs` routes `/api/v1/{*rest}` to `proxy::authed`; `authed` unseals the cookie, gets `None`, and `forward(&state, req, None)` sends the request upstream with **no** `Authorization` header at all. The CSRF layer (`csrf::require_origin`) is a `route_layer` on the `/api/v1` router and demands `Origin == public_origin` for every non-GET — which a same-origin `fetch` from the SPA always carries, and which is exactly the protection these three anonymous POSTs need. So the three routes already work, and Task 7 adds `anonymous_auth_routes_reach_the_api_with_no_bearer` to `ui/server/tests/proxy.rs` so that the tempting future change — making `authed` answer 401 when there is no cookie — breaks a test rather than three pages a mail links to.

### 6. How is the token taken out of the URL without fighting the router?

**`window.history.replaceState`, once, in an effect, after the value has been captured into state.** `@tanstack/history`'s `createBrowserHistory` monkey-patches `window.history.replaceState` and notifies its subscribers (`node_modules/@tanstack/history/dist/esm/index.js`), so a direct call keeps the router's location in step in a real browser — which is why this is `replaceState` rather than `navigate({ replace: true })`: it is one line, it preserves `window.history.state` (and with it TanStack's `__TSR_index`), and it works identically on a page mounted under a memory history in a test, where it changes `window.location` and nothing else. Because the router *does* re-read the location, the next render hands the page `token: undefined` — so the page must not read the search again. `useLinkToken` captures the raw value with `useState(raw)` on the first render and returns that forever after; every page works from the captured value.

### 7. `/verify` fires a POST on mount. What stops React from firing it twice?

**A `useRef` guard, and a test that mounts the page inside `<StrictMode>`.** The verify token is single use: a second POST answers `410 token_used` and would tell somebody their working link had failed. `main.tsx` renders the app inside `<StrictMode>`, which in development mounts effects, cleans them up and mounts them again on the **same** component instance — so a `useRef(false)` set inside the effect survives into the second run and skips it. The test wraps `<VerifyPage />` in `<StrictMode>` explicitly (`renderWithRouter` does not) and asserts exactly one request arrived.

### 8. What happens to the session cookie after a successful password reset?

**The page signs out, unconditionally.** `POST /auth/reset` revokes **every** token of the account, so a browser that happened to be signed in is left holding a sealed cookie whose bearer the API no longer knows — and the next page it loads would be a 401 from a page that believes it is signed in. `useSignOut()` is the existing mechanism and is the only thing that can clear that cookie: `ui/server/src/auth.rs::logout` clears it *whatever* the upstream answers, so the expected 401 for a browser that was already signed out is harmless. It is called unconditionally rather than behind a `GET /me` probe, because the probe would cost the same request and answer 401 too.

### 9. What does `/verify` do to the cached session, and what does it offer afterwards?

**`removeQueries(qk.me())`, and one link, "Continue to taldro", pointing at `/`.** A successful verify changes `email_verified_at` and, for an email-change link, the `email` itself. `invalidateQueries` is not enough: the router's sign-in guard reads the session through `ensureQueryData`, which serves stale cached data without revalidating, so an invalidated-but-present `/me` would keep the banner up until a hard reload. Removing it makes the next reader fetch. As for the link: the spec says "links to sign-in or the app", and one link does both — `indexRoute`'s `beforeLoad` calls `requireSignedIn`, which redirects a signed-out reader to `/signin?next=/` and lets a signed-in one straight through. A second link, or a `useSession()` probe on an anonymous page to choose between two, would be a request and a branch to say the same thing.

### 10. Where does the verification banner live, and where does the address live on the account page?

**The banner is one `<VerifyBanner />` in `AppLayout` (`routes/inventories/routes.tsx`), first child of `<AppShell>`.** That is already the app's "on every signed-in screen" slot: the `?gone=` alert and the inventory-scope `ErrorBanner` are there, and putting it in `AppShell` itself would make `AppShell.test.tsx` — a test about a frame — fetch a capability document and a session state it has no opinion about.

**The account page keeps the address in its title block and the Email card does not repeat it.** `AccountPage` already renders `<Text c="dimmed">{email}</Text>` under "Your account", parity row A1 of `docs/superpowers/specs/web-parity-checklist.md` ratifies it against Android's "Email at title", and `AccountPage.test.tsx` asserts it with `getByText(user.email)` — which throws on two matches. So the card's first line is the *state*, not the address. For the same reason the card's password field is labelled **"Confirm with your password"** and not "Current password" or "Your password": both of those are already labels on that page (the password card and the delete dialog), and a third copy of either would make `getByLabelText` ambiguous in tests that exist today.

### 11. What is the token screen called now that it lists things that are not devices?

**"Devices and tokens".** The `<h1>`, the list's `aria-label` and `AccountPage`'s link to it all change together; the shell's nav entry stays **Devices**, because it is a nav label with a width budget and the screen it opens says the longer name at the top. Calling an API token a "signed-in device" — which is what the old heading would do — is the one thing that is not an option.

---

## Task 1: The types, the three missing error codes, the server's capabilities, and the fixtures

**Files:**
- Create: `ui/web/src/api/useServerInfo.ts`, `ui/web/src/api/useServerInfo.test.tsx` (**or append to them — see Decided question 1**)
- Modify: `ui/web/src/api/types.ts` (after `export type RegisterResponse = S['RegisterResponse']`), `ui/web/src/api/queryKeys.ts` (the `qk` object), `ui/web/src/api/errors.ts` (`ERROR_CODES`, `fallbackCode`, `defaultMessage`), `ui/web/src/api/errors.test.ts` (the "falls back sanely" test, plus one new test), `ui/web/test/fixtures.ts`, `ui/web/test/handlers.ts`
- Branch: `feat/ui-auth-mail-foundations` (start it here: `git switch main && git pull && git switch -c feat/ui-auth-mail-foundations`)

**Interfaces:**
- Consumes the generated `ui/web/src/api/schema.d.ts`: `components['schemas']['ServerInfo' | 'Registration' | 'TokenKind' | 'CreatedTokenDto']`, and the path `'/api/v1/server'`.
- Produces in `ui/web/src/api/types.ts`:
  ```ts
  export type ServerInfo = S['ServerInfo']
  export type Registration = S['Registration']
  export type TokenKind = S['TokenKind']
  export type CreatedTokenDto = S['CreatedTokenDto']
  ```
- Produces in `ui/web/src/api/queryKeys.ts`: `server: () => readonly ['server']`.
- Produces in `ui/web/src/api/errors.ts`: `'gone'`, `'rate_limited'` and `'token_name_taken'` as members of `ERROR_CODES` (and therefore of `ApiErrorCode`).
- Produces in `ui/web/src/api/useServerInfo.ts`:
  ```ts
  export function useServerInfo(): UseQueryResult<ServerInfo, ApiError>
  export function useMailEnabled(): boolean
  export function useRegistrationMode(): Registration | null
  ```
- Produces in `ui/web/test/fixtures.ts`:
  ```ts
  export function serverInfo(over?: Partial<ServerInfo>): ServerInfo
  export function unverified(over?: Partial<UserDto>): UserDto
  export function createdToken(over?: Partial<CreatedTokenDto>): CreatedTokenDto
  ```

- [ ] **Step 1: The failing tests**

In `ui/web/src/api/errors.test.ts`, **change the two assertions of the existing `it('falls back sanely when the body is not the API envelope', …)`** — it asserts a 502 reads as `unavailable`, which is still true and must not move — and add two new tests after it:

```ts
  /**
   * The three codes the API can answer on these routes that this app had no branch for, and the
   * two statuses that used to fall into the wrong bucket. `410` and `429` both fell through
   * `fallbackCode` to `bad_request`, which no screen has a sentence for -- so a used reset link
   * and a cooldown both rendered "The request failed (410)." A reset page has to tell "already
   * used" from "expired" from "we do not know that link", and it branches on `code` and
   * `details.reason` to do it.
   *
   * Mutation: drop `'gone'` from `ERROR_CODES` -> `isApiErrorCode` rejects it, `fromResponse`
   * falls back to `bad_request` for the 410, and `expect(used.code).toBe('gone')` fails.
   */
  it('branches on the codes a mail link and a token can answer with', () => {
    const used = fromResponse(envelope('gone', { reason: 'token_used' }), res(410))
    expect(used.code).toBe('gone')
    expect(used.objectDetail()).toEqual({ reason: 'token_used' })
    // Never retried: the link is spent, and a second POST of it is a second 410.
    expect(isRetryable(used)).toBe(false)

    const expired = fromResponse(envelope('gone', { reason: 'token_expired' }), res(410))
    expect(expired.objectDetail()).toEqual({ reason: 'token_expired' })

    const limited = fromResponse(envelope('rate_limited', { retry_after_seconds: 42 }), res(429))
    expect(limited.code).toBe('rate_limited')
    expect(limited.objectDetail()).toEqual({ retry_after_seconds: 42 })
    // Never retried either. The API already said how long is left, and this app does not queue:
    // a retry inside the window is a second 429 and a second second of the person's time.
    expect(isRetryable(limited)).toBe(false)

    const taken = fromResponse(envelope('token_name_taken', { name: 'laptop' }), res(409))
    expect(taken.code).toBe('token_name_taken')

    const closed = fromResponse(envelope('forbidden', { reason: 'registration_closed' }), res(403))
    expect(closed.code).toBe('forbidden')
    expect(closed.objectDetail()).toEqual({ reason: 'registration_closed' })
  })

  /**
   * A 410 or a 429 whose body is NOT the API envelope -- an ingress page, a proxy's own refusal.
   * Mutation: delete the `status === 429` arm of `fallbackCode` -> the second half fails on
   * `expect(limited.code).toBe('rate_limited')`, reading `bad_request`.
   */
  it('falls back to the right code for a 410 and a 429 with no envelope', () => {
    const gone = fromResponse('<html>Gone</html>', res(410))
    expect(gone.code).toBe('gone')
    expect(gone.message).toContain('no longer valid')

    const limited = fromResponse('<html>Too Many Requests</html>', res(429, { 'retry-after': '9' }))
    expect(limited.code).toBe('rate_limited')
    expect(limited.retryAfter).toBe(9)
    expect(limited.message).toContain('Too many requests')
  })
```

Create `ui/web/src/api/useServerInfo.test.tsx` (or, if the file exists, append both `describe` blocks to it and drop the imports it already has):

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { useMailEnabled, useRegistrationMode, useServerInfo } from '@/api/useServerInfo'

import { serverInfo } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

describe('useServerInfo', () => {
  it('reads the three public settings out of GET /server', async () => {
    server.use(
      http.get(`${base}/server`, () =>
        HttpResponse.json(serverInfo({ registration: 'invite', email: true })),
      ),
    )
    const { result } = renderHook(() => useServerInfo(), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toEqual({
      version: '0.0.0-test',
      registration: 'invite',
      email: true,
    })
  })
})

describe('useMailEnabled', () => {
  /**
   * The rule the whole feature rests on: a mail control is invisible unless the server says it
   * sends mail. The first paint of the sign-in page, the account page and the shell all happen
   * BEFORE this query has answered, so the loading answer has to be "no mail" -- anything else
   * flashes a "Forgot password?" onto a server that cannot honour it.
   * Mutation: `return useServerInfo().data?.email !== false` -> the first assertion, taken while
   * the query is still in flight, fails on `expect(result.current).toBe(false)`.
   */
  it('says there is no mail until the server says there is', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: true }))))
    const { result } = renderHook(() => useMailEnabled(), { wrapper })
    expect(result.current).toBe(false)
    await waitFor(() => expect(result.current).toBe(true))
  })

  it('says there is no mail when the capability request fails', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.error()))
    const { result } = renderHook(() => useMailEnabled(), { wrapper })
    // Long enough for the one retry to have happened and failed.
    await waitFor(() => expect(result.current).toBe(false), { timeout: 5000 })
  })
})

describe('useRegistrationMode', () => {
  /**
   * `null` is a third state, not a default. `open` while it is unknown would print "leave this
   * empty" on an invite-only server; `invite` would tell the very first person on an empty
   * instance that they need a code nobody can issue.
   * Mutation: `?? 'open'` -> `expect(result.current).toBeNull()` fails.
   */
  it('is null until the server has answered', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ registration: 'invite' }))),
    )
    const { result } = renderHook(() => useRegistrationMode(), { wrapper })
    expect(result.current).toBeNull()
    await waitFor(() => expect(result.current).toBe('invite'))
  })
})
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/api/errors.test.ts ui/web/src/api/useServerInfo.test.tsx && git commit -m "test(ui): the mail error codes and the server capability query" && git push -u origin feat/ui-auth-mail-foundations`

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/api; echo "EXIT=$?"'`

Expected: `EXIT=1`. `src/api/useServerInfo.test.tsx` fails on `Failed to resolve import "@/api/useServerInfo"` (or, if the AI lane created it, on `useMailEnabled is not a function`); `src/api/errors.test.ts` fails twice — `branches on the codes a mail link and a token can answer with` on `expect(used.code).toBe('gone')` reading `bad_request`, and `falls back to the right code for a 410 and a 429 with no envelope` on the same.

- [ ] **Step 3: The types, the key, the codes, the query and the fixtures**

In `ui/web/src/api/types.ts`, add after `export type RegisterResponse = S['RegisterResponse']`:

```ts
/** What a client is allowed to know before it has an account: `GET /api/v1/server`. */
export type ServerInfo = S['ServerInfo']
export type Registration = S['Registration'] // 'open' | 'invite'
export type TokenKind = S['TokenKind'] // 'session' | 'api'
/** The only response that ever carries a token secret. It is never stored anywhere. */
export type CreatedTokenDto = S['CreatedTokenDto']
```

In `ui/web/src/api/queryKeys.ts`, add to the `qk` object, after `me`:

```ts
  /**
   * The server's public settings. Anonymous, and the same for every reader, so it is cached for
   * the session rather than refetched per screen -- see `api/useServerInfo.ts`.
   */
  server: () => ['server'] as const,
```

In `ui/web/src/api/errors.ts`, add to `ERROR_CODES` (**skip any the AI lane has already added**) — `gone` after `invite_expired`, and the other two after `validation_failed`:

```ts
  'invite_expired',
  // A 410 whose body IS the envelope: a reset or verification link that has expired
  // (`details.reason = "token_expired"`) or has already been used (`token_used`). Without it
  // here `isApiErrorCode` rejects the code, `fromResponse` falls back to `bad_request`, and the
  // page that has a sentence for each of the two renders "The request failed (410)." instead.
  'gone',
  'payload_too_large',
  'unsupported_media_type',
  'validation_failed',
  // The mail cooldown and the per-IP limit. `details.retry_after_seconds` says how long, and
  // `isRetryable` must never say yes to it: the API has already said the answer is "wait".
  'rate_limited',
  // A 409 of its own, because "you already have a token called that" belongs on the name field
  // and `email_taken` and `tag_taken` are the same status about entirely different things.
  'token_name_taken',
  'timeout',
```

In the same file, add two arms to `fallbackCode`, above the `>= 500` arm:

```ts
  // Only for a body the API did not write. The API's own 410 and 429 carry their codes in the
  // envelope; an ingress or a proxy answering either would otherwise land in `bad_request`,
  // which is the one bucket with no sentence anywhere in this app.
  if (status === 410) return 'gone'
  if (status === 429) return 'rate_limited'
```

and two cases to `defaultMessage`:

```ts
    case 'gone':
      return 'That link is no longer valid.'
    case 'rate_limited':
      return 'Too many requests. Try again in a moment.'
```

`isRetryable` is **not** changed: it lists what may be retried, and neither new code is on it.

Create `ui/web/src/api/useServerInfo.ts` (or append the last two functions to the existing file):

```ts
import { useQuery } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { Registration, ServerInfo } from '@/api/types'

/**
 * `GET /api/v1/server`: the three things a client may know before it has an account -- the
 * version, whether registration needs an invite code, and whether this server sends mail at all.
 *
 * Anonymous, identical for every reader and changed only by a redeploy, so it is cached for the
 * session rather than refetched per screen. One retry, because a capability document that failed
 * once is worth one more try and a failure is not a dead end -- it just means "no mail", which is
 * what `useMailEnabled` answers below.
 */
export function useServerInfo(): UseQueryResult<ServerInfo, ApiError> {
  return useQuery<ServerInfo, ApiError>({
    queryKey: qk.server(),
    queryFn: () => unwrap(api.GET('/api/v1/server')),
    staleTime: Infinity,
    gcTime: Infinity,
    retry: 1,
  })
}

/**
 * Whether this server sends mail. The single gate on "Forgot password?", "Resend", "Change
 * email" and the verification banner.
 *
 * `=== true`, deliberately, so that BOTH loading and failure read as false. Every screen that
 * shows one of those controls paints before this query answers, and a control that appears and
 * then disappears is worse than one that appears a beat late -- the spec's rule is that the
 * clients hide those actions when the server says so, and "has not said yet" is not "said yes".
 */
export function useMailEnabled(): boolean {
  return useServerInfo().data?.email === true
}

/**
 * `open`, `invite`, or `null` for "not known yet".
 *
 * `null` is a third state rather than a default, and both defaults are wrong: `open` would print
 * "leave this empty unless somebody sent you a code" on an invite-only instance, and `invite`
 * would tell the very first person on an empty instance -- who the API lets in without a code on
 * purpose -- that they need one nobody can issue. The register page renders no hint at all while
 * this is null.
 */
export function useRegistrationMode(): Registration | null {
  return useServerInfo().data?.registration ?? null
}
```

In `ui/web/test/fixtures.ts`, add `CreatedTokenDto` and `ServerInfo` to the type import, give `user` its verification stamp, extend `token()`, and add the three new factories:

```ts
export const user: UserDto = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'seed@taldro.test',
  display_name: 'Seed Owner',
  created_at: '2026-01-01T00:00:00Z',
  // On every real response (`api/src/auth/dto.rs`), so it is on the fixture: a test that asserts
  // "no banner" against a body that omitted the field would be asserting the absence rule rather
  // than the verified one.
  email_verified_at: '2026-01-01T00:00:00Z',
}

/** The same account before the link in the mail has been opened. */
export function unverified(over: Partial<UserDto> = {}): UserDto {
  return { ...user, email_verified_at: null, ...over }
}
```

extend `token()`:

```ts
export function token(n: number, over: Partial<TokenDto> = {}): TokenDto {
  return {
    id: `77777777-7777-7777-8777-${String(n).padStart(12, '0')}`,
    name: `Device ${n}`,
    created_at: '2026-01-01T00:00:00Z',
    last_used_at: '2026-02-01T09:00:00Z',
    current: false,
    // The API's own defaults, spelled out: a login is a `session`, it never expires, and it is
    // not read-only. A test that wants an API token passes all three.
    kind: 'session',
    expires_at: null,
    read_only: false,
    ...over,
  }
}
```

and append at the end of the file:

```ts
// --- auth, email and tokens ---

/**
 * The server's public settings. Mail is ON by default, because that is what local compose and CI
 * run (Mailpit) and therefore the configuration the suite should exercise by default. A test
 * about a server with no mail says so explicitly -- `serverInfo({ email: false })` -- which is
 * also the only way to read that test and know what it is about.
 */
export function serverInfo(over: Partial<ServerInfo> = {}): ServerInfo {
  return { version: '0.0.0-test', registration: 'open', email: true, ...over }
}

/**
 * The one response that carries a token secret. The value is obviously not a real token: a
 * fixture that looked like one is a fixture somebody eventually pastes somewhere.
 */
export function createdToken(over: Partial<CreatedTokenDto> = {}): CreatedTokenDto {
  return {
    id: '77777777-7777-7777-8777-000000000009',
    name: 'Backup script',
    kind: 'api',
    created_at: '2026-03-01T00:00:00Z',
    expires_at: null,
    read_only: false,
    token: 'tal_EXAMPLE_ONLY_not_a_real_token',
    ...over,
  }
}
```

In `ui/web/test/handlers.ts`, add `createdToken`, `serverInfo` to the fixtures import and append a block before the closing `]`:

```ts
  // --- auth, email and tokens ---
  // `test/setup.ts` listens with `onUnhandledRequest: 'error'`, so every route a screen can
  // reach has to be here or the screen blows up on the request. The capability document is the
  // one that matters most: from this task on, the sign-in page, the register page, the account
  // page and the signed-in shell all ask for it on mount.
  http.get(`${base}/server`, () => HttpResponse.json(serverInfo())),
  // 202 whatever the address is -- the API answers alike for a known, an unknown and an
  // unparseable one, and so does this.
  http.post(`${base}/auth/forgot`, () => new HttpResponse(null, { status: 202 })),
  http.post(`${base}/auth/reset`, () => new HttpResponse(null, { status: 204 })),
  http.post(`${base}/auth/verify`, () => new HttpResponse(null, { status: 204 })),
  http.post(`${base}/me/verification/resend`, () => new HttpResponse(null, { status: 202 })),
  http.post(`${base}/me/email`, () => new HttpResponse(null, { status: 202 })),
  http.post(`${base}/me/tokens`, async ({ request }) =>
    HttpResponse.json(
      { ...createdToken(), ...((await request.json()) as object) },
      { status: 201 },
    ),
  ),
```

The default `tokens` array is **not** changed: `TokensPage.test.tsx` asserts it has exactly two rows, and a test that wants an API token in the list overrides `GET /me/tokens` with its own.

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/api/types.ts ui/web/src/api/queryKeys.ts ui/web/src/api/errors.ts ui/web/src/api/useServerInfo.ts ui/web/test/fixtures.ts ui/web/test/handlers.ts && git commit -m "feat(ui): the server capability query, and the gone, rate_limited and token_name_taken codes" && git push`

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run; echo "EXIT=$?"'`

Expected: `EXIT=0` — the whole suite, because `test/handlers.ts` and `test/fixtures.ts` are shared by every test file and this step changed both.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/api/errors.ts`, delete `'gone',` from `ERROR_CODES`.

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/api/errors.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, two failures: `branches on the codes a mail link and a token can answer with` on `expect(used.code).toBe('gone')` (received `'bad_request'`), and `keeps the API code gone verbatim` disappearing from the `it.each(ERROR_CODES)` run. Revert.

Mutation 2: in `ui/web/src/api/useServerInfo.ts`, change `useMailEnabled` to `return useServerInfo().data?.email !== false`.

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/api/useServerInfo.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `says there is no mail until the server says there is` fails on `expect(result.current).toBe(false)` (received `true`). Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx prettier --write src/api/types.ts src/api/queryKeys.ts src/api/errors.ts src/api/errors.test.ts src/api/useServerInfo.ts src/api/useServerInfo.test.tsx test/fixtures.ts test/handlers.ts && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the printed diff locally, then: `git add ui/web/src/api ui/web/test && git commit -m "style(ui): prettier on the capability query and the error codes" && git push`

---

## Task 2: The copy, in one module

**Files:**
- Create: `ui/web/src/auth/copy.ts`, `ui/web/src/auth/copy.test.ts`
- Branch: `feat/ui-auth-mail-foundations` (continues Task 1)

**Interfaces:**
- Consumes `api/errors.ts`: `ApiError`; `api/types.ts`: `TokenDto`; `lib/format.ts`: `formatDate`, `formatRelative`.
- Produces — every constant of the *Exact copy* table as a `const`, plus:
  ```ts
  export function reasonOf(e: ApiError): string | null
  export function retryAfterSeconds(e: ApiError): number | null
  export function mailRateLimited(e: ApiError): string
  export function tooManyAttempts(e: ApiError): string
  /** Our sentence for a failure this feature owns, or `null` to let `ErrorBanner` say it. */
  export function mailFailure(e: ApiError): string | null
  /** Always a sentence: a reset or verification link has no generic arm worth showing. */
  export function linkFailure(e: ApiError): string
  export function tokenFailure(e: ApiError): string | null
  export function verifyBanner(email: string): string
  export function changeEmailSent(to: string): string
  export function tokenSubtitle(t: TokenDto): string
  ```

- [ ] **Step 1: The failing test**

Create `ui/web/src/auth/copy.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import {
  EMAIL_TAKEN,
  LINK_EXPIRED,
  LINK_UNKNOWN,
  LINK_USED,
  MAIL_OFF,
  NEVER_EXPIRES,
  SESSION_REQUIRED,
  TOKEN_NAME_TAKEN,
  TOKEN_READ_ONLY_REFUSED,
  VERIFY_EMAIL_TAKEN,
  linkFailure,
  mailFailure,
  mailRateLimited,
  retryAfterSeconds,
  tokenFailure,
  tokenSubtitle,
  tooManyAttempts,
  verifyBanner,
} from '@/auth/copy'

import { token } from '../../test/fixtures'

function err(
  code: string,
  detail: unknown = null,
  status = 400,
  retryAfter: number | null = null,
): ApiError {
  return new ApiError({
    status,
    code: code as ApiError['code'],
    message: `the API's own words for ${code}`,
    detail,
    retryAfter,
  })
}

describe('retryAfterSeconds', () => {
  /**
   * `details.retry_after_seconds` first, the `Retry-After` header second. The API sends both and
   * they agree; the body is preferred because it is the thing the spec names and the thing that
   * survives a proxy that drops a header.
   * Mutation: read only `e.retryAfter` -> `expect(retryAfterSeconds(err(...{retry_after_seconds: 42}))).toBe(42)`
   * fails with null.
   */
  it('prefers the body over the header, and answers null when neither says', () => {
    expect(retryAfterSeconds(err('rate_limited', { retry_after_seconds: 42 }, 429))).toBe(42)
    expect(retryAfterSeconds(err('rate_limited', null, 429, 9))).toBe(9)
    expect(retryAfterSeconds(err('rate_limited', { retry_after_seconds: 'soon' }, 429, 9))).toBe(9)
    expect(retryAfterSeconds(err('rate_limited', null, 429))).toBeNull()
  })
})

describe('the two rate-limit sentences', () => {
  /**
   * Singular at one. "Try again in 1 seconds" is the defect this exists to prevent, and it is
   * reachable: the API's cooldown counts down to exactly that.
   * Mutation: drop the `n === 1` arm -> `expect(mailRateLimited(err('rate_limited', { retry_after_seconds: 1 }, 429))).toBe('A mail went out a moment ago. Try again in 1 second.')`
   * fails on "1 seconds".
   */
  it('counts in whole seconds and says "1 second" at one', () => {
    expect(mailRateLimited(err('rate_limited', { retry_after_seconds: 45 }, 429))).toBe(
      'A mail went out a moment ago. Try again in 45 seconds.',
    )
    expect(mailRateLimited(err('rate_limited', { retry_after_seconds: 1 }, 429))).toBe(
      'A mail went out a moment ago. Try again in 1 second.',
    )
    expect(mailRateLimited(err('rate_limited', null, 429))).toBe(
      'A mail went out a moment ago. Try again shortly.',
    )
    expect(tooManyAttempts(err('rate_limited', { retry_after_seconds: 30 }, 429))).toBe(
      'Too many requests from here. Try again in 30 seconds.',
    )
    expect(tooManyAttempts(err('rate_limited', { retry_after_seconds: 1 }, 429))).toBe(
      'Too many requests from here. Try again in 1 second.',
    )
  })
})

describe('mailFailure', () => {
  /**
   * Two failures this feature owns a sentence for, and everything else handed back to the banner
   * with the API's own message. A `null` here is not "no failure" -- it is "not ours to phrase".
   * Mutation: return `MAIL_OFF` for every `unavailable` -> the third assertion fails, because a
   * database-at-capacity 503 would claim the server sends no mail.
   */
  it('owns the cooldown and the disabled server, and nothing else', () => {
    expect(mailFailure(err('rate_limited', { retry_after_seconds: 5 }, 429))).toBe(
      'A mail went out a moment ago. Try again in 5 seconds.',
    )
    expect(mailFailure(err('unavailable', { reason: 'email_disabled' }, 503))).toBe(MAIL_OFF)
    expect(mailFailure(err('unavailable', null, 503))).toBeNull()
    expect(mailFailure(err('validation_failed', [], 422))).toBeNull()
    expect(mailFailure(err('email_taken', null, 409))).toBe(EMAIL_TAKEN)
  })
})

describe('linkFailure', () => {
  /**
   * A reset or verification link has four answers a person can act on, and they are told apart by
   * `details.reason` rather than by status: 410 alone means both "expired" and "already used",
   * and the difference decides whether asking again will help.
   * Mutation: collapse the two 410 arms into `LINK_EXPIRED` -> `expect(linkFailure(err('gone', { reason: 'token_used' }, 410))).toBe(LINK_USED)`
   * fails.
   */
  it('tells expired from used from unknown from taken', () => {
    expect(linkFailure(err('gone', { reason: 'token_used' }, 410))).toBe(LINK_USED)
    expect(linkFailure(err('gone', { reason: 'token_expired' }, 410))).toBe(LINK_EXPIRED)
    // A 410 with no reason at all is still gone, and "expired" is the arm that tells the reader
    // to ask again -- which is the useful half of the answer.
    expect(linkFailure(err('gone', null, 410))).toBe(LINK_EXPIRED)
    expect(linkFailure(err('not_found', { resource: 'token' }, 404))).toBe(LINK_UNKNOWN)
    expect(linkFailure(err('email_taken', null, 409))).toBe(VERIFY_EMAIL_TAKEN)
    // Anything else keeps the API's own words rather than inventing one.
    expect(linkFailure(err('internal', null, 500))).toBe("the API's own words for internal")
  })
})

describe('tokenFailure', () => {
  /**
   * The two 403 reasons are different instructions, so they are different sentences: one says the
   * token you are holding may not write, the other says only a browser session may mint tokens.
   * Mutation: answer `SESSION_REQUIRED` for every forbidden -> `expect(tokenFailure(err('forbidden', { reason: 'token_read_only' }, 403))).toBe(TOKEN_READ_ONLY_REFUSED)`
   * fails.
   */
  it('names the taken name and both refusals', () => {
    expect(tokenFailure(err('token_name_taken', { name: 'laptop' }, 409))).toBe(TOKEN_NAME_TAKEN)
    expect(tokenFailure(err('forbidden', { reason: 'token_read_only' }, 403))).toBe(
      TOKEN_READ_ONLY_REFUSED,
    )
    expect(tokenFailure(err('forbidden', { reason: 'session_required' }, 403))).toBe(
      SESSION_REQUIRED,
    )
    expect(tokenFailure(err('forbidden', null, 403))).toBeNull()
    expect(tokenFailure(err('validation_failed', [], 422))).toBeNull()
  })
})

describe('verifyBanner', () => {
  it('names the address the link went to, with the spec em dash', () => {
    expect(verifyBanner('k@example.com')).toBe(
      'Verify your email — we sent a link to k@example.com',
    )
  })
})

describe('tokenSubtitle', () => {
  /**
   * Three clauses, and the expiry only on an API token: a login never has one, and printing
   * "never expires" on every browser row is noise on the screen where the question is which
   * device is stale.
   * Mutation: append the expiry clause for every kind -> the first assertion fails, because a
   * session row grows " · never expires".
   */
  it('adds the expiry to an API token and to nothing else', () => {
    expect(tokenSubtitle(token(1))).toMatch(/^last used .* · added /)
    expect(tokenSubtitle(token(1))).not.toContain(NEVER_EXPIRES)
    expect(tokenSubtitle(token(2, { last_used_at: null }))).toMatch(/^added /)

    const api = token(3, { kind: 'api', expires_at: null, last_used_at: null })
    expect(tokenSubtitle(api)).toBe(`added 1 Jan · ${NEVER_EXPIRES}`)

    const dated = token(4, { kind: 'api', expires_at: '2099-01-01T00:00:00Z', last_used_at: null })
    expect(tokenSubtitle(dated)).toMatch(/^added 1 Jan · expires /)
  })
})
```

- [ ] **Step 2: Run it, see it fail**

Run: `git add ui/web/src/auth/copy.test.ts && git commit -m "test(ui): the words of password reset, verification and tokens" && git push`

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/auth/copy.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, `Failed to resolve import "@/auth/copy"`.

- [ ] **Step 3: The module**

Create `ui/web/src/auth/copy.ts`:

```ts
import type { ApiError } from '@/api/errors'
import type { TokenDto } from '@/api/types'
import { formatDate, formatRelative } from '@/lib/format'

/**
 * Every user-visible string of password reset, email verification, email change, registration
 * mode and API tokens -- in ONE module, so the Android lane's table can be diffed against this
 * file line by line. The plan's "Exact copy" table is this file in Markdown; if the two ever
 * disagree, the table is the record and this file is the bug.
 *
 * Nothing here formats a date except `tokenSubtitle`, and nothing here reads a hook.
 */

// --- the sentence that says nothing ---

/**
 * The whole point of the forgot flow, in one line. It is the SAME answer for an address with an
 * account, without one, with an unverified one, and for a string that is not an address at all --
 * because the API answers all four alike (202) and a client that varied its wording would undo
 * that. Never "we sent you a mail": that would be a claim about the address.
 */
export const MAIL_ON_ITS_WAY = 'If that address has an account, a mail is on its way.'
export const MAIL_OFF = 'This server does not send email.'

// --- sign in ---

export const FORGOT_LINK = 'Forgot password?'
export const SIGN_IN = 'Sign in'

// --- register ---

export const INVITE_REQUIRED =
  'This taldro is invite-only: you need a code from a member, unless you are the very first person here.'
export const INVITE_OPTIONAL = 'Leave this empty unless somebody sent you a code.'
export const REGISTRATION_CLOSED =
  'A code is required here. Ask somebody already on this taldro for one.'

// --- /forgot ---

export const FORGOT_TITLE = 'Reset your password'
export const FORGOT_BODY =
  'Type the address you sign in with. If it has an account, we will send a link for choosing a new password.'
export const FORGOT_SUBMIT = 'Send the link'
export const FORGOT_SUBMIT_BUSY = 'Sending…'
export const FORGOT_MAIL_OFF =
  'This server does not send email, so a password cannot be reset by mail. Ask whoever runs it.'

// --- /reset ---

export const RESET_TITLE = 'Choose a new password'
export const RESET_SUBMIT = 'Set the password'
export const RESET_SUBMIT_BUSY = 'Setting…'
export const RESET_DONE =
  'Your password is set. Every device that was signed in has been signed out.'
export const NEW_PASSWORD_LABEL = 'New password'
export const REPEAT_PASSWORD_LABEL = 'Repeat the new password'
export const PASSWORD_RULE = '8 to 128 characters.'
export const PASSWORD_MISMATCH = 'The two new passwords do not match.'

// --- /verify ---

export const VERIFY_WORKING = 'Confirming your email address…'
export const VERIFY_DONE_TITLE = 'Email confirmed'
export const VERIFY_DONE = 'Your email address is confirmed.'
export const VERIFY_EMAIL_TAKEN =
  'That address now belongs to another account, so your account keeps the one it had.'
export const CONTINUE = 'Continue to taldro'

// --- what a link can be wrong in ---

export const LINK_EXPIRED = 'That link has expired.'
export const LINK_USED = 'That link has already been used.'
export const LINK_UNKNOWN = 'We do not know that link. Check that you copied the whole of it.'
export const LINK_MISSING = 'This page opens from a link in an email. Open the link we sent you.'
export const ASK_AGAIN_RESET = 'Ask for a new link.'
export const ASK_AGAIN_VERIFY = 'Sign in and ask for a new one from your account.'

// --- the account's email ---

export const EMAIL_TITLE = 'Email'
export const EMAIL_CONFIRMED = 'Confirmed'
export const EMAIL_UNCONFIRMED = 'Not confirmed yet'
export const RESEND = 'Resend'
export const RESEND_BUSY = 'Sending…'
export const RESEND_DONE = 'Sent. Open the link in the mail to confirm this address.'
export const CHANGE_EMAIL = 'Change email'
export const CHANGE_EMAIL_BUSY = 'Sending…'
export const NEW_EMAIL_LABEL = 'New email address'
/**
 * Not "Current password" and not "Your password": both are already labels on the account page
 * (the password card, and the delete dialog), and a third field carrying either would make the
 * accessible name of all three ambiguous -- for `getByLabelText` and for anybody reading the
 * page by name.
 */
export const EMAIL_PASSWORD_LABEL = 'Confirm with your password'
export const CHANGE_EMAIL_WHY =
  'Your password, so a stolen session cannot move your account somewhere else.'
export const EMAIL_TAKEN = 'That address already belongs to another account.'
export const WRONG_PASSWORD = 'That is not your current password.'
export const EMAIL_FIXED =
  'This server does not send email, so the address cannot be changed here.'

/** The banner, on every signed-in page while the address is unconfirmed. Spec wording. */
export function verifyBanner(email: string): string {
  return `Verify your email — we sent a link to ${email}`
}

/** After `POST /me/email`: the address has NOT changed yet, and the sentence says so. */
export function changeEmailSent(to: string): string {
  return `Check ${to} for a link. Your address changes when you open it.`
}

// --- devices and tokens ---

export const TOKENS_TITLE = 'Devices and tokens'
export const TOKENS_BODY =
  'Every sign-in creates a token for that device. An API token is one you create yourself, for a script. Revoking either takes effect immediately.'
export const BADGE_THIS_DEVICE = 'This device'
export const BADGE_API_TOKEN = 'API token'
export const BADGE_READ_ONLY = 'Read-only'
export const NEVER_EXPIRES = 'never expires'
export const CREATE_TOKEN = 'Create token'
export const CREATE_TOKEN_TITLE = 'Create an API token'
export const CREATE_TOKEN_BUSY = 'Creating…'
export const TOKEN_NAME_LABEL = 'Name'
export const TOKEN_NAME_HELP = 'What it is for. 1 to 64 characters, and not a name you already use.'
export const TOKEN_EXPIRY_LABEL = 'Expires'
export const TOKEN_EXPIRY_NEVER = 'never'
export const TOKEN_EXPIRY_30 = 'in 30 days'
export const TOKEN_EXPIRY_90 = 'in 90 days'
export const TOKEN_EXPIRY_365 = 'in a year'
export const TOKEN_READ_ONLY_LABEL = 'Read-only'
export const TOKEN_READ_ONLY_HELP =
  'A read-only token can read everything you can read, and change nothing.'
export const TOKEN_SECRET_LABEL = 'Your new token'
export const TOKEN_SECRET_ONCE = 'Copy it now. This is the only time it is shown.'
export const COPY = 'Copy'
export const COPIED = 'Token copied.'
export const COPY_FAILED = 'Could not copy. Select the token and copy it by hand.'
export const TOKEN_DONE = 'Done'
export const TOKEN_NAME_TAKEN = 'You already have a token with that name.'
export const TOKEN_READ_ONLY_REFUSED = 'This token is read-only. It can read, and nothing else.'
export const SESSION_REQUIRED =
  'Only a signed-in browser can create a token. An API token cannot create another one.'

// --- reading a refusal ---

/** `details.reason`, when the failure carries one. `null` for every other shape of `details`. */
export function reasonOf(e: ApiError): string | null {
  const reason = e.objectDetail()?.['reason']
  return typeof reason === 'string' ? reason : null
}

/**
 * How long the API said to wait. The BODY first -- `details.retry_after_seconds` is what the
 * spec names and what survives a proxy that strips headers -- then the `Retry-After` header.
 */
export function retryAfterSeconds(e: ApiError): number | null {
  const fromBody = e.objectDetail()?.['retry_after_seconds']
  if (typeof fromBody === 'number' && Number.isFinite(fromBody)) return Math.ceil(fromBody)
  return e.retryAfter
}

function seconds(n: number): string {
  // "1 seconds" is reachable: the cooldown counts down to exactly one.
  return n === 1 ? '1 second' : `${n} seconds`
}

/** The per-address mail cooldown: Resend, and Change email. */
export function mailRateLimited(e: ApiError): string {
  const n = retryAfterSeconds(e)
  const when = n === null ? 'shortly' : `in ${seconds(n)}`
  return `A mail went out a moment ago. Try again ${when}.`
}

/** The per-IP limit: /forgot and register, where the reader's address is not the subject. */
export function tooManyAttempts(e: ApiError): string {
  const n = retryAfterSeconds(e)
  const when = n === null ? 'shortly' : `in ${seconds(n)}`
  return `Too many requests from here. Try again ${when}.`
}

/**
 * Our sentence for the failures this feature owns, or `null` for "let `ErrorBanner` say it with
 * the API's own message and its request id".
 *
 * `unavailable` is deliberately narrowed by `reason`: the same 503 also means "the database is at
 * capacity", and claiming the server sends no mail in that case would send somebody to read a
 * configuration that is correct.
 */
export function mailFailure(e: ApiError): string | null {
  if (e.code === 'rate_limited') return mailRateLimited(e)
  if (e.code === 'unavailable' && reasonOf(e) === 'email_disabled') return MAIL_OFF
  if (e.code === 'email_taken') return EMAIL_TAKEN
  return null
}

/**
 * A reset or verification link, always a sentence. There is no useful generic arm: somebody has
 * arrived from a mail and needs to know whether to click again, ask again, or give up.
 */
export function linkFailure(e: ApiError): string {
  if (e.code === 'gone') return reasonOf(e) === 'token_used' ? LINK_USED : LINK_EXPIRED
  if (e.code === 'not_found') return LINK_UNKNOWN
  if (e.code === 'email_taken') return VERIFY_EMAIL_TAKEN
  return e.message
}

/** The create-token dialog's own failures. `null` goes to the banner. */
export function tokenFailure(e: ApiError): string | null {
  if (e.code === 'token_name_taken') return TOKEN_NAME_TAKEN
  if (e.code === 'forbidden') {
    const reason = reasonOf(e)
    if (reason === 'token_read_only') return TOKEN_READ_ONLY_REFUSED
    if (reason === 'session_required') return SESSION_REQUIRED
  }
  return null
}

/**
 * "last used 2 minutes ago · added 14 Mar · expires in 29 days".
 *
 * Last used FIRST (`SettingsScreen.kt::tokenSubtitle`): which device is the stale one is the
 * question this row is read for. A token never used says nothing about it rather than "last used
 * never". The expiry clause appears only on an API token: a login never has one, so "never
 * expires" on every browser row would be noise on every row.
 */
export function tokenSubtitle(t: TokenDto): string {
  const used = t.last_used_at == null ? null : `last used ${formatRelative(t.last_used_at)}`
  const expiry =
    t.kind !== 'api'
      ? null
      : t.expires_at == null
        ? NEVER_EXPIRES
        : `expires ${formatRelative(t.expires_at)}`
  return [used, `added ${formatDate(t.created_at)}`, expiry].filter((p) => p !== null).join(' · ')
}
```

- [ ] **Step 4: Run it, see it pass**

Run: `git add ui/web/src/auth/copy.ts && git commit -m "feat(ui): every word of reset, verification and tokens in one module" && git push`

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/auth/copy.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/auth/copy.ts`, change `linkFailure`'s first line to `if (e.code === 'gone') return LINK_EXPIRED`.

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/auth/copy.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, `tells expired from used from unknown from taken` fails on `expect(linkFailure(err('gone', { reason: 'token_used' }, 410))).toBe(LINK_USED)`. Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx prettier --write src/auth/copy.ts src/auth/copy.test.ts && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the diff, then: `git add ui/web/src/auth/copy.ts ui/web/src/auth/copy.test.ts && git commit -m "style(ui): prettier on the copy module" && git push`

---

## Task 3: The link token, and the five mail calls (opens PR 1)

**Files:**
- Create: `ui/web/src/auth/linkToken.ts`, `ui/web/src/auth/linkToken.test.tsx`, `ui/web/src/auth/useMail.ts`, `ui/web/src/auth/useMail.test.tsx`
- Branch: `feat/ui-auth-mail-foundations` (continues Task 2) — **opens PR 1**

**Interfaces:**
- Produces in `ui/web/src/auth/linkToken.ts`:
  ```ts
  export function validateToken(search: Record<string, unknown>): { token?: string }
  export function stripTokenFromUrl(win?: Window): void
  export function useLinkToken(raw: string | undefined): string | undefined
  ```
- Produces in `ui/web/src/auth/useMail.ts`:
  ```ts
  export function useForgot(): UseMutationResult<void, ApiError, string>
  export function useReset(): UseMutationResult<void, ApiError, { token: string; newPassword: string }>
  export function useVerify(): UseMutationResult<void, ApiError, string>
  export function useResendVerification(): UseMutationResult<void, ApiError, void>
  export function useChangeEmail(): UseMutationResult<void, ApiError, { newEmail: string; currentPassword: string }>
  ```

- [ ] **Step 1: The failing tests**

Create `ui/web/src/auth/linkToken.test.tsx`:

```tsx
import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { stripTokenFromUrl, useLinkToken, validateToken } from '@/auth/linkToken'

afterEach(() => {
  window.history.replaceState(null, '', '/')
})

/** Renders the hook's answer, so the test reads what a page would actually be handed. */
function Probe({ raw }: { raw: string | undefined }) {
  const token = useLinkToken(raw)
  return <p>token: {token ?? 'none'}</p>
}

describe('validateToken', () => {
  /**
   * The router JSON-parses every search value, so `?token=42` arrives as the NUMBER 42 -- which
   * would be handed to a `string` prop and posted as the token. Same reasoning as `validateInvite`.
   * Mutation: `return { token: search.token as string }` -> `expect(validateToken({ token: 42 })).toEqual({})`
   * fails with `{ token: 42 }`.
   */
  it('keeps only a non-empty string', () => {
    expect(validateToken({ token: 'abc' })).toEqual({ token: 'abc' })
    expect(validateToken({ token: 42 })).toEqual({})
    expect(validateToken({ token: '' })).toEqual({})
    expect(validateToken({})).toEqual({})
  })
})

describe('useLinkToken', () => {
  /**
   * The rule of the whole feature: a single-use secret must not survive in the address bar, in
   * the browser's history, in a bookmark, or in whatever a person pastes when they ask for help.
   * The other search parameters are not ours to delete, so only `token` goes.
   *
   * Mutation: delete the `useEffect` that calls `stripTokenFromUrl` -> `expect(window.location.search).toBe('?keep=1')`
   * fails, reading `?token=s3cret&keep=1`.
   */
  it('hands the token over once and takes it out of the URL', () => {
    window.history.replaceState(null, '', '/verify?token=s3cret&keep=1')
    render(<Probe raw="s3cret" />)

    expect(screen.getByText('token: s3cret')).toBeInTheDocument()
    expect(window.location.search).toBe('?keep=1')
    expect(window.location.href).not.toContain('s3cret')
    expect(window.location.pathname).toBe('/verify')
  })

  /**
   * Stripping the token makes the router re-read the location and hand the page `undefined` on
   * the very next render. A page that read the search again would lose the token it is about to
   * post, so the hook captures it and never lets go.
   * Mutation: `return raw` instead of the captured state -> `expect(screen.getByText('token: s3cret'))`
   * after the rerender fails, finding "token: none".
   */
  it('keeps the captured token after the URL stops carrying it', () => {
    window.history.replaceState(null, '', '/reset?token=s3cret')
    const { rerender } = render(<Probe raw="s3cret" />)
    rerender(<Probe raw={undefined} />)
    expect(screen.getByText('token: s3cret')).toBeInTheDocument()
  })

  /**
   * Nothing to strip is not an error, and a URL with no token is left exactly as it was.
   * Mutation: call `replaceState` unconditionally -> harmless here, which is why the assertion
   * is on the SEARCH STRING rather than on a spy: `?keep=1` must survive byte for byte.
   */
  it('leaves a URL that carries no token alone', () => {
    window.history.replaceState(null, '', '/forgot?keep=1')
    stripTokenFromUrl()
    expect(window.location.search).toBe('?keep=1')
  })

  /**
   * The secret is never written anywhere a log scraper can find it. `console` is the one surface
   * a component can reach without asking, so it is the one this pins.
   * Mutation: add `console.warn('link token', token)` to `useLinkToken` -> the loop over the four
   * spies fails on `expect(JSON.stringify(call)).not.toContain('s3cret')`.
   */
  it('never writes the token to the console', () => {
    const spies = (['log', 'info', 'warn', 'error'] as const).map((m) =>
      vi.spyOn(console, m).mockImplementation(() => {}),
    )
    window.history.replaceState(null, '', '/verify?token=s3cret')
    render(<Probe raw="s3cret" />)
    for (const spy of spies) {
      for (const call of spy.mock.calls) {
        expect(JSON.stringify(call)).not.toContain('s3cret')
      }
    }
  })
})
```

Create `ui/web/src/auth/useMail.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import {
  useChangeEmail,
  useForgot,
  useResendVerification,
  useReset,
  useVerify,
} from '@/auth/useMail'

import { envelope, unverified } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrapperFor(qc: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={qc}>{children}</QueryClientProvider>
  }
}

describe('the five mail calls', () => {
  it('posts exactly the body each route declares', async () => {
    const seen: Record<string, unknown> = {}
    server.use(
      http.post(`${base}/auth/forgot`, async ({ request }) => {
        seen['forgot'] = await request.json()
        return new HttpResponse(null, { status: 202 })
      }),
      http.post(`${base}/auth/reset`, async ({ request }) => {
        seen['reset'] = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
      http.post(`${base}/auth/verify`, async ({ request }) => {
        seen['verify'] = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
      http.post(`${base}/me/verification/resend`, async ({ request }) => {
        // The route takes NO body at all. A `{}` here would be a 400 that reads like a bug in
        // the route rather than in the call.
        seen['resend'] = await request.text()
        return new HttpResponse(null, { status: 202 })
      }),
      http.post(`${base}/me/email`, async ({ request }) => {
        seen['email'] = await request.json()
        return new HttpResponse(null, { status: 202 })
      }),
    )
    const qc = makeQueryClient()
    const wrapper = wrapperFor(qc)

    const forgot = renderHook(() => useForgot(), { wrapper })
    forgot.result.current.mutate('k@example.com')
    await waitFor(() => expect(forgot.result.current.isSuccess).toBe(true))
    expect(seen['forgot']).toEqual({ email: 'k@example.com' })

    const reset = renderHook(() => useReset(), { wrapper })
    reset.result.current.mutate({ token: 'T', newPassword: 'hunter2hunter2' })
    await waitFor(() => expect(reset.result.current.isSuccess).toBe(true))
    expect(seen['reset']).toEqual({ token: 'T', new_password: 'hunter2hunter2' })

    const verify = renderHook(() => useVerify(), { wrapper })
    verify.result.current.mutate('V')
    await waitFor(() => expect(verify.result.current.isSuccess).toBe(true))
    expect(seen['verify']).toEqual({ token: 'V' })

    const resend = renderHook(() => useResendVerification(), { wrapper })
    resend.result.current.mutate()
    await waitFor(() => expect(resend.result.current.isSuccess).toBe(true))
    expect(seen['resend']).toBe('')

    const change = renderHook(() => useChangeEmail(), { wrapper })
    change.result.current.mutate({ newEmail: 'new@example.com', currentPassword: 'old-secret' })
    await waitFor(() => expect(change.result.current.isSuccess).toBe(true))
    expect(seen['email']).toEqual({ new_email: 'new@example.com', current_password: 'old-secret' })
  })

  /**
   * A verify changes `email_verified_at` and, for an email-change link, the `email` itself -- so
   * the cached session is now a lie, and the banner would stay up. `invalidateQueries` is NOT
   * enough: the router's sign-in guard reads the session through `ensureQueryData`, which serves
   * stale data without revalidating, so the next navigation would read the old body straight out
   * of the cache. Removing it is what makes the next reader fetch.
   *
   * Mutation: `qc.invalidateQueries({ queryKey: qk.me() })` instead of `removeQueries` ->
   * `expect(qc.getQueryData(qk.me())).toBeUndefined()` fails, finding the unverified user.
   */
  it('forgets the cached session after a successful verify', async () => {
    const qc = makeQueryClient()
    qc.setQueryData(qk.me(), unverified())
    const { result } = renderHook(() => useVerify(), { wrapper: wrapperFor(qc) })

    result.current.mutate('V')
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(qc.getQueryData(qk.me())).toBeUndefined()
  })

  /**
   * A refused verify must leave the session alone: a 410 says nothing about who is signed in, and
   * dropping `/me` there would make a signed-in reader's next navigation re-probe for nothing.
   * Mutation: move `removeQueries` into `onSettled` -> `expect(qc.getQueryData(qk.me())).toMatchObject({ email_verified_at: null })`
   * fails with undefined.
   */
  it('leaves the cached session alone when the link is refused', async () => {
    server.use(
      http.post(`${base}/auth/verify`, () =>
        HttpResponse.json(envelope('gone', 'already used', { reason: 'token_used' }), {
          status: 410,
        }),
      ),
    )
    const qc = makeQueryClient()
    qc.setQueryData(qk.me(), unverified())
    const { result } = renderHook(() => useVerify(), { wrapper: wrapperFor(qc) })

    result.current.mutate('V')
    await waitFor(() => expect(result.current.isError).toBe(true))
    expect(result.current.error?.code).toBe('gone')
    expect(qc.getQueryData(qk.me())).toMatchObject({ email_verified_at: null })
  })
})
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/auth/linkToken.test.tsx ui/web/src/auth/useMail.test.tsx && git commit -m "test(ui): the link token rule and the five mail calls" && git push`

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/auth; echo "EXIT=$?"'`

Expected: `EXIT=1`, both new files fail on `Failed to resolve import "@/auth/linkToken"` and `"@/auth/useMail"`; `src/auth/copy.test.ts` stays green.

- [ ] **Step 3: The two modules**

Create `ui/web/src/auth/linkToken.ts`:

```ts
import { useEffect, useState } from 'react'

/**
 * The `?token=` of a link in a mail: how it is read, and how it stops being in the address bar.
 *
 * The token is a single-use secret. The API takes it in a JSON BODY -- `POST /auth/verify`,
 * `POST /auth/reset` -- so it never reaches a request line, an access log or a proxy's tracing
 * span. The one place it is exposed is the URL the mail opened, where it sits in the address bar,
 * in the history, in whatever gets pasted into a chat when somebody asks for help, and in the
 * `Referer` of any later same-page request. So it is read once and removed.
 */

/**
 * `?token=` is a secret, so anything that is not a non-empty string is nothing. It has to be
 * checked at the point of use as well as in `validateSearch`, for the reason `validateInvite`
 * does: the router JSON-parses search values, so `?token=42` arrives as the NUMBER 42 and would
 * otherwise be handed to a `string` prop and posted.
 */
export function validateToken(search: Record<string, unknown>): { token?: string } {
  return typeof search.token === 'string' && search.token !== '' ? { token: search.token } : {}
}

/**
 * Removes `token`, and only `token`, from the current URL.
 *
 * `history.replaceState` rather than the router's `navigate({ replace: true })` because
 * `@tanstack/history`'s browser history PATCHES `window.history.replaceState` and notifies its
 * subscribers, so the router's location stays in step in a real browser -- while under the memory
 * history a test uses, this changes `window.location` and nothing else, which is exactly the
 * thing the rule is about. `history.state` is passed through unchanged so the router's own
 * `__TSR_index` and `__TSR_key` survive.
 */
export function stripTokenFromUrl(win: Window = window): void {
  const url = new URL(win.location.href)
  if (!url.searchParams.has('token')) return
  url.searchParams.delete('token')
  win.history.replaceState(win.history.state, '', `${url.pathname}${url.search}${url.hash}`)
}

/**
 * The token, captured on the first render and kept, with the URL cleaned once.
 *
 * The capture is the load-bearing half. Stripping the parameter makes the router re-read the
 * location, so the very next render hands the page `undefined`; a page that read the search again
 * would lose the token between mounting and submitting. `useState(raw)` ignores every later
 * value by construction, which is what a one-shot credential wants.
 */
export function useLinkToken(raw: string | undefined): string | undefined {
  const [token] = useState(raw)
  useEffect(() => {
    stripTokenFromUrl()
  }, [])
  return token
}
```

Create `ui/web/src/auth/useMail.ts`:

```ts
import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'

import { api, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'

/**
 * The five calls behind the mails. Three are anonymous -- they pass the UI proxy with no cookie
 * and therefore no `Authorization`, and the proxy's Origin check is what protects them -- and two
 * are authenticated.
 *
 * None of them takes or returns a body worth caching, so each is a plain mutation. The only cache
 * work in the file is `useVerify`'s, and its reason is at the call site.
 */

/**
 * `POST /auth/forgot`. Always 202, whatever the address is: the API answers alike for a known
 * address, an unknown one, an unverified one and a string that is not an address, and the page's
 * one sentence says the same. Anything that is NOT a 202 -- a 429 from the per-IP limit, a 503
 * from a server with no mail -- is about the request, never about the address.
 */
export function useForgot(): UseMutationResult<void, ApiError, string> {
  return useMutation<void, ApiError, string>({
    mutationFn: (email) => unwrapVoid(api.POST('/api/v1/auth/forgot', { body: { email } })),
  })
}

/** `POST /auth/reset`. 204, and every token of the account is revoked -- see `ResetPage`. */
export function useReset(): UseMutationResult<
  void,
  ApiError,
  { token: string; newPassword: string }
> {
  return useMutation<void, ApiError, { token: string; newPassword: string }>({
    mutationFn: ({ token, newPassword }) =>
      unwrapVoid(api.POST('/api/v1/auth/reset', { body: { token, new_password: newPassword } })),
  })
}

/**
 * `POST /auth/verify`. Anonymous, and it works whether or not this browser is signed in.
 *
 * On success the cached session is REMOVED rather than invalidated. A verify changes
 * `email_verified_at` and, for an email-change link, the `email` itself; the router's sign-in
 * guard reads the session through `ensureQueryData`, which serves stale cached data without
 * revalidating, so an invalidated-but-present body would keep the old address and the banner on
 * screen until a hard reload. Removing it makes the next reader fetch.
 *
 * On failure the session is left exactly as it was: a 410 says nothing about who is signed in.
 */
export function useVerify(): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (token) => unwrapVoid(api.POST('/api/v1/auth/verify', { body: { token } })),
    onSuccess: () => {
      qc.removeQueries({ queryKey: qk.me() })
    },
  })
}

/**
 * `POST /me/verification/resend`. No body at all -- the route declares none, and a `{}` would be
 * a 400 that reads like a routing bug. 202 also when the address was already verified and nothing
 * was sent, which is why the page says "Sent." rather than "A mail is on its way to you."
 */
export function useResendVerification(): UseMutationResult<void, ApiError, void> {
  return useMutation<void, ApiError, void>({
    mutationFn: () => unwrapVoid(api.POST('/api/v1/me/verification/resend', {})),
  })
}

/**
 * `POST /me/email`. 202: the account's address does NOT change here, it changes when the link in
 * the mail is opened -- which is why nothing in the cache is touched. The current password is
 * required so that a stolen session cannot re-home the account.
 */
export function useChangeEmail(): UseMutationResult<
  void,
  ApiError,
  { newEmail: string; currentPassword: string }
> {
  return useMutation<void, ApiError, { newEmail: string; currentPassword: string }>({
    mutationFn: ({ newEmail, currentPassword }) =>
      unwrapVoid(
        api.POST('/api/v1/me/email', {
          body: { new_email: newEmail, current_password: currentPassword },
        }),
      ),
  })
}
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/auth/linkToken.ts ui/web/src/auth/useMail.ts && git commit -m "feat(ui): the link-token rule and the five mail calls" && git push`

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/auth src/api; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/auth/linkToken.ts`, delete the whole `useEffect(() => { stripTokenFromUrl() }, [])` from `useLinkToken`.

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/auth/linkToken.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `hands the token over once and takes it out of the URL` fails on `expect(window.location.search).toBe('?keep=1')` (received `'?token=s3cret&keep=1'`). Revert.

Mutation 2: in `ui/web/src/auth/useMail.ts`, change `useVerify`'s `onSuccess` to `qc.invalidateQueries({ queryKey: qk.me() })`.

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx vitest run src/auth/useMail.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `forgets the cached session after a successful verify` fails on `expect(qc.getQueryData(qk.me())).toBeUndefined()`. Revert.

- [ ] **Step 6: Format, commit, and the whole local gate**

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && npx prettier --write src/auth/linkToken.ts src/auth/linkToken.test.tsx src/auth/useMail.ts src/auth/useMail.test.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the diff, then: `git add ui/web/src/auth/linkToken.ts ui/web/src/auth/linkToken.test.tsx ui/web/src/auth/useMail.ts ui/web/src/auth/useMail.test.tsx && git commit -m "style(ui): prettier on the link token and the mail calls" && git push`

Run: `w0-build feat/ui-auth-mail-foundations 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'`

Expected: `EXIT=0` — `ui:client:check` clean (this lane regenerated nothing), `npm run build` clean, ESLint / Prettier / `tsc --noEmit` clean, Vitest all green, `ui/server`'s cargo suite untouched and green.

- [ ] **Step 7: PR 1**

Run:

```
gh pr create --title "feat(ui): the server's capabilities, the mail calls, and the words for them" --body "$(cat <<'EOF'
Part one of the web's half of the auth/email/tokens spec: everything under the surfaces, and no surface yet.

**What it does**
- `GET /api/v1/server` is consumed for the first time (`src/api/useServerInfo.ts`). `useMailEnabled()` is the one place the app decides whether this server sends mail, and it answers **no** while the query is loading and after it fails — so a "Forgot password?" or a "Resend" can never flash onto a server that has none. `useRegistrationMode()` answers `null` until the server has said, because both defaults are wrong on some server.
- `gone`, `rate_limited` and `token_name_taken` join `ERROR_CODES`, and `fallbackCode` learns 410 and 429. All three were already producible by the API and none had a home: a used reset link, a mail cooldown and a duplicate token name all fell through to `bad_request`, which no screen has a sentence for.
- Every user-visible string of this feature lives in `src/auth/copy.ts`, one module, so the Android lane's table can be diffed against one file. With it: the two rate-limit sentences (singular at one second), and the three functions that turn an `ApiError` into the sentence a reader can act on — `mailFailure`, `linkFailure`, `tokenFailure`.
- `src/auth/linkToken.ts` — the rule for a `?token=` out of a mail: read it once, keep it, and `history.replaceState` it out of the URL, leaving every other search parameter alone. The token is never a query key and never an argument to `console.*`; the API takes it in a JSON body, so no access log ever sees it.
- `src/auth/useMail.ts` — `forgot`, `reset`, `verify`, `resend` and `change email`. Only `verify` touches the cache, and it **removes** the session rather than invalidating it: the sign-in guard reads `/me` through `ensureQueryData`, which serves stale data without revalidating.
- The shared MSW handlers learn the seven new routes, and the fixtures learn `email_verified_at`, `kind`, `expires_at` and `read_only` — which the API has been sending all along and declares optional only so these fixtures would keep compiling (`api/src/auth/dto.rs`).

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0.
- Mutations run, each seen red and reverted:
  - drop `'gone'` from `ERROR_CODES` → `branches on the codes a mail link and a token can answer with` fails on `expect(used.code).toBe('gone')`.
  - `useMailEnabled` returns `data?.email !== false` → `says there is no mail until the server says there is` fails on `expect(result.current).toBe(false)`.
  - `linkFailure` collapses both 410 arms → `tells expired from used from unknown from taken` fails on `expect(linkFailure(err('gone', { reason: 'token_used' }, 410))).toBe(LINK_USED)`.
  - delete the `useEffect` in `useLinkToken` → `hands the token over once and takes it out of the URL` fails on `expect(window.location.search).toBe('?keep=1')`.
  - `useVerify` invalidates instead of removing → `forgets the cached session after a successful verify` fails on `expect(qc.getQueryData(qk.me())).toBeUndefined()`.

**Deliberately left out**
- Every page and every control. `/forgot`, `/reset`, `/verify`, the sign-in link and the register hint are PR 2; the account card, the banner and the tokens are PR 3.
- Any change to `api/`. The API declares `email_verified_at`, `kind`, `expires_at` and `read_only` as `required = false` purely so the committed client fixtures compile; this PR carries them, and dropping that concession is an API-lane follow-up.
EOF
)"`
```

Run: `gh pr checks <url> --watch --fail-fast` in the foreground.

Run: `gh pr diff <n> --name-only` — only paths under `ui/web/`.

Run: `gh pr merge --squash`.

---

## Task 4: `/forgot`

**Files:**
- Create: `ui/web/src/auth/ForgotPage.tsx`, `ui/web/src/auth/ForgotPage.test.tsx`
- Modify: `ui/web/test/renderWithRouter.tsx` (`PATHS`), `ui/web/src/routes/auth/routes.tsx` (a new route at the end), `ui/web/src/router.tsx` (`routeTree`)
- Branch: `feat/ui-auth-mail-pages` (start it here: `git switch main && git pull && git switch -c feat/ui-auth-mail-pages`)

**Interfaces:**
- Consumes `auth/copy.ts`, `auth/useMail.ts::useForgot`, `api/useServerInfo.ts::useMailEnabled`, `components/AuthPanel.tsx`, `components/ErrorBanner.tsx`, `components/FieldErrors.tsx`, `components/links.tsx::AnchorLink`.
- Produces:
  ```ts
  export function ForgotPage(): ReactNode
  ```
  It takes no props: it reads the capability and owns its own one piece of state, and the route's only job is to place it.
- Produces in `ui/web/src/routes/auth/routes.tsx`: `export const forgotRoute` at path `/forgot`.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/auth/ForgotPage.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { ForgotPage } from '@/auth/ForgotPage'

import { envelope, serverInfo } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const SENTENCE = 'If that address has an account, a mail is on its way.'

async function ask(email = 'k@example.com') {
  await userEvent.type(await screen.findByLabelText(/^email$/i), email)
  await userEvent.click(screen.getByRole('button', { name: 'Send the link' }))
}

describe('ForgotPage', () => {
  /**
   * The security property of the whole flow, as a UI property: the page says exactly the same
   * thing whether or not the address has an account, because the API answers exactly the same
   * thing. The assertion is on the SENTENCE rather than on the request, because a page that
   * varied its wording would leak what the API refused to.
   * Mutation: branch on the response and say "We sent you a mail." -> `expect(await screen.findByText(SENTENCE))`
   * fails.
   */
  it('says the same thing for any address, and stops showing the form', async () => {
    const asked: unknown[] = []
    server.use(
      http.post(`${base}/auth/forgot`, async ({ request }) => {
        asked.push(await request.json())
        return new HttpResponse(null, { status: 202 })
      }),
    )
    await renderWithRouter(<ForgotPage />)
    await ask('nobody@example.com')

    expect(await screen.findByText(SENTENCE)).toBeInTheDocument()
    expect(asked).toEqual([{ email: 'nobody@example.com' }])
    // The form is gone: a second Send would send a second mail and cost a cooldown for nothing.
    expect(screen.queryByRole('button', { name: 'Send the link' })).not.toBeInTheDocument()
  })

  /**
   * The sentence arrives on a page that is already mounted, so it is announced. `role="status"`
   * is the app's polite region for exactly this (`TokensPage`'s "That device was already signed
   * out."), and the toast region is never speaking at the same moment.
   * Mutation: render it as a plain `<Text>` -> `within(await screen.findByRole('status'))` throws
   * on "Unable to find an accessible element with the role status".
   */
  it('announces the answer', async () => {
    await renderWithRouter(<ForgotPage />)
    await ask()
    expect(await screen.findByRole('status')).toHaveTextContent(SENTENCE)
  })

  /**
   * The per-IP limit. It says nothing about the address -- the per-ADDRESS cooldown answers 202 on
   * purpose -- so it is safe to say out loud, and it has to be, or the reader presses Send again.
   * Mutation: fall through to `ErrorBanner` -> `expect(await screen.findByText('Too many requests from here. Try again in 30 seconds.'))`
   * fails, finding the API's own message instead.
   */
  it('says how long to wait when the server refuses for now', async () => {
    server.use(
      http.post(`${base}/auth/forgot`, () =>
        HttpResponse.json(envelope('rate_limited', 'slow down', { retry_after_seconds: 30 }), {
          status: 429,
          headers: { 'retry-after': '30' },
        }),
      ),
    )
    await renderWithRouter(<ForgotPage />)
    await ask()

    expect(
      await screen.findByText('Too many requests from here. Try again in 30 seconds.'),
    ).toBeInTheDocument()
    // Still askable: the answer is "wait", not "give up".
    expect(screen.getByRole('button', { name: 'Send the link' })).toBeInTheDocument()
  })

  /**
   * A bookmarked /forgot on a server with no mail. The link to this page is hidden there, so the
   * only way to arrive is by hand -- and an empty form that 503s on submit is worse than a page
   * that says why there is no form.
   * Mutation: render the form regardless -> `expect(screen.queryByLabelText(/^email$/i)).not.toBeInTheDocument()`
   * fails.
   */
  it('offers no form at all on a server that sends no email', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    const asked = vi.fn()
    server.use(http.post(`${base}/auth/forgot`, () => (asked(), new HttpResponse(null, { status: 202 }))))
    await renderWithRouter(<ForgotPage />)

    expect(
      await screen.findByText(
        'This server does not send email, so a password cannot be reset by mail. Ask whoever runs it.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText(/^email$/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Send the link' })).not.toBeInTheDocument()
    expect(asked).not.toHaveBeenCalled()
  })
})
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/auth/ForgotPage.test.tsx && git commit -m "test(ui): the forgot-password page and its one sentence" && git push -u origin feat/ui-auth-mail-pages`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/ForgotPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `Failed to resolve import "@/auth/ForgotPage"`.

- [ ] **Step 3: The page and its route**

Create `ui/web/src/auth/ForgotPage.tsx`:

```tsx
import { Button, Stack, Text, TextInput } from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { useMailEnabled } from '@/api/useServerInfo'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'

import {
  FORGOT_BODY,
  FORGOT_MAIL_OFF,
  FORGOT_SUBMIT,
  FORGOT_SUBMIT_BUSY,
  FORGOT_TITLE,
  MAIL_ON_ITS_WAY,
  SIGN_IN,
  mailFailure,
  tooManyAttempts,
} from './copy'
import { useForgot } from './useMail'

/**
 * `/forgot`. One field, one button, and one sentence that is the same for every address.
 *
 * The sentence is the feature. `POST /auth/forgot` answers 202 for a known address, an unknown
 * one, an unverified one and a string that is not an address, and the per-address cooldown
 * answers 202 as well -- so a page that said "we sent you a mail" for one of those and something
 * else for another would say out loud what the API went to some trouble not to. There is exactly
 * one success state and it makes no claim.
 *
 * The 429 is the one refusal that is safe to spell out, because it is the per-IP limit and is
 * about this browser rather than about the address.
 */
export function ForgotPage(): ReactNode {
  const mail = useMailEnabled()
  const forgot = useForgot()
  const [email, setEmail] = useState('')
  const errors = useFieldErrors(forgot.error)
  const err = forgot.error === null ? null : toApiError(forgot.error)
  const limited = err?.code === 'rate_limited' ? tooManyAttempts(err) : null
  const ours = err === null ? null : (limited ?? mailFailure(err))
  const banner = err !== null && ours === null && errors.size === 0 ? err : null

  if (!mail) {
    // Not a disabled form, and not a form that 503s on submit: the reason, and the way out.
    return (
      <AuthPanel title={FORGOT_TITLE}>
        <Stack gap="md">
          <Text>{FORGOT_MAIL_OFF}</Text>
          <Text size="sm">
            <AnchorLink to="/signin" search={{}} size="sm">
              {SIGN_IN}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  if (forgot.isSuccess) {
    return (
      <AuthPanel title={FORGOT_TITLE}>
        <Stack gap="md">
          {/* A polite region: this replaces the form on a page that is already mounted, so a
              reader who is not watching would otherwise get no answer at all. The app's other
              polite region is the toast stack, and neither is ever speaking with the other. */}
          <Text role="status">{MAIL_ON_ITS_WAY}</Text>
          <Text size="sm">
            <AnchorLink to="/signin" search={{}} size="sm">
              {SIGN_IN}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  return (
    <AuthPanel title={FORGOT_TITLE}>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          forgot.mutate(email)
        }}
      >
        <Stack gap="md">
          <Text size="sm" c="dimmed">
            {FORGOT_BODY}
          </Text>

          <ErrorBanner error={banner} />
          {ours === null ? null : (
            <Text size="sm" c="danger" role="alert">
              {ours}
            </Text>
          )}

          <div>
            <TextInput
              id="email"
              name="email"
              label="Email"
              type="email"
              autoComplete="username"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              {...fieldError(errors, 'email')}
            />
          </div>

          <Button type="submit" disabled={forgot.isPending} loading={forgot.isPending} fullWidth>
            {forgot.isPending ? FORGOT_SUBMIT_BUSY : FORGOT_SUBMIT}
          </Button>

          <Text size="sm">
            <AnchorLink to="/signin" search={{}} size="sm">
              {SIGN_IN}
            </AnchorLink>
          </Text>
        </Stack>
      </form>
    </AuthPanel>
  )
}
```

In `ui/web/src/routes/auth/routes.tsx`, add the import `import { ForgotPage } from '@/auth/ForgotPage'` beside the others and append at the end of the file:

```tsx
/**
 * `/forgot`. No search of its own, and no session guard: it hangs off the root with the other
 * signed-out screens, so a signed-in reader who follows it gets the same page.
 */
export const forgotRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/forgot',
  component: ForgotPage,
})
```

In `ui/web/src/router.tsx`, add `forgotRoute` to the import from `@/routes/auth/routes` and to `routeTree`, after `inviteRoute`:

```tsx
  inviteRoute,
  // The three pages a mail opens. `/reset` and `/verify` carry a single-use token in their
  // search and take it straight back out again; see `auth/linkToken.ts`.
  forgotRoute,
```

In `ui/web/test/renderWithRouter.tsx`, add three entries to `PATHS` after `'/invite/$code'`:

```ts
  '/forgot',
  '/reset',
  '/verify',
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/auth/ForgotPage.tsx ui/web/src/routes/auth/routes.tsx ui/web/src/router.tsx ui/web/test/renderWithRouter.tsx && git commit -m "feat(ui): /forgot, with one sentence for every address" && git push`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth src/router.test.ts src/router.navigation.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/auth/ForgotPage.tsx`, delete the `if (!mail) { … }` block.

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/ForgotPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `offers no form at all on a server that sends no email` fails on `expect(screen.queryByLabelText(/^email$/i)).not.toBeInTheDocument()`. Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx prettier --write src/auth/ForgotPage.tsx src/auth/ForgotPage.test.tsx src/routes/auth/routes.tsx src/router.tsx test/renderWithRouter.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the diff, then: `git add ui/web/src/auth/ForgotPage.tsx ui/web/src/auth/ForgotPage.test.tsx ui/web/src/routes/auth/routes.tsx ui/web/src/router.tsx ui/web/test/renderWithRouter.tsx && git commit -m "style(ui): prettier on the forgot page" && git push`

---

## Task 5: `/reset?token=`

**Files:**
- Create: `ui/web/src/auth/ResetPage.tsx`, `ui/web/src/auth/ResetPage.test.tsx`
- Modify: `ui/web/src/routes/auth/routes.tsx` (`resetRoute`), `ui/web/src/router.tsx` (one line)
- Branch: `feat/ui-auth-mail-pages` (continues Task 4)

**Interfaces:**
- Consumes `auth/linkToken.ts::useLinkToken`, `auth/useMail.ts::useReset`, `auth/useSession.ts::useSignOut`, `auth/copy.ts`, `components/AuthPanel.tsx`, `components/ErrorBanner.tsx`, `components/FieldErrors.tsx`, `components/links.tsx::AnchorLink`.
- Produces:
  ```ts
  export function ResetPage({ token }: { token: string | undefined }): ReactNode
  ```
  The prop is the **raw** search value; the page captures it with `useLinkToken` and works from the captured one, so the strip rule lives in one module and applies to both pages.
- Produces in `ui/web/src/routes/auth/routes.tsx`: `export const resetRoute` at path `/reset` with `validateSearch: validateToken`.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/auth/ResetPage.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'

import { ResetPage } from '@/auth/ResetPage'

import { envelope } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const TOKEN = 'r3set-t0ken'

afterEach(() => {
  window.history.replaceState(null, '', '/')
})

async function type(next: string, repeat: string = next) {
  await userEvent.type(await screen.findByLabelText(/^new password$/i), next)
  await userEvent.type(screen.getByLabelText(/^repeat the new password$/i), repeat)
  await userEvent.click(screen.getByRole('button', { name: 'Set the password' }))
}

describe('ResetPage', () => {
  /**
   * The happy path, and the two things that have to happen with it: the token leaves the URL, and
   * the browser is signed out -- `POST /auth/reset` revokes EVERY token of the account, so the
   * sealed cookie this browser may still be holding names a bearer the API has forgotten, and the
   * next page load would be a 401 from a page that believes it is signed in.
   *
   * Mutation: drop the `signOut.mutate` from `onSuccess` -> `expect(loggedOut).toBe(1)` fails
   * with 0.
   */
  it('sets the password, forgets the link and signs this browser out', async () => {
    window.history.replaceState(null, '', `/reset?token=${TOKEN}`)
    const bodies: unknown[] = []
    let loggedOut = 0
    server.use(
      http.post(`${base}/auth/reset`, async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 204 })
      }),
      http.post(`${base}/auth/logout`, () => {
        loggedOut += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ResetPage token={TOKEN} />)
    await type('hunter2hunter2')

    expect(
      await screen.findByText(
        'Your password is set. Every device that was signed in has been signed out.',
      ),
    ).toBeInTheDocument()
    expect(bodies).toEqual([{ token: TOKEN, new_password: 'hunter2hunter2' }])
    expect(loggedOut).toBe(1)
    expect(window.location.search).toBe('')
    expect(window.location.href).not.toContain(TOKEN)
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeInTheDocument()
  })

  /**
   * The API has no confirmation field, so a mismatch must not produce a request at all -- the same
   * rule and the same sentence as the account page's password card.
   * Mutation: submit anyway -> `expect(posts).toBe(0)` fails with 1.
   */
  it('refuses a mismatch without asking the server', async () => {
    let posts = 0
    server.use(
      http.post(`${base}/auth/reset`, () => {
        posts += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ResetPage token={TOKEN} />)
    await type('hunter2hunter2', 'hunter2hunter3')

    expect(await screen.findByText('The two new passwords do not match.')).toBeInTheDocument()
    expect(posts).toBe(0)
  })

  /**
   * The two 410s, told apart, because the instruction differs: an expired link is worth asking
   * for again and a used one means somebody (probably you, a minute ago) already did it.
   * Mutation: use `e.message` instead of `linkFailure` -> `expect(await screen.findByText('That link has already been used.'))`
   * fails with the API's own words.
   */
  it('tells a used link from an expired one, and offers a new one', async () => {
    server.use(
      http.post(`${base}/auth/reset`, () =>
        HttpResponse.json(envelope('gone', 'spent', { reason: 'token_used' }), { status: 410 }),
      ),
    )
    await renderWithRouter(<ResetPage token={TOKEN} />)
    await type('hunter2hunter2')

    expect(await screen.findByText('That link has already been used.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Ask for a new link.' })).toBeInTheDocument()
  })

  /**
   * The API's password rule comes back as a `validation_failed` on `new_password`, and it belongs
   * on the field rather than in a banner.
   * Mutation: send the 422 to `ErrorBanner` -> `expect(await screen.findByLabelText(/^new password$/i)).toHaveAccessibleDescription(/at least 8/)`
   * fails.
   */
  it('puts the API password rule on the password field', async () => {
    server.use(
      http.post(`${base}/auth/reset`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'no', [
            { field: 'new_password', message: 'must be at least 8 characters' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await renderWithRouter(<ResetPage token={TOKEN} />)
    await type('short')

    const field = await screen.findByLabelText(/^new password$/i)
    expect(field).toHaveAccessibleDescription(/at least 8/)
  })

  /**
   * Somebody typed `/reset` by hand, or a mail client mangled the link. There is nothing to post,
   * so there is no form.
   * Mutation: render the form with `token ?? ''` -> `expect(screen.queryByLabelText(/^new password$/i)).not.toBeInTheDocument()`
   * fails.
   */
  it('has no form when there is no link', async () => {
    await renderWithRouter(<ResetPage token={undefined} />)
    expect(
      await screen.findByText('This page opens from a link in an email. Open the link we sent you.'),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText(/^new password$/i)).not.toBeInTheDocument()
  })
})
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/auth/ResetPage.test.tsx && git commit -m "test(ui): the reset page, its two 410s and its sign-out" && git push`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/ResetPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `Failed to resolve import "@/auth/ResetPage"`.

- [ ] **Step 3: The page and its route**

Create `ui/web/src/auth/ResetPage.tsx`:

```tsx
import { Button, PasswordInput, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'

import {
  ASK_AGAIN_RESET,
  LINK_MISSING,
  NEW_PASSWORD_LABEL,
  PASSWORD_MISMATCH,
  PASSWORD_RULE,
  REPEAT_PASSWORD_LABEL,
  RESET_DONE,
  RESET_SUBMIT,
  RESET_SUBMIT_BUSY,
  RESET_TITLE,
  SIGN_IN,
  linkFailure,
} from './copy'
import { useLinkToken } from './linkToken'
import { useMail } from './useMail'
import { useReset } from './useMail'
import { useSignOut } from './useSession'

/**
 * `/reset?token=…`, the page the reset mail opens.
 *
 * Three things are load-bearing here and none of them is the form:
 *
 * 1. The token is captured on the first render and taken out of the URL (`useLinkToken`), so a
 *    single-use secret is not left in the address bar, the history or a paste.
 * 2. A successful reset revokes EVERY token of the account, so this browser's sealed cookie -- if
 *    it had one -- now names a bearer the API has forgotten. `useSignOut` is the only thing that
 *    clears that cookie, and `ui/server`'s logout handler clears it whatever the API answers, so
 *    the 401 a signed-out browser gets back is the expected answer rather than a failure. It is
 *    called unconditionally: a `GET /me` probe to decide would cost the same request and answer
 *    401 too.
 * 3. The two 410s are different instructions, so `linkFailure` tells them apart rather than
 *    printing whichever words the API chose.
 */
export function ResetPage({ token: raw }: { token: string | undefined }): ReactNode {
  const token = useLinkToken(raw)
  const reset = useReset()
  const signOut = useSignOut()
  const [next, setNext] = useState('')
  const [confirm, setConfirm] = useState('')
  const [mismatch, setMismatch] = useState(false)

  const errors = useFieldErrors(reset.error)
  const err = reset.error === null ? null : toApiError(reset.error)
  const ours = err === null || errors.size > 0 ? null : linkFailure(err)
  // `linkFailure` always answers, so the banner is only for a failure with field errors on it --
  // which is none. It stays wired so a future code with no sentence still shows its request id.
  const banner = err !== null && ours === null && errors.size === 0 ? err : null
  const expired = err?.code === 'gone' || err?.code === 'not_found'

  if (token === undefined) {
    return (
      <AuthPanel title={RESET_TITLE}>
        <Stack gap="md">
          <Text>{LINK_MISSING}</Text>
          <Text size="sm">
            <AnchorLink to="/forgot" size="sm">
              {ASK_AGAIN_RESET}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  if (reset.isSuccess) {
    return (
      <AuthPanel title={RESET_TITLE}>
        <Stack gap="md">
          <Text role="status">{RESET_DONE}</Text>
          <Text size="sm">
            <AnchorLink to="/signin" search={{}} size="sm">
              {SIGN_IN}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  return (
    <AuthPanel title={RESET_TITLE}>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (next !== confirm) {
            // Local only: the API has no confirmation field, so a mismatch must not produce a
            // request at all. Same rule and same sentence as the account page.
            setMismatch(true)
            return
          }
          setMismatch(false)
          reset.mutate(
            { token, newPassword: next },
            {
              onSuccess: () => {
                setNext('')
                setConfirm('')
                // See the note above: the cookie, if there is one, is now stale. `onSettled` is
                // not needed -- nothing here waits for the answer.
                signOut.mutate()
              },
            },
          )
        }}
      >
        <Stack gap="md">
          <ErrorBanner error={banner} />
          {ours === null ? null : (
            <Stack gap={4}>
              <Text size="sm" c="danger" role="alert">
                {ours}
              </Text>
              {expired ? (
                <Text size="sm">
                  <AnchorLink to="/forgot" size="sm">
                    {ASK_AGAIN_RESET}
                  </AnchorLink>
                </Text>
              ) : null}
            </Stack>
          )}

          <div>
            <PasswordInput
              id="newPassword"
              label={NEW_PASSWORD_LABEL}
              autoComplete="new-password"
              // See `SignInPage`: never the word "password" in a control's own name, so the two
              // fields on this screen keep unambiguous ones.
              visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
              required
              minLength={8}
              maxLength={128}
              value={next}
              onChange={(e) => setNext(e.target.value)}
              {...fieldError(errors, 'new_password')}
            />
            <Text size="sm" c="dimmed" mt={4}>
              {PASSWORD_RULE}
            </Text>
          </div>

          <div>
            <PasswordInput
              id="confirmPassword"
              label={REPEAT_PASSWORD_LABEL}
              autoComplete="new-password"
              visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
              required
              value={confirm}
              onChange={(e) => setConfirm(e.target.value)}
              {...codeError(mismatch, PASSWORD_MISMATCH)}
            />
          </div>

          <Button type="submit" disabled={reset.isPending} loading={reset.isPending} fullWidth>
            {reset.isPending ? RESET_SUBMIT_BUSY : RESET_SUBMIT}
          </Button>
        </Stack>
      </form>
    </AuthPanel>
  )
}
```

Delete the stray duplicate import line `import { useMail } from './useMail'` if the editor inserted it; the file imports only `useReset` from `./useMail` and `useSignOut` from `./useSession`.

In `ui/web/src/routes/auth/routes.tsx`, add `import { ResetPage } from '@/auth/ResetPage'` and `import { validateToken } from '@/auth/linkToken'`, then append:

```tsx
/**
 * `/reset?token=…`, exactly the path `api/src/mail/link.rs::url` builds for a `Kind::Reset`. The
 * search is validated twice for the reason `signInRoute` documents: a match's search is its
 * parent's raw search merged with what `validateSearch` returned, so the guard has to run on the
 * value actually navigated to.
 */
export const resetRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/reset',
  validateSearch: validateToken,
  component: function Reset() {
    const { token } = validateToken(resetRoute.useSearch())
    return <ResetPage token={token} />
  },
})
```

In `ui/web/src/router.tsx`, add `resetRoute` to the import and to `routeTree` after `forgotRoute`.

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/auth/ResetPage.tsx ui/web/src/routes/auth/routes.tsx ui/web/src/router.tsx && git commit -m "feat(ui): /reset, the page the reset mail opens" && git push`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth src/router.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/auth/ResetPage.tsx`, delete `signOut.mutate()` from the `onSuccess`.

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/ResetPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `sets the password, forgets the link and signs this browser out` fails on `expect(loggedOut).toBe(1)` (received `0`). Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx prettier --write src/auth/ResetPage.tsx src/auth/ResetPage.test.tsx src/routes/auth/routes.tsx src/router.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the diff, then: `git add ui/web/src/auth/ResetPage.tsx ui/web/src/auth/ResetPage.test.tsx ui/web/src/routes/auth/routes.tsx ui/web/src/router.tsx && git commit -m "style(ui): prettier on the reset page" && git push`

---

## Task 6: `/verify?token=`

**Files:**
- Create: `ui/web/src/auth/VerifyPage.tsx`, `ui/web/src/auth/VerifyPage.test.tsx`
- Modify: `ui/web/src/routes/auth/routes.tsx` (`verifyRoute`), `ui/web/src/router.tsx` (one line)
- Branch: `feat/ui-auth-mail-pages` (continues Task 5)

**Interfaces:**
- Consumes `auth/linkToken.ts::useLinkToken`, `auth/useMail.ts::useVerify`, `auth/copy.ts`, `components/AuthPanel.tsx`, `components/links.tsx::AnchorLink`.
- Produces:
  ```ts
  export function VerifyPage({ token }: { token: string | undefined }): ReactNode
  ```
- Produces in `ui/web/src/routes/auth/routes.tsx`: `export const verifyRoute` at path `/verify` with `validateSearch: validateToken`.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/auth/VerifyPage.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { StrictMode } from 'react'
import { afterEach, describe, expect, it } from 'vitest'

import { VerifyPage } from '@/auth/VerifyPage'

import { envelope } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const TOKEN = 'v3rify-t0ken'

afterEach(() => {
  window.history.replaceState(null, '', '/')
})

describe('VerifyPage', () => {
  it('posts the token, says so, and takes it out of the URL', async () => {
    window.history.replaceState(null, '', `/verify?token=${TOKEN}`)
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/auth/verify`, async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<VerifyPage token={TOKEN} />)

    expect(await screen.findByText('Your email address is confirmed.')).toBeInTheDocument()
    expect(bodies).toEqual([{ token: TOKEN }])
    expect(window.location.search).toBe('')
    expect(window.location.href).not.toContain(TOKEN)
    // One link, and it does both jobs: the index route's guard sends a signed-out reader to the
    // sign-in form and lets a signed-in one straight through.
    expect(screen.getByRole('link', { name: 'Continue to taldro' })).toBeInTheDocument()
  })

  /**
   * The token is SINGLE USE. React's StrictMode mounts an effect, cleans it up and mounts it
   * again on the same instance in development, so an unguarded POST here would spend the link on
   * the first run and read `410 token_used` on the second -- telling somebody their working link
   * had failed. `main.tsx` renders the whole app inside `<StrictMode>`, so this is not
   * hypothetical.
   *
   * Mutation: delete the `sent` ref guard from the effect -> `expect(posts).toBe(1)` fails with 2.
   */
  it('posts exactly once under StrictMode', async () => {
    let posts = 0
    server.use(
      http.post(`${base}/auth/verify`, () => {
        posts += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(
      <StrictMode>
        <VerifyPage token={TOKEN} />
      </StrictMode>,
    )
    await screen.findByText('Your email address is confirmed.')
    expect(posts).toBe(1)
  })

  /**
   * The two 410s again, and the instruction that goes with them here: there is no anonymous way
   * to ask for a new verification link, so the sentence sends the reader to their account.
   * Mutation: reuse `/reset`'s "Ask for a new link." -> `expect(await screen.findByText('Sign in and ask for a new one from your account.'))`
   * fails.
   */
  it('says what to do about an expired link', async () => {
    server.use(
      http.post(`${base}/auth/verify`, () =>
        HttpResponse.json(envelope('gone', 'expired', { reason: 'token_expired' }), {
          status: 410,
        }),
      ),
    )
    await renderWithRouter(<VerifyPage token={TOKEN} />)

    expect(await screen.findByText('That link has expired.')).toBeInTheDocument()
    expect(
      screen.getByText('Sign in and ask for a new one from your account.'),
    ).toBeInTheDocument()
  })

  /**
   * The email-change race the API names: the new address was taken while the link was in the
   * mail. The account is not broken and nothing was lost, and the sentence has to say so.
   * Mutation: fall through to `e.message` -> `expect(await screen.findByText('That address now belongs to another account, so your account keeps the one it had.'))`
   * fails.
   */
  it('explains a new address that was taken meanwhile', async () => {
    server.use(
      http.post(`${base}/auth/verify`, () =>
        HttpResponse.json(envelope('email_taken', 'taken'), { status: 409 }),
      ),
    )
    await renderWithRouter(<VerifyPage token={TOKEN} />)

    expect(
      await screen.findByText(
        'That address now belongs to another account, so your account keeps the one it had.',
      ),
    ).toBeInTheDocument()
  })

  /**
   * No token: nothing to post, and nothing is posted.
   * Mutation: fire the mutation with `token ?? ''` -> `expect(posts).toBe(0)` fails with 1.
   */
  it('asks nothing when there is no link', async () => {
    let posts = 0
    server.use(
      http.post(`${base}/auth/verify`, () => {
        posts += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<VerifyPage token={undefined} />)

    expect(
      await screen.findByText('This page opens from a link in an email. Open the link we sent you.'),
    ).toBeInTheDocument()
    expect(posts).toBe(0)
  })
})
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/auth/VerifyPage.test.tsx && git commit -m "test(ui): the verify page, and that it posts once" && git push`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/VerifyPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `Failed to resolve import "@/auth/VerifyPage"`.

- [ ] **Step 3: The page and its route**

Create `ui/web/src/auth/VerifyPage.tsx`:

```tsx
import { Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'
import { useEffect, useRef } from 'react'

import { toApiError } from '@/api/errors'
import { AuthPanel } from '@/components/AuthPanel'
import { AnchorLink } from '@/components/links'

import {
  ASK_AGAIN_VERIFY,
  CONTINUE,
  LINK_MISSING,
  VERIFY_DONE,
  VERIFY_DONE_TITLE,
  VERIFY_WORKING,
  linkFailure,
} from './copy'
import { useLinkToken } from './linkToken'
import { useVerify } from './useMail'

/**
 * `/verify?token=…` -- the page BOTH the verification mail and the email-change mail open
 * (`api/src/mail/link.rs`: `Kind::Verify` and `Kind::EmailChange` build the same path, because the
 * token itself carries the new address and the page only posts the token).
 *
 * It fires on mount, exactly once. The token is single use, and `main.tsx` renders the app inside
 * `<StrictMode>`, which mounts an effect, cleans it up and mounts it again on the SAME instance --
 * so the ref below survives into the second run and skips it. Without it, development would spend
 * the link on the first run and show `410 token_used` from the second, which is the most
 * confusing failure this feature could produce: a link that worked, reported as broken.
 *
 * Signed in or not makes no difference: the route hangs off the root with the other signed-out
 * screens, the call is anonymous, and `useVerify` drops the cached session so a signed-in tab
 * stops showing the banner. The one link goes to `/`, whose guard sends a signed-out reader to
 * the sign-in form and lets a signed-in one through.
 */
export function VerifyPage({ token: raw }: { token: string | undefined }): ReactNode {
  const token = useLinkToken(raw)
  const verify = useVerify()
  const sent = useRef(false)
  const mutate = verify.mutate

  useEffect(() => {
    if (token === undefined || sent.current) return
    sent.current = true
    mutate(token)
  }, [token, mutate])

  if (token === undefined) {
    return (
      <AuthPanel title={VERIFY_DONE_TITLE}>
        <Stack gap="md">
          <Text>{LINK_MISSING}</Text>
          <Text size="sm">
            <AnchorLink to="/" size="sm">
              {CONTINUE}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  if (verify.isError) {
    const e = toApiError(verify.error)
    return (
      <AuthPanel title={VERIFY_DONE_TITLE}>
        <Stack gap="md">
          <Text c="danger" role="alert">
            {linkFailure(e)}
          </Text>
          <Text size="sm" c="dimmed">
            {ASK_AGAIN_VERIFY}
          </Text>
          <Text size="sm">
            <AnchorLink to="/" size="sm">
              {CONTINUE}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  if (verify.isSuccess) {
    return (
      <AuthPanel title={VERIFY_DONE_TITLE}>
        <Stack gap="md">
          <Text role="status">{VERIFY_DONE}</Text>
          <Text size="sm">
            <AnchorLink to="/" size="sm">
              {CONTINUE}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  return (
    <AuthPanel title={VERIFY_DONE_TITLE}>
      <Text role="status">{VERIFY_WORKING}</Text>
    </AuthPanel>
  )
}
```

In `ui/web/src/routes/auth/routes.tsx`, add `import { VerifyPage } from '@/auth/VerifyPage'` and append:

```tsx
/**
 * `/verify?token=…`, exactly the path `api/src/mail/link.rs::url` builds for BOTH `Kind::Verify`
 * and `Kind::EmailChange`.
 */
export const verifyRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/verify',
  validateSearch: validateToken,
  component: function Verify() {
    const { token } = validateToken(verifyRoute.useSearch())
    return <VerifyPage token={token} />
  },
})
```

In `ui/web/src/router.tsx`, add `verifyRoute` to the import and to `routeTree` after `resetRoute`.

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/auth/VerifyPage.tsx ui/web/src/routes/auth/routes.tsx ui/web/src/router.tsx && git commit -m "feat(ui): /verify, the page both verification mails open" && git push`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth src/router.test.ts src/router.navigation.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/auth/VerifyPage.tsx`, delete `if (token === undefined || sent.current) return` and `sent.current = true`, leaving `if (token !== undefined) mutate(token)`.

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/VerifyPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `posts exactly once under StrictMode` fails on `expect(posts).toBe(1)` (received `2`). Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx prettier --write src/auth/VerifyPage.tsx src/auth/VerifyPage.test.tsx src/routes/auth/routes.tsx src/router.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the diff, then: `git add ui/web/src/auth/VerifyPage.tsx ui/web/src/auth/VerifyPage.test.tsx ui/web/src/routes/auth/routes.tsx ui/web/src/router.tsx && git commit -m "style(ui): prettier on the verify page" && git push`

---

## Task 7: The sign-in link, the register page's invite mode, and the proxy's anonymous routes (opens PR 2)

**Files:**
- Modify: `ui/web/src/auth/SignInPage.tsx`, `ui/web/src/auth/SignInPage.test.tsx` (its `wrap`, plus two tests), `ui/web/src/auth/RegisterPage.tsx`, `ui/web/src/auth/RegisterPage.test.tsx` (three new tests), `ui/server/tests/proxy.rs` (one new test)
- Branch: `feat/ui-auth-mail-pages` (continues Task 6) — **opens PR 2**
- **No `ui/server` source file is changed.** See *Decided question 5*.

**Interfaces:**
- `SignInPage` and `RegisterPage` keep their current props exactly:
  ```ts
  export function SignInPage({ onSignedIn }: { onSignedIn: () => void }): ReactNode
  export function RegisterPage({ initialInviteCode, onRegistered }: { initialInviteCode?: string; onRegistered: (r: RegisterResponseNoToken) => void }): ReactNode
  ```
- New in `ui/server/tests/proxy.rs`:
  ```rust
  async fn anonymous_auth_routes_reach_the_api_with_no_bearer()
  ```

- [ ] **Step 1: The failing tests**

In `ui/web/src/auth/SignInPage.test.tsx`, **replace** the local `wrap` helper and its two imports (`render` from `@testing-library/react`, `QueryClientProvider`, `AppProviders`, `ReactNode`) with a delegation to the shared helper — the page now renders a `Link`, and a `Link` reads the router out of React context:

```tsx
import { renderWithRouter } from '../../test/renderWithRouter'

/**
 * The page now carries a `Link` to `/forgot`, and `createLink` components read the router out of
 * context -- so a bare `render` is no longer enough. `renderWithRouter` supplies the same
 * providers this helper did plus a stub tree, and returns the same `container`.
 */
async function wrap(node: ReactNode) {
  return renderWithRouter(node)
}
```

and make the first test `async`, awaiting `wrap`. Then add at the end of the `describe`:

```tsx
  /**
   * The link exists exactly where the server can honour it. This is the test that proves the
   * gate, so it drives BOTH servers rather than only the happy one.
   * Mutation: render the link unconditionally -> the second half fails on
   * `expect(screen.queryByRole('link', { name: 'Forgot password?' })).not.toBeInTheDocument()`.
   */
  it('offers Forgot password? only when the server sends mail', async () => {
    const first = await wrap(<SignInPage onSignedIn={() => {}} />)
    expect(await screen.findByRole('link', { name: 'Forgot password?' })).toHaveAttribute(
      'href',
      '/forgot',
    )
    first.unmount()

    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    await wrap(<SignInPage onSignedIn={() => {}} />)
    await screen.findByRole('button', { name: 'Sign in' })
    // The capability query has to have answered before "nothing is rendered" means anything, and
    // the button above is the page's own proof that it has painted.
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByRole('link', { name: 'Forgot password?' })).not.toBeInTheDocument()
  })
```

with `serverInfo` added to the fixtures import.

In `ui/web/src/auth/RegisterPage.test.tsx`, add `serverInfo` to the fixtures import and append three tests:

```tsx
  /**
   * `registration: invite` is a fact about the server, and the page has to say it rather than
   * leave somebody to discover it from a 403. The field is marked required -- the form is
   * `noValidate`, so that is an ARIA and visual mark and not a client-side block, which matters
   * because the API lets the very FIRST account of an empty instance in without a code.
   * Mutation: read `registration` from nowhere and always render `INVITE_OPTIONAL` -> the first
   * `findByText` fails.
   */
  it('says the instance is invite-only and marks the code required', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ registration: 'invite' }))),
    )
    await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)

    expect(
      await screen.findByText(
        'This taldro is invite-only: you need a code from a member, unless you are the very first person here.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByLabelText(/invite code/i)).toBeRequired()
  })

  it('says the code is optional on an open instance', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ registration: 'open' }))),
    )
    await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)

    expect(
      await screen.findByText('Leave this empty unless somebody sent you a code.'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText(/invite code/i)).not.toBeRequired()
  })

  /**
   * The two refusals this page did not have an answer for: an invite-only instance with no code
   * (403 `registration_closed`), and the per-IP mail limit (429). Both belong where the reader is
   * -- the first on the code field, the second as one sentence -- rather than in a banner that
   * says "The request failed (403)."
   * Mutation: drop the `registration_closed` arm -> `expect(screen.getByLabelText(/invite code/i)).toHaveAccessibleDescription(/A code is required here/)`
   * fails.
   */
  it('answers a closed registration on the code field and a rate limit in a sentence', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(
          envelope('forbidden', 'invite only', { reason: 'registration_closed' }),
          { status: 403 },
        ),
      ),
    )
    const first = await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
    await userEvent.type(await screen.findByLabelText(/^email/i), 'new@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    await vi.waitFor(() =>
      expect(screen.getByLabelText(/invite code/i)).toHaveAccessibleDescription(
        /A code is required here/,
      ),
    )
    first.unmount()

    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('rate_limited', 'slow', { retry_after_seconds: 30 }), {
          status: 429,
        }),
      ),
    )
    await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
    await userEvent.type(await screen.findByLabelText(/^email/i), 'new@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(
      await screen.findByText('Too many requests from here. Try again in 30 seconds.'),
    ).toBeInTheDocument()
  })
```

In `ui/server/tests/proxy.rs`, append:

```rust
/// The three routes the mails and the reset flow depend on are anonymous, and this proxy has no
/// special case for them: they match `/api/v1/{*rest}`, `proxy::authed` unseals nothing, and
/// `forward(.., None)` sends them upstream with NO `Authorization` header at all.
///
/// It is a test rather than a comment because the tempting change -- making `authed` answer 401
/// when there is no session cookie, which would look like tightening the proxy -- breaks the three
/// pages a mail opens, and would do it silently in production rather than here.
///
/// The `Origin` header is the protection these three actually have, and it is the CSRF layer's,
/// not the handler's: `tests/csrf.rs` covers a request without one. Here the header is correct,
/// so the requests go through.
///
/// Mutation: add `let token = token.ok_or_else(UiError::unauthorized)?;` to `proxy::authed` ->
/// `assert_eq!(status, StatusCode::ACCEPTED, "{path} did not reach the API")` fails with 401.
#[tokio::test]
async fn anonymous_auth_routes_reach_the_api_with_no_bearer() {
    let h = harness().await;
    for path in [
        "/api/v1/auth/forgot",
        "/api/v1/auth/reset",
        "/api/v1/auth/verify",
    ] {
        Mock::given(method("POST"))
            .and(path_exact(path))
            .respond_with(ResponseTemplate::new(202))
            .mount(&h.upstream)
            .await;
        let req = Request::builder()
            .method("POST")
            .uri(path)
            .header(header::ORIGIN, ORIGIN)
            .header(header::CONTENT_TYPE, "application/json")
            .body(Body::from(r#"{"token":"t"}"#))
            .expect("request");
        let (status, _, _) = send(&h.app, req).await;
        assert_eq!(status, StatusCode::ACCEPTED, "{path} did not reach the API");
    }

    // And not one of them carried a bearer or a cookie upstream.
    for seen in h.upstream.received_requests().await.expect("requests") {
        assert!(
            !seen.headers.contains_key("authorization"),
            "an anonymous auth route sent an Authorization upstream: {:?}",
            seen.headers.get("authorization")
        );
        assert!(
            !seen.headers.contains_key("cookie"),
            "an anonymous auth route relayed the browser's cookie upstream"
        );
    }

    // The anonymous GET the clients gate on, on the same router, with no Origin at all -- which is
    // right: `csrf::require_origin` exempts GET, and must, or every `<img src>` on the page would
    // be a 403.
    Mock::given(method("GET"))
        .and(path_exact("/api/v1/server"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(
            r#"{"version":"0.0.0","registration":"invite","email":true}"#,
            "application/json",
        ))
        .mount(&h.upstream)
        .await;
    let (status, _, body) = send(&h.app, get("/api/v1/server")).await;
    assert_eq!(status, StatusCode::OK);
    assert!(String::from_utf8_lossy(&body).contains(r#""registration":"invite""#));
}
```

and add `path as path_exact` to the `wiremock::matchers` import list if the file's existing import does not already bring `path` in under that name — it imports `path`, so use `path` directly and drop the alias.

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/auth/SignInPage.test.tsx ui/web/src/auth/RegisterPage.test.tsx ui/server/tests/proxy.rs && git commit -m "test(ui): the forgot link, invite mode, and the anonymous auth routes" && git push`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/SignInPage.test.tsx src/auth/RegisterPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`. `offers Forgot password? only when the server sends mail` fails on `Unable to find a link with the name "Forgot password?"`; `says the instance is invite-only and marks the code required` fails on the missing sentence; `answers a closed registration on the code field and a rate limit in a sentence` fails on the accessible description.

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/server && cargo nextest run anonymous_auth_routes; echo "EXIT=$?"'`

Expected: `EXIT=0` — and that is the point: the proxy already behaves. Record the pass; the mutation in Step 5 is what makes this test worth having.

- [ ] **Step 3: The two page changes**

In `ui/web/src/auth/SignInPage.tsx`, add to the imports:

```ts
import { useMailEnabled } from '@/api/useServerInfo'
import { AnchorLink } from '@/components/links'

import { FORGOT_LINK } from './copy'
```

add `const mail = useMailEnabled()` beside `const signIn = useSignIn()`, and insert immediately after the `</div>` that closes the password field's wrapper:

```tsx
          {/* Hidden, not disabled, and absent rather than explained: a server with no SMTP host
              cannot honour this at all, and `useMailEnabled` answers false while the capability
              query is still in flight, so the link cannot appear and then vanish. */}
          {mail ? (
            <Text size="sm">
              <AnchorLink to="/forgot" size="sm">
                {FORGOT_LINK}
              </AnchorLink>
            </Text>
          ) : null}
```

In `ui/web/src/auth/RegisterPage.tsx`, add to the imports:

```ts
import { useRegistrationMode } from '@/api/useServerInfo'

import { INVITE_OPTIONAL, INVITE_REQUIRED, REGISTRATION_CLOSED, tooManyAttempts } from './copy'
```

add `const registration = useRegistrationMode()` beside `const register = useRegister()`, and replace the three derived lines with:

```ts
  const emailTaken = err?.code === 'email_taken'
  const inviteBad = err?.code === 'invite_expired' || err?.code === 'not_found'
  /**
   * `403 forbidden` with `details.reason = "registration_closed"`: this instance is invite-only
   * and no code was given. It belongs on the code field, beside the box that needs filling in,
   * rather than in a banner about the request.
   */
  const closed = err?.code === 'forbidden' && err.objectDetail()?.['reason'] === 'registration_closed'
  /** The per-IP mail limit. About this browser, so it is safe to spell out, and it has to be. */
  const limited = err?.code === 'rate_limited' ? tooManyAttempts(err) : null
  const banner =
    err !== null && !emailTaken && !inviteBad && !closed && limited === null && fieldErrors.size === 0
      ? err
      : null
  /**
   * `invite` marks the field required and says why; `open` says it is optional; `null` -- the
   * server has not answered yet -- says nothing at all, because both defaults are wrong on some
   * server and a hint that appears a beat late is better than one that is untrue.
   */
  const inviteHint =
    registration === 'invite' ? INVITE_REQUIRED : registration === 'open' ? INVITE_OPTIONAL : null
```

add the rate-limit sentence under the `<ErrorBanner error={banner} />`:

```tsx
          {limited === null ? null : (
            <Text size="sm" c="danger" role="alert">
              {limited}
            </Text>
          )}
```

and replace the invite-code block with:

```tsx
          <div>
            <TextInput
              id="inviteCode"
              label="Invite code"
              type="text"
              // `required` is an ARIA and visual mark only: the form is `noValidate`, which it has
              // to be here, because the API lets the very FIRST account of an empty instance in
              // without a code even in invite mode (`register`'s own description says so).
              required={registration === 'invite'}
              value={inviteCode}
              onChange={(e) => setInviteCode(e.target.value)}
              {...(closed
                ? codeError(true, REGISTRATION_CLOSED)
                : inviteBad
                  ? codeError(true, err.message)
                  : fieldError(fieldErrors, 'invite_code'))}
            />
            {inviteHint === null ? null : (
              <Text size="sm" c="dimmed" mt={4}>
                {inviteHint}
              </Text>
            )}
          </div>
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/auth/SignInPage.tsx ui/web/src/auth/RegisterPage.tsx && git commit -m "feat(ui): Forgot password? on sign-in, and the register page honours the registration mode" && git push`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run; echo "EXIT=$?"'`

Expected: `EXIT=0` — the whole suite, because `SignInPage` and `RegisterPage` are mounted from `router.navigation.test.tsx` and `routes` tests too.

- [ ] **Step 5: Run the mutations, see them break the named assertions**

Mutation A: in `ui/web/src/auth/SignInPage.tsx`, change `{mail ? (` to `{true ? (`.

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/SignInPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `offers Forgot password? only when the server sends mail` fails on `expect(screen.queryByRole('link', { name: 'Forgot password?' })).not.toBeInTheDocument()`. Revert.

Mutation B: in `ui/web/src/auth/RegisterPage.tsx`, delete the `closed` branch from the invite field's props (leave only `inviteBad` and `fieldError`).

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx vitest run src/auth/RegisterPage.test.tsx; echo "EXIT
=$?"'`

Expected: `EXIT=1`, `answers a closed registration on the code field and a rate limit in a sentence` fails on `expect(screen.getByLabelText(/invite code/i)).toHaveAccessibleDescription(/A code is required here/)`. Revert.

Mutation C: in `ui/server/src/proxy.rs`, change `authed` to refuse an absent cookie — insert `let token = token.ok_or_else(|| UiError::forbidden("no session"))?;` before the `forward` call, and pass `Some(token.as_str())`.

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/server && cargo nextest run anonymous_auth_routes; echo "EXIT=$?"'`

Expected: `EXIT=1`, `anonymous_auth_routes_reach_the_api_with_no_bearer` fails on `assert_eq!(status, StatusCode::ACCEPTED, "{path} did not reach the API")` — `left: 403, right: 202`, naming `/api/v1/auth/forgot`. Revert; `ui/server/src/proxy.rs` must end this task byte-identical to `main`.

- [ ] **Step 6: Format, commit, and the whole local gate**

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && npx prettier --write src/auth/SignInPage.tsx src/auth/SignInPage.test.tsx src/auth/RegisterPage.tsx src/auth/RegisterPage.test.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the diff. Then format the Rust test on the build host and bring only that file back:

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/server && cargo fmt -- tests/proxy.rs && cd ../.. && git diff -- ui/server/tests/proxy.rs; echo "EXIT=$?"'`

Apply that diff too, then: `git add ui/web/src/auth/SignInPage.tsx ui/web/src/auth/SignInPage.test.tsx ui/web/src/auth/RegisterPage.tsx ui/web/src/auth/RegisterPage.test.tsx ui/server/tests/proxy.rs && git commit -m "style(ui): prettier and cargo fmt on the sign-in, register and proxy changes" && git push`

Run: `w0-build feat/ui-auth-mail-pages 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'`

Expected: `EXIT=0`.

Run: `git diff main --stat -- ui/server/src` — expected: **empty**. This lane changes no proxy source.

- [ ] **Step 7: PR 2**

Run:

```
gh pr create --title "feat(ui): password reset, email verification, and the pages the mails link to" --body "$(cat <<'EOF'
Part two: the three pages a taldro mail opens, and the two signed-out screens that now tell the truth about the server they are talking to.

**What it does**
- `/forgot` — one field, one button, and **one** sentence: "If that address has an account, a mail is on its way." The same words for a known address, an unknown one, an unverified one and a string that is not an address, because the API answers 202 for all four and a page that varied its wording would say out loud what the API went to some trouble not to. The per-IP 429 *is* spelled out ("Too many requests from here. Try again in 30 seconds.") because it is about this browser, not about the address. On a server with no mail there is no form at all, only the reason.
- `/reset?token=…` and `/verify?token=…` — the exact paths `api/src/mail/link.rs::url` builds, including that an `email_change` link opens `/verify` like a plain verification does. Both capture the token on the first render and `history.replaceState` it out of the URL, so a single-use secret is not left in the address bar, the history, or a paste.
- `/reset` tells an expired link from an already-used one (`details.reason`), puts the API's password rule on the password field, refuses a mismatch without a request, and — on success — **signs this browser out**, because the API revokes every token of the account and the sealed cookie would otherwise name a bearer that no longer exists.
- `/verify` fires **exactly once**, guarded by a ref, because the token is single use and `main.tsx` renders the app inside `<StrictMode>`, which mounts effects twice in development. A test wraps the page in `<StrictMode>` and counts the requests. It also explains the email-change race the API names (409 `email_taken`) rather than printing a status.
- Sign-in grows **Forgot password?** — a link that is *absent*, not disabled, on a server with no mail, and that cannot flash in and out because `useMailEnabled()` reads false while the capability query is in flight.
- Register honours `registration`: `invite` marks the code required and says why, `open` says it is optional, and *not yet known* says nothing rather than guessing. `required` is an ARIA mark only — the form is `noValidate`, which it has to be, because the API lets the very first account of an empty instance in without a code. The 403 `registration_closed` lands on the code field and the 429 gets a sentence.

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0.
- `git diff main --stat -- ui/server/src` is empty. The proxy needed no change: `/api/v1/auth/{forgot,reset,verify}` already match `/api/v1/{*rest}`, `proxy::authed` forwards with no `Authorization` when there is no cookie, and the CSRF layer's Origin check is the protection those three POSTs actually want. `ui/server/tests/proxy.rs::anonymous_auth_routes_reach_the_api_with_no_bearer` pins all of it, including that neither a bearer nor the browser's cookie goes upstream.
- Mutations run, each seen red and reverted:
  - render the Forgot link unconditionally → `offers Forgot password? only when the server sends mail` fails on `expect(screen.queryByRole('link', { name: 'Forgot password?' })).not.toBeInTheDocument()`.
  - drop the `registration_closed` arm → `answers a closed registration on the code field and a rate limit in a sentence` fails on `toHaveAccessibleDescription(/A code is required here/)`.
  - delete the `useEffect` in `useLinkToken` → `hands the token over once and takes it out of the URL` fails on `expect(window.location.search).toBe('?keep=1')`.
  - drop `signOut.mutate()` from `/reset`'s success → `sets the password, forgets the link and signs this browser out` fails on `expect(loggedOut).toBe(1)`.
  - delete the `sent` ref guard → `posts exactly once under StrictMode` fails on `expect(posts).toBe(1)`, receiving 2.
  - make `proxy::authed` refuse an absent cookie → `anonymous_auth_routes_reach_the_api_with_no_bearer` fails on `assert_eq!(status, StatusCode::ACCEPTED, "{path} did not reach the API")`, 403 against 202.

**Deliberately left out**
- The account's email card, the verification banner and the token screen. That is PR 3.
- Any "Register" link on the sign-in page. There has never been one on the web — the invite link is the entry point — so there is nothing for `registration` to hide there.
EOF
)"`
```

Run: `gh pr checks <url> --watch --fail-fast` in the foreground.

Run: `gh pr diff <n> --name-only` — only `ui/web/src/auth/…` and `ui/server/tests/proxy.rs`.

Run: `gh pr merge --squash`.

---

## Task 8: The account's email, and the banner on every page

**Files:**
- Create: `ui/web/src/routes/account/EmailCard.tsx`, `ui/web/src/routes/account/EmailCard.test.tsx`, `ui/web/src/components/VerifyBanner.tsx`, `ui/web/src/components/VerifyBanner.test.tsx`
- Modify: `ui/web/src/routes/account/AccountPage.tsx` (the imports, the display-name note, one new child), `ui/web/src/routes/account/AccountPage.test.tsx` (two new tests), `ui/web/src/routes/inventories/routes.tsx` (`AppLayout`)
- Branch: `feat/ui-account-email-tokens` (start it here: `git switch main && git pull && git switch -c feat/ui-account-email-tokens`)

**Interfaces:**
- Consumes `auth/useSession.ts::useSession`, `api/useServerInfo.ts::useMailEnabled`, `auth/useMail.ts::useResendVerification` and `useChangeEmail`, `auth/copy.ts`, `components/ErrorBanner.tsx`, `components/FieldErrors.tsx`.
- Produces:
  ```ts
  export function EmailCard(): ReactNode
  export function VerifyBanner(): ReactNode
  ```
  Both take no props: each reads the session and the capability itself, so the page and the layout only say where they sit.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/components/VerifyBanner.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { VerifyBanner } from '@/components/VerifyBanner'

import { envelope, serverInfo, unverified, user } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const LINE = `Verify your email — we sent a link to ${user.email}`

function whoAmI(who = unverified()) {
  server.use(http.get(`${base}/me`, () => HttpResponse.json(who)))
}

describe('VerifyBanner', () => {
  /**
   * The nag, and the two states that must not produce it. A banner on every page is the most
   * intrusive thing this feature does, so both gates are asserted in one test: the address is
   * unconfirmed AND this server sends mail.
   *
   * Mutation: drop the `mail` gate -> the third arm fails on
   * `expect(screen.queryByText(LINE)).not.toBeInTheDocument()`, because a server with no mail
   * (where every account counts as verified) would start nagging.
   */
  it('appears only while the address is unconfirmed on a server that sends mail', async () => {
    whoAmI()
    const first = await renderWithRouter(<VerifyBanner />)
    expect(await screen.findByText(LINE)).toBeInTheDocument()
    first.unmount()

    whoAmI(user) // email_verified_at is a timestamp
    const second = await renderWithRouter(<VerifyBanner />)
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByText(LINE)).not.toBeInTheDocument()
    second.unmount()

    whoAmI()
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    await renderWithRouter(<VerifyBanner />)
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByText(LINE)).not.toBeInTheDocument()
  })

  /**
   * A `UserDto` with the field ABSENT rather than null reads as verified. The API always sends it
   * (`api/src/auth/dto.rs`), and a banner shown because a field went missing is a nag nobody can
   * clear.
   * Mutation: `== null` instead of `=== null` -> this fails on
   * `expect(screen.queryByText(LINE)).not.toBeInTheDocument()`.
   */
  it('treats an absent verification stamp as verified', async () => {
    const withoutTheField = { ...user }
    delete (withoutTheField as { email_verified_at?: unknown }).email_verified_at
    whoAmI(withoutTheField)
    await renderWithRouter(<VerifyBanner />)
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByText(LINE)).not.toBeInTheDocument()
  })

  /**
   * Resend from the banner, and the cooldown answered where the button is. The banner is the one
   * place somebody will press it twice.
   * Mutation: let the 429 fall through to nothing -> `expect(await screen.findByText('A mail went out a moment ago. Try again in 60 seconds.'))`
   * fails.
   */
  it('resends from the banner and says how long to wait', async () => {
    whoAmI()
    let sent = 0
    server.use(
      http.post(`${base}/me/verification/resend`, () => {
        sent += 1
        return new HttpResponse(null, { status: 202 })
      }),
    )
    const first = await renderWithRouter(<VerifyBanner />)
    await userEvent.click(await screen.findByRole('button', { name: 'Resend' }))
    expect(
      await screen.findByText('Sent. Open the link in the mail to confirm this address.'),
    ).toBeInTheDocument()
    expect(sent).toBe(1)
    first.unmount()

    whoAmI()
    server.use(
      http.post(`${base}/me/verification/resend`, () =>
        HttpResponse.json(envelope('rate_limited', 'wait', { retry_after_seconds: 60 }), {
          status: 429,
        }),
      ),
    )
    await renderWithRouter(<VerifyBanner />)
    await userEvent.click(await screen.findByRole('button', { name: 'Resend' }))
    expect(
      await screen.findByText('A mail went out a moment ago. Try again in 60 seconds.'),
    ).toBeInTheDocument()
  })

  /**
   * Not a live region. It arrives WITH the page rather than changing one that is already there --
   * the same reasoning as the `?gone=` alert in `routes/inventories/routes.tsx` -- and the shell's
   * focus move puts it first inside `<main>`. An `alert` here would also be a second
   * `getByRole('alert')` match on every screen that has an error banner.
   * Mutation: drop `role="presentation"` and let Mantine's Alert default to `role="alert"` ->
   * `expect(screen.queryByRole('alert')).not.toBeInTheDocument()` fails.
   */
  it('is not an alert and not a live region', async () => {
    whoAmI()
    await renderWithRouter(<VerifyBanner />)
    await screen.findByText(LINE)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
```

Create `ui/web/src/routes/account/EmailCard.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { EmailCard } from '@/routes/account/EmailCard'

import { envelope, serverInfo, unverified, user } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

function whoAmI(who = user) {
  server.use(http.get(`${base}/me`, () => HttpResponse.json(who)))
}

async function change(to = 'new@example.com', password = 'old-secret') {
  await userEvent.type(await screen.findByLabelText(/^new email address$/i), to)
  await userEvent.type(screen.getByLabelText(/^confirm with your password$/i), password)
  await userEvent.click(screen.getByRole('button', { name: 'Change email' }))
}

describe('EmailCard', () => {
  /**
   * The state, both ways round, and Resend only where there is something to confirm.
   * Mutation: render Resend unconditionally -> the first arm fails on
   * `expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()`.
   */
  it('says whether the address is confirmed, and offers Resend only when it is not', async () => {
    whoAmI()
    const first = await renderWithRouter(<EmailCard />)
    expect(await screen.findByText('Confirmed')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()
    first.unmount()

    whoAmI(unverified())
    await renderWithRouter(<EmailCard />)
    expect(await screen.findByText('Not confirmed yet')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Resend' })).toBeInTheDocument()
  })

  /**
   * The change is a request for a LINK, not a change: the address moves when the link is opened,
   * and the sentence has to say so or somebody will think it is done.
   * Mutation: say "Your address is now new@example.com." -> `expect(await screen.findByText('Check new@example.com for a link. Your address changes when you open it.'))`
   * fails.
   */
  it('asks for the change with the current password and says nothing has changed yet', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/me/email`, async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 202 })
      }),
    )
    await renderWithRouter(<EmailCard />)
    await change()

    expect(
      await screen.findByText(
        'Check new@example.com for a link. Your address changes when you open it.',
      ),
    ).toBeInTheDocument()
    expect(bodies).toEqual([{ new_email: 'new@example.com', current_password: 'old-secret' }])
  })

  /**
   * A wrong password here is a **401 invalid_credentials**, and 401 is the code this app treats
   * everywhere else as signed out -- so mistyping your own password would log you out. The same
   * exception the password card already makes, on this field.
   * Mutation: let the 401 through to `ErrorBanner` -> `expect(screen.getByLabelText(/^confirm with your password$/i)).toHaveAccessibleDescription('That is not your current password.')`
   * fails.
   */
  it('puts a wrong password on the password field and a taken address on the address field', async () => {
    server.use(
      http.post(`${base}/me/email`, () =>
        HttpResponse.json(envelope('invalid_credentials', 'nope'), { status: 401 }),
      ),
    )
    const first = await renderWithRouter(<EmailCard />)
    await change()
    await screen.findByText('That is not your current password.')
    expect(screen.getByLabelText(/^confirm with your password$/i)).toHaveAccessibleDescription(
      'That is not your current password.',
    )
    first.unmount()

    server.use(
      http.post(`${base}/me/email`, () =>
        HttpResponse.json(envelope('email_taken', 'taken'), { status: 409 }),
      ),
    )
    await renderWithRouter(<EmailCard />)
    await change()
    expect(await screen.findByText('That address already belongs to another account.')).toBeInTheDocument()
    expect(screen.getByLabelText(/^new email address$/i)).toHaveAccessibleDescription(
      'That address already belongs to another account.',
    )
  })

  /**
   * Nothing about mail on a server that sends none: no Resend, no form, no state badge that
   * invites a person to do something about it -- just the reason.
   * Mutation: render the form regardless -> `expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()`
   * fails.
   */
  it('offers nothing to do on a server that sends no email', async () => {
    whoAmI(unverified())
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    await renderWithRouter(<EmailCard />)

    expect(
      await screen.findByText(
        'This server does not send email, so the address cannot be changed here.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()
    expect(screen.queryByText('Not confirmed yet')).not.toBeInTheDocument()
  })
})
```

Add to `ui/web/src/routes/account/AccountPage.test.tsx`, at the end of the `describe('AccountPage', …)` block (and add `serverInfo`, `unverified` to the fixtures import):

```tsx
  /**
   * The card is on the page and keeps its three labels distinct from the two that were already
   * there. This is the test that fails if somebody labels the new field "Current password": the
   * password card's own helper does `getByLabelText(/^current password$/i)`, and two matches throw.
   * Mutation: label the new field "Current password" -> `prefills the display name…` and every
   * other test that calls `typePassword` fails on "Found multiple elements with the text of:
   * /^current password$/i".
   */
  it('carries the email card, with labels that do not collide with the password card', async () => {
    await mountAccount()
    expect(await screen.findByText('Confirmed')).toBeInTheDocument()
    expect(screen.getByLabelText(/^new email address$/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/^confirm with your password$/i)).toBeInTheDocument()
    // Still exactly one of each of the page's original three.
    expect(screen.getByLabelText(/^current password$/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/^new password$/i)).toBeInTheDocument()
    // And the address is still printed exactly once, under the title.
    expect(screen.getByText(user.email)).toBeInTheDocument()
  })

  /**
   * The account page is where a reader would go looking for anything about their address, so it is
   * where "nothing about mail" has to hold as a property of the PAGE.
   * Mutation: delete the `mail` gate from `EmailCard` -> this fails on
   * `expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()`.
   */
  it('says nothing about mail on a server that sends none', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    server.use(http.get(`${base}/me`, () => HttpResponse.json(unverified())))
    await mountAccount()
    await screen.findByRole('button', { name: 'Save name' })
    expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()
  })
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/components/VerifyBanner.test.tsx ui/web/src/routes/account/EmailCard.test.tsx ui/web/src/routes/account/AccountPage.test.tsx && git commit -m "test(ui): the email card and the verification banner" && git push -u origin feat/ui-account-email-tokens`

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run src/components/VerifyBanner.test.tsx src/routes/account; echo "EXIT=$?"'`

Expected: `EXIT=1`. The two new files fail on `Failed to resolve import "@/components/VerifyBanner"` and `"@/routes/account/EmailCard"`; `AccountPage.test.tsx`'s `carries the email card…` fails on `Unable to find a label with the text of: /^new email address$/i`, and `says nothing about mail…` passes already — record that, because it is what makes Step 5's mutation meaningful.

- [ ] **Step 3: The banner, the card, and their two places**

Create `ui/web/src/components/VerifyBanner.tsx`:

```tsx
import { Alert, Button, Group, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import { toApiError } from '@/api/errors'
import { useMailEnabled } from '@/api/useServerInfo'
import {
  RESEND,
  RESEND_BUSY,
  RESEND_DONE,
  mailFailure,
  verifyBanner,
} from '@/auth/copy'
import { useSession } from '@/auth/useSession'
import { useResendVerification } from '@/auth/useMail'

/**
 * "Verify your email — we sent a link to k@example.com", on every signed-in page while the address
 * is unconfirmed, with **Resend** beside it.
 *
 * Two gates, and both are needed. `email_verified_at === null` is the account's state; `mail` is
 * the server's -- on a server with no SMTP host every account counts as verified by construction,
 * and a banner there would be a nag nobody could ever clear. Strict `=== null`, not `== null`: an
 * ABSENT field reads as verified, because the API always sends it (`api/src/auth/dto.rs`) and a
 * permanent nag caused by a missing key is worse than a banner that occasionally does not appear.
 *
 * `role="presentation"` overrides Mantine's default `alert`, for the reason the `?gone=` notice in
 * `routes/inventories/routes.tsx` does: this arrives WITH the page rather than changing one that
 * is already on screen, so there is nothing to announce -- and an `alert` would be a second
 * `getByRole('alert')` match on every screen that also has an error banner. What reads it is the
 * shell's focus move into `<main>`, where this is the first thing.
 */
export function VerifyBanner(): ReactNode {
  const session = useSession()
  const mail = useMailEnabled()
  const resend = useResendVerification()

  const me = session.data
  if (!mail || me == null || me.email_verified_at !== null) return null

  const err = resend.error === null ? null : toApiError(resend.error)
  const refusal = err === null ? null : (mailFailure(err) ?? err.message)

  return (
    <Alert role="presentation" color="pending" variant="light" radius="md" mb="md">
      <Stack gap={6}>
        <Group gap="sm" wrap="wrap" align="center">
          <Text>{verifyBanner(me.email)}</Text>
          <Button
            type="button"
            size="compact-md"
            variant="default"
            disabled={resend.isPending}
            loading={resend.isPending}
            onClick={() => resend.mutate()}
          >
            {resend.isPending ? RESEND_BUSY : RESEND}
          </Button>
        </Group>
        {/* Polite, because both of these replace nothing and appear on a page already mounted, in
            the corner the reader has just pressed a button in. */}
        {resend.isSuccess ? (
          <Text size="sm" role="status">
            {RESEND_DONE}
          </Text>
        ) : null}
        {refusal === null ? null : (
          <Text size="sm" c="danger" role="status">
            {refusal}
          </Text>
        )}
      </Stack>
    </Alert>
  )
}
```

Create `ui/web/src/routes/account/EmailCard.tsx`:

```tsx
import { Badge, Button, Group, Paper, PasswordInput, Stack, Text, TextInput, Title } from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { useMailEnabled } from '@/api/useServerInfo'
import {
  CHANGE_EMAIL,
  CHANGE_EMAIL_BUSY,
  CHANGE_EMAIL_WHY,
  EMAIL_CONFIRMED,
  EMAIL_FIXED,
  EMAIL_PASSWORD_LABEL,
  EMAIL_TAKEN,
  EMAIL_TITLE,
  EMAIL_UNCONFIRMED,
  NEW_EMAIL_LABEL,
  RESEND,
  RESEND_BUSY,
  RESEND_DONE,
  WRONG_PASSWORD,
  changeEmailSent,
  mailFailure,
} from '@/auth/copy'
import { useChangeEmail, useResendVerification } from '@/auth/useMail'
import { useSession } from '@/auth/useSession'
import { ErrorBanner } from '@/components/ErrorBanner'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'

/**
 * Everything about the account's address that is not the address itself.
 *
 * It does NOT print the address: `AccountPage` already prints it under the title -- parity row A1
 * of the web-parity checklist ratifies that against Android's "Email at title" -- and a second
 * copy would make `getByText(user.email)` ambiguous for the tests that exist today. The card's
 * first line is the state.
 *
 * On a server with no mail there is no state badge, no Resend and no form: every account counts as
 * verified there, and the address cannot be changed at all, so the card says why and offers
 * nothing.
 *
 * The password field is labelled "Confirm with your password" and not "Current password" or "Your
 * password". Both are already labels on this page -- the password card, and the delete dialog --
 * and a third copy of either would make the accessible name of all of them ambiguous.
 */
export function EmailCard(): ReactNode {
  const session = useSession()
  const mail = useMailEnabled()
  const resend = useResendVerification()
  const change = useChangeEmail()
  const [newEmail, setNewEmail] = useState('')
  const [password, setPassword] = useState('')
  const [sentTo, setSentTo] = useState<string | null>(null)

  const me = session.data
  const verified = me == null || me.email_verified_at !== null

  const fieldErrors = useFieldErrors(change.error)
  const err = change.error === null ? null : toApiError(change.error)
  /**
   * A wrong password is a **401 invalid_credentials**, which this app treats everywhere else as
   * signed out -- so here it would mean mistyping your own password logs you out. The same
   * exception the password card makes, for the same reason.
   */
  const wrongPassword = err?.code === 'invalid_credentials'
  const taken = err?.code === 'email_taken'
  const ours = err === null ? null : mailFailure(err)
  const banner =
    err !== null && !wrongPassword && !taken && ours === null && fieldErrors.size === 0 ? err : null

  const resendErr = resend.error === null ? null : toApiError(resend.error)
  const resendRefusal = resendErr === null ? null : (mailFailure(resendErr) ?? resendErr.message)

  if (!mail) {
    return (
      <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
        <Stack gap="sm">
          <Title order={2} fz="lg">
            {EMAIL_TITLE}
          </Title>
          <Text size="sm" c="dimmed">
            {EMAIL_FIXED}
          </Text>
        </Stack>
      </Paper>
    )
  }

  return (
    <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
      <Stack gap="sm">
        <Title order={2} fz="lg">
          {EMAIL_TITLE}
        </Title>

        <Group gap="sm" align="center" wrap="wrap">
          {/* A word, never a colour: `tt="none"` keeps it readable rather than shouted. */}
          <Badge size="sm" variant="light" color={verified ? 'teal' : 'pending'} tt="none">
            {verified ? EMAIL_CONFIRMED : EMAIL_UNCONFIRMED}
          </Badge>
          {verified ? null : (
            <Button
              type="button"
              size="compact-md"
              variant="default"
              disabled={resend.isPending}
              loading={resend.isPending}
              onClick={() => resend.mutate()}
            >
              {resend.isPending ? RESEND_BUSY : RESEND}
            </Button>
          )}
        </Group>

        {resend.isSuccess ? (
          <Text size="sm" role="status">
            {RESEND_DONE}
          </Text>
        ) : null}
        {resendRefusal === null ? null : (
          <Text size="sm" c="danger" role="status">
            {resendRefusal}
          </Text>
        )}

        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            const to = newEmail
            change.mutate(
              { newEmail: to, currentPassword: password },
              {
                onSuccess: () => {
                  // Never leave a typed password sitting in the DOM after a successful request.
                  setPassword('')
                  setNewEmail('')
                  setSentTo(to)
                },
              },
            )
          }}
        >
          <Stack gap="sm">
            <ErrorBanner error={banner} />
            {ours === null ? null : (
              <Text size="sm" c="danger" role="alert">
                {ours}
              </Text>
            )}

            <div>
              <TextInput
                id="newEmail"
                label={NEW_EMAIL_LABEL}
                type="email"
                autoComplete="email"
                required
                value={newEmail}
                onChange={(e) => setNewEmail(e.target.value)}
                {...(taken ? codeError(true, EMAIL_TAKEN) : fieldError(fieldErrors, 'new_email'))}
              />
            </div>

            <div>
              <PasswordInput
                id="emailPassword"
                label={EMAIL_PASSWORD_LABEL}
                autoComplete="current-password"
                // See `SignInPage`: never the word "password" alone in a control's own name.
                visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                {...(wrongPassword
                  ? codeError(true, WRONG_PASSWORD)
                  : fieldError(fieldErrors, 'current_password'))}
              />
              <Text size="sm" c="dimmed" mt={4}>
                {CHANGE_EMAIL_WHY}
              </Text>
            </div>

            <Group>
              <Button type="submit" disabled={change.isPending} loading={change.isPending}>
                {change.isPending ? CHANGE_EMAIL_BUSY : CHANGE_EMAIL}
              </Button>
            </Group>

            {/* What the 202 actually means: a link is on its way, and the account still signs in
                with the old address until somebody opens it. */}
            {sentTo === null ? null : (
              <Text size="sm" role="status">
                {changeEmailSent(sentTo)}
              </Text>
            )}
          </Stack>
        </form>
      </Stack>
    </Paper>
  )
}
```

In `ui/web/src/routes/account/AccountPage.tsx`: add `import { EmailCard } from '@/routes/account/EmailCard'` to the `@/` import group; insert `<EmailCard />` between the display-name `</Paper>` and the password `<Paper>`; and change the display-name note to drop its now-false second clause:

```tsx
            <Text size="sm" c="dimmed">
              This is what other members of an inventory see.
            </Text>
```

In `ui/web/src/routes/inventories/routes.tsx`: add `import { VerifyBanner } from '@/components/VerifyBanner'` and put it first inside the shell in `AppLayout`:

```tsx
      <AppShell>
        {/* On every signed-in screen, which is what the spec asks for and what this layout is:
            the same slot the `?gone=` notice and the scope failure already use. It renders null
            unless the address is unconfirmed AND this server sends mail. */}
        <VerifyBanner />
        <ErrorBanner error={scope.error} onRetry={scope.retry} />
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/components/VerifyBanner.tsx ui/web/src/routes/account/EmailCard.tsx ui/web/src/routes/account/AccountPage.tsx ui/web/src/routes/inventories/routes.tsx && git commit -m "feat(ui): the account's email state, Resend, Change email and the verification banner" && git push`

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run; echo "EXIT=$?"'`

Expected: `EXIT=0` — the whole suite, because `AppLayout` is mounted by every `mountAt` test.

- [ ] **Step 5: Run the mutations, see them break the named assertions**

Mutation A: in `ui/web/src/components/VerifyBanner.tsx`, change the gate to `if (me == null || me.email_verified_at !== null) return null` (dropping `!mail`).

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run src/components/VerifyBanner.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `appears only while the address is unconfirmed on a server that sends mail` fails on its third arm, `expect(screen.queryByText(LINE)).not.toBeInTheDocument()`. Revert.

Mutation B: in `ui/web/src/components/VerifyBanner.tsx`, change `me.email_verified_at !== null` to `me.email_verified_at != null`.

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run src/components/VerifyBanner.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1` — wait: `!= null` is *more* permissive about verified, so the banner disappears in the absent case too and this test stays green. Use the opposite mutation instead, which is the one the rule is about: change it to `me.email_verified_at === undefined ? false : me.email_verified_at === null` reversed — concretely, replace the gate with `if (!mail || me == null || me.email_verified_at != null && me.email_verified_at !== undefined) return null`, i.e. make an **absent** stamp unverified. `treats an absent verification stamp as verified` then fails on `expect(screen.queryByText(LINE)).not.toBeInTheDocument()`. Revert.

Mutation C: in `ui/web/src/routes/account/EmailCard.tsx`, delete the `if (!mail) { … }` block.

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run src/routes/account; echo "EXIT=$?"'`

Expected: `EXIT=1`, two failures: `offers nothing to do on a server that sends no email` and `says nothing about mail on a server that sends none`, both on `expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()`. Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx prettier --write src/components/VerifyBanner.tsx src/components/VerifyBanner.test.tsx src/routes/account/EmailCard.tsx src/routes/account/EmailCard.test.tsx src/routes/account/AccountPage.tsx src/routes/account/AccountPage.test.tsx src/routes/inventories/routes.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the diff, then: `git add ui/web/src/components/VerifyBanner.tsx ui/web/src/components/VerifyBanner.test.tsx ui/web/src/routes/account/EmailCard.tsx ui/web/src/routes/account/EmailCard.test.tsx ui/web/src/routes/account/AccountPage.tsx ui/web/src/routes/account/AccountPage.test.tsx ui/web/src/routes/inventories/routes.tsx && git commit -m "style(ui): prettier on the email card and the banner" && git push`

---

## Task 9: Tokens — kind, expiry, read-only, and the Create token dialog (opens PR 3)

**Files:**
- Create: `ui/web/src/routes/account/CreateTokenDialog.tsx`, `ui/web/src/routes/account/CreateTokenDialog.test.tsx`, `ui/web/src/lib/clipboard.ts`
- Modify: `ui/web/src/routes/account/useAccount.ts` (`useCreateToken`), `ui/web/src/routes/account/TokensPage.tsx` (the row, the heading, the action; `tokenSubtitle` moves out), `ui/web/src/routes/account/TokensPage.test.tsx` (three new tests), `ui/web/src/routes/account/AccountPage.tsx` (the link's text), `ui/web/src/routes/invites/InvitesPage.tsx` (imports the shared clipboard)
- Branch: `feat/ui-account-email-tokens` (continues Task 8) — **opens PR 3**

**Interfaces:**
- Produces in `ui/web/src/lib/clipboard.ts`:
  ```ts
  export function copyToClipboard(text: string): Promise<void>
  ```
- Produces in `ui/web/src/routes/account/useAccount.ts`:
  ```ts
  export interface CreateTokenInput {
    name: string
    /** `null` omits the field, which is the API's "never". */
    expiresInDays: number | null
    readOnly: boolean
  }
  export function useCreateToken(): UseMutationResult<CreatedTokenDto, ApiError, CreateTokenInput>
  ```
- Produces in `ui/web/src/routes/account/CreateTokenDialog.tsx`:
  ```ts
  export function CreateTokenDialog({ open, onClose }: { open: boolean; onClose: () => void }): ReactNode
  ```

- [ ] **Step 1: The failing tests**

Create `ui/web/src/routes/account/CreateTokenDialog.test.tsx`:

```tsx
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { CreateTokenDialog } from '@/routes/account/CreateTokenDialog'

import { createdToken, envelope } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const SECRET = 'tal_EXAMPLE_ONLY_not_a_real_token'

function dialog(): HTMLElement {
  const el = document.querySelector('[role="dialog"]')
  if (el === null) throw new Error('no dialog is open')
  return el as HTMLElement
}

async function create(name = 'Backup script') {
  await userEvent.type(await screen.findByLabelText(/^name$/i), name)
  await userEvent.click(screen.getByRole('button', { name: 'Create token' }))
}

describe('CreateTokenDialog', () => {
  /**
   * The body the API declares, with the two options this dialog exists for. `expires_in_days` is
   * OMITTED for "never" rather than sent as null -- the schema's own description says omitted
   * means never, and it is the shape that survives the day the range validation stops making an
   * exception for null (same trade as `InvitesPage::writeOf`). `read_only` is always sent,
   * because the person made a choice about it.
   * Mutation: send `expires_in_days: null` for never -> `expect(bodies[0]).toEqual({ name: 'Backup script', read_only: true })`
   * fails with the extra key.
   */
  it('sends the name, the read-only choice, and omits the expiry for never', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/me/tokens`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(createdToken({ read_only: true }), { status: 201 })
      }),
    )
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await userEvent.click(await screen.findByRole('switch', { name: 'Read-only' }))
    await create()

    expect(bodies[0]).toEqual({ name: 'Backup script', read_only: true })
  })

  it('sends the expiry the reader picked', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/me/tokens`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(createdToken(), { status: 201 })
      }),
    )
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await userEvent.selectOptions(await screen.findByLabelText(/^expires$/i), '90')
    await create()

    expect(bodies[0]).toEqual({
      name: 'Backup script',
      expires_in_days: 90,
      read_only: false,
    })
  })

  /**
   * The secret is shown once, with a copy control and the sentence that says so. The form is gone
   * by then: a second Create from the same dialog would make a second token nobody asked for.
   * Mutation: keep the form mounted beside the secret -> `expect(within(dialog()).queryByLabelText(/^name$/i)).not.toBeInTheDocument()`
   * fails.
   */
  it('shows the secret exactly once, with a copy control and the warning', async () => {
    const copied: string[] = []
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: (t: string) => (copied.push(t), Promise.resolve()) },
      configurable: true,
    })
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await create()

    expect(await screen.findByText(SECRET)).toBeInTheDocument()
    expect(screen.getByText('Copy it now. This is the only time it is shown.')).toBeInTheDocument()
    expect(within(dialog()).queryByLabelText(/^name$/i)).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Copy' }))
    expect(copied).toEqual([SECRET])
  })

  /**
   * Closing forgets the secret. Nothing about a token ever goes into page storage, and a dialog
   * that handed the last one back on reopening would be a store of exactly that kind with extra
   * steps.
   * Mutation: drop the `create.reset()` from the close handler -> `expect(screen.queryByText(SECRET)).not.toBeInTheDocument()`
   * after reopening fails.
   */
  it('forgets the secret when it closes', async () => {
    const onClose = vi.fn()
    const { rerender } = await renderWithRouter(<CreateTokenDialog open onClose={onClose} />)
    await create()
    await screen.findByText(SECRET)

    await userEvent.click(screen.getByRole('button', { name: 'Done' }))
    expect(onClose).toHaveBeenCalled()
    rerender(<CreateTokenDialog open={false} onClose={onClose} />)
    rerender(<CreateTokenDialog open onClose={onClose} />)

    expect(screen.queryByText(SECRET)).not.toBeInTheDocument()
    expect(await screen.findByLabelText(/^name$/i)).toHaveValue('')
  })

  /**
   * A name the account already uses is a 409 of its own, and it belongs on the name field.
   * Mutation: send it to `ErrorBanner` -> `expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription(/already have a token with that name/)`
   * fails.
   */
  it('puts a taken name on the name field', async () => {
    server.use(
      http.post(`${base}/me/tokens`, () =>
        HttpResponse.json(envelope('token_name_taken', 'taken', { name: 'Backup script' }), {
          status: 409,
        }),
      ),
    )
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await create()

    await screen.findByText('You already have a token with that name.')
    expect(await screen.findByLabelText(/^name$/i)).toHaveAccessibleDescription(
      /already have a token with that name/,
    )
  })

  /**
   * The two 403s the API can answer here, in the reader's words rather than in a status. The
   * read-only one is the one the spec's testing section names: a read-only token may only GET and
   * HEAD, and the extractor refuses this POST before any handler runs.
   * Mutation: answer `SESSION_REQUIRED` for every forbidden -> the first arm fails on
   * `expect(await screen.findByText('This token is read-only. It can read, and nothing else.'))`.
   */
  it('says why a read-only token and an API token are refused', async () => {
    server.use(
      http.post(`${base}/me/tokens`, () =>
        HttpResponse.json(envelope('forbidden', 'read only', { reason: 'token_read_only' }), {
          status: 403,
        }),
      ),
    )
    const first = await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await create()
    expect(
      await screen.findByText('This token is read-only. It can read, and nothing else.'),
    ).toBeInTheDocument()
    // The form stays: the refusal is about the credential, not about what was typed.
    expect(screen.getByLabelText(/^name$/i)).toBeInTheDocument()
    first.unmount()

    server.use(
      http.post(`${base}/me/tokens`, () =>
        HttpResponse.json(envelope('forbidden', 'session only', { reason: 'session_required' }), {
          status: 403,
        }),
      ),
    )
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await create()
    expect(
      await screen.findByText(
        'Only a signed-in browser can create a token. An API token cannot create another one.',
      ),
    ).toBeInTheDocument()
  })
})
```

Add to `ui/web/src/routes/account/TokensPage.test.tsx` (and add `token` to the fixtures import if it is not there):

```tsx
  /**
   * The three facts the row gained. Badges rather than columns, because this list is cards on a
   * phone -- and each is a WORD, so nothing is carried by colour.
   * Mutation: read `t.read_only` but never render the badge -> `expect(within(api).getByText('Read-only'))`
   * fails.
   */
  it('shows the kind, the expiry and the read-only mark on an API token', async () => {
    server.use(
      http.get(`${base}/me/tokens`, () =>
        HttpResponse.json([
          token(1, { name: 'Firefox on Linux', current: true }),
          token(5, {
            name: 'Backup script',
            kind: 'api',
            read_only: true,
            expires_at: '2099-01-01T00:00:00Z',
            last_used_at: null,
          }),
        ]),
      ),
    )
    await mountTokens()
    const rows = await screen.findAllByRole('listitem')
    const api = rows.find((r) => within(r).queryByText('Backup script') !== null)
    expect(api).toBeDefined()
    expect(within(api!).getByText('API token')).toBeInTheDocument()
    expect(within(api!).getByText('Read-only')).toBeInTheDocument()
    expect(within(api!).getByText(/^added .* · expires /)).toBeInTheDocument()

    // And none of the three appears on a login, which has no expiry to speak of.
    const session = rows.find((r) => within(r).queryByText('Firefox on Linux') !== null)
    expect(within(session!).queryByText('API token')).not.toBeInTheDocument()
    expect(within(session!).queryByText('Read-only')).not.toBeInTheDocument()
    expect(within(session!).queryByText(/never expires/)).not.toBeInTheDocument()
  })

  /**
   * The action, and that it opens the dialog rather than creating anything.
   * Mutation: mount the dialog with `open` hard-coded true -> `expect(document.querySelector('[role="dialog"]')).toBeNull()`
   * before the click fails.
   */
  it('opens the create dialog from the page, and creates nothing by itself', async () => {
    let created = 0
    server.use(
      http.post(`${base}/me/tokens`, () => {
        created += 1
        return HttpResponse.json(createdToken(), { status: 201 })
      }),
    )
    await mountTokens()
    await screen.findAllByRole('listitem')
    expect(document.querySelector('[role="dialog"]')).toBeNull()

    await userEvent.click(screen.getByRole('button', { name: 'Create token' }))
    expect(await screen.findByRole('dialog', { name: 'Create an API token' })).toBeInTheDocument()
    expect(created).toBe(0)
  })

  it('is called Devices and tokens now that it lists both', async () => {
    await mountTokens()
    expect(
      await screen.findByRole('heading', { level: 1, name: 'Devices and tokens' }),
    ).toBeInTheDocument()
  })
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/routes/account/CreateTokenDialog.test.tsx ui/web/src/routes/account/TokensPage.test.tsx && git commit -m "test(ui): the token row's three new facts and the create dialog" && git push`

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run src/routes/account; echo "EXIT=$?"'`

Expected: `EXIT=1`. `CreateTokenDialog.test.tsx` fails on `Failed to resolve import "@/routes/account/CreateTokenDialog"`; the three `TokensPage` tests fail on the missing badges, the missing button and the old heading.

- [ ] **Step 3: The clipboard module, the mutation, the dialog and the row**

Create `ui/web/src/lib/clipboard.ts`:

```ts
/**
 * The Clipboard API is typed as always present and is genuinely absent on an insecure origin, in
 * an older browser and in jsdom. A rejection means a value somebody believes was copied, so both
 * arms are always handled by the caller.
 *
 * One module, because two screens copy something a person cannot retype: an invite link, and a
 * token that is shown exactly once.
 */
export function copyToClipboard(text: string): Promise<void> {
  const clipboard: Clipboard | undefined = navigator.clipboard
  if (clipboard === undefined) return Promise.reject(new Error('no clipboard in this browser'))
  return clipboard.writeText(text)
}
```

In `ui/web/src/routes/invites/InvitesPage.tsx`, delete the local `copyToClipboard` (and its doc comment) and add `import { copyToClipboard } from '@/lib/clipboard'`.

In `ui/web/src/routes/account/useAccount.ts`, add `CreatedTokenDto` to the type import and append:

```ts
export interface CreateTokenInput {
  name: string
  /** `null` OMITS the field: the schema's "omitted means never", not an explicit null. */
  expiresInDays: number | null
  readOnly: boolean
}

/**
 * `POST /me/tokens`. The one response in the whole API that carries a secret, and it carries it
 * exactly once -- so nothing here caches it, seeds it, or puts it in a query key. It is handed to
 * the caller and lives in that component's state until the dialog closes.
 *
 * `expires_in_days` is omitted rather than sent as null for "never", the same trade
 * `InvitesPage::writeOf` makes with `expires_in_hours`: omission is what the schema documents and
 * the shape that survives the day the range validation stops accepting null. `read_only` is always
 * sent, because it is a boolean the person chose rather than a field they left blank.
 */
export function useCreateToken(): UseMutationResult<CreatedTokenDto, ApiError, CreateTokenInput> {
  const qc = useQueryClient()
  return useMutation<CreatedTokenDto, ApiError, CreateTokenInput>({
    mutationFn: ({ name, expiresInDays, readOnly }) =>
      unwrap(
        api.POST('/api/v1/me/tokens', {
          body: {
            name,
            ...(expiresInDays === null ? {} : { expires_in_days: expiresInDays }),
            read_only: readOnly,
          },
        }),
      ),
    // The list is now short by one, and it is on the screen behind the dialog.
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.tokens() }),
  })
}
```

Create `ui/web/src/routes/account/CreateTokenDialog.tsx`:

```tsx
import { Button, Code, Group, Modal, NativeSelect, Stack, Switch, Text, TextInput } from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import {
  COPIED,
  COPY,
  COPY_FAILED,
  CREATE_TOKEN,
  CREATE_TOKEN_BUSY,
  CREATE_TOKEN_TITLE,
  TOKEN_DONE,
  TOKEN_EXPIRY_30,
  TOKEN_EXPIRY_90,
  TOKEN_EXPIRY_365,
  TOKEN_EXPIRY_LABEL,
  TOKEN_EXPIRY_NEVER,
  TOKEN_NAME_HELP,
  TOKEN_NAME_LABEL,
  TOKEN_NAME_TAKEN,
  TOKEN_READ_ONLY_HELP,
  TOKEN_READ_ONLY_LABEL,
  TOKEN_SECRET_LABEL,
  TOKEN_SECRET_ONCE,
  tokenFailure,
} from '@/auth/copy'
import { ErrorBanner } from '@/components/ErrorBanner'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'
import { copyToClipboard } from '@/lib/clipboard'

import { useCreateToken } from './useAccount'

/** `never` is the ABSENCE of the field, not a value of it. See `useCreateToken`. */
type Expiry = 'never' | '30' | '90' | '365'

/**
 * A form, not a confirmation, so it is a Mantine `Modal` of its own rather than `ConfirmDialog`.
 *
 * It has two states and they never overlap: the form, and the secret. Once the token exists the
 * form is gone -- a second Create from the same dialog would mint a token nobody asked for -- and
 * the secret is shown with a copy control and the sentence that says it will not be shown again.
 *
 * The secret lives in this component's mutation result and NOWHERE else: not in a query key, not
 * in a toast, not in page storage, and not past the close, which resets the mutation.
 */
export function CreateTokenDialog({
  open,
  onClose,
}: {
  open: boolean
  onClose: () => void
}): ReactNode {
  return (
    <Modal
      opened={open}
      onClose={onClose}
      title={CREATE_TOKEN_TITLE}
      centered
      radius="lg"
      padding="lg"
      overlayProps={{ backgroundOpacity: 0.6, blur: 2 }}
      // No enter transition, for the reason `ConfirmDialog` documents: every caller and every
      // test reaches for a control in the same tick as the click that opened the dialog.
      transitionProps={{ duration: 0 }}
      closeButtonProps={{ 'aria-label': 'Close' }}
    >
      {/* Mounted only while open, so the typed name, the chosen expiry and -- above all -- the
          secret reset with the dialog itself, and no effect has to reach back into state. */}
      {open ? <Body onClose={onClose} /> : null}
    </Modal>
  )
}

function Body({ onClose }: { onClose: () => void }) {
  const create = useCreateToken()
  const toast = useToast()
  const [name, setName] = useState('')
  const [expiry, setExpiry] = useState<Expiry>('never')
  const [readOnly, setReadOnly] = useState(false)

  const errors = useFieldErrors(create.error)
  const err = create.error === null ? null : toApiError(create.error)
  const ours = err === null ? null : tokenFailure(err)
  const nameTaken = ours === TOKEN_NAME_TAKEN
  const banner = err !== null && ours === null && errors.size === 0 ? err : null

  const close = () => {
    // The secret must not survive the dialog. `reset` drops the mutation's data as well as its
    // error, so reopening starts from an empty form rather than from the last token.
    create.reset()
    onClose()
  }

  const made = create.data
  if (made !== undefined) {
    return (
      <Stack gap="sm">
        <Text size="sm" c="dimmed">
          {TOKEN_SECRET_LABEL}
        </Text>
        {/* `Code`, with `overflowWrap` so a 40-character secret wraps rather than overflowing --
            the same treatment `InvitesPage` gives an invite URL. It is selectable text, so a
            browser with no Clipboard API still has a way to take it. */}
        <Code style={{ overflowWrap: 'anywhere' }}>{made.token}</Code>
        <Text size="sm" c="danger">
          {TOKEN_SECRET_ONCE}
        </Text>
        <Group justify="flex-end" gap="sm">
          <Button
            type="button"
            variant="default"
            onClick={() =>
              void copyToClipboard(made.token).then(
                () => toast(COPIED),
                () => toast(COPY_FAILED, 'error'),
              )
            }
          >
            {COPY}
          </Button>
          <Button type="button" onClick={close}>
            {TOKEN_DONE}
          </Button>
        </Group>
      </Stack>
    )
  }

  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault()
        create.mutate({
          name,
          expiresInDays: expiry === 'never' ? null : Number(expiry),
          readOnly,
        })
      }}
    >
      <Stack gap="sm">
        <ErrorBanner error={banner} />
        {ours === null || nameTaken ? null : (
          <Text size="sm" c="danger" role="alert">
            {ours}
          </Text>
        )}

        <div>
          <TextInput
            id="tokenName"
            label={TOKEN_NAME_LABEL}
            type="text"
            required
            maxLength={64}
            value={name}
            onChange={(e) => setName(e.target.value)}
            {...(nameTaken ? codeError(true, TOKEN_NAME_TAKEN) : fieldError(errors, 'name'))}
          />
          <Text size="sm" c="dimmed" mt={4}>
            {TOKEN_NAME_HELP}
          </Text>
        </div>

        <NativeSelect
          id="tokenExpiry"
          label={TOKEN_EXPIRY_LABEL}
          value={expiry}
          onChange={(e) => setExpiry(e.target.value as Expiry)}
          data={[
            { value: 'never', label: TOKEN_EXPIRY_NEVER },
            { value: '30', label: TOKEN_EXPIRY_30 },
            { value: '90', label: TOKEN_EXPIRY_90 },
            { value: '365', label: TOKEN_EXPIRY_365 },
          ]}
        />

        <div>
          <Switch
            checked={readOnly}
            onChange={(e) => setReadOnly(e.currentTarget.checked)}
            label={TOKEN_READ_ONLY_LABEL}
          />
          <Text size="sm" c="dimmed" mt={4}>
            {TOKEN_READ_ONLY_HELP}
          </Text>
        </div>

        <Group justify="flex-end" gap="sm">
          <Button type="button" variant="default" onClick={close}>
            Cancel
          </Button>
          <Button type="submit" disabled={create.isPending} loading={create.isPending}>
            {create.isPending ? CREATE_TOKEN_BUSY : CREATE_TOKEN}
          </Button>
        </Group>
      </Stack>
    </form>
  )
}
```

In `ui/web/src/routes/account/TokensPage.tsx`:

- delete the local `tokenSubtitle` and its doc comment, and import it from the copy module together with the six new words:

```ts
import {
  BADGE_API_TOKEN,
  BADGE_READ_ONLY,
  BADGE_THIS_DEVICE,
  CREATE_TOKEN,
  TOKENS_BODY,
  TOKENS_TITLE,
  tokenSubtitle,
} from '@/auth/copy'
import { CreateTokenDialog } from './CreateTokenDialog'
```

- add `const [creating, setCreating] = useState(false)` beside the other state;
- replace the heading, the paragraph and the list label, and put the action beside the title:

```tsx
      <Group justify="space-between" align="center" wrap="wrap" gap="sm">
        <Title order={1} tabIndex={-1}>
          {TOKENS_TITLE}
        </Title>
        <Button type="button" onClick={() => setCreating(true)}>
          {CREATE_TOKEN}
        </Button>
      </Group>
      <Text size="sm" c="dimmed" maw={640}>
        {TOKENS_BODY}
      </Text>
```

with `aria-label={TOKENS_TITLE}` on the `Stack component="ul"`;

- replace the badge group and the subtitle inside the row:

```tsx
                <Group gap="xs">
                  <Text fw={600}>{t.name}</Text>
                  {t.current ? (
                    <Badge size="sm" variant="light" color="teal" tt="none">
                      {BADGE_THIS_DEVICE}
                    </Badge>
                  ) : null}
                  {/* An absent `kind` is a session: the API's own default, and what every row
                      written before this column existed means. */}
                  {t.kind === 'api' ? (
                    <Badge size="sm" variant="light" color="pending" tt="none">
                      {BADGE_API_TOKEN}
                    </Badge>
                  ) : null}
                  {t.read_only === true ? (
                    <Badge size="sm" variant="light" color="gray" tt="none">
                      {BADGE_READ_ONLY}
                    </Badge>
                  ) : null}
                </Group>
                <Text size="sm" c="dimmed">
                  {tokenSubtitle(t)}
                </Text>
```

- and mount the dialog beside the existing `ConfirmDialog`:

```tsx
      <CreateTokenDialog open={creating} onClose={() => setCreating(false)} />
```

In `ui/web/src/routes/account/AccountPage.tsx`, change the link text under the password card from `Signed-in devices` to `Devices and tokens`.

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/lib/clipboard.ts ui/web/src/routes/invites/InvitesPage.tsx ui/web/src/routes/account/useAccount.ts ui/web/src/routes/account/CreateTokenDialog.tsx ui/web/src/routes/account/TokensPage.tsx ui/web/src/routes/account/AccountPage.tsx && git commit -m "feat(ui): token kind, expiry and read-only, and the create-token dialog" && git push`

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run; echo "EXIT=$?"'`

Expected: `EXIT=0` — the whole suite, because `InvitesPage` and `useAccount` are shared.

- [ ] **Step 5: Run the mutations, see them break the named assertions**

Mutation A: in `ui/web/src/routes/account/CreateTokenDialog.tsx`, delete `create.reset()` from `close`.

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run src/routes/account/CreateTokenDialog.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `forgets the secret when it closes` fails on `expect(screen.queryByText(SECRET)).not.toBeInTheDocument()`. Revert.

Mutation B: in `ui/web/src/auth/copy.ts`, make `tokenFailure` answer `SESSION_REQUIRED` for every `forbidden`.

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run src/routes/account/CreateTokenDialog.test.tsx src/auth/copy.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, two failures: `says why a read-only token and an API token are refused` on `expect(await screen.findByText('This token is read-only. It can read, and nothing else.'))`, and `names the taken name and both refusals` on the same string. Revert.

Mutation C: in `ui/web/src/routes/account/useAccount.ts`, send `expires_in_days: expiresInDays` unconditionally.

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx vitest run src/routes/account/CreateTokenDialog.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `sends the name, the read-only choice, and omits the expiry for never` fails on `expect(bodies[0]).toEqual({ name: 'Backup script', read_only: true })` with an extra `expires_in_days: null`. Revert.

- [ ] **Step 6: Format, commit, and the whole local gate**

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && npx prettier --write src/lib/clipboard.ts src/routes/invites/InvitesPage.tsx src/routes/account/useAccount.ts src/routes/account/CreateTokenDialog.tsx src/routes/account/CreateTokenDialog.test.tsx src/routes/account/TokensPage.tsx src/routes/account/TokensPage.test.tsx src/routes/account/AccountPage.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the diff, then: `git add ui/web/src/lib ui/web/src/routes/account ui/web/src/routes/invites/InvitesPage.tsx && git commit -m "style(ui): prettier on the token screen and its dialog" && git push`

Run: `w0-build feat/ui-account-email-tokens 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 7: PR 3**

Run:

```
gh pr create --title "feat(ui): the account's email, the verification banner, and API tokens" --body "$(cat <<'EOF'
Part three: the two signed-in surfaces.

**What it does**
- **Account → Email**: whether the address is confirmed, **Resend** while it is not, and **Change email** behind the current password. The 202 is described honestly — "Check new@example.com for a link. Your address changes when you open it." — because nothing has changed yet. A wrong password lands on the password field (401 `invalid_credentials` is the code this app treats everywhere else as signed out, so mistyping your own password must not log you out), a taken address lands on the address field, and the cooldown gets a sentence with the seconds in it. On a server with no mail the card offers nothing and says why.
- The card's password field is labelled **"Confirm with your password"**: "Current password" and "Your password" are already labels on that page, and a third copy of either would make `getByLabelText` ambiguous for tests that exist today. The card does not reprint the address — the page title already carries it, and parity row A1 ratifies that.
- **The verification banner** on every signed-in page, from one `<VerifyBanner />` in `AppLayout`, with **Resend** in it. Two gates: the address is unconfirmed *and* this server sends mail. An **absent** `email_verified_at` reads as verified, on purpose: the API always sends it, and a permanent nag caused by a missing key is worse than a banner that occasionally does not appear.
- **Devices and tokens**: the list gains an `API token` badge, a `Read-only` badge and an expiry clause — words, never colours, and the expiry only on an API token, because a login never has one. The heading, the list label and the account page's link all move together; the shell's nav entry stays the short "Devices".
- **Create token**: name, expiry (never / 30 d / 90 d / 1 y) and a read-only switch, then the secret **once**, with a copy control and "Copy it now. This is the only time it is shown." The form is gone by then, closing resets the mutation so the secret does not survive into the next opening, and the secret is never in a query key, a toast, or page storage. `expires_in_days` is omitted for "never" rather than sent as null, which is what the schema documents.
- Both 403 reasons get their own sentence, including the one the spec's testing section asks for: a read-only token that tries to create a token is refused by the extractor before any handler runs, and the dialog says "This token is read-only. It can read, and nothing else."
- `copyToClipboard` moves out of `InvitesPage` into `src/lib/clipboard.ts`, because two screens now copy something a person cannot retype.

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0.
- Mutations run, each seen red and reverted:
  - drop the `mail` gate from `VerifyBanner` → `appears only while the address is unconfirmed on a server that sends mail` fails on `expect(screen.queryByText(LINE)).not.toBeInTheDocument()`.
  - make an absent stamp read as unverified → `treats an absent verification stamp as verified` fails on the same assertion.
  - delete the `!mail` block from `EmailCard` → `offers nothing to do on a server that sends no email` and `says nothing about mail on a server that sends none` both fail on `expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()`.
  - drop `create.reset()` from the dialog's close → `forgets the secret when it closes` fails on `expect(screen.queryByText(SECRET)).not.toBeInTheDocument()`.
  - `tokenFailure` answers `SESSION_REQUIRED` for every forbidden → `says why a read-only token and an API token are refused` fails on `expect(await screen.findByText('This token is read-only. It can read, and nothing else.'))`.
  - send `expires_in_days: null` for never → `sends the name, the read-only choice, and omits the expiry for never` fails on the body equality.

**Deliberately left out**
- Captures and the CSP pass over the new pages. That is PR 4.
- Revoking a token from the row is unchanged: `DELETE /me/tokens/{id}` already covers both kinds, and the dialog and the "already signed out" path are untouched.
EOF
)"`
```

Run: `gh pr checks <url> --watch --fail-fast` in the foreground.

Run: `gh pr diff <n> --name-only` — only paths under `ui/web/`.

Run: `gh pr merge --squash`.

---

## Task 10: Light and dark captures of every new surface, and the CSP over the new pages

**Files:**
- Create: `ui/web/scripts/auth-screenshots.mjs`, `docs/superpowers/specs/web-parity-shots/auth-email-tokens.md`, and sixteen PNGs under `docs/superpowers/specs/web-parity-shots/`
- Modify: `ui/web/scripts/csp-smoke.mjs` (the probe runs over four paths)
- Branch: `docs/ui-auth-captures` (start it here: `git switch main && git pull && git switch -c docs/ui-auth-captures`)

**Interfaces:**
- Consumes the production bundle (`ui/web/dist`, served by `vite preview`) and Playwright's `page.route('**/api/v1/**', …)` fixture fulfilment, exactly as `ui/web/scripts/brand-screenshots.mjs` does. No API and no account are involved.
- Produces `E01-web-{light,dark}.png` … `E08-web-{light,dark}.png` beside the existing parity captures. `E` is a free prefix: the committed set uses A, B, C, H, I, M, P and R.

- [ ] **Step 1: The capture script**

Create `ui/web/scripts/auth-screenshots.mjs`:

```js
// The eight surfaces of password reset, email verification and API tokens, light and dark,
// against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort &
//   node scripts/auth-screenshots.mjs
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (same trade as scripts/brand-screenshots.mjs).
//
// All API traffic is fulfilled with fixtures; this never reaches a server, never creates an
// account and never mints a token. An unexpected request is a thrown error rather than a silent
// blank, because a capture of a half-loaded screen is worse than no capture. The token secret in
// the fixture is obviously not a token: a capture that showed a real one is a capture somebody
// eventually pastes somewhere.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

const { chromium } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const output = fileURLToPath(
  new URL('../../../docs/superpowers/specs/web-parity-shots/', import.meta.url),
)
const base = process.env.BASE || 'http://127.0.0.1:5174'
await mkdir(output, { recursive: true })

const inv = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Kitchen',
  role: 'owner',
  item_count: 1,
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-01T00:00:00Z',
}
const me = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'demo@example.test',
  display_name: 'Demo Owner',
  created_at: inv.created_at,
  // Unconfirmed, because the banner and the Resend button are two of the eight surfaces.
  email_verified_at: null,
}
const tokens = [
  {
    id: '77777777-7777-7777-8777-000000000001',
    name: 'Firefox on Linux',
    created_at: '2026-02-01T09:00:00Z',
    last_used_at: '2026-03-01T08:30:00Z',
    current: true,
    kind: 'session',
    expires_at: null,
    read_only: false,
  },
  {
    id: '77777777-7777-7777-8777-000000000002',
    name: 'Backup script',
    created_at: '2026-02-10T09:00:00Z',
    last_used_at: null,
    current: false,
    kind: 'api',
    expires_at: '2026-06-01T00:00:00Z',
    read_only: true,
  },
]
const created = {
  id: '77777777-7777-7777-8777-000000000009',
  name: 'Label printer',
  kind: 'api',
  created_at: '2026-03-01T00:00:00Z',
  expires_at: null,
  read_only: false,
  token: 'tal_EXAMPLE_ONLY_not_a_real_token',
}
const gone = {
  error: {
    code: 'gone',
    message: 'already used',
    details: { reason: 'token_used' },
    request_id: 'demo-1',
  },
}

/**
 * Fulfils every API call from the fixtures above. `registration` and `resetGone` are the two
 * knobs a capture flips.
 */
function routeApi(page, { registration = 'open', resetGone = false } = {}) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/server'))
      return route.fulfill({ json: { version: '0.0.0-demo', registration, email: true } })
    if (path.endsWith('/auth/forgot')) return route.fulfill({ status: 202, body: '' })
    if (path.endsWith('/auth/verify')) return route.fulfill({ status: 204, body: '' })
    if (path.endsWith('/auth/reset'))
      return resetGone
        ? route.fulfill({ status: 410, json: gone })
        : route.fulfill({ status: 204, body: '' })
    if (path.endsWith('/me/verification/resend')) return route.fulfill({ status: 202, body: '' })
    if (path.endsWith('/me/tokens') && route.request().method() === 'POST')
      return route.fulfill({ status: 201, json: created })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: tokens })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

async function shot(browser, name, colorScheme, height, run, opts = {}) {
  const page = await browser.newPage({
    viewport: { width: 1280, height },
    colorScheme,
    deviceScaleFactor: 2,
  })
  await routeApi(page, opts)
  await run(page)
  await page.screenshot({ path: `${output}/${name}-web-${colorScheme}.png`, animations: 'disabled' })
  await page.close()
}

const browser = await chromium.launch({ headless: true })
try {
  for (const scheme of ['light', 'dark']) {
    // E01 -- sign in, with "Forgot password?" under the password field.
    await shot(browser, 'E01', scheme, 1000, async (page) => {
      await page.goto(`${base}/signin`)
      await page.getByRole('link', { name: 'Forgot password?' }).waitFor()
    })

    // E02 -- register on an invite-only instance: the code required, and the sentence saying why.
    await shot(
      browser,
      'E02',
      scheme,
      1200,
      async (page) => {
        await page.goto(`${base}/register`)
        await page.getByText('This taldro is invite-only').waitFor()
      },
      { registration: 'invite' },
    )

    // E03 -- /forgot after Send: the one sentence that says nothing about the address.
    await shot(browser, 'E03', scheme, 800, async (page) => {
      await page.goto(`${base}/forgot`)
      await page.getByLabel('Email').fill('demo@example.test')
      await page.getByRole('button', { name: 'Send the link' }).click()
      await page.getByText('If that address has an account, a mail is on its way.').waitFor()
    })

    // E04 -- /reset from the link: the form, with the token ALREADY out of the address bar.
    await shot(browser, 'E04', scheme, 900, async (page) => {
      await page.goto(`${base}/reset?token=demo-capture-token`)
      await page.getByLabel('New password').waitFor()
      if (page.url().includes('demo-capture-token')) {
        throw new Error('the token is still in the URL; the strip rule is broken')
      }
    })

    // E05 -- /reset refused: "That link has already been used." and the way to ask again.
    await shot(
      browser,
      'E05',
      scheme,
      900,
      async (page) => {
        await page.goto(`${base}/reset?token=demo-capture-token`)
        await page.getByLabel('New password').fill('hunter2hunter2')
        await page.getByLabel('Repeat the new password').fill('hunter2hunter2')
        await page.getByRole('button', { name: 'Set the password' }).click()
        await page.getByText('That link has already been used.').waitFor()
      },
      { resetGone: true },
    )

    // E06 -- /verify succeeded.
    await shot(browser, 'E06', scheme, 700, async (page) => {
      await page.goto(`${base}/verify?token=demo-capture-token`)
      await page.getByText('Your email address is confirmed.').waitFor()
    })

    // E07 -- the account page, unconfirmed: the banner at the top and the Email card below it.
    await shot(browser, 'E07', scheme, 1500, async (page) => {
      await page.goto(`${base}/account`)
      await page.getByText('Verify your email — we sent a link to demo@example.test').waitFor()
      await page.getByLabel('New email address').waitFor()
    })

    // E08 -- the token screen with both kinds listed, and the dialog showing the secret once.
    await shot(browser, 'E08', scheme, 1100, async (page) => {
      await page.goto(`${base}/account/tokens`)
      await page.getByText('Backup script').waitFor()
      await page.getByRole('button', { name: 'Create token' }).click()
      await page.getByLabel('Name').fill('Label printer')
      await page.getByRole('button', { name: 'Create token' }).last().click()
      await page.getByText('Copy it now. This is the only time it is shown.').waitFor()
    })
  }
} finally {
  await browser.close()
}
```

- [ ] **Step 2: The CSP probe over the new pages**

In `ui/web/scripts/csp-smoke.mjs`, wrap the probe in a loop. Replace everything from `const page = await browser.newPage(...)` down to `await browser.close()` with:

```js
/** The pages the policy has to hold on. `/signin` was the only one until the mails arrived. */
const PAGES = ['/signin', '/forgot', '/reset?token=csp-smoke', '/verify?token=csp-smoke']

const failures = []
const browser = await chromium.launch()
for (const path of PAGES) {
  const page = await browser.newPage({ viewport: { width: 1280, height: 900 } })
  await page.addInitScript(() => {
    window.__cspViolations = []
    document.addEventListener('securitypolicyviolation', (e) => {
      window.__cspViolations.push(e.effectiveDirective)
    })
  })
  await page.goto(`http://127.0.0.1:${port}${path}`, { waitUntil: 'networkidle' })

  const probe = await page.evaluate(() => {
    // Does an inline style ATTRIBUTE apply? This is the half a nonce can never fix, and the half
    // that collapsed the grid and the app shell's offsets when it was blocked.
    const el = document.createElement('div')
    el.setAttribute('style', 'width: 123px')
    document.body.appendChild(el)
    const attrWidth = getComputedStyle(el).width
    el.remove()
    const styles = [...document.querySelectorAll('style')]
    return {
      rootChildren: document.getElementById('root')?.childElementCount ?? 0,
      bodyLength: document.body.innerHTML.length,
      styleCount: styles.length,
      blockedStyles: styles.filter((s) => s.sheet === null).length,
      colorScheme: document.documentElement.getAttribute('data-mantine-color-scheme'),
      attrWidth,
      violations: window.__cspViolations ?? [],
      href: window.location.href,
    }
  })
  await page.close()

  console.log(`${path}: ${JSON.stringify(probe)}`)
  const at = (msg) => failures.push(`${path}: ${msg}`)
  if (probe.rootChildren === 0) at(`#root has no children (body ${probe.bodyLength}B)`)
  if (probe.styleCount === 0) at('the app rendered no <style> element at all')
  if (probe.blockedStyles > 0) {
    at(`${probe.blockedStyles}/${probe.styleCount} <style> elements were blocked (.sheet === null)`)
  }
  if (probe.attrWidth !== '123px') at(`an inline style attribute was ignored (${probe.attrWidth})`)
  if (probe.colorScheme === null) at('data-mantine-color-scheme was never set')
  if (probe.violations.length > 0) {
    at(`CSP violations fired: ${[...new Set(probe.violations)].join(', ')}`)
  }
  // The two pages a mail opens must not still be carrying the token after they have painted.
  if (path.includes('token=') && probe.href.includes('csp-smoke')) {
    at('the link token is still in the URL after the page rendered')
  }
}

await browser.close()
server.close()
```

and delete the now-duplicated `const failures = []` and single-page assertions below it, keeping the final `if (failures.length > 0) { … }` block and its success line.

- [ ] **Step 3: Run the scripts on the build host**

Run: `git add ui/web/scripts/auth-screenshots.mjs ui/web/scripts/csp-smoke.mjs && git commit -m "docs(ui): a capture script for the auth, email and token surfaces" && git push -u origin docs/ui-auth-captures`

Run: `w0-build docs/ui-auth-captures 'cd ui/web && npm ci && npm run build && (npm run preview -- --port 5174 --strictPort &) && sleep 4 && PLAYWRIGHT_MODULE=playwright node scripts/auth-screenshots.mjs && ls -l ../../docs/superpowers/specs/web-parity-shots/E0*; echo "EXIT=$?"'`

Expected: `EXIT=0` and sixteen files listed, `E01-web-light.png` through `E08-web-dark.png`. If `playwright` is not the module name on the build host, re-run with `PLAYWRIGHT_MODULE=playwright-core`, which is what `ui/web/scripts/shots.mjs` defaults to.

Run: `w0-build docs/ui-auth-captures 'cd ui/web && npm ci && npm run build && PW=playwright npm run csp:smoke; echo "EXIT=$?"'`

Expected: `EXIT=0`, four `OK` lines' worth of probe output and the closing "the app mounted and every style the browser was offered applied." A non-zero exit naming `/reset?token=csp-smoke: the link token is still in the URL after the page rendered` would mean the strip rule regressed in the production bundle; go back to Task 5.

- [ ] **Step 4: Bring the sixteen PNGs back and read them**

The rule against copying a tree back from the build host is about source trees; sixteen named binary artefacts are what this task produces and they come back one by one, by name, into the one directory that holds the existing parity captures. For each of `E01`…`E08` and each of `light`, `dark`, fetch the file's bytes through `w0-build` and write it locally at `docs/superpowers/specs/web-parity-shots/<name>-web-<scheme>.png`, one explicit path at a time. Nothing else moves.

Open all sixteen and check, before committing them:
- **E01** — "Forgot password?" under the password field, as a link, not a button.
- **E02** — the invite field marked required and the sentence "This taldro is invite-only: you need a code from a member, unless you are the very first person here."
- **E03** — "If that address has an account, a mail is on its way.", no form, and a Sign in link.
- **E04** — the two password fields, and **no token in the address bar** (the capture is of the viewport, so confirm by the script's own throw rather than by eye).
- **E05** — "That link has already been used." and "Ask for a new link." as a link to `/forgot`.
- **E06** — "Email confirmed" / "Your email address is confirmed." and "Continue to taldro".
- **E07** — the banner "Verify your email — we sent a link to demo@example.test" with **Resend** in it, at the top of the page; below it the Email card with "Not confirmed yet", its own Resend, and the change form with "Confirm with your password".
- **E08** — two rows, one with **This device**, one with **API token** + **Read-only** + "expires …"; and the dialog showing `tal_EXAMPLE_ONLY_not_a_real_token` with **Copy**, **Done** and "Copy it now. This is the only time it is shown."
- In the dark captures, every one of those lines is legible against the dark surface and every badge reads as a word rather than as a tint.

- [ ] **Step 5: The index**

Create `docs/superpowers/specs/web-parity-shots/auth-email-tokens.md`:

```markdown
# Password reset, email verification and API tokens on the web — captures

Eight surfaces, light and dark, from the production bundle with fixture responses. No API, no
account, no server, and no real token: `ui/web/scripts/auth-screenshots.mjs` fulfils every
`/api/v1/**` request itself and throws on one it was not expecting, so a half-loaded screen cannot
be captured.

Produced with:

```
cd ui/web
npm ci && npm run build
npm run preview -- --port 5174 --strictPort &
PLAYWRIGHT_MODULE=playwright node scripts/auth-screenshots.mjs
```

| Capture | Screen | What it has to show |
|---|---|---|
| `E01-web-{light,dark}.png` | `/signin` | **Forgot password?** under the password field — the link that does not exist at all on a server without mail. |
| `E02-web-{light,dark}.png` | `/register`, `registration: invite` | The invite field marked required, and "This taldro is invite-only: you need a code from a member, unless you are the very first person here." |
| `E03-web-{light,dark}.png` | `/forgot`, after Send | "If that address has an account, a mail is on its way." — the same words for every address, and no form left to send twice. |
| `E04-web-{light,dark}.png` | `/reset?token=…` | The new-password form. The script fails the run if the token is still in the URL by the time the form has painted. |
| `E05-web-{light,dark}.png` | `/reset`, after `410 token_used` | "That link has already been used." and **Ask for a new link.** |
| `E06-web-{light,dark}.png` | `/verify?token=…` | "Email confirmed" / "Your email address is confirmed." and **Continue to taldro**. |
| `E07-web-{light,dark}.png` | `/account`, unconfirmed | The verification banner with **Resend** at the top of the page, and the Email card below it: "Not confirmed yet", its own **Resend**, and the change form behind "Confirm with your password". |
| `E08-web-{light,dark}.png` | `/account/tokens`, dialog open | Both kinds in the list — **This device**, and **API token** + **Read-only** + an expiry — and the dialog showing the secret once with **Copy** and "Copy it now. This is the only time it is shown." |

The token in E08 is `tal_EXAMPLE_ONLY_not_a_real_token`, a fixture. Nothing in this directory has
ever been a working credential.

The Android lane captures the same surfaces with the same strings; the two sets are meant to be
read side by side.

Deliberately not captured, because they are states rather than surfaces: a server with no mail
(every control is simply absent, which is tested rather than photographed), and the `/verify`
"working" moment, which lasts one round trip.
```

- [ ] **Step 6: Commit**

Run: `git add docs/superpowers/specs/web-parity-shots/auth-email-tokens.md docs/superpowers/specs/web-parity-shots/E01-web-light.png docs/superpowers/specs/web-parity-shots/E01-web-dark.png docs/superpowers/specs/web-parity-shots/E02-web-light.png docs/superpowers/specs/web-parity-shots/E02-web-dark.png docs/superpowers/specs/web-parity-shots/E03-web-light.png docs/superpowers/specs/web-parity-shots/E03-web-dark.png docs/superpowers/specs/web-parity-shots/E04-web-light.png docs/superpowers/specs/web-parity-shots/E04-web-dark.png docs/superpowers/specs/web-parity-shots/E05-web-light.png docs/superpowers/specs/web-parity-shots/E05-web-dark.png docs/superpowers/specs/web-parity-shots/E06-web-light.png docs/superpowers/specs/web-parity-shots/E06-web-dark.png docs/superpowers/specs/web-parity-shots/E07-web-light.png docs/superpowers/specs/web-parity-shots/E07-web-dark.png docs/superpowers/specs/web-parity-shots/E08-web-light.png docs/superpowers/specs/web-parity-shots/E08-web-dark.png && git commit -m "docs(ui): light and dark captures of the reset, verification and token surfaces" && git push`

---

## Task 11: The whole gate, and the PR checklist (opens PR 4)

**Files:** none changed. This task runs things and writes a PR body.

**Branch:** `docs/ui-auth-captures` (continues Task 10) — **opens PR 4**

- [ ] **Step 1: The whole CI ui job, on the build host**

Run: `w0-build docs/ui-auth-captures 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'`

Expected: `EXIT=0`. That is `ui:client:check` (no generated file drifted — this lane regenerated nothing), `npm run build`, `ui:lint` (ESLint, Prettier, `tsc --noEmit`, `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, `cargo deny`) and `ui:test` (Vitest plus the `ui/server` suite), in that order.

- [ ] **Step 2: The bans, re-checked by grep rather than by memory**

Run: `w0-build docs/ui-auth-captures 'cd ui/web && grep -rn "localStorage\|sessionStorage" src | grep -v "routes/inventories/routes.tsx" | grep -v "src/ai/prefs.ts" | grep -v ".test."; echo "EXIT=$?"'`

Expected: `EXIT=1` — grep found nothing, which is the answer. Nothing this plan added touches page storage: not the link token, not the token secret, not the server's capabilities.

Run: `w0-build docs/ui-auth-captures 'cd ui/web && grep -rn "console\." src/auth src/components/VerifyBanner.tsx src/routes/account | grep -v ".test."; echo "EXIT=$?"'`

Expected: `EXIT=1` — nothing in the modules that handle a link token or a token secret writes to the console.

Run: `w0-build docs/ui-auth-captures 'cd ui/web && grep -rn "queryKey" src/auth | grep -i "token"; echo "EXIT=$?"'`

Expected: `EXIT=1` — no link token and no token secret is ever part of a query key, where it would be visible in devtools and serialisable.

Run: `w0-build docs/ui-auth-captures 'cd ui/web && grep -rn "createObjectURL" src scripts | grep -v "no-restricted"; echo "EXIT=$?"'`

Expected: `EXIT=1` — this plan renders no image, and the ban is intact.

Run: `w0-build docs/ui-auth-captures 'cd ui/web && grep -rn "Forgot password?\|If that address has an account\|Verify your email\|Copy it now\|invite-only\|never expires\|Not confirmed yet\|read-only token can read" src --include=*.ts --include=*.tsx | grep -v "src/auth/copy" | grep -v ".test."; echo "EXIT=$?"'`

Expected: `EXIT=1` — every user-visible string of this feature lives only in `ui/web/src/auth/copy.ts`, so the Android lane's table can be diffed against one file.

Run: `w0-build docs/ui-auth-captures 'cd ../.. && git diff main --stat -- ui/server/src api app; echo "EXIT=$?"'`

Expected: an empty diff. This plan changed no proxy source, no API and no app.

- [ ] **Step 3: The coverage check — every new API capability reachable from a control**

Seven operations are consumed by this plan. Each is reached from a browser control, and each has a test that proves it:

| Operation | Path | Control | Test that reaches it |
|---|---|---|---|
| `server_info` | `GET /api/v1/server` | Every decision to draw a mail control at all | `useServerInfo.test.tsx::says there is no mail until the server says there is`; `SignInPage.test.tsx::offers Forgot password? only when the server sends mail` |
| `forgot` | `POST /api/v1/auth/forgot` | **Send the link** on `/forgot` | `ForgotPage.test.tsx::says the same thing for any address, and stops showing the form` |
| `reset` | `POST /api/v1/auth/reset` | **Set the password** on `/reset` | `ResetPage.test.tsx::sets the password, forgets the link and signs this browser out` |
| `verify` | `POST /api/v1/auth/verify` | Opening `/verify?token=…` | `VerifyPage.test.tsx::posts the token, says so, and takes it out of the URL` |
| `resend_verification` | `POST /api/v1/me/verification/resend` | **Resend** on the account card and in the banner | `EmailCard.test.tsx::says whether the address is confirmed…`; `VerifyBanner.test.tsx::resends from the banner and says how long to wait` |
| `change_email` | `POST /api/v1/me/email` | **Change email** on the account card | `EmailCard.test.tsx::asks for the change with the current password and says nothing has changed yet` |
| `create_token` | `POST /api/v1/me/tokens` | **Create token** on `/account/tokens` | `CreateTokenDialog.test.tsx::sends the name, the read-only choice, and omits the expiry for never`; `TokensPage.test.tsx::opens the create dialog from the page, and creates nothing by itself` |

`list_tokens` was already reached and now renders three fields it did not: `TokensPage.test.tsx::shows the kind, the expiry and the read-only mark on an API token`.

Confirm the table by eye against `ui/web/src/auth/useMail.ts`, `ui/web/src/api/useServerInfo.ts` and `ui/web/src/routes/account/useAccount.ts`: those three files hold all seven calls and nothing else calls them.

- [ ] **Step 4: The spec's Clients → Web list, clause by clause**

Read `docs/superpowers/specs/2026-09-16-auth-email-tokens-design.md`, section *Clients* → **Web**, and tick each clause against the code on `main`:

| Spec clause | Where it is | Proved by |
|---|---|---|
| "`/forgot` (email → "If that address has an account, a mail is on its way.")" | `auth/ForgotPage.tsx`, `auth/copy.ts::MAIL_ON_ITS_WAY` | `ForgotPage.test.tsx::says the same thing for any address, and stops showing the form` |
| "`/reset?token=` (new password)" | `auth/ResetPage.tsx`, `routes/auth/routes.tsx::resetRoute` — the path `api/src/mail/link.rs` builds | `ResetPage.test.tsx::sets the password, forgets the link and signs this browser out` |
| "`/verify?token=` (calls verify, shows result, links to sign-in or the app)" | `auth/VerifyPage.tsx`, `verifyRoute` — one link to `/`, whose guard does both | `VerifyPage.test.tsx::posts the token, says so, and takes it out of the URL` |
| "Login page: "Forgot password?" link (hidden when `email` is false)" | `auth/SignInPage.tsx` under `useMailEnabled()` | `SignInPage.test.tsx::offers Forgot password? only when the server sends mail` |
| "Register page: invite code field required when `registration` is `invite`; explanatory text" | `auth/RegisterPage.tsx`, `INVITE_REQUIRED` / `INVITE_OPTIONAL` | `RegisterPage.test.tsx::says the instance is invite-only and marks the code required`; `…::says the code is optional on an open instance` |
| "Settings → Account: email with *verified* / *unverified* state and **Resend**" | `routes/account/EmailCard.tsx` | `EmailCard.test.tsx::says whether the address is confirmed, and offers Resend only when it is not` |
| "**Change email** (new address + current password)" | `routes/account/EmailCard.tsx`, `auth/useMail.ts::useChangeEmail` | `EmailCard.test.tsx::asks for the change with the current password and says nothing has changed yet` |
| "verification banner on every page while unverified" | `components/VerifyBanner.tsx`, mounted in `AppLayout` | `VerifyBanner.test.tsx::appears only while the address is unconfirmed on a server that sends mail` |
| "Settings → Tokens: existing list gains kind / expiry / read-only columns" | `routes/account/TokensPage.tsx`, `copy.ts::tokenSubtitle` | `TokensPage.test.tsx::shows the kind, the expiry and the read-only mark on an API token`; `copy.test.ts::adds the expiry to an API token and to nothing else` |
| "**Create token** dialog (name, expiry preset none/30 d/90 d/1 y, read-only switch)" | `routes/account/CreateTokenDialog.tsx` | `CreateTokenDialog.test.tsx::sends the expiry the reader picked` |
| "secret shown once with a copy button and the note that it will not be shown again" | `CreateTokenDialog.tsx`, `TOKEN_SECRET_ONCE` | `CreateTokenDialog.test.tsx::shows the secret exactly once, with a copy control and the warning`; `…::forgets the secret when it closes` |
| *Rate limits*: every one answered with a plain sentence | `copy.ts::mailRateLimited`, `tooManyAttempts` | `copy.test.ts::counts in whole seconds and says "1 second" at one`; `ForgotPage.test.tsx::says how long to wait when the server refuses for now`; `VerifyBanner.test.tsx::resends from the banner and says how long to wait` |
| *Security notes*: no account enumeration | One success state on `/forgot`, with no branch on the response | `ForgotPage.test.tsx::says the same thing for any address, and stops showing the form` |
| *Security notes*: read-only enforcement reaches the client | `copy.ts::tokenFailure`, `CreateTokenDialog.tsx` | `CreateTokenDialog.test.tsx::says why a read-only token and an API token are refused` |
| *Testing*: "component tests for the three pages and the token dialog" | Twelve test files added by this plan | The Vitest run |
| *Testing*: "the CSP check covers the new pages" | `scripts/csp-smoke.mjs` over four paths | Task 10 Step 3 |
| *Testing*: "Screenshots light/dark for every new surface" | `scripts/auth-screenshots.mjs` | Task 10's sixteen PNGs |

Anything in that table without a green test is not done; go back to its task.

- [ ] **Step 5: PR 4**

Run:

```
gh pr create --title "docs(ui): light and dark captures of the reset, verification and token surfaces" --body "$(cat <<'EOF'
Part four: the captures, the CSP pass over the new pages, and the close-out.

**What it does**
- `ui/web/scripts/auth-screenshots.mjs` drives the **production bundle** (`npm run build` + `vite preview`) with Playwright, fulfilling every `/api/v1/**` request from fixtures and throwing on one it did not expect — the same pattern as `ui/web/scripts/brand-screenshots.mjs`. No API, no account, no server, and no real token: the secret in the capture is `tal_EXAMPLE_ONLY_not_a_real_token`.
- Sixteen PNGs under `docs/superpowers/specs/web-parity-shots/`, `E01`–`E08` in both schemes: the Forgot link on sign-in, invite-mode register, `/forgot` answered, the `/reset` form, `/reset` refused, `/verify` confirmed, the account page with the banner and the Email card, and the token screen with both kinds listed and the dialog showing the secret once.
- `docs/superpowers/specs/web-parity-shots/auth-email-tokens.md` — what each capture has to show and the exact command that produced it.
- `ui/web/scripts/csp-smoke.mjs` now probes four pages instead of one, and the two that a mail opens additionally assert that **the link token is no longer in the URL by the time the page has painted** — the strip rule, checked in a real browser against the real policy, which jsdom cannot do.

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0.
- `npm run csp:smoke` on the build host: EXIT=0 over `/signin`, `/forgot`, `/reset?token=…` and `/verify?token=…` — no violations, every `<style>` accepted, the inline style attribute applied, and no token left in either URL.
- Five greps, each finding nothing, which is the answer: no page storage outside the two modules that are supposed to have it; no `console.*` in any module that handles a link token or a token secret; no token in any query key; no `createObjectURL`; and no user-visible string of this feature outside `src/auth/copy.ts`.
- `git diff main --stat -- ui/server/src api app` is empty across all four PRs.
- All seven operations this plan consumes are reachable from a control, each named with the test that reaches it (the table is in the plan's Task 11).
- Every clause of the spec's *Clients → Web* list is mapped to code and to a green test.
- All sixteen captures were opened and read in both schemes before committing: every line is legible on the dark surface and every badge is a word, not a tint.

**The mutations run across the four PRs**
1. drop `'gone'` from `ERROR_CODES` → `branches on the codes a mail link and a token can answer with` fails on `expect(used.code).toBe('gone')`.
2. `useMailEnabled` returns `data?.email !== false` → `says there is no mail until the server says there is` fails on `expect(result.current).toBe(false)`.
3. `linkFailure` collapses both 410 arms → `tells expired from used from unknown from taken` fails on `expect(linkFailure(err('gone', { reason: 'token_used' }, 410))).toBe(LINK_USED)`.
4. delete the `useEffect` in `useLinkToken` → `hands the token over once and takes it out of the URL` fails on `expect(window.location.search).toBe('?keep=1')`.
5. `useVerify` invalidates instead of removing → `forgets the cached session after a successful verify` fails on `expect(qc.getQueryData(qk.me())).toBeUndefined()`.
6. delete `/forgot`'s mail gate → `offers no form at all on a server that sends no email` fails on `expect(screen.queryByLabelText(/^email$/i)).not.toBeInTheDocument()`.
7. drop `signOut.mutate()` from `/reset`'s success → `sets the password, forgets the link and signs this browser out` fails on `expect(loggedOut).toBe(1)`.
8. delete the `sent` ref guard in `/verify` → `posts exactly once under StrictMode` fails on `expect(posts).toBe(1)`, receiving 2.
9. render the Forgot link unconditionally → `offers Forgot password? only when the server sends mail` fails on `expect(screen.queryByRole('link', { name: 'Forgot password?' })).not.toBeInTheDocument()`.
10. drop the `registration_closed` arm → `answers a closed registration on the code field and a rate limit in a sentence` fails on `toHaveAccessibleDescription(/A code is required here/)`.
11. make `proxy::authed` refuse an absent cookie → `anonymous_auth_routes_reach_the_api_with_no_bearer` fails on `assert_eq!(status, StatusCode::ACCEPTED, "{path} did not reach the API")`.
12. drop the `mail` gate from `VerifyBanner` → `appears only while the address is unconfirmed on a server that sends mail` fails on `expect(screen.queryByText(LINE)).not.toBeInTheDocument()`.
13. make an absent verification stamp read as unverified → `treats an absent verification stamp as verified` fails on the same assertion.
14. delete the `!mail` block from `EmailCard` → `offers nothing to do on a server that sends no email` fails on `expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()`.
15. drop `create.reset()` from the dialog's close → `forgets the secret when it closes` fails on `expect(screen.queryByText(SECRET)).not.toBeInTheDocument()`.
16. `tokenFailure` answers `SESSION_REQUIRED` for every forbidden → `says why a read-only token and an API token are refused` fails on `expect(await screen.findByText('This token is read-only. It can read, and nothing else.'))`.
17. send `expires_in_days: null` for never → `sends the name, the read-only choice, and omits the expiry for never` fails on the body equality.

**Deliberately left out of the whole plan**
- Any change under `api/` or `app/`. The API declares `email_verified_at`, `TokenDto.kind`, `expires_at` and `read_only` as `required = false` purely so the committed client fixtures would keep compiling; this lane now carries all four, and dropping that concession plus regenerating `schema.d.ts` is an API-lane follow-up.
- Any change to `ui/server`'s source. The three anonymous auth routes already work through the existing wildcard and Origin check; a test now pins that rather than a comment.
- A "Register" link on the sign-in page. The web has never had one — the invite link is the entry point — so `registration` has nothing to hide there.
- Localised mails and localised copy. English now; issue #142 picks the templates and these strings up together.
EOF
)"`
```

- [ ] **Step 6: The merge gate**

Run: `gh pr checks <url> --watch --fail-fast` in the foreground.

Run: `gh pr diff <n> --name-only`

Expected: exactly nineteen lines — `ui/web/scripts/auth-screenshots.mjs`, `ui/web/scripts/csp-smoke.mjs`, `docs/superpowers/specs/web-parity-shots/auth-email-tokens.md` and the sixteen PNGs. Anything outside `ui/` and `docs/` stops the merge.

Run: `gh pr merge --squash`

- [ ] **Step 7: The close-out checklist**

Tick each, or go back to the task named:

- [ ] `git switch main && git pull` and `mise run ui:check` on the build host from `main`: `EXIT=0`.
- [ ] `ui/web/src/api/schema.d.ts` is byte-identical to what the API lane committed — `git log --oneline -1 -- ui/web/src/api/schema.d.ts` names an API-lane commit, not one of this lane's.
- [ ] Nothing under `api/`, `app/` or `ui/server/src/` was touched by any of the four PRs: `git log --oneline main --not <sha-before-PR-1> --name-only -- api/ app/ ui/server/src/` prints no files.
- [ ] `ui/web/src/api/useServerInfo.ts` has exactly one `useServerInfo` and one `qk.server()` — whichever of this lane and the AI lane landed second appended rather than rewrote (*Decided question 1*).
- [ ] On a server with no mail, the five affected surfaces are identical to what they were before this plan: sign-in has no Forgot link, `/forgot` has no form, the account page has no Email controls, no banner is ever drawn, and no mail request is made (Tasks 4, 7, 8 tests).
- [ ] The Android lane's string list is diffed against `ui/web/src/auth/copy.ts` and the plan's *Exact copy* table. Every shared string is identical, character for character, including the em dash in "Verify your email — we sent a link to …", the ellipsis in "Sending…", and the full stops. A difference is a bug in whichever lane wrote it second, not a variation.
- [ ] The three follow-ups are written down where the next person will find them, and all three are in this plan's *Decided questions*: dropping `required = false` from `UserDto::email_verified_at` and `TokenDto`'s three fields in the API and regenerating the schema (3.4, 3.5); a parity-checklist row for the renamed "Devices and tokens" screen (11); and localisation of these strings under issue #142.
- [ ] The roadmap issue (#140) carries a comment linking the four PRs. Decisions are not recorded in comments; the reasoning lives in this plan, which is in the repository.

### Critical Files for Implementation
- ui/web/src/auth/copy.ts
- ui/web/src/auth/linkToken.ts
- ui/web/src/auth/useMail.ts
- ui/web/src/api/useServerInfo.ts
- ui/web/src/routes/account/CreateTokenDialog.tsx