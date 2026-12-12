# Registration mode, email verification, password reset and API tokens

Design, 2026-09-16. Roadmap issue #140. Owner decisions recorded inline as **Decision**.

## Goals

- A member who forgets their password recovers the account by email, without the owner's help.
- Nobody outside the household can create an account on a private instance.
- Scripts and integrations can authenticate with a named token that is not a login session.
- Every server-side setting is configuration (environment), never a runtime switch in a UI.

## Non-goals

- Passkeys (WebAuthn). Own release on top of this one.
- An instance admin, an admin UI, or any setting stored in the database. **Decision:** environment only.
- Deep links from a mail into the Android app. Links open the web app; it works on every device.
- Localised mails. English now; the localisation issue (#142) picks the templates up.
- Per-inventory or scoped tokens. **Decision:** a token acts as its user, optionally read-only.
- Changing the inventory roles. **Decision:** viewer / editor / owner stay as they are.

## Configuration

All new settings are environment variables on the API, delivered by the Helm chart (`config:` values) and one SOPS
secret. Absent means disabled or default; the API refuses to start on a malformed value.

| Variable | Values | Default | Meaning |
|---|---|---|---|
| `TALDRO_REGISTRATION` | `open`, `invite` | `open` | `invite`: `POST /auth/register` requires a valid `invite_code`. Chart values set `invite` for staging and prod. |
| `TALDRO_BLOCK_DISPOSABLE_EMAIL` | `true`, `false` | `true` | `open` only: refuse an address at a disposable email domain or a subdomain of one (`403 forbidden`, `details.reason = "email_disposable"`). List vendored in `api/assets/disposable-email-domains/`. |
| `TALDRO_SIGNUP_DAILY_CAP` | count | unset | `open` only: self-service accounts (no code, own `Home`) per Europe/Berlin day, counted in `signup_days`; over it `503 unavailable`, `details.reason = "signups_paused_today"`, `Retry-After` to Berlin midnight. `0` is no cap. Invite redemptions and the first account are never counted. |
| `TALDRO_SIGNUP_IP_LIMIT` | `n/duration` | `10/1h` | `open` only: registrations per client network, mail or no mail (`429 rate_limited`). |
| `TALDRO_SMTP_HOST` | host | unset | Unset disables every mail feature (see *Email disabled*). |
| `TALDRO_SMTP_PORT` | 1–65535 | `587` | |
| `TALDRO_SMTP_TLS` | `starttls`, `tls`, `none` | `starttls` | `none` only for the local mail sink. |
| `TALDRO_SMTP_USER`, `TALDRO_SMTP_PASSWORD` | | unset | Both or neither. From the SOPS secret. |
| `TALDRO_SMTP_FROM` | `Name <addr>` | required when host is set | Sender. Must be an address the SMTP account may send as. |
| `TALDRO_PUBLIC_UI_URL` | URL | required when host is set | Base for the links in mails, e.g. `https://ui.taldro.com`. |
| `TALDRO_MAIL_VERIFY_TTL` | duration | `24h` | Verification and email-change links. |
| `TALDRO_MAIL_RESET_TTL` | duration | `1h` | Password-reset links. |
| `TALDRO_MAIL_RESEND_COOLDOWN` | duration | `60s` | Minimum gap between two mails to the same address. |
| `TALDRO_MAIL_IP_LIMIT` | `n/duration` | `10/1h` | Mails triggered per client IP on register, forgot, resend, email change. |

The UI server needs nothing new. The chart gains `config.registration`, `config.smtp.*` (non-secret parts),
`config.publicUiUrl`, `config.mail.*`, and the secret keys `smtp-user`, `smtp-password`.

### Email disabled

When `TALDRO_SMTP_HOST` is unset: registration does not send anything and accounts count as verified; forgot-password,
resend and email-change answer `503 unavailable` with `details.reason = "email_disabled"`; the clients hide those
actions when `GET /api/v1/server` says so (below). Local compose and CI run with the mail sink, so the disabled mode
is only for a deployment that chose no mail.

### `GET /api/v1/server`

New, anonymous, cached by the clients per session:

```json
{ "version": "0.10.0", "registration": "invite", "email": true }
```

Clients use it to show or hide "Register", "Forgot password?", "Resend verification" and "Change email".

## Registration

- `open`: as today. `invite`: `invite_code` is required; missing or unknown code → `403 forbidden` with
  `details.reason = "registration_closed"` when missing, `404 not_found` when unknown, `410 invite_expired` as today.
- `open` also runs the three guards above (blocklist, per-network limit, daily cap), all before the
  password hash; `invite` runs none of them, so an invite-only server behaves as it did before they existed
  (2026-10-16, open registration).
- With email enabled, a verification mail is sent after the account is created; the response is unchanged (`201`,
  account and first token). Login is allowed while unverified.
- `email_verified_at` is `null` until the link is used. The clients show a banner while it is null and email is
  enabled: *"Verify your email — we sent a link to k@example.com"* with **Resend**.

## Mail

- Sent with `lettre` (SMTP, async), `text/plain` only, subject prefixed `[taldro]`, one link per mail, TTL stated
  in the text. Templates live in `api/src/mail/templates/` as plain files with `{{link}}`, `{{ttl}}`,
  `{{display_name}}` placeholders; no HTML.
- A send has a 10 s timeout. A send failure is logged with the request id and counted
  (`taldro_mail_failures_total`), and the endpoint still answers as if sent — the caller must not learn whether an
  address exists or whether the mail server is up. The link token is only stored if the send succeeded, so a lost
  mail is recoverable by **Resend**.
- `POST /auth/forgot` sends **off the request path**, everything else (register, resend, change email) on it.
  **Decision (security):** answering "as if sent" hides the outcome but not the clock — an unknown address came back
  after one `select`, a known one after a cooldown query and a whole SMTP conversation, which against a slow relay is
  seconds. Detached, the handler does the same awaited work whatever the address: limiter, normalise, one `select`,
  answer. The other three routes stay on the request path deliberately: all three are authenticated or already
  answer `409 email_taken`, so the caller learns nothing about an account that is not their own, and every refusal
  they can give (`503 email_disabled`, the `429` cooldown, `401`, `422`) is decided before any send, so their timing
  carries nothing either. Awaiting also keeps the request timeout as the bound on a stuck relay, instead of leaving
  detached work behind on the one path an anonymous caller can flood.
- Tokens: 32 random bytes, base64url in the link, SHA-256 in the database. Single use. Using one invalidates every
  other open token of the same kind for that user — and **any credential change invalidates every open token of that
  user, of every kind**, in the transaction that changes the credential: a completed password reset, `POST /me/password`,
  and a completed email change. **Decision (security):** kind-blind, because a thief who has the password can ask for
  an email change towards their own address and simply hold the confirmation link for its whole TTL; the owner's
  documented remedy — reset the password — must end that link, and equally a reset link left in the *old* mailbox must
  not survive the address moving. A plain first-time verification is not a credential change and still ends only the
  other `verify` links: it proves control of the address the account already names and changes no secret.
  **Decision (security, #319):** the one exception is `POST /me/password`, which ends every open link *but the reset
  links*. A thief with the password and a live session can make that change in a loop, and ending the reset link let
  them void the owner's way back in as fast as it was mailed. A reset link sits in the mailbox the account names, whose
  holder can ask for another at any time, and spending it revokes every session — the thief's too — so keeping it
  gives nobody anything they did not have. For the same reason a reset link whose mail was in flight across such a
  change is still stored: its store re-checks only the address, not the password.

Three mails:

| Kind | Trigger | TTL | Link |
|---|---|---|---|
| `verify` | register, resend | `TALDRO_MAIL_VERIFY_TTL` | `{ui}/verify?token=…` |
| `reset` | forgot password | `TALDRO_MAIL_RESET_TTL` | `{ui}/reset?token=…` |
| `email_change` | change email | `TALDRO_MAIL_VERIFY_TTL` | `{ui}/verify?token=…` (same page; the token carries the new address) |

## Password reset

1. `POST /auth/forgot { email }` — anonymous. Always `202 accepted` with an empty body, whether or not the address
   exists, is verified, or the mail was sent. A mail is sent only if the account exists **and** is verified.
   **Decision (security):** an unverified address never receives a reset link, because a typo at registration
   would let a stranger take the account.
2. The web page `/reset?token=…` shows a new-password form. `POST /auth/reset { token, new_password }` — anonymous:
   `204` on success; `410 gone` with `details.reason = "token_expired"` or `token_used`; `404 not_found` for an
   unknown token; `422 validation_failed` for a weak password (same rules as register).
3. Success deletes **every** token of the user (sessions and API tokens; there is no "current" one), like
   `POST /me/password` does today. The page then offers **Sign in**.

## Email verification and change

- `POST /auth/verify { token }` — anonymous, `204`; sets `email_verified_at`; for an `email_change` token it also
  replaces `email` (still unique — `409 email_taken` if the address was taken meanwhile). Same `404`/`410` as reset.
- `POST /me/verification/resend` — authenticated, `202`; subject to the cooldown (`429 rate_limited` with
  `details.retry_after_seconds`).
- `POST /me/email { new_email, current_password }` — authenticated, `202`; the login address changes only when the
  new one is verified. `409 email_taken` if it is already used. Requires the current password so a stolen session
  cannot re-home the account.

## API tokens

`api_tokens` gains `kind` (`session` | `api`), `expires_at` (nullable), `read_only` (bool). Login keeps creating
`session` tokens. Since the 2026-10-02 security audit (L4) a `session` carries `expires_at = login + 30 days`, the web
cookie's lifetime, counted from the login and not renewed by use; migration 0018 gave the older sessions the same
lifetime from their `created_at`. Past it the bearer is a 401 `token_expired` and the hourly sweep deletes it. The web
SPA sends a signed-in reader whose request meets a 401 `unauthorized` to `/signin?next=…`; the apps sign out on any
401 already. Only `api` tokens may be unlimited.

- `POST /me/tokens { name, expires_in_days?, read_only? }` — authenticated with a **session** token (an API token
  may not mint tokens): `201 { token, id, name, kind, created_at, expires_at, read_only }`. `token` appears in this
  response only.
- `GET /me/tokens` lists both kinds with `kind`, `expires_at`, `read_only`, `last_used_at`, `current`.
- `DELETE /me/tokens/{id}` as today, for both kinds.
- The auth extractor rejects an expired token with `401 unauthorized`, `details.reason = "token_expired"`, and
  deletes it. Expired tokens are also purged by the trash-retention job, or by a new hourly task if that job turns out to run on request rather than on a schedule.
- **Read-only** tokens may only perform `GET` and `HEAD`. Every other method answers `403 forbidden` with
  `details.reason = "token_read_only"`, before any handler runs. (Logout of a read-only token is done by revoking
  it from a session.)
- Names: 1–64 chars, unique per user (`409` with `details.reason = "token_name_taken"`).

## Rate limits

- Per address: the cooldown between two mails — DB-backed via the newest `mail_tokens` row. Verify and email-change
  mails count every kind combined; `POST /auth/forgot` counts only reset mails (#319), so a thief's email change cannot
  mute the owner's reset, and the account's mailbox still gets at most one reset mail per cooldown.
- Per IP: `TALDRO_MAIL_IP_LIMIT` on register, forgot, resend and email change, in-memory (one API replica today; if
  that changes the limit becomes per replica, which is acceptable for a nuisance limiter). The client IP comes from
  the existing forwarded-header handling of the UI server / ingress. Every per-address limit keys an IPv6 address by
  its /64 and an IPv4 address by itself (`ClientIp::network_key`, audit L2): one subscriber holds a whole /64.
- Both in-memory limiter maps (this one and the AI limiter's) are **capped**, not merely swept: dropping keys whose
  hits have aged out bounds a map whose keys go quiet, and a flood's keys do not. Above the cap the least recently
  active keys are evicted until there is room, in one pass per cap/10 new keys, so a hit never pays a full scan.
  Evicting a key only forgets hits, so the worst case is one address getting its allowance back early.
- Login (security audit M1, 2026-10-02), two in-memory limits hit before the account lookup and before argon2, so a
  refused attempt costs no hashing budget:
  - per network (`network_key`): **10 attempts a minute**, every attempt counted, right or wrong — each one runs
    argon2, and this is what stops one source from draining the shared budget into 503s for everybody else;
  - per email (normalised; every malformed address shares one key): **5 wrong attempts in 15 minutes**; a right
    password gives its hit back.
  Either answers `429 rate_limited` with `Retry-After` and `details.retry_after_seconds`, identically for an address
  with an account and one without. A wrong password stays the one generic `401 invalid_credentials`. The per-email
  limit lets anybody hold one address's logins for 15 minutes; accepted, because the owner's way out (a reset link)
  is not limited by it and the alternative is unbounded guessing across networks. Not configurable: constants in
  `config::IpLimit`.

## Data model

Migration `0003_auth_email_tokens.sql`:

```sql
alter table users add column email_verified_at timestamptz;
update users set email_verified_at = now();            -- existing accounts are trusted

create table mail_tokens (
  id            uuid primary key,
  user_id       uuid not null references users(id) on delete cascade,
  kind          text not null check (kind in ('verify','reset','email_change')),
  token_hash    bytea not null unique,
  new_email     text,                                   -- email_change only
  created_at    timestamptz not null default now(),
  expires_at    timestamptz not null,
  used_at       timestamptz
);
create index on mail_tokens (user_id, kind, created_at desc);

alter table api_tokens
  add column kind text not null default 'session' check (kind in ('session','api')),
  add column expires_at timestamptz,
  add column read_only boolean not null default false;
```

## Clients

Both clients implement the same surfaces with the same wording; the web is the reference for the pages that mails
link to.

**Web**
- `/forgot` (email → "If that address has an account, a mail is on its way."), `/reset?token=` (new password),
  `/verify?token=` (calls verify, shows result, links to sign-in or the app).
- Login page: "Forgot password?" link (hidden when `email` is false).
- Register page: invite code field required when `registration` is `invite`; explanatory text.
- Settings → Account: email with *verified* / *unverified* state and **Resend**; **Change email** (new address +
  current password); verification banner on every page while unverified.
- Settings → Tokens: existing list gains kind / expiry / read-only columns; **Create token** dialog (name, expiry
  preset none/30 d/90 d/1 y, read-only switch) → secret shown once with a copy button and the note that it will not be
  shown again.

**Android**
- Login: "Forgot password?" → email → the same "if that address…" state. The link shows until the server info
  says `email: false` (design review r2: an unanswered or failed ask must not leave a gap where it belongs); its
  place is kept when it goes. Register: invite code required per the server info.
- Settings → Account: email state, **Resend**, **Change email** (opens the same flow; the confirmation link opens
  the web page in the browser). Banner while unverified.
- Settings → Tokens: same list and **Create token** sheet; secret shown once with copy.
- Wording shared through the existing copy tables; the error-code table gains the new `details.reason` values.

## Security notes

- No account enumeration: forgot, resend and register-in-invite-mode answer identically for existing and unknown
  addresses — identically in *timing* too for `forgot`, which is why its send is detached (see *Mail*). `register` still answers `409 email_taken`, as today — accepted for a private instance and unchanged.
  Note what that costs honestly: the 409 comes *before* the invite code is consumed, so one valid code probes
  **an unlimited number of addresses** for as long as it stays unspent. On a private instance whose codes go to
  people the owner already knows, that is the accepted trade; a public instance would have to spend the code first
  or answer the taken case like a success.
- Tokens hashed at rest, single use, short TTL; reset revokes all sessions; email change needs the password.
- A credential change ends **every** open mail link of the account, of every kind (see *Mail*): a password reset,
  `taldro set-password` and a completed email change each close the window in which a held link could be spent
  against the account afterwards. `POST /me/password` ends every kind but reset links (#319), so a session that
  knows the password cannot take the owner's recovery away.
- The same holds for a reset link whose mail is still in flight (the send takes up to `SEND_TIMEOUT`, and the link
  is stored only after it). `forgot` reads the account's address and `users.credential_resets` when it looks the
  account up, and the store re-checks both under a share lock on the account row: a completed email change moves
  the address, a completed reset or `taldro set-password` moves the counter, and either means the link is never
  stored. `POST /me/password` moves neither, so a thief's change landing mid-send does not cost the owner the link.
- Read-only enforcement is by method in one place (the extractor), not per handler, so a new write route cannot
  forget it.
- `GET /api/v1/server` exposes only the three values above.

## Testing

- Compose and CI get **Mailpit** (`axllent/mailpit`, pinned) as the SMTP sink; the API in tests points at it with
  `TALDRO_SMTP_TLS=none`. Tests read mails through Mailpit's HTTP API and extract the link.
- API tests: register → verify link → verified; forgot for unknown / unverified / verified addresses (only the last
  sends); reset happy path, expired, reused, weak password; reset revokes every token; email change end to end and
  `email_taken` race; resend cooldown and IP limit; invite-mode register with missing / unknown / expired code;
  API token create / list / expiry / read-only rejection on every mutating method / cannot mint from an API token;
  the token list and revoke scoped to the caller; a credential change ending links of every kind (reset → an open
  email-change link, `POST /me/password` → an open email-change link, a completed email change → an open reset link,
  and the whole leaked-password chain); `GET /server`. Each new rule has a test that fails when the rule is removed (the lane names the mutation).
- Fuzz: `scripts/schemathesis.toml` learns the new routes; `forgot` and `resend` are held out of the stateful phase
  (they send mail and are rate-limited).
- Web: component tests for the three pages and the token dialog; the CSP check covers the new pages.
- Android: one e2e flow `16-forgot-password`: forgot from the login screen → Mailpit link fetched by the harness →
  reset on the web page in the emulator's browser → sign in with the new password on the phone; one flow
  `17-api-token` creating and revoking a token. Screenshots light/dark for every new surface, both clients.

## Rollout

1. Merge behind configuration: with `TALDRO_SMTP_HOST` unset nothing changes for users except `GET /server` and the
   token columns.
2. Staging: chart values `registration: invite`, SMTP secret with the SMTP account the owner provides, `publicUiUrl`
   `https://staging.ui.taldro.com`. Verify a real reset mail arrives.
3. Prod: same with `https://ui.taldro.com`. Existing accounts are pre-verified by the migration.
4. Release 0.10.0.

## Implementation plans

Three plans from this one spec, in order: **API** (configuration, mail, verification, reset, tokens, `GET /server`,
tests, fuzz), then **web** and **Android** as two independent plans against the merged API. Each ships its own PR set;
the release happens after all three.

## Open items for the owner

- SMTP credentials and the sender address (`TALDRO_SMTP_FROM`), which must be allowed on that account.
- Whether `staging` should share the same SMTP account (assumed yes).
