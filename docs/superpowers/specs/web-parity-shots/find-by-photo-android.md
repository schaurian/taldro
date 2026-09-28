# Find by photo on Android — captures

The Android half of the find surfaces' parity pairs: the same six surfaces, in the same states, as the web's
`find-by-photo.md`, named `FP0<n>-android-<scheme>.png` beside the web's `FP0<n>-web-<scheme>.png`. Composed by
`app/androidApp/src/androidTest/kotlin/com/taldro/app/android/FindShotsTest.kt` from fixed state
(`FindSamples.kt`) — no view model, no server, no provider and no AI action spent to produce any of them —
under `TaldroTheme` light and dark, on the build host's AVD (Pixel 6 profile, 1080 × 2400).

`FP01` is the look-up panel, which is where the option lives on this client; `FP02`–`FP06` are the find
surface, which is an in-composition overlay over Home, so each capture shows the scrim and the screen it
dims — that is what the surface actually looks like, and a frame cropped to the panel would be a picture of
something this app never draws.

**The photograph in `FP02`–`FP06` is a handful of bytes no decoder will accept, on purpose.** `FindPanel`
composes the preview NODE for as long as the bytes exist, decodable or not, because "the photo stays on screen
whatever the provider answered" is a rule about the bytes; so the frame shows the reserved preview box rather
than a picture, no binary fixture lives in the repository, and the rule is exercised exactly.

Produced by ONE `w0-build` call, after the Maestro flows and before anything else touches the device:

    cd app && ./gradlew --no-daemon -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
      :androidApp:connectedDebugAndroidTest \
      -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.FindShotsTest
    for n in 01 02 03 04 05 06; do for s in light dark; do
      "$ANDROID_HOME"/platform-tools/adb -s emulator-5554 exec-out \
        run-as com.taldro.app.debug cat files/brand-screenshots/FP$n-android-$s.png | base64 -w0
    done; done

Three things in that ordering are load-bearing, and each has cost a run somewhere in this repository.
`leaveApksInstalledAfterRun` is why `run-as` can still read the files: without it AGP uninstalls both APKs when
`connectedAndroidTest` finishes and takes the app's private storage with them. This class runs **after** the
Maestro flows, never before: every flow launches with `clearState: true`, which is `pm clear` and wipes
`files/brand-screenshots`. And the PNGs are pulled **before** any further connected run, including the mutation
script's, for the same uninstall reason.

| Capture | Screen | What it has to show |
|---|---|---|
| `FP01-android-{light,dark}.png` | the look-up panel | The tag field and **Look up**, **Scan a QR code**, and under them **AI photo** with its one-line hint. The option, closed. |
| `FP02-android-{light,dark}.png` | the find working | The photograph on screen and the action reading "Looking for it in this inventory…", disabled while it is in flight. No way forward yet: there is no answer to create from. |
| `FP03-android-{light,dark}.png` | `sure` | "Found with AI", **Looks like: Bohrmaschine**, one row with its number and its place, **Not it?** closed over the other two, and the way forward. |
| `FP04-android-{light,dark}.png` | not sure | **Could be one of these**, two rows in the API's order, the list named "Things this could be", no claim about either. |
| `FP05-android-{light,dark}.png` | nothing | **Nothing you have matches** and "Nothing in this inventory is close to Espressomaschine." — the drafted name, so a bad photograph and a missing item can be told apart — with **Create it from this photo**. |
| `FP06-android-{light,dark}.png` | a refusal | The plan's own sentence where the action is, in `ErrorBanner`'s `pending` palette with **See your plan** and the wire code — an explanation, not a failure — and **Try another photo** alone: a find that did not come back has no draft to create from. |

In `FP06` the counter beside the action still reads "3 free AI actions left" while the notice says the plan has
none: `FindSamples` answers one fixed `GET /me/ai` and never changes it, where the app re-reads that endpoint
after every find (`FindViewModel.refreshAllowance`, on the settled path and not the success path). The two
lines disagree in the capture and cannot in the app — the same artefact the web's `FP06` note records, for the
same reason.
