# Logo validation

Validation ran on **w0** (2026-09-17), using the approved SVG geometry and deterministic raster/vector exports.

- Web: TypeScript, ESLint, Prettier, production build, and nine targeted shell/label tests passed.
- Android/shared: build, unit tests, ktlint, detekt, and Apple-target Kotlin compilation tasks passed.
- Android emulator: both brand rendering tests and both PDF QR decoding tests passed. The print mark is off by default; enabling it leaves both QR payloads decodable.
- API: all three mail-template tests passed, including the plain-text signature assertion.
- Emulator harness: seven stub regression cases and ShellCheck passed. Recovery covers booting, exiting, wedged and unkillable QEMU, bounded ADB calls, and probe time counting toward the boot deadline.

`screenshots/` contains the Android mark and label screens, plus the web header and label screens, in light and dark themes. Web captures use fixture responses against the production bundle; Android captures come from `BrandMarkTest` on the emulator. They do not require production accounts or data.

`screenshots/android-signin-forgot-{light,dark}.png` and `android-signin-invite-{light,dark}.png` come from
`AuthShotsTest` on the emulator (auth lane, 2026-09-18): the password-reset mode with its uniform sentence, and
the register form against an invite-only server. Like the other Android captures they are composed from fixed
state, so they need no account and no data. Pull them AFTER the instrumented suite and before any Maestro pass:
a flow's `launchApp` clears app state, and with it the `files/brand-screenshots` directory.

`screenshots/android-account-email-{light,dark}.png` come from the same `AuthShotsTest` (auth lane,
2026-09-18): the unverified-address banner over Settings' email block, with the state in words and the
sentence that says why the password is asked for.

`screenshots/android-tokens-{light,dark}.png` and `android-token-secret-{light,dark}.png` come from the
same `AuthShotsTest` (auth lane, 2026-09-18): the device-and-token list with one row of each kind, and the
panel that shows a freshly created API token once. The secret in them is a fixture string, not a token any
server ever issued.

`screenshots/android-draft-{light,dark}.png` and `android-settings-ai-{light,dark}.png` come from
`AiScreenshotTest` on the emulator (AI lane, 2026-09-19): the filled, unsaved draft form with the word
`drafted` beside every field a machine wrote, and the AI block in Settings with its switch, its free
allowance and the paragraph that names the provider. Both are composed from fixed state, so they need no
account, no server with AI and no provider call.

`screenshots/android-ask-{light,dark}.png`, `android-threads-{light,dark}.png` and
`android-meaning-{light,dark}.png` come from `AskShotsTest` on the emulator (AI lane, 2026-09-19): one
conversation with its cited items, the free-allowance line and the microphone in the question field; the
conversations list with its retention paragraph and the press-and-hold that removes every one; and Home
mid-search, with "Also matching by meaning" and the word `matched by meaning` on each row of that section.
All three are composed from fixed state, so they need no account, no server with AI and no provider call --
the one AI surface that does call a provider is the Maestro flow `21-ask-taldro`, and it is not a capture.
They are pulled the same way the auth ones are: AFTER the instrumented suite, and re-run before the pull if a
Maestro pass has run in between, because `launchApp` clears app state and `files/brand-screenshots` with it.

Reproduce web captures with `npm run build`, `npm run preview -- --port 5174`, then `node scripts/brand-screenshots.mjs` from `ui/web` with Playwright available. For Android, run `BrandMarkTest` and `LabelPdfTest`; screenshots are written to the debug app's `files/brand-screenshots` directory.

iOS icon and launch assets are included. iOS runtime/visual verification is deferred at the owner's request; it requires a Mac or iPhone and is not claimed by the Linux checks above.
