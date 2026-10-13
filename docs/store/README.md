# Store listings: Google Play and the App Store

*Prepared 2026-10-02 for issue #145 (iOS) and the Play listing. Everything here is ready to paste or upload;
submitting needs the owner's store accounts, so the console steps at the end are the owner's. Facts are checked
against the code of 0.18.0 and `docs/legal/privacy.md`; where a store answer depends on something only the owner
can confirm, it says so.*

## What is where

| | Path |
|---|---|
| Play texts (title 30, short 80, full 4000, release notes 500) | `play/<locale>/{title,short_description,full_description}.txt`, `play/<locale>/changelogs/default.txt` |
| App Store texts (name 30, subtitle 30, keywords 100, promotional 170, description 4000) | `appstore/<locale>/{name,subtitle,keywords,promotional_text,description,release_notes}.txt` |
| Play phone screenshots, 1080 × 2160 (2:1, the Play maximum) | `screenshots/play/<locale>/01…05-*.jpg` |
| Play icon 512 × 512 and feature graphic 1024 × 500 | `screenshots/play/graphics/` |
| App Store screenshots, 6.9" 1320 × 2868 and 6.5" 1284 × 2778 | `screenshots/appstore/<locale>/{6.9,6.5}/01…04-*.jpg` |
| QR labels for App Review | `review/qr-*.png` |
| Demo inventory (EN "Home", DE "Zuhause") and its seeder | `demo/` |
| The capture flows that made the screenshots | `capture/` |

Locales are `en-US` and `de-DE`. The file names follow fastlane's `supply` and `deliver` layouts, so fastlane can
take these over later without moving anything; nothing uses fastlane today. `./check-lengths.sh` checks every text
against its limit.

**Decisions taken here.** German texts say *du* (the legal pages say *Sie*; a store listing is not a legal page).
The German listing says that the app's interface is English for now, because it is. No iPad screenshots: the app is
iPhone only (`TARGETED_DEVICE_FAMILY: "1"` in `app/iosApp/project.yml`). The iOS texts differ from the Android ones in
three places: no microphone (speech on iOS is not built: `SpeechRecogniser.ios.kt` is the unavailable one), labels
(the iOS text names a label printer and the web; it predates iOS printing, #527, and may take Play's wording), and
"Tap Scan" for NFC,
which iOS needs before every read. The App Store does not show release notes for a first version; the files are there
for the second. The Play listing has no labels screenshot: the A4 preview with four tiny labels did not read at
phone size.

## Before submitting: blockers and risks

1. ~~**iOS: the Print button does nothing.**~~ *Fixed (#527):* `LabelPrinter.ios.kt` hands the A4 sheet to
   `UIPrintInteractionController`, drawn from the same `LabelDrawing` pages (commonMain) that Android's `LabelPdf`
   replays, so both platforms print one geometry. Flow 19 opens the iOS print panel on the simulator.
2. ~~**iOS: the plan key screen.**~~ *Fixed (#527):* the iOS build has no key form, no key hint,
   no **Remove key** and the Settings link reads "Plan details" (`StorePolicy`, guideline 3.1.1). A plan already
   attached to the account still shows its status, seats, items, AI and keys. Android keeps key entry: Google Play's
   payments policy lets an app give access to a subscription bought elsewhere as long as the app does not itself
   sell it or steer users to buy outside Play (no price, link or buy instruction), and the hint names no price, link
   or place to buy. The hosted billing spec's "apps show no price, no buy button, no link or instruction to buy"
   holds on both. Since 2026-10-13 no text in the apps or on the web mentions buying at all (owner: purchasing is
   not possible yet): the hint reads "Have a plan key? Enter it here…", and no line names an invoice, a renewal
   payment, a "free" allowance or adding seats. `PlanCopyTest` and `ui/web/src/plan/copy.test.ts` pin that.
3. ~~**Play wants an app bundle.**~~ *Fixed (#527):* `apk.yml` builds `:androidApp:bundleRelease` beside the APK,
   checks that both carry the same release certificate, and attaches `taldro-<version>.aab` to the release. When
   enrolling in Play App Signing, upload the existing release key as the app signing key, so APKs already installed
   from GitHub update from Play.
4. **A personal Play developer account** must run a closed test with at least 12 testers for 14 days before it can
   publish to production. An organisation account (needs a D-U-N-S number) is exempt. Decide which one before
   creating the account.
5. **The URLs must be live**: `https://taldro.com/privacy` comes from the launch checklist (`docs/launch/checklist.md`
   §2), and both consoles reject a privacy URL that does not answer.
6. **The self-host sentence** ("connect the app to a taldro server you run yourself") is true once the images are
   public (checklist §3). Submit after that, or drop the sentence.
7. ~~**iOS: no privacy manifest.**~~ *Fixed (#527):* `app/iosApp/taldro/PrivacyInfo.xcprivacy` declares
   `NSPrivacyTracking` false, the App Privacy table below as collected data types, and the two required-reason API
   categories the built binary imports (`nm -u` on the simulator build): UserDefaults (`CA92.1`) and file timestamps
   (`stat`/`fstat`/`lstat` from the Kotlin/Native and Skia runtime, `C617.1`). It imports no system boot time, disk
   space or keyboard API. Still read the warnings mail of the first TestFlight upload.

## URLs, category, contact

| | Google Play | App Store |
|---|---|---|
| Privacy policy | `https://taldro.com/privacy` | `https://taldro.com/privacy` |
| Support / contact | website `https://taldro.com`, email `taldro@schauer.to` | Support URL `https://taldro.com/impressum` (the page with the contact details; the launch checklist defines no `/support`), Marketing URL `https://taldro.com` |
| Account deletion URL (Play only) | `https://ui.taldro.com/account` (sign in, **Delete this account**) | in-app: Settings → **Delete this account** |
| Category | **House & Home** | Primary **Productivity**, secondary **Lifestyle** |
| Price | Free, no in-app purchases, no ads | Free, no in-app purchases |

Contains ads: **No**. Government app: No. Financial features: None. Health: None. News app: No.

## Data safety (Play) and App Privacy (Apple)

What leaves the device and is kept, per `docs/legal/privacy.md`: the account (email, display name, password hash),
everything the user puts into an inventory (names, descriptions, properties, photos), Ask taldro conversations (30
days after last use), a usage entry per AI action (no content), and the server's access log (IP address, user
agent, the requested path, which includes search terms; 31 days). Photos and questions go to Anthropic only when an
AI feature is used; Anthropic is a processor, deletes within 30 days and does not train on them. Speech is recognised
on the phone (Android); no audio is sent. No analytics, advertising or crash-reporting SDK is in the app, **but** the
Android barcode scanner is Google ML Kit (`com.google.mlkit:barcode-scanning`, bundled model), and ML Kit sends
Google device and app information, a per-installation identifier, performance metrics, error codes and API
configuration "for diagnostics and usage analytics", over HTTPS, not passed on to third parties
(https://developers.google.com/ml-kit/android-data-disclosure). It does not send the barcode content or the
image. The Data safety answers below declare it for as long as the build links ML Kit; a switch to zxing removes
the two rows marked *ML Kit*. The iOS app does not use ML Kit. All traffic
is HTTPS. None of this applies when the app is connected to someone else's server; both forms describe taldro's own.

### Google Play: Data safety form

- Does the app collect or share any of the required user data types? **Yes.**
- Is all user data encrypted in transit? **Yes.**
- Do you provide a way for users to request that their data is deleted? **Yes** (in the app and at
  `https://ui.taldro.com/account`; the user can also delete single things, inventories and conversations).
- **Shared** with third parties: **none**. Anthropic receives photos and questions as a service provider acting on
  taldro's behalf, which Play does not count as sharing; ML Kit's diagnostics go to Google as the SDK provider and
  are declared as collected, not shared (Google's own disclosure: not transferred to third parties).

| Data type | Collected | Required? | Purposes | Processed ephemerally? |
|---|---|---|---|---|
| Personal info → Email address | Yes | Required | App functionality, Account management | No |
| Personal info → Name (display name) | Yes | Required | App functionality, Account management | No |
| Personal info → User IDs | Yes | Required | App functionality, Account management | No |
| Photos and videos → Photos | Yes | Optional | App functionality | No |
| App activity → Other user-generated content (items, descriptions, Ask taldro questions) | Yes | Required | App functionality | No |
| App activity → In-app search history (search terms in the 31-day access log) | Yes | Optional | App functionality, Fraud prevention, security and compliance | No |
| App activity → Other actions (one usage entry per AI action, no content) | Yes | Optional | App functionality | No |
| Device or other IDs (*ML Kit*: per-installation ID) | Yes | Required | Analytics | No |
| App info and performance → Diagnostics, Other app performance data (*ML Kit*: error codes, performance metrics, device and app information) | Yes | Required | Analytics | No |
| Audio | **No** (recognised on the device) | | | |
| Location, Contacts, Financial info, Health, Messages, Calendar, Web browsing, App info and performance → Crash logs | **No** | | | |

### Apple: App Privacy ("nutrition labels")

- Do you or your third-party partners collect data from this app? **Yes.**
- Tracking: **No** for every data type; the app has no tracking and no `NSUserTrackingUsageDescription`.

| Data type | Linked to the user | Used for tracking | Purposes |
|---|---|---|---|
| Contact Info → Email Address | Yes | No | App Functionality |
| Contact Info → Name | Yes | No | App Functionality |
| User Content → Photos or Videos | Yes | No | App Functionality |
| User Content → Other User Content | Yes | No | App Functionality |
| Identifiers → User ID | Yes | No | App Functionality |
| Usage Data → Product Interaction (AI usage entries) | Yes | No | App Functionality |
| Search History (search terms in the access log) | No | No | App Functionality |

Not collected: Health & Fitness, Financial Info, Location, Sensitive Info, Contacts, Browsing History, Diagnostics,
Purchases, Audio Data, Other Data.

## App Review (Apple) and the Play access instructions

Production is invite-only, so the reviewer needs an account the owner makes:

1. In the web app on `ui.taldro.com`, as the owner, create an inventory named `App Review`, open it, **Members →
   Invite**, role **Can edit**, one use, 30 days. Copy the invite code.
2. Register the reviewer account with that code: open the app (or `ui.taldro.com`) → **Create account**, email an
   alias the owner reads (for example `appreview@example.com`), a strong password, display name `App Review`.
   Confirm the email from the mail it receives: AI actions need a confirmed address. Store the credentials in
   Bitwarden ("taldro App Review account").
3. Fill it with the demo inventory, which also tags three boxes so the QR codes in `review/` open them:
   `TALDRO_DEMO_BASE_URL=https://api.taldro.com TALDRO_DEMO_EMAIL=… TALDRO_DEMO_PASSWORD=… docs/store/demo/seed-demo.sh en`
   then delete the empty `App Review` inventory (or keep it; the seeder creates `Home`).
4. Keep the account for every later review; reseed if a reviewer changed things.

**Review notes, ready to paste** (App Store Connect → App Review Information → Notes; Play → App content → App access →
"All or some functionality is restricted", with the same credentials):

> taldro is a home inventory: things in boxes, boxes on shelves. Accounts on our server are by invitation, so please
> sign in with the demo account below; the server field already says `https://api.taldro.com`.
>
> Email: `<reviewer email>` · Password: `<password>`
>
> The account has an inventory "Home" with about 40 things. To try scanning without NFC tags, point the camera at
> one of the attached QR codes (Scan → Look up → Scan a QR code); each opens a box. NFC: tap Scan, then hold the
> iPhone to any NFC tag; an unknown tag offers to link it to a thing. The camera is used for item photos and for
> QR and barcodes; NFC only reads tags. AI features (draft from a photo, find by photo, Ask taldro) are optional,
> run only when the user starts them, and send the photo or question to Anthropic, which deletes it within 30
> days and does not train on it. The account can be deleted in Settings → Delete this account.

Attach `review/qr-tt-campinggearbox22.png`, `review/qr-tt-xmasdecorations2.png`, `review/qr-tt-cablesandcharger.png`
(they encode `https://ui.taldro.com/t/<tag>`, the form taldro's own labels carry; checked on the simulator through the
same payload path the camera uses).

### Permission strings

`app/iosApp/taldro/Info.plist`, checked 2026-10-02:

| Key | Text | State |
|---|---|---|
| `NSCameraUsageDescription` | taldro uses the camera to take photos of your things and to scan the QR codes and barcodes on them. | **fixed** here: it used to name only scanning, but New item, the draft and find by photo take photos |
| `NFCReaderUsageDescription` | taldro reads the NFC tag you hold your iPhone to, to open the box or thing it belongs to. | reworded here |
| `NSPhotoLibraryAddUsageDescription` | taldro saves a photo of an item to your library when you ask it to. | unchanged |
| `NSMicrophoneUsageDescription`, `NSSpeechRecognitionUsageDescription` | — | **not added on purpose**: the iOS app has no voice input yet and links neither the microphone nor Speech. Add both with the voice feature, e.g. "taldro listens only while you hold the microphone button, to turn your question into text on this iPhone." |

Picking photos uses `PHPickerViewController`, which needs no library permission. Export compliance is already
answered in the plist (`ITSAppUsesNonExemptEncryption = false`: system HTTPS only).

On Android the camera, NFC and microphone are runtime permissions with the system's own dialogs; the microphone is
asked for only when the user taps it in Ask taldro.

## Content rating

**Google Play (IARC questionnaire)**, category *Utility, Productivity, Communication, or Other*:
violence, fear, sexuality, language, controlled substances, crude humour, gambling: **No** to all. Does the app let
users interact or exchange content? **Yes**: members of a shared inventory see what the others put in (invited
people only; nothing is public; no chat). Does it share the user's location with others? **No.** Digital purchases?
**No.** Web browser or search engine? **No.** Generative AI: **Yes**, it writes item drafts and answers from the
user's own inventory; the user cannot direct it at other content. Expected result: Everyone / PEGI 3 / USK 0, with
"Users Interact".

**App Store (age rating questionnaire)**: every content frequency **None**; Unrestricted Web Access **No**;
User-Generated Content **No** (inventories are shared only with invited members and nothing is public); Messaging
and Chat **No**; Advertising **No**; Gambling and Contests **No**; Medical or wellness **No**. Expected: **4+**.

## The screenshots

A real inventory, not test data: `demo/inventory.<lang>.json`, 38 things in rooms, shelves and boxes, 19 with photos.
Every photo is CC0 or public domain on Wikimedia Commons (`demo/photos.tsv`), so no attribution is owed in a store
listing. The Ask taldro and find-by-photo shots are real answers from the staging server's AI, and the find-by-photo
one is shown as it came: the sleeping bag is second, under the sewing basket (EN), which is the honest picture.

| | 1 | 2 | 3 | 4 | 5 |
|---|---|---|---|---|---|
| Play (Android emulator, light) | box opened by its tag | a thing with its photo | Ask taldro | find by photo | box, dark |
| App Store (iPhone 17 Pro Max simulator, light) | box opened by its tag | a thing with its photo | Ask taldro | box, dark | |

The 6.5" set is the 6.9" set scaled to 1284 wide and trimmed 6 px at the top and bottom (the two aspect ratios
differ by 0.4 %); App Store Connect takes the 6.9" set alone too.

**To make them again** (after a UI change), against staging's seed owner (`.env.e2e`):

```sh
# 1. Seed (any machine with the credentials; w0 has them in ~/taldro-e2e.env):
TALDRO_DEMO_BASE_URL=$TALDRO_E2E_BASE_URL TALDRO_DEMO_EMAIL=$TALDRO_E2E_OWNER_EMAIL \
  TALDRO_DEMO_PASSWORD=$TALDRO_E2E_OWNER_PASSWORD docs/store/demo/seed-demo.sh en   # prints INVENTORY_ID
# 2. Android, on w0 (takes the emulator lock and the exclusive slot):
w0-build <ref> 'bash docs/store/capture/capture-android.sh en <INVENTORY_ID> /mnt/build/store-out/android/en  # maestro'
# 3. iOS, on w7 from a checkout of <ref>, after app/iosApp/build.sh --simulator:
docs/store/capture/capture-ios.sh en <INVENTORY_ID> ~/store-out/en
# 4. Convert to JPEG and copy into screenshots/ (convert in.png -strip -quality 90 out.jpg).
```

Each run spends a few AI actions on staging (Ask taldro, and find by photo on Android).

## What the owner does in each console

**Google Play Console**

*State on 2026-10-13:* the developer account exists (personal, "Florian Schauer", id `5782344056993046797`, signed
in as the owner's Google account; it already has Schautrack in production). No `com.taldro.app` app exists yet,
and there is no Play service account for taldro (Schautrack's lives only in that repo's GitHub secrets), so nothing
uploads to Play automatically: the `.aab` attached to each release by `apk.yml` is uploaded by hand. The
privacy-policy URL is not reachable yet: `taldro.com` answers 401 (preview basic auth) and `/privacy` is the
placeholder. The privacy policy must also name ML Kit (see Data safety) before the Data safety form is submitted.

1. Create the developer account (organisation, or personal plus the 12-tester closed test, see blocker 4) and the
   app: name *taldro: Home Inventory*, default language English (US), app, free.
2. Set up → App signing: enrol in Play App Signing with the existing release key (blocker 3); upload a `.aab` to
   Internal testing first.
3. Grow → Store presence → Main store listing: paste `play/en-US/*`; add the translation German (Germany) and paste
   `play/de-DE/*`. Upload `screenshots/play/graphics/icon-512.png`, `feature-graphic.png`, and the phone screenshots
   for each language.
4. Store settings: category House & Home, email `taldro@schauer.to`, website `https://taldro.com`.
5. Policy → App content: privacy policy URL; App access (the review notes and the demo account above); Ads: no;
   Content rating (the IARC answers above); Target audience: 18 and over (not for children); Data safety (the table
   above); Government apps: no; Financial features: none; Health: none.
6. Release: production (or the closed test) with `play/<locale>/changelogs/default.txt` as the release notes.

**App Store Connect**

1. Apps → New App: iOS, name *taldro: Home Inventory* (fall back to *taldro – Home Inventory* if taken), primary
   language English (U.S.), bundle ID `com.taldro.app`, SKU `taldro-ios`. TestFlight builds already upload on every
   tag; pick the latest for the version.
2. App Information: subtitle, category Productivity / Lifestyle, content rights (no third-party content), age
   rating (the answers above), privacy policy URL; add the German (Germany) localisation with `appstore/de-DE/*`.
3. App Privacy: the answers above.
4. Version 1.x: description, keywords, promotional text, support and marketing URLs, the 6.9" and 6.5" screenshots
   per language, copyright `2026 <provider name from the Impressum>`.
5. App Review Information: the demo account, the notes, the three QR attachments; contact name, phone and email.
6. Pricing and Availability: free, all territories where the owner can provide support (or start with DE, AT, CH).
7. Fix blockers 1, 2 and 7 first, then Submit for Review.
