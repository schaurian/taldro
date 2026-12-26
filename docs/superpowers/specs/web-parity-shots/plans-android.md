# Plans and capacity on Android — captures

> **Superseded 2026-12-22: no paid plans; open source, self-hosted only.** The plan surfaces this describes were
> removed (migration `0027_drop_paid_plans`). Kept as history.

The Android half of the plan surfaces' parity pairs: the same eleven surfaces, in the same states, as the web's
`plans.md`, named `PL<nn>-android-<scheme>.png` beside the web's `PL<nn>-web-<scheme>.png`. Composed by
`app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanShotsTest.kt` from fixed state -- no view model,
no server, no account, and a key that is a key's shape and nothing more -- under `TaldroTheme` light and dark, on
the build host's AVD (Pixel 6 profile, 1080 × 2400). A capture is the screen's viewport, not the whole page. Each
case asks Compose to scroll to the element its row is about first (`plan.keyHint`, `plan.held.0`,
`plan.itemsWarning`, `plan.keyRefusalCode`, `plan.heldConfirm.0`, `plan.instance`); at this size every one of
them already fits, so no shot here is scrolled -- the scroll is the guard for a screen or a text size where it
would not. `PL09` and `PL10` compose a single block and a single banner rather than a screen, so each fills the
viewport on its own.

Produced by ONE `w0-build` call on the build host, which takes the emulator lock itself, boots the AVD through
`app/e2e/lib.sh`'s own `ensure_emulator`, runs this one class, and reads the 22 files back as base64 in the same
call:

    exec 9>/tmp/taldro-e2e.lock; flock -w 3600 9
    cd app/e2e && . ./lib.sh && export OUT_DIR=/tmp/plan-shots && mkdir -p "$OUT_DIR" && ensure_sdk && ensure_emulator
    cd .. && ./gradlew --no-daemon -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
      :androidApp:installDebug :androidApp:connectedDebugAndroidTest \
      -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.PlanShotsTest
    for n in 01 .. 11; do for s in light dark; do
      "$ANDROID_HOME"/platform-tools/adb -s emulator-5554 exec-out \
        run-as com.taldro.app.debug cat files/brand-screenshots/PL$n-android-$s.png | base64 -w0
    done; done

Two things in that command are load-bearing, and both cost a run to learn. `leaveApksInstalledAfterRun` is why
`run-as` can still read the files: without it AGP uninstalls both APKs when `connectedAndroidTest` finishes and
takes the app's private storage with them (`run.sh` step 2 passes it for the same reason). And the read-back
cannot follow a Maestro pass in the same boot: every flow starts with `launchApp: clearState: true`, which
clears `files/brand-screenshots` along with everything else the app owns (`docs/brand/validation.md` says so).
The first attempt did `run.sh --flows 01` and read back afterwards, and got eleven "No such file or directory".

| Capture | Surface | What it has to show |
|---|---|---|
| `PL01` | the plan screen, Free | "Free, for personal use"; "1 204 of 2 000 items" with a bar; no Seats, no AI; **Enter a plan key** with the free hint. |
| `PL02` | the plan screen, Teams | "Licensed to Acme GmbH — Teams, 8 seats"; seats; items at 92 %; the AI line; **Your plan keys** with **Remove key…**; the renewal hint. |
| `PL03` | the plan screen, in grace | "— expired, grace until 15 Oct"; "it renews when the invoice is paid"; no "until" on the AI line. |
| `PL04` | the plan screen, lapsed | "Free, for personal use"; "Acme GmbH’s plan expired on 1 Oct."; the key "(expired)". |
| `PL05` | the plan screen, over the limit | the bar full and the read-only warning in the pending palette. |
| `PL06` | the plan screen, a claimed key | "This key is already in use by another account. …", `conflict` beside it, the key still in the field. |
| `PL07` | the plan screen, removing a key | "Remove this plan key?", the sentence that says it can be pasted back, the hold **Remove key**, **Cancel**. |
| `PL08` | the plan screen, instance mode | the operator's note; no field, no keys. |
| `PL09` | Settings, the Plan group | the About line and **Plan details and key** (the web's account card), the group alone. |
| `PL10` | Home, **New item** refused | "No room for more items: …" in the banner, `forbidden`, **See your plan**, no **Retry**. |
| `PL11` | **Ask**, allowance spent | "No AI actions left until 14 Nov" where the counter stands. |

Deliberately not captured. The web's set grew to twenty-one shots after this plan was written, and `PL12`–`PL21`
are states this client words from the same table but does not photograph: the seat refusals on **Join**, **Create
account** and a role change (`PL12`–`PL14` on the web — here `PL10`'s banner with another sentence and no link,
each sentence pinned by `PlanCopyTest` and `PlanRefusalSurfacesTest`); the import (`PL15`), which this app does
not have; and the four further AI-counter states (`PL16`–`PL21`), which are one function, `AiCopy.aiCounter`,
whose every branch is pinned by `AiCounterTest` and drawn by the same line `PL11` shows. A Home plan's seat line
and the not-yet-valid state are pinned in `PlanCopyTest`, as they are in the web's `copy.test.ts`.
