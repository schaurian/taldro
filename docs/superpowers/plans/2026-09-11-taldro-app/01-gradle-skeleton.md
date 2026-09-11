# Task 1: Gradle skeleton, app shell, runner skeleton

**Files:**
- Create: `app/settings.gradle.kts`, `app/build.gradle.kts`, `app/gradle.properties`, `app/gradle/libs.versions.toml`, `app/gradle/wrapper/gradle-wrapper.properties`, `app/gradle/wrapper/gradle-wrapper.jar`, `app/gradlew`, `app/gradlew.bat`, `app/.editorconfig`, `app/config/detekt/detekt.yml`
- Create (per machine, never committed; `.gitignore` already carries `/app/local.properties`): `app/local.properties` (`sdk.dir`, step 1)
- Create: `app/shared/build.gradle.kts`, `app/shared/src/iosMain/kotlin/.gitkeep`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `ui/TaldroApp.kt`, `ui/theme/Color.kt`, `ui/theme/ExtendedColors.kt`, `ui/theme/Type.kt`, `ui/theme/Theme.kt`, `ui/screens/ScanScreen.kt`, `di/AppGraph.kt`
- Create: `app/shared/src/androidMain/kotlin/com/taldro/app/platform/PlatformContext.kt`
- Create: `app/androidApp/build.gradle.kts`, `app/androidApp/src/main/AndroidManifest.xml`, `app/androidApp/src/main/res/values/strings.xml`, `res/values/colors.xml`, `res/values/themes.xml`, `res/values-night/themes.xml`, `res/drawable/ic_launcher_foreground.xml`, `res/mipmap-anydpi-v26/ic_launcher.xml`, `res/xml/network_security_config.xml`, `app/androidApp/src/debug/res/xml/network_security_config.xml`
- Create: `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, `MainActivity.kt`, `Extras.kt`; `app/androidApp/src/release/kotlin/com/taldro/app/android/LaunchExtras.kt` (no-op); `app/androidApp/src/debug/kotlin/com/taldro/app/android/LaunchExtras.kt` (reads `base_url`, `force_no_index`)
- Create: `app/e2e/run.sh`, `app/e2e/lib.sh`, `app/e2e/.gitignore`, `.env.e2e.example` (delivery task 7's two variables plus `RUN_ID`; see "Plan defects found")
- Modify: `.gitignore` (`/app/.kotlin/`), `.mise.toml` (java, ktlint, maestro pins; `[env] ANDROID_HOME`; tasks `app:build`, `app:test`, `app:lint`, `app:e2e`; `check` depends), `lefthook.yml` (pre-commit ktlint on `app/`), `.github/workflows/ci.yml` (`app` job)
- Modify when present (delivery task 5): `release-please-config.json` (catalog extra-file), `.github/workflows/release.yml` (`apk` job)
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, `app/androidApp/src/testDebug/kotlin/com/taldro/app/android/LaunchExtrasTest.kt`, `app/androidApp/src/testRelease/kotlin/com/taldro/app/android/LaunchExtrasTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SmokeTest.kt`

**Interfaces:**
- Consumes: nothing from an earlier app task (this is the first). From the delivery plan on `main`: `.mise.toml` (`[tools]`, `[tasks.check]`), `lefthook.yml` (`pre-commit` job list), `.github/workflows/ci.yml` (job shape: `runs-on: arc-runner-taldro`, per-job `permissions`, SHA-pinned actions with a version comment), `.gitignore` (already ignores `/app/**/build/`, `/app/.gradle/`, `/app/local.properties`, `*.jks`, `.env.*` except `.env.e2e.example`). Machine (verified 2026-09-11): Android SDK at `~/Android/Sdk`, but **`ANDROID_HOME` is exported by no shell profile** — nothing points AGP at the SDK, so step 1 writes `app/local.properties` and step 11 sets `ANDROID_HOME` in `.mise.toml` `[env]`; every shell block that addresses an SDK binary resolves the root itself. The SDK holds `emulator` 36.1.9, `platform-tools`, `cmdline-tools;latest`, `platforms;android-36`, `build-tools;36.0.0` and `system-images;android-36;google_apis_playstore;x86_64`; `/dev/kvm`; mise 2026.4.1 resolving `java`, `ktlint`, `maestro` and `gradle`.
- Produces:
  - Gradle: root project `taldro` with `:shared` (KMP library, `androidTarget()`, `iosArm64()`, `iosSimulatorArm64()`, Compose Multiplatform, kotlinx-serialization) and `:androidApp` (application `com.taldro.app`, debug `com.taldro.app.debug`, `minSdk 28`, `compileSdk 36`); the version catalog `libs` with every version of spec section 2 and these aliases — plugins `libs.plugins.android.application`, `android.library`, `kotlin.multiplatform`, `kotlin.android`, `kotlin.serialization`, `compose.multiplatform`, `compose.compiler`, `ktlint`, `detekt`; libraries `libs.kotlin.test`, `kotlinx.coroutines.core`, `kotlinx.coroutines.test`, `kotlinx.serialization.json`, `kotlinx.datetime`, `navigation.compose`, `lifecycle.viewmodel.compose`, `lifecycle.runtime.compose`, `ktor.client.core`, `ktor.client.content.negotiation`, `ktor.serialization.kotlinx.json`, `ktor.client.logging`, `ktor.client.okhttp`, `ktor.client.darwin`, `ktor.client.mock`, `coil.compose`, `coil.network.ktor3`, `coil.network.cache.control`, `camerax.core`, `camerax.camera2`, `camerax.lifecycle`, `camerax.view`, `mlkit.barcode.scanning`, `datastore.preferences.core`, `datastore.preferences`, `androidx.activity.compose`, `androidx.compose.ui`, `androidx.compose.foundation`, `androidx.compose.ui.test.junit4`, `androidx.compose.ui.test.manifest`, `androidx.test.runner`, `androidx.test.core.ktx`, `androidx.test.ext.junit`, `turbine`, `robolectric`, `junit`; bundles `libs.bundles.ktor.client`, `camerax`, `coil`; versions `libs.versions.taldro`, `openapi.generator`, `ktlint`, `android.minSdk`, `android.compileSdk`, `android.targetSdk`. Task `:androidApp:verifyReleaseManifest` (fails on `com.taldro.app.debug.SCAN` or `taldro-debug` in the merged release manifest; wired into `assembleRelease` and `check`). Release signing from `ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASS`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASS`; unsigned when absent.
  - Kotlin (`commonMain`): `object Tags { SCAN_ROOT; SCAN_STATE; val all: List<String> }`; `class AppGraph(val scope: CoroutineScope, val debug: Boolean, val forceNoIndex: Boolean)`; `@Composable fun TaldroApp(graph: AppGraph)`; `@Composable fun ScanScreen(debug: Boolean, modifier: Modifier = Modifier)`; `@Composable fun TaldroTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit)`; `val LightColors`, `val DarkColors: ColorScheme`; `@Immutable data class ExtendedColors(live, onLive, liveContainer, onLiveContainer, trashed, onTrashed, trashedContainer, onTrashedContainer, unknown, onUnknown, unknownContainer, onUnknownContainer, refused, onRefused, refusedContainer, onRefusedContainer)`; `val LightExtendedColors`, `val DarkExtendedColors`; `val LocalExtendedColors: ProvidableCompositionLocal<ExtendedColors>`; `val MaterialTheme.extended: ExtendedColors`; `val TaldroTypography: Typography`; `val Typography.itemName`, `.body`, `.scanStatus`, `.tagMono: TextStyle`.
  - Kotlin (`androidMain`): `object PlatformContext { fun init(app: Application); val context: Context }`.
  - Kotlin (`androidApp`, package `com.taldro.app.android`): `data class Extras(val baseUrl: String?, val forceNoIndex: Boolean)`; `object LaunchExtras { fun read(intent: Intent?): Extras; internal fun read(extra: (String) -> String?): Extras }` (release: `Extras(null, false)`; debug: string extras `base_url`, `force_no_index == "true"`); `class TaldroApplication : Application { fun graph(extras: Extras): AppGraph }` (built once, on the first Activity); `class MainActivity : ComponentActivity` (`Box(Modifier.semantics { testTagsAsResourceId = true }) { TaldroApp(graph) }`).
  - Runner: `app/e2e/run.sh [--flows LIST] [--skip-build]`, `RUN_ID` (default UTC timestamp), output in `app/e2e/out/<RUN_ID>/` (`emulator.log`, `emulator.pid`, `logcat.txt`, `instrumented/`), exit status of step 2; `app/e2e/lib.sh` functions `log`, `die`, `ensure_sdk`, `ensure_avd`, `ensure_emulator`, `boot_emulator`, `wait_for_boot`, `emulator_running`, `booted`, `kill_emulator`, `set_scene_image <png>`; `ANDROID_SERIAL=emulator-5554` exported; AVD name `taldro-e2e`.
  - Tooling: mise tools `java`, `ktlint`, `maestro`; `[env] ANDROID_HOME` (the SDK root for every `mise run`); `app/local.properties` with `sdk.dir` (per machine, gitignored) so a bare `./gradlew` from `app/` also finds the SDK; mise tasks `app:build`, `app:test`, `app:e2e` (the README's three) plus `app:lint` (this task's addition, mirroring `api:lint`, so `mise run check` covers what the CI `app` job runs); lefthook job `ktlint` (pre-commit); CI job `app`.

- [ ] **Step 1: Worktree, toolchain pins, the AVD**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-01-gradle-skeleton -b app-01-gradle-skeleton origin/main
cd .claude/worktrees/app-01-gradle-skeleton
```

Add the app toolchains to `.mise.toml` `[tools]`, after the `"pipx:zizmor"` line (each string is what `mise ls-remote <tool>` lists; maestro's plugin names its versions `cli-<version>`, and node 22 is already pinned by the delivery plan):

```toml
java = "temurin-21.0.12+8.0.LTS"
ktlint = "1.7.1"
maestro = "cli-1.41.0"
```

```bash
mise install
mise exec -- java -version 2>&1 | grep -o 'openjdk version "[^"]*"'
mise exec -- ktlint --version
mise exec -- maestro --version
```

Expected: `openjdk version "21.0.12"`, `1.7.1`, `1.41.0`.

Pin the SDK location for Gradle. `ANDROID_HOME` is exported by no shell profile on this machine (verified 2026-09-11), so without this every `./gradlew` below — and every `mise run app:*` — fails with AGP's `SDK location not found`. `app/local.properties` is the AGP-native, per-machine mechanism and is already in `.gitignore` (`/app/local.properties`), so it is never committed and each clone writes its own; step 11 adds the same root to `.mise.toml` `[env]`. Write it now, before the first Gradle run of step 3:

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
test -x "$ANDROID_HOME/platform-tools/adb" || { echo "no Android SDK at $ANDROID_HOME"; exit 1; }
mkdir -p app
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > app/local.properties
cat app/local.properties
git check-ignore -v app/local.properties
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk`, then `.gitignore:<n>:/app/local.properties	app/local.properties` — the file exists and git will not offer it.

A shell block's `export` does not survive into the next block of this file, so every later block that addresses an SDK binary directly re-reads that one line — `ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' local.properties)"` from `app/`, `app/local.properties` from the repository root. `app/e2e/lib.sh:ensure_sdk` does the same job for the runner and exports `ANDROID_HOME` for the Gradle it invokes.

The AVD the runner boots exists once per machine (`Medium_Phone_API_36.0` is the only one there now). The `no` answers the custom-hardware-profile prompt:

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
echo no | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd -n taldro-e2e \
  -k "system-images;android-36;google_apis_playstore;x86_64" -d pixel_6
"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" list avd | grep -A2 'Name: taldro-e2e$'
"$ANDROID_HOME/emulator/emulator" -help-virtualscene-poster | head -3
```

Expected: `Name: taldro-e2e`, `Based on: Android API 36 Tag/ABI: google_apis_playstore/x86_64`; and `Use -virtualscene-poster <name>=<filename> to load an image as a poster in the virtual scene camera environment.` — the option `lib.sh` uses for the QR poster (task 12).

- [ ] **Step 2: Gradle wrapper, catalog, build files, manifest and resources**

Create `app/settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            mavenContent {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "taldro"
include(":shared", ":androidApp")
```

Create `app/gradle.properties` (Kotlin 2.2.20 cross-compiles klibs for the iOS targets on Linux by default, so no property is needed for spec 7.5):

```properties
org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8
org.gradle.caching=true
org.gradle.parallel=true
kotlin.daemon.jvmargs=-Xmx1g
kotlin.code.style=official
android.useAndroidX=true
android.nonTransitiveRClass=true
```

Generate the wrapper with the pinned Gradle (mise provides 8.14.3 for this one command; the checksum is `gradle-8.14.3-bin.zip.sha256` from services.gradle.org, verified 2026-09-11):

```bash
cd app
mise exec gradle@8.14.3 -- gradle wrapper --gradle-version 8.14.3 --distribution-type bin \
  --gradle-distribution-sha256-sum bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531
cat gradle/wrapper/gradle-wrapper.properties
```

Expected:

```properties
distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionSha256Sum=bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531
distributionUrl=https\://services.gradle.org/distributions/gradle-8.14.3-bin.zip
networkTimeout=10000
validateDistributionUrl=true
zipStoreBase=GRADLE_USER_HOME
zipStorePath=wrapper/dists
```

Create `app/gradle/libs.versions.toml` (every version of spec section 2, each artifact verified to exist at that version on 2026-09-11; release-please bumps `taldro` through the marker comment):

```toml
# Versions are pinned here and moved by Renovate; no build file names a version. `taldro` is bumped by release-please.
[versions]
taldro = "0.1.0" # x-release-please-version
kotlin = "2.2.20"
agp = "8.13.0"
compose-multiplatform = "1.9.0"
compose-ui = "1.9.0"
navigation = "2.9.0"
lifecycle = "2.9.2"
coroutines = "1.10.2"
serialization = "1.9.0"
datetime = "0.7.1"
ktor = "3.3.0"
openapi-generator = "7.15.0"
coil = "3.3.0"
camerax = "1.5.0"
mlkit-barcode = "17.3.0"
datastore = "1.1.7"
activity-compose = "1.10.1"
turbine = "1.2.1"
robolectric = "4.15"
ktlint-gradle = "13.0.0"
ktlint = "1.7.1"
detekt = "1.23.8"
junit = "4.13.2"
androidx-test = "1.7.0"
androidx-test-ext-junit = "1.3.0"
android-minSdk = "28"
android-compileSdk = "36"
android-targetSdk = "36"

[libraries]
kotlin-test = { module = "org.jetbrains.kotlin:kotlin-test", version.ref = "kotlin" }
kotlinx-coroutines-core = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-core", version.ref = "coroutines" }
kotlinx-coroutines-test = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-test", version.ref = "coroutines" }
kotlinx-serialization-json = { module = "org.jetbrains.kotlinx:kotlinx-serialization-json", version.ref = "serialization" }
kotlinx-datetime = { module = "org.jetbrains.kotlinx:kotlinx-datetime", version.ref = "datetime" }
navigation-compose = { module = "org.jetbrains.androidx.navigation:navigation-compose", version.ref = "navigation" }
lifecycle-viewmodel-compose = { module = "org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose", version.ref = "lifecycle" }
lifecycle-runtime-compose = { module = "org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose", version.ref = "lifecycle" }
ktor-client-core = { module = "io.ktor:ktor-client-core", version.ref = "ktor" }
ktor-client-content-negotiation = { module = "io.ktor:ktor-client-content-negotiation", version.ref = "ktor" }
ktor-serialization-kotlinx-json = { module = "io.ktor:ktor-serialization-kotlinx-json", version.ref = "ktor" }
ktor-client-logging = { module = "io.ktor:ktor-client-logging", version.ref = "ktor" }
ktor-client-okhttp = { module = "io.ktor:ktor-client-okhttp", version.ref = "ktor" }
ktor-client-darwin = { module = "io.ktor:ktor-client-darwin", version.ref = "ktor" }
ktor-client-mock = { module = "io.ktor:ktor-client-mock", version.ref = "ktor" }
coil-compose = { module = "io.coil-kt.coil3:coil-compose", version.ref = "coil" }
coil-network-ktor3 = { module = "io.coil-kt.coil3:coil-network-ktor3", version.ref = "coil" }
coil-network-cache-control = { module = "io.coil-kt.coil3:coil-network-cache-control", version.ref = "coil" }
camerax-core = { module = "androidx.camera:camera-core", version.ref = "camerax" }
camerax-camera2 = { module = "androidx.camera:camera-camera2", version.ref = "camerax" }
camerax-lifecycle = { module = "androidx.camera:camera-lifecycle", version.ref = "camerax" }
camerax-view = { module = "androidx.camera:camera-view", version.ref = "camerax" }
mlkit-barcode-scanning = { module = "com.google.mlkit:barcode-scanning", version.ref = "mlkit-barcode" }
datastore-preferences-core = { module = "androidx.datastore:datastore-preferences-core", version.ref = "datastore" }
datastore-preferences = { module = "androidx.datastore:datastore-preferences", version.ref = "datastore" }
androidx-activity-compose = { module = "androidx.activity:activity-compose", version.ref = "activity-compose" }
androidx-compose-ui = { module = "androidx.compose.ui:ui", version.ref = "compose-ui" }
androidx-compose-foundation = { module = "androidx.compose.foundation:foundation", version.ref = "compose-ui" }
androidx-compose-ui-test-junit4 = { module = "androidx.compose.ui:ui-test-junit4", version.ref = "compose-ui" }
androidx-compose-ui-test-manifest = { module = "androidx.compose.ui:ui-test-manifest", version.ref = "compose-ui" }
androidx-test-runner = { module = "androidx.test:runner", version.ref = "androidx-test" }
androidx-test-core-ktx = { module = "androidx.test:core-ktx", version.ref = "androidx-test" }
androidx-test-ext-junit = { module = "androidx.test.ext:junit", version.ref = "androidx-test-ext-junit" }
turbine = { module = "app.cash.turbine:turbine", version.ref = "turbine" }
robolectric = { module = "org.robolectric:robolectric", version.ref = "robolectric" }
junit = { module = "junit:junit", version.ref = "junit" }

[bundles]
ktor-client = ["ktor-client-core", "ktor-client-content-negotiation", "ktor-serialization-kotlinx-json", "ktor-client-logging"]
camerax = ["camerax-core", "camerax-camera2", "camerax-lifecycle", "camerax-view"]
coil = ["coil-compose", "coil-network-ktor3", "coil-network-cache-control"]

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
android-library = { id = "com.android.library", version.ref = "agp" }
kotlin-multiplatform = { id = "org.jetbrains.kotlin.multiplatform", version.ref = "kotlin" }
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
compose-multiplatform = { id = "org.jetbrains.compose", version.ref = "compose-multiplatform" }
compose-compiler = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
ktlint = { id = "org.jlleitschuh.gradle.ktlint", version.ref = "ktlint-gradle" }
detekt = { id = "io.gitlab.arturbosch.detekt", version.ref = "detekt" }
```

Create `app/build.gradle.kts` (plugin versions from the catalog; ktlint and detekt applied to every module; the generated client directory of task 2 already excluded):

```kotlin
import io.gitlab.arturbosch.detekt.Detekt
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import org.jlleitschuh.gradle.ktlint.KtlintExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
}

val ktlintVersion: String = libs.versions.ktlint.get()

subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    configure<KtlintExtension> {
        version.set(ktlintVersion)
        ignoreFailures.set(false)
        filter {
            exclude { it.file.path.contains("/build/") }
            exclude { it.file.path.contains("/api/generated/") }
        }
    }

    configure<DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.files("config/detekt/detekt.yml"))
        source.setFrom(files("src"))
    }

    tasks.withType<Detekt>().configureEach {
        exclude("**/build/**")
        exclude("**/api/generated/**")
    }
}
```

Create `app/.editorconfig` (the repository root sets 2-space indents with `root = true`; the closer file wins for Kotlin):

```ini
[*.{kt,kts}]
indent_size = 4
max_line_length = 120
ktlint_code_style = ktlint_official
ktlint_function_naming_ignore_when_annotated_with = Composable
# Compose names CompositionLocals, colour schemes and typography objects in PascalCase.
ktlint_standard_property-naming = disabled

[*.xml]
indent_size = 4
```

Create `app/config/detekt/detekt.yml`:

```yaml
# detekt 1.23.8 on top of the default rule set (buildUponDefaultConfig = true). No issue is tolerated.
build:
  maxIssues: 0

complexity:
  LongParameterList:
    ignoreAnnotated: ['Composable']
  LongMethod:
    ignoreAnnotated: ['Composable']
  TooManyFunctions:
    active: false

naming:
  FunctionNaming:
    ignoreAnnotated: ['Composable']
  TopLevelPropertyNaming:
    active: false
  MatchingDeclarationName:
    active: false

style:
  MagicNumber:
    active: false
  MaxLineLength:
    maxLineLength: 120
  ReturnCount:
    active: false
  UnusedPrivateMember:
    ignoreAnnotated: ['Preview']
```

Create `app/shared/build.gradle.kts`:

```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    // Declared from task 1 (spec 7.5): commonMain compiles for iOS although iosMain stays empty in v1.
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
        }
        androidUnitTest.dependencies {
            implementation(libs.junit)
            implementation(libs.robolectric)
        }
    }
}

android {
    namespace = "com.taldro.app"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}
```

Create the empty iOS source set so the shape is visible in git: `mkdir -p shared/src/iosMain/kotlin && touch shared/src/iosMain/kotlin/.gitkeep`.

Create `app/androidApp/build.gradle.kts` (ids, `minSdk 28`, signing from the four `ANDROID_*` variables, `verifyReleaseManifest`):

```kotlin
import com.android.build.api.artifact.SingleArtifact
import java.util.Base64
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

val taldroVersion: String = libs.versions.taldro.get()

/** 0.1.0 -> 1000, 1.2.3 -> 1002003: strictly increasing while minor and patch stay below 1000. */
fun versionCodeOf(version: String): Int {
    val (major, minor, patch) = version.substringBefore('-').split('.').map { it.toInt() }
    return major * 1_000_000 + minor * 1_000 + patch
}

/** Release signing from the delivery design's four secrets; without them the release APK is unsigned. */
val releaseKeystore: File? =
    System.getenv("ANDROID_KEYSTORE_B64")?.takeIf { it.isNotBlank() }?.let { b64 ->
        layout.buildDirectory.file("keystore/release.jks").get().asFile.apply {
            parentFile.mkdirs()
            writeBytes(Base64.getMimeDecoder().decode(b64))
        }
    }

android {
    namespace = "com.taldro.app.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.taldro.app"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = versionCodeOf(taldroVersion)
        versionName = taldroVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("ANDROID_KEYSTORE_PASS")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASS")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/LICENSE.md", "META-INF/LICENSE-notice.md")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

/** Fails when the merged release manifest carries anything only the debug build may have (spec 9.1). */
abstract class VerifyReleaseManifest : DefaultTask() {
    @get:InputFile
    abstract val mergedManifest: RegularFileProperty

    @get:Input
    abstract val forbidden: ListProperty<String>

    @TaskAction
    fun verify() {
        val manifest = mergedManifest.get().asFile
        val text = manifest.readText()
        val leaks = forbidden.get().filter { text.contains(it) }
        if (leaks.isNotEmpty()) {
            throw GradleException("Release manifest $manifest contains debug-only entries: $leaks")
        }
        logger.lifecycle("verifyReleaseManifest: ${manifest.name} is clean")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val verify =
            tasks.register<VerifyReleaseManifest>("verifyReleaseManifest") {
                group = "verification"
                // Wrapped: `.editorconfig` sets max_line_length = 120 and ktlint checks this file
                // (:androidApp:ktlintKotlinScriptCheck); max-line-length is not auto-correctable in a string literal.
                description =
                    "Fails when the merged release manifest contains the debug scan receiver " +
                        "or the taldro-debug scheme"
                mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                forbidden.set(listOf("com.taldro.app.debug.SCAN", "taldro-debug"))
            }
        tasks.matching { it.name == "assembleRelease" || it.name == "check" }.configureEach { dependsOn(verify) }
    }
}
```

Create `app/androidApp/src/main/AndroidManifest.xml` (portrait, `singleTask`, NFC not required, CAMERA, INTERNET). The `.TaldroApplication` and `.MainActivity` classes arrive in step 7; the manifest merger does not check that they exist:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-feature
        android:name="android.hardware.nfc"
        android:required="false" />

    <uses-permission android:name="android.permission.NFC" />
    <uses-permission android:name="android.permission.CAMERA" />
    <uses-permission android:name="android.permission.INTERNET" />

    <application
        android:name=".TaldroApplication"
        android:allowBackup="false"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:networkSecurityConfig="@xml/network_security_config"
        android:supportsRtl="true"
        android:theme="@style/Theme.Taldro">

        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:launchMode="singleTask"
            android:screenOrientation="portrait"
            android:windowSoftInputMode="adjustResize">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>

</manifest>
```

Create `app/androidApp/src/main/res/values/strings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">taldro</string>
</resources>
```

Create `app/androidApp/src/main/res/values/colors.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">#8A5A44</color>
</resources>
```

Create `app/androidApp/src/main/res/values/themes.xml` (framework theme; no AppCompat):

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.Taldro" parent="android:Theme.Material.Light.NoActionBar">
        <item name="android:statusBarColor">@android:color/transparent</item>
        <item name="android:windowLightStatusBar">true</item>
    </style>
</resources>
```

Create `app/androidApp/src/main/res/values-night/themes.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.Taldro" parent="android:Theme.Material.NoActionBar">
        <item name="android:statusBarColor">@android:color/transparent</item>
        <item name="android:windowLightStatusBar">false</item>
    </style>
</resources>
```

Create `app/androidApp/src/main/res/drawable/ic_launcher_foreground.xml` (a tag glyph: a ring above a rounded box):

```xml
<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="#FFF8F6"
        android:fillType="evenOdd"
        android:pathData="M54,26 m-12,0 a12,12 0 1,0 24,0 a12,12 0 1,0 -24,0 M54,32 m-6,0 a6,6 0 1,1 12,0 a6,6 0 1,1 -12,0" />
    <path
        android:fillColor="#FFF8F6"
        android:pathData="M36,46 L72,46 Q76,46 76,50 L76,78 Q76,84 70,84 L38,84 Q32,84 32,78 L32,50 Q32,46 36,46 Z" />
</vector>
```

Create `app/androidApp/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` (adaptive icon; `minSdk 28` needs no density PNGs):

```xml
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
```

Create `app/androidApp/src/main/res/xml/network_security_config.xml` (release: TLS only):

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
</network-security-config>
```

Create `app/androidApp/src/debug/res/xml/network_security_config.xml` (debug: the local-API fallback of the plan conventions, `http://10.0.2.2:8090`, is cleartext):

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">10.0.2.2</domain>
        <domain includeSubdomains="false">localhost</domain>
    </domain-config>
</network-security-config>
```

Add to the repository `.gitignore`, under the `# Gradle / Android` block after `/app/local.properties` (Kotlin 2.x keeps session files in `<project>/.kotlin/`):

```
/app/.kotlin/
```

- [ ] **Step 3: Verify the skeleton configures; commit**

Run from `app/`: `./gradlew --no-daemon projects` — the first Gradle run, and the one that proves step 1's `app/local.properties` is in place; without it AGP stops with `SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in your project's local properties file`.

Expected (the first run downloads Gradle 8.14.3 and the plugins):

```
Root project 'taldro'
+--- Project ':androidApp'
\--- Project ':shared'

BUILD SUCCESSFUL
```

Commit the skeleton:

```bash
cd ..
git add .gitignore app/settings.gradle.kts app/build.gradle.kts app/gradle.properties app/gradle app/gradlew app/gradlew.bat \
  app/.editorconfig app/config app/shared/build.gradle.kts app/shared/src/iosMain app/androidApp/build.gradle.kts app/androidApp/src
git commit -m "chore(app): gradle skeleton with version catalog, shared and androidApp modules"
```

- [ ] **Step 4: Failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt` (runs on the JVM as `:shared:testDebugUnitTest`; this is also the proof that the `commonTest` harness the later tasks rely on works):

```kotlin
package com.taldro.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TagsTest {
    /** `<screen>.<element>[.<qualifier>]`, lower camel after the dot, ASCII (spec section 4). */
    private val convention = Regex("^[a-z]+\\.[a-z][A-Za-z0-9]*(\\.[a-z][A-Za-z0-9]*)?$")

    @Test
    fun everyConstantFollowsTheConvention() {
        Tags.all.forEach { tag -> assertTrue(convention.matches(tag), "testTag '$tag' breaks the convention") }
    }

    @Test
    fun noConstantIsDuplicated() {
        assertEquals(Tags.all.size, Tags.all.toSet().size, "duplicate testTag in Tags.all")
    }

    @Test
    fun taskOneComposesRootAndState() {
        assertEquals("scan.root", Tags.SCAN_ROOT)
        assertEquals("scan.state", Tags.SCAN_STATE)
        assertTrue(Tags.all.containsAll(listOf(Tags.SCAN_ROOT, Tags.SCAN_STATE)))
    }
}
```

Create `app/androidApp/src/testDebug/kotlin/com/taldro/app/android/LaunchExtrasTest.kt`. A plain JUnit test on the JVM: the reader is written over a key lookup `(String) -> String?` that the `Intent` overload delegates to, so no Robolectric is needed (spec 12.2 reserves Robolectric for `TokenStore` and `compressForUpload`):

```kotlin
package com.taldro.app.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Debug build: the launch-extras reader of spec 9.3. */
class LaunchExtrasTest {
    private fun extras(vararg pairs: Pair<String, String>): (String) -> String? = mapOf(*pairs)::get

    @Test
    fun readsBaseUrlAndForceNoIndex() {
        val read = LaunchExtras.read(extras("base_url" to "http://10.0.2.2:8090", "force_no_index" to "true"))
        assertEquals(Extras(baseUrl = "http://10.0.2.2:8090", forceNoIndex = true), read)
    }

    @Test
    fun defaultsWhenAbsent() {
        assertEquals(Extras(baseUrl = null, forceNoIndex = false), LaunchExtras.read(extras()))
    }

    @Test
    fun forceNoIndexIsOnlyTheStringTrue() {
        assertFalse(LaunchExtras.read(extras("force_no_index" to "yes")).forceNoIndex)
        assertFalse(LaunchExtras.read(extras("force_no_index" to "")).forceNoIndex)
        assertFalse(LaunchExtras.read(extras("force_no_index" to "True")).forceNoIndex)
    }

    @Test
    fun blankBaseUrlReadsAsAbsent() {
        assertNull(LaunchExtras.read(extras("base_url" to "  ")).baseUrl)
    }
}
```

Create `app/androidApp/src/testRelease/kotlin/com/taldro/app/android/LaunchExtrasTest.kt`:

```kotlin
package com.taldro.app.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** Release build: launch extras are never read (spec 9.1). */
class LaunchExtrasTest {
    @Test
    fun readsNothing() {
        val present = mapOf("base_url" to "http://10.0.2.2:8090", "force_no_index" to "true")::get
        assertEquals(Extras(baseUrl = null, forceNoIndex = false), LaunchExtras.read(present))
    }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SmokeTest.kt` (spec 9.3, first form):

```kotlin
package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First form (spec 9.3): launch the debug app and read `scan.state`. Task 7 adds the fake server, one broadcast and
 * `Resolved.Unknown`; task 8 adds `resolve.sheet`.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesIntoTheScanSurfaceIdle() {
        compose.onNodeWithTag(Tags.SCAN_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SCAN_STATE).assertTextEquals("Idle")
    }
}
```

- [ ] **Step 5: Run to verify failure**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `Unresolved reference 'Tags'.` reported at `TagsTest.kt:11:9`.

```bash
./gradlew --no-daemon :androidApp:testDebugUnitTest
```

Expected: `BUILD FAILED` on `:androidApp:compileDebugUnitTestKotlin` with `Unresolved reference 'LaunchExtras'.` and `Unresolved reference 'Extras'.`

```bash
./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin
```

Expected: `BUILD FAILED` with `Unresolved reference 'MainActivity'.` and `Unresolved reference 'Tags'.` — the smoke test has nothing to launch yet.

- [ ] **Step 6: Shared shell — testTags, theme, placeholder screen, app root, graph**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (the file name is the README's; ktlint's `filename` rule wants `Tags.kt` for a single declaration and is suppressed for this one file):

```kotlin
@file:Suppress("ktlint:standard:filename")

package com.taldro.app.ui

/**
 * Every testTag the app composes (spec section 4; plan "testTag catalogue"). Screens never write a tag string
 * inline: the audit (task 14) and the Maestro flows read the same names. Convention `<screen>.<element>[.<qualifier>]`,
 * lower camel after the dot, ASCII; a qualifier is a server id or a zero-based position, never a tag value or a name.
 * Each task adds its constants (and builders for qualified tags) here and appends the constants to [all].
 */
object Tags {
    const val SCAN_ROOT = "scan.root"

    /** Debug builds only; renders `ScanState.name` verbatim from task 7, the literal "Idle" until then. */
    const val SCAN_STATE = "scan.state"

    /** Every constant above, for `TagsTest`. Builders for qualified tags are not listed. */
    val all: List<String> = listOf(SCAN_ROOT, SCAN_STATE)
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/theme/Color.kt` — one fixed Material 3 scheme per appearance for the seed `#8A5A44` (spec section 10; dynamic colour off). These are the committed values; regenerate them with the Material Theme Builder if the seed ever changes:

```kotlin
package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Seed #8A5A44 (terracotta). The brand avoids green, blue and amber so the state colours in ExtendedColors never
// read as chrome (spec section 10).

val LightColors: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF8A5A44),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDBCF),
        onPrimaryContainer = Color(0xFF351508),
        secondary = Color(0xFF77574C),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDBCF),
        onSecondaryContainer = Color(0xFF2C160E),
        tertiary = Color(0xFF6B5E2F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFF4E2A7),
        onTertiaryContainer = Color(0xFF231B00),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFFFF8F6),
        onBackground = Color(0xFF221A17),
        surface = Color(0xFFFFF8F6),
        onSurface = Color(0xFF221A17),
        surfaceVariant = Color(0xFFF5DED6),
        onSurfaceVariant = Color(0xFF53433E),
        outline = Color(0xFF85736D),
        outlineVariant = Color(0xFFD8C2BB),
        inverseSurface = Color(0xFF382E2B),
        inverseOnSurface = Color(0xFFFFEDE8),
        inversePrimary = Color(0xFFFFB597),
        scrim = Color(0xFF000000),
        surfaceTint = Color(0xFF8A5A44),
    )

val DarkColors: ColorScheme =
    darkColorScheme(
        primary = Color(0xFFFFB597),
        onPrimary = Color(0xFF522B19),
        primaryContainer = Color(0xFF6E412D),
        onPrimaryContainer = Color(0xFFFFDBCF),
        secondary = Color(0xFFE7BEB0),
        onSecondary = Color(0xFF442A21),
        secondaryContainer = Color(0xFF5D4036),
        onSecondaryContainer = Color(0xFFFFDBCF),
        tertiary = Color(0xFFD7C68D),
        onTertiary = Color(0xFF3A2F05),
        tertiaryContainer = Color(0xFF52461A),
        onTertiaryContainer = Color(0xFFF4E2A7),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF1A120F),
        onBackground = Color(0xFFF1DFDA),
        surface = Color(0xFF1A120F),
        onSurface = Color(0xFFF1DFDA),
        surfaceVariant = Color(0xFF53433E),
        onSurfaceVariant = Color(0xFFD8C2BB),
        outline = Color(0xFFA08D86),
        outlineVariant = Color(0xFF53433E),
        inverseSurface = Color(0xFFF1DFDA),
        inverseOnSurface = Color(0xFF382E2B),
        inversePrimary = Color(0xFF8A5A44),
        scrim = Color(0xFF000000),
        surfaceTint = Color(0xFFFFB597),
    )
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/theme/ExtendedColors.kt` (the four state colours of spec section 10 with containers; `refused` is the M3 error role):

```kotlin
package com.taldro.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * State colours beside the M3 ColorScheme (spec section 10): live `Here` and `Done` rows; trashed; unknown / elsewhere
 * (also the Linking banner and the queued chip); refused / error. State is never carried by colour alone.
 */
@Immutable
@Suppress("LongParameterList")
data class ExtendedColors(
    val live: Color,
    val onLive: Color,
    val liveContainer: Color,
    val onLiveContainer: Color,
    val trashed: Color,
    val onTrashed: Color,
    val trashedContainer: Color,
    val onTrashedContainer: Color,
    val unknown: Color,
    val onUnknown: Color,
    val unknownContainer: Color,
    val onUnknownContainer: Color,
    val refused: Color,
    val onRefused: Color,
    val refusedContainer: Color,
    val onRefusedContainer: Color,
)

val LightExtendedColors: ExtendedColors =
    ExtendedColors(
        live = Color(0xFF2E7D32),
        onLive = Color(0xFFFFFFFF),
        liveContainer = Color(0xFFC8E6C9),
        onLiveContainer = Color(0xFF0B3D10),
        trashed = Color(0xFFB26A00),
        onTrashed = Color(0xFFFFFFFF),
        trashedContainer = Color(0xFFFFE0B2),
        onTrashedContainer = Color(0xFF3E2400),
        unknown = Color(0xFF1565C0),
        onUnknown = Color(0xFFFFFFFF),
        unknownContainer = Color(0xFFD6E4FF),
        onUnknownContainer = Color(0xFF001B3D),
        refused = Color(0xFFBA1A1A),
        onRefused = Color(0xFFFFFFFF),
        refusedContainer = Color(0xFFFFDAD6),
        onRefusedContainer = Color(0xFF410002),
    )

val DarkExtendedColors: ExtendedColors =
    ExtendedColors(
        live = Color(0xFF7BD389),
        onLive = Color(0xFF003912),
        liveContainer = Color(0xFF1B5E20),
        onLiveContainer = Color(0xFFC8E6C9),
        trashed = Color(0xFFFFB95C),
        onTrashed = Color(0xFF3E2400),
        trashedContainer = Color(0xFF7A4A00),
        onTrashedContainer = Color(0xFFFFE0B2),
        unknown = Color(0xFF9FC4FF),
        onUnknown = Color(0xFF00315C),
        unknownContainer = Color(0xFF0D47A1),
        onUnknownContainer = Color(0xFFD6E4FF),
        refused = Color(0xFFFFB4AB),
        onRefused = Color(0xFF690005),
        refusedContainer = Color(0xFF93000A),
        onRefusedContainer = Color(0xFFFFDAD6),
    )

val LocalExtendedColors: ProvidableCompositionLocal<ExtendedColors> = staticCompositionLocalOf { LightExtendedColors }
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/theme/Type.kt` (M3 scale; screens sit one step above the defaults through these roles, spec 3.3 and 10):

```kotlin
package com.taldro.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

/** The Material 3 type scale. */
val TaldroTypography: Typography = Typography()

/** Item names (spec 3.3). */
val Typography.itemName: TextStyle get() = headlineSmall

/** Body copy (spec 3.3). */
val Typography.body: TextStyle get() = bodyLarge

/** The scan status line (spec 3.3). */
val Typography.scanStatus: TextStyle get() = displaySmall

/** Tags and request ids (spec section 10). */
val Typography.tagMono: TextStyle get() = bodySmall.copy(fontFamily = FontFamily.Monospace)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/theme/Theme.kt`:

```kotlin
package com.taldro.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

/** Fixed light and dark schemes following the system; dynamic colour is off by design (spec section 10). */
@Composable
fun TaldroTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val extended = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(LocalExtendedColors provides extended) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = TaldroTypography,
            content = content,
        )
    }
}

/** `MaterialTheme.extended` beside `MaterialTheme.colorScheme`. */
val MaterialTheme.extended: ExtendedColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendedColors.current
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.theme.scanStatus

/**
 * Task 1 placeholder for the armed surface (spec 4.3): the root node and, in debug builds, the `scan.state` caption
 * reading "Idle". Task 7 replaces the body with the idle mode; the two testTags keep their names.
 */
@Composable
fun ScanScreen(
    debug: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .testTag(Tags.SCAN_ROOT)
                .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Hold a tag to the back of the phone",
            style = MaterialTheme.typography.scanStatus,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        if (debug) {
            Text(
                text = "Idle",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.testTag(Tags.SCAN_STATE),
            )
        }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt`:

```kotlin
package com.taldro.app.ui

import androidx.compose.runtime.Composable
import com.taldro.app.di.AppGraph
import com.taldro.app.ui.screens.ScanScreen
import com.taldro.app.ui.theme.TaldroTheme

/**
 * The app's root composable. It sets no root semantics (spec 9.3): `MainActivity` wraps it in the one node that
 * turns testTags into resource ids. Task 3 adds the SignIn / Main graph switch and the NavHost.
 */
@Composable
fun TaldroApp(graph: AppGraph) {
    TaldroTheme {
        ScanScreen(debug = graph.debug)
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`:

```kotlin
package com.taldro.app.di

import kotlinx.coroutines.CoroutineScope

/**
 * Everything by constructor, in the order of the plan's "Shared interfaces > di" section, with no lateinit and no
 * lazy proxy. Task 1 holds the three values the shell needs; every later task inserts its parameters and properties
 * at the position that section fixes (engine: task 2; tokenStore, clock: 3; scanner, codeScanner, haptics: 5;
 * imageLoaderFactory: 6) and the order never changes afterwards.
 */
class AppGraph(
    val scope: CoroutineScope,
    val debug: Boolean,
    val forceNoIndex: Boolean,
)
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/PlatformContext.kt`:

```kotlin
package com.taldro.app.platform

import android.app.Application
import android.content.Context

/** The Context Android actuals read (spec 7.4). `TaldroApplication.onCreate` initialises it before any graph exists. */
object PlatformContext {
    @Volatile
    private var application: Application? = null

    fun init(app: Application) {
        application = app
    }

    val context: Context
        get() = checkNotNull(application) { "PlatformContext.init(application) must run before the app graph is built" }
}
```

- [ ] **Step 7: Android shell — Application, Activity, launch extras**

Create `app/androidApp/src/main/kotlin/com/taldro/app/android/Extras.kt`:

```kotlin
package com.taldro.app.android

/** What the launch intent may carry (spec 9.3). Release builds always read `Extras(null, false)`. */
data class Extras(
    val baseUrl: String?,
    val forceNoIndex: Boolean,
)
```

Create `app/androidApp/src/release/kotlin/com/taldro/app/android/LaunchExtras.kt` — the no-op reader. It lives in the `release` source set, not `main`: Android adds a build type's sources to `main` rather than replacing them, so a `main` copy beside the `debug` one would be a redeclaration (see "Plan defects found"):

```kotlin
package com.taldro.app.android

import android.content.Intent

/** Release: launch extras are never read (spec 9.1). */
@Suppress("UNUSED_PARAMETER", "UnusedParameter")
object LaunchExtras {
    private val none = Extras(baseUrl = null, forceNoIndex = false)

    fun read(intent: Intent?): Extras = none

    internal fun read(extra: (String) -> String?): Extras = none
}
```

Create `app/androidApp/src/debug/kotlin/com/taldro/app/android/LaunchExtras.kt`:

```kotlin
package com.taldro.app.android

import android.content.Intent

/**
 * Debug: `base_url` (an origin, task 3 writes it into `BaseUrl`) and `force_no_index` (`"true"` disables the tag
 * index, task 6) from the launch intent's string extras (spec 9.3). Maestro passes `launchApp` arguments this way.
 */
object LaunchExtras {
    const val BASE_URL = "base_url"
    const val FORCE_NO_INDEX = "force_no_index"

    fun read(intent: Intent?): Extras = read { key -> intent?.getStringExtra(key) }

    /** The reader over any key lookup, so the unit test needs no Intent. */
    internal fun read(extra: (String) -> String?): Extras =
        Extras(
            baseUrl = extra(BASE_URL)?.trim()?.takeIf { it.isNotEmpty() },
            forceNoIndex = extra(FORCE_NO_INDEX)?.trim() == "true",
        )
}
```

Create `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`:

```kotlin
package com.taldro.app.android

import android.app.Application
import com.taldro.app.di.AppGraph
import com.taldro.app.platform.PlatformContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class TaldroApplication : Application() {
    /** The application scope: outlives every Activity and every pipeline reset (spec 6.2). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var built: AppGraph? = null

    override fun onCreate() {
        super.onCreate()
        PlatformContext.init(this)
    }

    /**
     * Built once, on the first Activity, because `force_no_index` (and, from task 3, `base_url`) arrive with the launch
     * intent and not with the process. Later calls return the same graph whatever extras they carry.
     */
    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built ?: AppGraph(
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
            ).also { built = it }
        }
}
```

Create `app/androidApp/src/main/kotlin/com/taldro/app/android/MainActivity.kt`:

```kotlin
package com.taldro.app.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTagsAsResourceId
import androidx.compose.ui.semantics.semantics
import com.taldro.app.ui.TaldroApp

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as TaldroApplication).graph(LaunchExtras.read(intent))
        setContent {
            // The one root semantics node (spec 9.3): every testTag below becomes a resource id for Maestro's `id:`.
            Box(Modifier.semantics { testTagsAsResourceId = true }) {
                TaldroApp(graph)
            }
        }
    }
}
```

- [ ] **Step 8: Run the unit tests until green**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest
grep -ho 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/*.xml \
  androidApp/build/test-results/testDebugUnitTest/*.xml \
  androidApp/build/test-results/testReleaseUnitTest/*.xml
```

Expected: `BUILD SUCCESSFUL`, then three lines — `tests="3" skipped="0" failures="0"` (`TagsTest`), `tests="4" skipped="0" failures="0"` (debug `LaunchExtrasTest`), `tests="1" skipped="0" failures="0"` (release `LaunchExtrasTest`).

```bash
./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin
```

Expected: `BUILD SUCCESSFUL` (the smoke test compiles; it runs on the emulator in step 12).

- [ ] **Step 9: Build gates — both APKs, the manifest guard both ways, signing, the iOS compile**

Run from `app/`:

```bash
./gradlew --no-daemon :androidApp:assembleDebug :androidApp:assembleRelease
```

Expected: `BUILD SUCCESSFUL` and the line `verifyReleaseManifest: AndroidManifest.xml is clean`. Check the ids and version names with aapt2:

```bash
ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' local.properties)"   # step 1; the variable is not exported on this machine
AAPT2="$ANDROID_HOME/build-tools/36.0.0/aapt2"
for apk in androidApp/build/outputs/apk/debug/androidApp-debug.apk androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk; do
  "$AAPT2" dump badging "$apk" | grep -o "^package: name='[^']*' versionCode='[^']*' versionName='[^']*'"
done
```

Expected:

```
package: name='com.taldro.app.debug' versionCode='1000' versionName='0.1.0-debug'
package: name='com.taldro.app' versionCode='1000' versionName='0.1.0'
```

Negative test of the guard: add a debug receiver to the **main** manifest (a `src/debug` manifest would never reach the release variant), run the task, expect it to fail, revert.

```bash
python3 - <<'EOF'
from pathlib import Path
p = Path("androidApp/src/main/AndroidManifest.xml")
s = p.read_text()
receiver = '''        <receiver android:name=".DebugLeak" android:exported="true">
            <intent-filter><action android:name="com.taldro.app.debug.SCAN" /></intent-filter>
        </receiver>
    </application>'''
p.write_text(s.replace("    </application>", receiver))
EOF
./gradlew --no-daemon :androidApp:verifyReleaseManifest; echo "exit=$?"
git checkout -- androidApp/src/main/AndroidManifest.xml
./gradlew --no-daemon :androidApp:verifyReleaseManifest; echo "exit=$?"
```

Expected: the first run prints `Release manifest <path>/androidApp/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml contains debug-only entries: [com.taldro.app.debug.SCAN]`, `BUILD FAILED`, `exit=1`; the second run prints `verifyReleaseManifest: AndroidManifest.xml is clean`, `exit=0`.

Signing path with a throwaway keystore (never committed; `*.jks` is gitignored and the file is deleted at the end):

```bash
ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' local.properties)"   # step 1; the variable is not exported on this machine
KS="${TMPDIR:-/tmp}/taldro-task1-throwaway.jks"
keytool -genkeypair -keystore "$KS" -storepass throwaway -keypass throwaway -alias taldro \
  -dname "CN=taldro throwaway" -keyalg RSA -keysize 2048 -validity 1
ANDROID_KEYSTORE_B64="$(base64 -w0 "$KS")" ANDROID_KEYSTORE_PASS=throwaway ANDROID_KEY_ALIAS=taldro ANDROID_KEY_PASS=throwaway \
  ./gradlew --no-daemon :androidApp:assembleRelease
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs androidApp/build/outputs/apk/release/androidApp-release.apk | head -1
rm -f "$KS"
```

Expected: `androidApp-release.apk` (no `-unsigned`) exists and `apksigner` prints `Signer #1 certificate DN: CN=taldro throwaway`.

The iOS seam (spec 7.5; the first run downloads the Kotlin/Native distribution and the iOS platform libraries into `~/.konan`):

```bash
./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata
ls shared/build/classes/kotlin/iosArm64/main/klib/
```

Expected: `BUILD SUCCESSFUL`; `shared.klib`. A JVM-only API in `commonMain` fails this task from now on.

- [ ] **Step 10: Lint and commit the shell**

Run from `app/`:

```bash
./gradlew --no-daemon ktlintFormat ktlintCheck detekt
git status --short
```

Expected: `BUILD SUCCESSFUL`; `git status --short` lists only files from this task (`ktlintFormat` may rewrite wrapping in them). Commit:

```bash
cd ..
git add app/
git commit -m "feat(app): app shell with theme, scan placeholder, launch extras and release manifest guard"
```

- [ ] **Step 11: Runner skeleton, mise tasks, ktlint hook, env example**

Create `app/e2e/lib.sh`:

```bash
#!/usr/bin/env bash
# Shared helpers for app/e2e/run.sh: SDK paths, the taldro-e2e AVD, the emulator and the virtual-scene poster.
# Sourced by run.sh, never executed. Functions report through `log` and fail through `die`; run.sh sets OUT_DIR.

AVD_NAME="taldro-e2e"
EMULATOR_PORT=5554
export ANDROID_SERIAL="emulator-${EMULATOR_PORT}"
SYSTEM_IMAGE="system-images;android-36;google_apis_playstore;x86_64"
BOOT_TIMEOUT_S=300

log() { printf '[e2e] %s\n' "$*" >&2; }
die() { log "error: $*"; exit 1; }

sdk_root() {
  if [ -n "${ANDROID_HOME:-}" ]; then
    printf '%s' "$ANDROID_HOME"
  elif [ -n "${ANDROID_SDK_ROOT:-}" ]; then
    printf '%s' "$ANDROID_SDK_ROOT"
  else
    printf '%s' "$HOME/Android/Sdk"
  fi
}

# Resolves the SDK binaries once; exports ANDROID_HOME for Gradle.
ensure_sdk() {
  SDK="$(sdk_root)"
  EMULATOR_BIN="$SDK/emulator/emulator"
  ADB="$SDK/platform-tools/adb"
  AVDMANAGER="$SDK/cmdline-tools/latest/bin/avdmanager"
  [ -x "$EMULATOR_BIN" ] || die "emulator not found at $EMULATOR_BIN (set ANDROID_HOME)"
  [ -x "$ADB" ] || die "adb not found at $ADB"
  [ -x "$AVDMANAGER" ] || die "avdmanager not found at $AVDMANAGER (install cmdline-tools;latest)"
  export ANDROID_HOME="$SDK"
}

ensure_avd() {
  if "$AVDMANAGER" list avd 2>/dev/null | grep -q "Name: ${AVD_NAME}\$"; then
    return 0
  fi
  die "AVD ${AVD_NAME} does not exist. Create it once:
  echo no | \"$AVDMANAGER\" create avd -n ${AVD_NAME} -k \"${SYSTEM_IMAGE}\" -d pixel_6"
}

emulator_running() {
  "$ADB" -s "$ANDROID_SERIAL" get-state >/dev/null 2>&1
}

booted() {
  [ "$("$ADB" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]
}

# Boots the AVD headless with the arguments the delivery design fixes (section 7) and the poster, when one is set.
boot_emulator() {
  local args=(-avd "$AVD_NAME" -port "$EMULATOR_PORT" -no-window -no-audio -no-boot-anim
              -gpu swiftshader_indirect -camera-back virtualscene)
  if [ -n "${TALDRO_SCENE_IMAGE:-}" ]; then
    args+=(-virtualscene-poster "wall=${TALDRO_SCENE_IMAGE}" -virtualscene-poster "table=${TALDRO_SCENE_IMAGE}")
  fi
  mkdir -p "$OUT_DIR"
  log "booting ${AVD_NAME} headless (log: $OUT_DIR/emulator.log)"
  nohup "$EMULATOR_BIN" "${args[@]}" >"$OUT_DIR/emulator.log" 2>&1 &
  echo $! >"$OUT_DIR/emulator.pid"
}

wait_for_boot() {
  local waited=0
  "$ADB" start-server >/dev/null
  until booted; do
    sleep 5
    waited=$((waited + 5))
    [ "$waited" -lt "$BOOT_TIMEOUT_S" ] || die "emulator did not boot within ${BOOT_TIMEOUT_S}s (see $OUT_DIR/emulator.log)"
  done
  "$ADB" -s "$ANDROID_SERIAL" shell input keyevent 82 >/dev/null 2>&1 || true
  log "emulator ${ANDROID_SERIAL} booted after ${waited}s"
}

ensure_emulator() {
  if emulator_running && booted; then
    log "emulator ${ANDROID_SERIAL} already running"
  else
    boot_emulator
    wait_for_boot
  fi
}

kill_emulator() {
  "$ADB" -s "$ANDROID_SERIAL" emu kill >/dev/null 2>&1 || true
  local waited=0
  while emulator_running; do
    sleep 2
    waited=$((waited + 2))
    if [ "$waited" -ge 60 ]; then
      log "emulator did not stop within 60s; killing the process"
      pkill -f "qemu-system.*${AVD_NAME}" || true
      break
    fi
  done
}

# set_scene_image <png>: the QR poster the virtual scene shows (delivery design section 7; flow 09, task 12).
# The emulator takes posters on its command line only (-virtualscene-poster <name>=<file>; names wall and table),
# so a running emulator that was booted with a different poster is restarted. Fallback if this stops working:
# v4l2loopback fed by ffmpeg with `-camera-back webcam0`, implemented in this function and nowhere else.
set_scene_image() {
  local image="$1"
  [ -f "$image" ] || die "scene image not found: $image"
  image="$(readlink -f "$image")"
  if [ "${TALDRO_SCENE_IMAGE:-}" != "$image" ]; then
    export TALDRO_SCENE_IMAGE="$image"
    if emulator_running; then
      log "restarting the emulator with poster $image"
      kill_emulator
      boot_emulator
      wait_for_boot
    fi
  fi
}
```

Create `app/e2e/run.sh` (steps 1, 2 and 6 of spec 9.5; `--flows` and `--skip-build` parsed now, used by the steps task 3 adds):

```bash
#!/usr/bin/env bash
# The end-to-end runner (spec 9.5), invoked by `mise run app:e2e`.
#   app/e2e/run.sh [--flows 04,07] [--skip-build]
# Task 1: step 1 (emulator), step 2 (install + instrumented tests), step 6 (collect).
# Task 3 adds steps 3-5 and 7 (seeding, Maestro passes, teardown); task 14 completes the report.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
E2E_DIR="$ROOT/app/e2e"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"

FLOWS=""
SKIP_BUILD=0

usage() {
  cat <<'EOF'
usage: app/e2e/run.sh [--flows LIST] [--skip-build]
  --flows LIST   comma-separated flow numbers for pass 1 (e.g. 04,07); default: every flow
  --skip-build   reuse the installed debug APK: skip Gradle (install and instrumented tests)
Environment: TALDRO_E2E_BASE_URL, TALDRO_E2E_SEED_TOKEN (from .env.e2e; required from task 3),
             RUN_ID (default: UTC timestamp). Output: app/e2e/out/<RUN_ID>/
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --flows) FLOWS="$2"; shift 2 ;;
    --flows=*) FLOWS="${1#--flows=}"; shift ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) usage; die "unknown argument: $1" ;;
  esac
done

if [ -f "$ROOT/.env.e2e" ]; then
  set -a
  # shellcheck disable=SC1091
  . "$ROOT/.env.e2e"
  set +a
fi

RUN_ID="${RUN_ID:-$(date -u +%Y%m%dT%H%M%SZ)}"
export RUN_ID
OUT_DIR="$E2E_DIR/out/$RUN_ID"
mkdir -p "$OUT_DIR"
log "run $RUN_ID (flows: ${FLOWS:-all}, skip-build: $SKIP_BUILD) -> $OUT_DIR"

STATUS=0

# 1. Emulator
ensure_sdk
ensure_avd
ensure_emulator

# 2. Build, install, instrumented tests (SmokeTest; TestTagAuditTest from task 14)
if [ "$SKIP_BUILD" -eq 0 ]; then
  log "step 2: installDebug + connectedDebugAndroidTest on $ANDROID_SERIAL"
  (cd "$ROOT/app" && ./gradlew --no-daemon :androidApp:installDebug :androidApp:connectedDebugAndroidTest) || STATUS=$?
else
  log "step 2 skipped (--skip-build)"
fi

# 6. Collect
log "step 6: collecting logcat and the instrumented test report"
"$ADB" -s "$ANDROID_SERIAL" logcat -d >"$OUT_DIR/logcat.txt" || true
if [ -d "$ROOT/app/androidApp/build/reports/androidTests/connected" ]; then
  mkdir -p "$OUT_DIR/instrumented"
  cp -r "$ROOT/app/androidApp/build/reports/androidTests/connected/." "$OUT_DIR/instrumented/"
fi

if [ "$STATUS" -eq 0 ]; then
  log "run $RUN_ID: OK (instrumented tests green; Maestro passes arrive with task 3)"
else
  log "run $RUN_ID: FAILED (exit $STATUS); everything left in place, see $OUT_DIR"
fi
exit "$STATUS"
```

```bash
chmod +x app/e2e/run.sh
printf 'out/\nqr/\n' > app/e2e/.gitignore
```

Create `.env.e2e.example` at the repository root. Delivery task 7 creates the same file with the first three lines; if that PR merged first, keep its lines and append the `RUN_ID` block:

```
# Copy to .env.e2e (gitignored). The seed token is in Bitwarden: "taldro staging seed owner" (AI Access collection).
TALDRO_E2E_BASE_URL=https://staging.api.taldro.com
TALDRO_E2E_SEED_TOKEN=
# Optional. Names one run: inventories e2e-<RUN_ID>*, the poster qr/<RUN_ID>.png, app/e2e/out/<RUN_ID>/.
# Default: the UTC timestamp at start, e.g. 20260911T140000Z.
#RUN_ID=
```

Edit `.mise.toml` (the tool pins were added in step 1). Add `ANDROID_HOME` to the existing `[env]` section, beside `_.file = ".env"`, so `mise run app:build|test|lint` and `mise run check` carry the SDK root even in a clone where nobody has written `app/local.properties` yet (and so `$ANDROID_HOME` resolves in a mise-activated shell). The `default` filter leaves an already-exported value alone, so a CI runner that sets its own `ANDROID_HOME` keeps it (verified on mise 2026.4.1):

```toml
ANDROID_HOME = "{{ env.ANDROID_HOME | default(value=env.HOME ~ '/Android/Sdk') }}"
```

Add these tasks after `[tasks."api:fuzz"]`:

```toml
[tasks."app:build"]
description = "Assemble the debug APK"
dir = "app"
run = "./gradlew --no-daemon :androidApp:assembleDebug"

[tasks."app:test"]
description = "App unit tests: commonTest and Robolectric run as Android local unit tests"
dir = "app"
run = "./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest"

[tasks."app:lint"]
description = "ktlint, detekt, the release manifest guard and the iOS compile of commonMain"
dir = "app"
run = "./gradlew --no-daemon ktlintCheck detekt :androidApp:verifyReleaseManifest :shared:compileCommonMainKotlinMetadata"

[tasks."app:e2e"]
description = "Emulator runner: boot taldro-e2e, install, instrumented tests, Maestro flows (app/e2e/run.sh --help)"
run = "app/e2e/run.sh"
```

Change `[tasks.check]` to:

```toml
[tasks.check]
description = "Everything CI runs, except the emulator"
depends = ["api:lint", "api:openapi:check", "api:test", "api:fuzz", "chart:lint", "workflows:lint", "app:lint", "app:test", "app:build"]
```

Edit `lefthook.yml`. Under `pre-commit.jobs` add, after `rustfmt` (the ktlint CLI mise pinned in step 1 reads `app/.editorconfig` for the file it checks):

```yaml
    - name: ktlint
      glob: "app/**/*.{kt,kts}"
      exclude: "app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/"
      run: ktlint {staged_files}
```

Verify the tooling:

```bash
lefthook install
mise exec -- sh -c 'echo ANDROID_HOME=$ANDROID_HOME'
mise run app:test && mise run app:lint && mise run app:build
```

Expected: `ANDROID_HOME=/home/schaurian/Android/Sdk`, then every task ending with `BUILD SUCCESSFUL`. Commit the runner as an app change and the tooling with the delivery plan's scope:

```bash
git add app/e2e
git commit -m "chore(app): e2e runner skeleton with emulator helpers"
git add .env.e2e.example .mise.toml lefthook.yml
git commit -m "chore: app toolchain pins, mise tasks, ktlint hook and e2e env example"
```

- [ ] **Step 12: The smoke test through the runner on `taldro-e2e`**

```bash
app/e2e/run.sh
```

Expected console, with Gradle's own output between the second and third `[e2e]` lines (the run id and boot time are yours; the path is the worktree's):

```
[e2e] run 20260911T140000Z (flows: all, skip-build: 0) -> /home/schaurian/Sync/code/taldro/.claude/worktrees/app-01-gradle-skeleton/app/e2e/out/20260911T140000Z
[e2e] booting taldro-e2e headless (log: /home/schaurian/Sync/code/taldro/.claude/worktrees/app-01-gradle-skeleton/app/e2e/out/20260911T140000Z/emulator.log)
[e2e] emulator emulator-5554 booted after 45s
[e2e] step 2: installDebug + connectedDebugAndroidTest on emulator-5554
[e2e] step 6: collecting logcat and the instrumented test report
[e2e] run 20260911T140000Z: OK (instrumented tests green; Maestro passes arrive with task 3)
```

Verify the report and the resource ids Maestro will select by:

```bash
# `adb` is not on PATH (no ANDROID_HOME on this machine); address it through the SDK root step 1 wrote.
ADB="$(sed -n 's/^sdk\.dir=//p' app/local.properties)/platform-tools/adb"
ls app/e2e/out/*/
grep -ho 'tests="[0-9]*" failures="[0-9]*"' app/androidApp/build/outputs/androidTest-results/connected/debug/*.xml
"$ADB" -s emulator-5554 shell am start -n com.taldro.app.debug/com.taldro.app.android.MainActivity
sleep 3
"$ADB" -s emulator-5554 shell uiautomator dump /sdcard/ui.xml >/dev/null
"$ADB" -s emulator-5554 shell cat /sdcard/ui.xml | grep -o 'resource-id="scan\.[a-z]*"' | sort -u
```

Expected:

```
emulator.log  emulator.pid  instrumented  logcat.txt
tests="1" failures="0"
resource-id="scan.root"
resource-id="scan.state"
```

`emulator.log` and `emulator.pid` exist because this run booted the AVD; a run that finds it already booted writes only `instrumented` and `logcat.txt`. The two resource ids are the root semantics node of step 7 doing its job. Run it a second time:

```bash
app/e2e/run.sh --skip-build
```

Expected: the `[e2e] step 2 skipped (--skip-build)` line and the run ending `OK`.

- [ ] **Step 13: CI `app` job, release-please extra-file, release APK job**

In `.github/workflows/ci.yml` add this job after the last job in the file (SHAs resolved with `gh api repos/<owner>/<repo>/git/ref/tags/<tag> --jq .object.sha` on 2026-09-11, dereferenced once more for the annotated `gradle/actions` tag; `checkout` and `upload-artifact` reuse the pins already in the file):

```yaml
  app:
    runs-on: arc-runner-taldro
    # ~10 minutes with warm Gradle and Kotlin/Native caches; the headroom is for cold ones.
    timeout-minutes: 40
    permissions:
      contents: read
    env:
      GRADLE_OPTS: -Dorg.gradle.workers.max=2
    defaults:
      run:
        working-directory: app
    steps:
      - uses: actions/checkout@fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09 # v5.1.0
        with:
          persist-credentials: false
      - uses: actions/setup-java@de7274f081f381c8f8158605e0321c36c376e2e6 # v6.0.1
        with:
          distribution: temurin
          java-version: "21"
      - uses: android-actions/setup-android@40fd30fb8d7440372e1316f5d1809ec01dcd3699 # v4.0.1
        with:
          packages: "platforms;android-36 build-tools;36.0.0 platform-tools"
          log-accepted-android-sdk-licenses: false
      - uses: gradle/actions/setup-gradle@9c971963bec38e04b3d30dcc455b5382be2fdbfb # v6.3.0
        with:
          cache-read-only: ${{ github.ref != 'refs/heads/main' }}
      # The Kotlin/Native distribution and the iOS platform libraries for the leak check below live outside the Gradle cache.
      - uses: actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0
        with:
          path: ~/.konan
          key: konan-${{ runner.os }}-${{ hashFiles('app/gradle/libs.versions.toml') }}
      - name: ktlint and detekt
        run: ./gradlew --no-daemon ktlintCheck detekt
      - name: Unit tests
        run: ./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest
      - name: commonMain compiles for iOS (spec 7.5)
        run: ./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata
      - name: Debug APK and release manifest guard
        run: ./gradlew --no-daemon :androidApp:assembleDebug :androidApp:verifyReleaseManifest
      # Same quota caveat as api-coverage: the build is the gate, the APK a convenience.
      - uses: actions/upload-artifact@330a01c490aca151604b8cf639adc76d48f6c5d4 # v5.0.0
        continue-on-error: true
        with:
          name: taldro-debug-apk
          path: app/androidApp/build/outputs/apk/debug/androidApp-debug.apk
          if-no-files-found: error
          retention-days: 7
```

`app/local.properties` is gitignored and so does not exist on the runner; `android-actions/setup-android` exports `ANDROID_HOME` and `ANDROID_SDK_ROOT`, the other half of AGP's SDK lookup, so the job needs no `sdk.dir` of its own. It also runs `./gradlew` directly rather than through mise, so the `[env]` entry of step 11 does not apply here either way.

Task 2 inserts the client freshness step between "ktlint and detekt" and "Unit tests".

release-please: the catalog line `taldro = "0.1.0" # x-release-please-version` (step 2) is the marker the generic updater rewrites. The config file belongs to delivery task 5:

```bash
test -f release-please-config.json && test -f .github/workflows/release.yml && echo present || echo absent
```

When `present`, add to `packages["."]["extra-files"]` in `release-please-config.json`:

```json
        { "type": "generic", "path": "app/gradle/libs.versions.toml" }
```

and add this job to `.github/workflows/release.yml` after `publish` (it reuses the pins above and the four secrets of the delivery design, section 3):

```yaml
  apk:
    needs: release-please
    if: needs.release-please.outputs.release_created == 'true'
    runs-on: arc-runner-taldro
    timeout-minutes: 30
    permissions:
      contents: write
    defaults:
      run:
        working-directory: app
    steps:
      - uses: actions/checkout@fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09 # v5.1.0
        with:
          ref: ${{ needs.release-please.outputs.tag_name }}
          persist-credentials: false
      - uses: actions/setup-java@de7274f081f381c8f8158605e0321c36c376e2e6 # v6.0.1
        with:
          distribution: temurin
          java-version: "21"
      - uses: android-actions/setup-android@40fd30fb8d7440372e1316f5d1809ec01dcd3699 # v4.0.1
        with:
          packages: "platforms;android-36 build-tools;36.0.0 platform-tools"
          log-accepted-android-sdk-licenses: false
      - uses: gradle/actions/setup-gradle@9c971963bec38e04b3d30dcc455b5382be2fdbfb # v6.3.0
        with:
          cache-read-only: true
      - name: Build the signed release APK
        run: ./gradlew --no-daemon :androidApp:assembleRelease
        env:
          ANDROID_KEYSTORE_B64: ${{ secrets.ANDROID_KEYSTORE_B64 }}
          ANDROID_KEYSTORE_PASS: ${{ secrets.ANDROID_KEYSTORE_PASS }}
          ANDROID_KEY_ALIAS: ${{ secrets.ANDROID_KEY_ALIAS }}
          ANDROID_KEY_PASS: ${{ secrets.ANDROID_KEY_PASS }}
      - name: Attach to the release
        run: |
          cp androidApp/build/outputs/apk/release/androidApp-release.apk "taldro-${VERSION}.apk"
          gh release upload "$TAG" "taldro-${VERSION}.apk" --clobber
        env:
          GH_TOKEN: ${{ secrets.GITHUB_TOKEN }}
          VERSION: ${{ needs.release-please.outputs.version }}
          TAG: ${{ needs.release-please.outputs.tag_name }}
```

The keystore the `apk` job signs with is generated once, in the same PR, stored in Bitwarden and the four GitHub secrets (delivery design section 3 fixes the names; the delivery plan left the generation to this plan):

```bash
KS="${TMPDIR:-/tmp}/taldro-release.jks"
KS_PASS="$(openssl rand -base64 24)"
keytool -genkeypair -keystore "$KS" -storepass "$KS_PASS" -keypass "$KS_PASS" -alias taldro \
  -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=taldro"
KS_B64="$(base64 -w0 "$KS")"
export KS_PASS KS_B64
bw get template item | python3 -c '
import json, os, sys
item = json.load(sys.stdin)
item.update({
    "organizationId": "<org-id>",
    "collectionIds": ["<collection-id>"],
    "type": 1,
    "name": "taldro release keystore",
    "notes": "Android release signing for app/androidApp (alias taldro, RSA 4096, valid 30 years). "
             "GitHub secrets on schaurian/taldro: ANDROID_KEYSTORE_B64 (the keystore_b64 field), "
             "ANDROID_KEYSTORE_PASS and ANDROID_KEY_PASS (this password), ANDROID_KEY_ALIAS (taldro).",
    "login": {"username": "taldro", "password": os.environ["KS_PASS"]},
    "fields": [{"name": "keystore_b64", "value": os.environ["KS_B64"], "type": 1}],
})
print(json.dumps(item))' | bw encode | bw create item >/dev/null
bw get item "taldro release keystore" | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["organizationId"], d["collectionIds"], d["login"]["username"])'
gh secret set ANDROID_KEYSTORE_B64 --repo schaurian/taldro --body "$KS_B64"
gh secret set ANDROID_KEYSTORE_PASS --repo schaurian/taldro --body "$KS_PASS"
gh secret set ANDROID_KEY_ALIAS --repo schaurian/taldro --body taldro
gh secret set ANDROID_KEY_PASS --repo schaurian/taldro --body "$KS_PASS"
gh secret list --repo schaurian/taldro | grep ANDROID_
rm -f "$KS"; unset KS_PASS KS_B64
```

Expected: `<org-id> ['<collection-id>'] taldro`, then the four `ANDROID_*` secrets listed. Bitwarden is the source of truth for the keystore from here on.

When `absent`, the two edits and the keystore block above are applied unchanged in the first app PR after delivery task 5 merges; say so in the PR's "Left out".

Lint the workflows and commit the tooling with the delivery plan's scopes:

```bash
mise run --skip-tools workflows:lint
git add .github/workflows/ci.yml
git commit -m "ci: app job with ktlint, detekt, unit tests, the iOS compile and the debug APK"
```

Expected: `actionlint` and `zizmor --min-severity medium` print nothing. When the delivery files were `present` and edited:

```bash
git add release-please-config.json .github/workflows/release.yml
git commit -m "ci: release-please bumps the app catalog; signed APK attached to releases"
```

- [ ] **Step 14: Gate**

The gate of the task index, executed and pasted into the PR description:

```bash
cd app
./gradlew --no-daemon :androidApp:assembleDebug :androidApp:assembleRelease
```

Expected: `BUILD SUCCESSFUL` with `verifyReleaseManifest: AndroidManifest.xml is clean`. Then the negative run of step 9 again (receiver added: `BUILD FAILED` with `[com.taldro.app.debug.SCAN]`; manifest reverted: clean), then:

```bash
./gradlew --no-daemon ktlintCheck detekt :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest :shared:compileCommonMainKotlinMetadata
cd ..
app/e2e/run.sh
```

Expected: `BUILD SUCCESSFUL`; `[e2e] run <RUN_ID>: OK (instrumented tests green; Maestro passes arrive with task 3)` with `tests="1" failures="0"` in the connected results. Open the PR; the `app` job must be green on it:

```bash
git push -u origin app-01-gradle-skeleton
RUN_ID_DONE="$(ls app/e2e/out | tail -1)"
gh pr create --title "chore(app): gradle skeleton, app shell, runner skeleton" --body-file - <<EOF
## What
Task 1 of docs/superpowers/plans/2026-09-11-taldro-app: Gradle skeleton (catalog with every version of spec section 2, \`shared\` with Android + iOS targets and Compose, \`androidApp\` with ids, minSdk 28, signing from ANDROID_*, \`verifyReleaseManifest\`), manifest, TaldroApplication, MainActivity with the root semantics node, LaunchExtras (release no-op, debug reader), TaldroApp, theme, ScanScreen placeholder (\`scan.root\`, \`scan.state\` = \`Idle\`), ktlint + detekt, SmokeTest v1, \`app/e2e/run.sh\` steps 1, 2, 6 with \`--flows\`/\`--skip-build\`, \`lib.sh\`, mise tasks, ktlint hook, CI \`app\` job.

## Verified
- \`./gradlew --no-daemon :androidApp:assembleDebug :androidApp:assembleRelease\` — BUILD SUCCESSFUL; ids \`com.taldro.app.debug\` 0.1.0-debug / \`com.taldro.app\` 0.1.0 (aapt2)
- \`verifyReleaseManifest\` clean on release; fails with \`[com.taldro.app.debug.SCAN]\` on a deliberately added receiver
- unit tests: shared 3, androidApp debug 4, release 1 — 0 failures; \`compileCommonMainKotlinMetadata\` BUILD SUCCESSFUL; release APK signed with a throwaway keystore and verified by apksigner
- \`app/e2e/run.sh\` RUN_ID ${RUN_ID_DONE}: SmokeTest 1 test, 0 failures on \`taldro-e2e\`; \`scan.root\` / \`scan.state\` visible as resource ids
- CI \`app\` job: green on this PR (\`gh pr checks\`)

## Left out
Steps 3–5 and 7 of the runner (task 3), the generated client and \`app:client:check\` (task 2), the debug injector and manifest (task 5). The release-please extra-file, the \`apk\` release job and the keystore secrets wait for delivery task 5 when \`release-please-config.json\` and \`release.yml\` were absent. The physical NFC read path is untested (no phone).

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks --watch
```

Expected: `gh pr checks` ends with `app` passing beside the existing jobs (`pr-title`, `workflows`, `api` and whatever the delivery plan has added). The task is done when the `app` job is green on the PR.

## Plan defects found

1. **`LaunchExtras.kt` placement.** Spec sections 8 and 13 and the README file structure put the no-op reader in `androidApp/src/main/kotlin/com/taldro/app/android/LaunchExtras.kt` and the debug reader in `src/debug/kotlin/com/taldro/app/android/debug/LaunchExtras.kt`, while the README's shared-interfaces block says both carry the same signature in package `com.taldro.app.android`. Neither works as written: Android adds a build type's sources to `main` (it does not replace them), so a `main` object plus a same-package `debug` object is a redeclaration in the debug variant, and a `debug`-package object would not be the symbol `MainActivity` in `main` compiles against. This task puts `Extras` in `main`, and `LaunchExtras` in `src/release` and `src/debug`, both in `com.taldro.app.android`. The README's two lines should be corrected to that.
2. **`AppGraph` constructor.** The README's `di` block gives the constructor with `HttpClientEngine`, `TokenStore`, `TagScanner`, `CodeScanner`, `Haptics`, `AppClock` and `(TaldroClient) -> ImageLoader`, none of which exists in task 1. This task declares `AppGraph(scope, debug, forceNoIndex)`; tasks 2, 3, 5 and 6 insert their parameters at the README's positions. The README should say the constructor grows the way its property list does.
3. **`.env.e2e.example` "exists from the delivery plan".** It is created by delivery task 7, which is not on `main` (the delivery worktree is at task 3 on 2026-09-11); this task creates the file with delivery task 7's content plus `RUN_ID`, so that task will find it present and only needs to confirm it.
4. **release-please extra-file and the release APK job.** Both live in files delivery task 5 creates (`release-please-config.json`, `.github/workflows/release.yml`), not yet on `main`. The catalog marker and the Gradle signing land unconditionally here; the two edits and the keystore secrets are written above in full and applied only when the files exist, otherwise they go into the first app PR after delivery task 5 merges. The README's file-structure lines for those two files should name that ordering.
5. **`app:test` versus the release unit test.** The README fixes `app:test` as `:shared:testDebugUnitTest :androidApp:testDebugUnitTest`; the release-variant `LaunchExtrasTest` needs `:androidApp:testReleaseUnitTest`, which this task runs in the CI job and in the gate but does not add to the mise task, to keep the README's definition.
6. **The iOS compile has no home in the README.** The Global Constraints ("Seams") and spec 7.5 want a JVM-only API in `commonMain` to fail compilation from task 1, but the README's CI `app` job list ("ktlint, detekt, client freshness, unit tests, `assembleDebug`") never compiles an iOS target and no mise task or hook does either. This task runs `:shared:compileCommonMainKotlinMetadata` in the CI job, in `app:lint` and in the gate; the README's CI line should include it.
7. **`navigation-testing` does not exist for Compose Multiplatform.** The README's task 11 `NavigatorTest` runs "over a `TestNavHostController`", which needs a navigation-testing artifact; `org.jetbrains.androidx.navigation:navigation-testing` is not published at any version (checked on Maven Central 2026-09-11), only `androidx.navigation:navigation-testing` (2.9.8 on Google Maven) is. The catalog therefore carries no such alias; task 11 must add the androidx one (it can only run as an Android local unit test) or test `Navigator` without the controller.
