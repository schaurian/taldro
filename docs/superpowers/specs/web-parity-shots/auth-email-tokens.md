# Password reset, email verification and API tokens on the web — captures

Eight surfaces, light and dark, from the production bundle with fixture responses. No API, no
account, no server, and no real token: `ui/web/scripts/auth-screenshots.mjs` fulfils every
`/api/v1/**` request itself and throws on one it was not expecting, so a half-loaded screen cannot
be captured.

Produced with:

```
cd ui/web
npm ci && npm run build
npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
PLAYWRIGHT_MODULE=<a playwright-core entry> node scripts/auth-screenshots.mjs
```

`--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
resolves to `::1` only, and the script's `BASE` is an IPv4 address. Playwright is deliberately not
a dependency of this package (the same trade `scripts/brand-screenshots.mjs` makes), so
`PLAYWRIGHT_MODULE` points at a checkout that has it; a `playwright-core` entry reached by path is
CommonJS, and the script unwraps `.default` for that reason.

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

In E08 the two rows sit behind the dialog's own overlay, so they read dimmed: the capture has to
show the list and the secret at once, and the overlay is the dialog doing its job rather than a
contrast defect. Both badges are still words.

The invite field in E02 carries the `required` attribute — `RegisterPage.test.tsx` asserts
`toBeRequired()` — but no asterisk is drawn beside its label, because this app passes `required`
rather than Mantine's `withAsterisk` on every field of that form. The sentence under the box is
what tells a reader the code is needed, which is why the sentence is the thing the test asserts.

The token in E08 is `tal_EXAMPLE_ONLY_not_a_real_token`, a fixture. Nothing in this directory has
ever been a working credential.

The Android lane captures the same surfaces with the same strings; the two sets are meant to be
read side by side.

Deliberately not captured, because they are states rather than surfaces: a server with no mail
(every control is simply absent, which is tested rather than photographed), and the `/verify`
"working" moment, which lasts one round trip.
