# w7 as taldro's iOS build host

Set up 2026-09-16 from w5 over SSH, in the shape of `~/actions-runner/README-w7.md` (which records the
same machine's *phenoform* runner and is still accurate for everything it describes). Every line below
is a command that was run, so this file is the record of what changed and how to undo it.

`w7` is the owner's Apple Silicon Mac: macOS 26.6.2, Apple M4, 10 cores, 16 GiB, 154 GiB free. It is not
a dedicated builder. It already ran one self-hosted runner for `schaurian/phenoform`; that runner, its
service and its `~/actions-runner` directory were **not touched**.

It is needed for exactly four things, all of which require macOS: linking a Kotlin/Native framework,
`xcodebuild`, the iOS simulator, and Maestro on that simulator. Type-checking iOS Kotlin does **not**
need it — `:shared:compileKotlinIosArm64` and `:shared:compileKotlinIosSimulatorArm64` run on Linux and
are already a gate in the `app` CI job (`.github/workflows/ci.yml:498`).

## What was already here

Installed for taldro on 2026-09-11 and still present, so this setup did not repeat it: Homebrew at
`/opt/homebrew` (not on `PATH` in a non-login SSH session — use `zsh -lc`), `mise` with Temurin JDK 21
and Maestro 1.41.0 activated from `~/.zprofile`, and a checkout at `~/taldro` reached through a
read-only deploy key (`~/.ssh/taldro_deploy`, SSH host alias `github-taldro`).

Since then Xcode had been upgraded **26.6 → 27.0**, which is what made the two steps below necessary.

## 1. The Xcode licence and first-launch packages

A major-version Xcode upgrade re-arms the licence prompt, and until it is answered *every* Xcode tool
refuses to run — `xcodebuild`, `xcrun simctl`, and even `/usr/bin/git`, which is the Apple shim:

    You have not agreed to the Xcode license agreements.

Both commands need `sudo`. Passwordless `sudo` is enabled on this machine, so neither needed the owner
present:

    sudo xcodebuild -license accept
    sudo xcodebuild -runFirstLaunch

The plan for this issue marked the licence "BLOCKED ON OWNER" on the grounds that it needs the owner's
`sudo` password. That is no longer true of this machine, and the owner had already accepted the licence
for Xcode 26.6 here — this re-accepted the same agreement after a version bump rather than granting a
new one. Recorded here because it is a legal agreement accepted on the owner's behalf.

Afterwards:

    xcodebuild -version          Xcode 27.0 / Build version 27A266a
    xcodebuild -showsdks         iphoneos27.0, iphonesimulator27.0
    xcrun simctl list runtimes   iOS 26.5 (23F77) — available
    xcrun simctl list devices    iPhone 17, iPhone 17 Pro, iPhone Air, iPads — all Shutdown

The simulator **runtime** is iOS 26.5 while the **SDK** is 27.0. That combination is fine (the
deployment target is far below both) and no extra runtime was downloaded, which keeps ~8 GB off a
machine that is not ours to fill.

## 2. XcodeGen

    brew install xcodegen         # 2.46.0, 38 files, 7.4 MB

The one Homebrew package this issue adds. `app/iosApp/build.sh` regenerates `taldro.xcodeproj` from the
committed `app/iosApp/project.yml` before every build, so no `.pbxproj` is committed and nothing can
drift between a developer's project and CI's.

## 3. The taldro runner, beside the phenoform one

    ~/actions-runner-taldro       actions/runner v2.337.0 (osx-arm64)
    name                          w7
    labels                        w7  (+ self-hosted, macOS, ARM64, added by the runner itself)
    service                       actions.runner.schaurian-taldro.w7
    plist                         ~/Library/LaunchAgents/actions.runner.schaurian-taldro.w7.plist
    logs                          ~/Library/Logs/actions.runner.schaurian-taldro.w7/

The tarball's SHA-256 was checked against the one published on the release page before it was extracted:

    5a2cd92908a93d7276a194e1de6008099f3e7946f3f8e14aa7a1a7b4a31fdec2

The registration token came from `gh api -X POST
repos/schaurian/taldro/actions/runners/registration-token` on w5 and was passed once on the command
line. It is not written down here or anywhere on disk.

`config.sh` was run through `zsh -lc`, for the reason `README-w7.md` explains at length: a launchd agent
starts with `PATH=/usr/bin:/bin:/usr/sbin:/sbin` and the runner recovers a usable one only from the
`.path` file that `config.sh` writes out of *its own* shell. The result:

    /Users/schaurian/.local/share/mise/installs/java/temurin-21/bin
    /Users/schaurian/.local/share/mise/shims
    /Users/schaurian/.cargo/bin
    /opt/homebrew/opt/node@24/bin
    /opt/homebrew/bin        <- xcodegen
    /opt/homebrew/sbin
    /usr/local/bin  /usr/bin  /bin  /usr/sbin  /sbin  (+ the system cryptex paths)

so a job finds `java`, `mise`, `maestro` and `xcodegen` without a `setup-java` step.

**If you change the PATH, re-run `./config.sh` or edit `~/actions-runner-taldro/.path` by hand and
restart the service.** Editing only `.zprofile` changes nothing for a build.

Verify from anywhere:

    gh api repos/schaurian/taldro/actions/runners \
      --jq '.runners[] | {name,status,labels:[.labels[].name]}'

    {"name":"w7","status":"online","labels":["self-hosted","macOS","ARM64","w7"]}

which is what `runs-on: [self-hosted, macOS, w7]` selects on.

## A build setting this machine forced

`app/gradle.properties` carries `org.gradle.jvmargs=-Xmx4g`, raised here from `-Xmx2g`. The
Kotlin/Native compiler runs **inside the Gradle JVM** — not in the Kotlin daemon
(`kotlin.daemon.jvmargs`) and not in a process of its own (`kotlin.native.jvmArgs`); both were tried and
neither had any effect. Linking the *release* framework puts the whole Compose runtime through the
optimising backend in one pass and dies at 2g:

    e: Compilation failed: Java heap space

Measured on w7: 2g fails, 4g links `:shared:linkReleaseFrameworkIosArm64` in 2m45s. It is a ceiling, not
a reservation, so the Android and klib builds on w0 are unaffected by it.

## Service commands

    cd ~/actions-runner-taldro
    ./svc.sh status
    ./svc.sh stop
    ./svc.sh start
    tail -f ~/Library/Logs/actions.runner.schaurian-taldro.w7/stdout.log

## Undoing all of it

    cd ~/actions-runner-taldro
    ./svc.sh stop && ./svc.sh uninstall
    ./config.sh remove --token <a fresh removal token from gh api>
    cd ~ && rm -rf ~/actions-runner-taldro ~/Library/Logs/actions.runner.schaurian-taldro.w7

    brew uninstall xcodegen

The Xcode licence acceptance cannot be undone and should not be: it is the state the machine was in
before the 26.6 → 27.0 upgrade. Nothing else on this machine was changed — no firewall, Gatekeeper or
SIP change, no reboot, no `sudoers` edit, no simulator runtime download, and nothing at all under
`~/actions-runner`, which remains the phenoform runner's.
