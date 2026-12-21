import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // The generated models type every timestamp as `kotlinx.datetime.Instant`, which kotlinx-datetime 0.7 turned
    // into a typealias for the still-experimental `kotlin.time.Instant` (stable in Kotlin 2.3). Without this the
    // generated client does not compile at all; the alternative, generating timestamps as `String`, would push the
    // parsing into every caller. Task 2 spike finding, spec 11.6.
    // `advanceUntilIdle` (kotlinx-coroutines-test 1.10.2) and `Dispatchers.Default.limitedParallelism` are
    // @ExperimentalCoroutinesApi there; AppGraph.stateDispatcher and every test that drives the scheduler need
    // them, so the opt-in is module-wide and no file carries an annotation of its own (task 4).
    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
        optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")
    }

    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    // Declared from task 1 (spec 7.5): commonMain compiles for iOS. From the iOS port these targets also
    // LINK, which is the one thing that needs a Mac; the klibs still build on any host.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            // `shared`: the Swift shell names exactly one symbol out of it, MainViewControllerKt.MainViewController().
            baseName = "shared"
            // Static, as the Compose Multiplatform template ships: the skiko and cinterop archives are merged
            // into the framework, so the Xcode target needs no extra linker flags and no embed-and-sign phase.
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            // `api`, not `implementation`: TaldroTheme's Shapes and MaterialTheme.extended are part of this module's
            // public surface, and androidApp's instrumented tests read MaterialTheme.shapes through it.
            api(compose.material3)
            implementation(compose.ui)
            // ByteArray.decodeToImageBitmap() renders the just-captured JPEG before it is uploaded (task 12).
            implementation(compose.components.resources)
            // BackHandler for Android too: compose.ui's Android variant is Google's, which has none.
            implementation(libs.compose.ui.backhandler)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            // ktor-client-core, content-negotiation, serialization-kotlinx-json, logging: the generated client
            // and TaldroClient both need them, and androidApp names HttpClientEngine.
            api(libs.bundles.ktor.client)
            implementation(libs.navigation.compose)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.datastore.preferences.core)
            // `api`, not `implementation`: Coil types stand in shared's public API (AppGraph.images, the
            // imageLoaderFactory parameter, imageLoader(...) and ImageRefMapper), and :androidApp depends on
            // this module as `implementation(project(":shared"))`, which exposes only its `api` dependencies.
            api(libs.bundles.coil)
            // The label QR (spec "Android"): pure Kotlin, MIT, kotlin-stdlib its only dependency, with
            // klibs for androidTarget and both iOS targets. `io.github.alexzhirkevich:qrose` was the other
            // candidate and is not used: its `qrose-core` POM pulls org.jetbrains.compose.ui 1.6.0, three
            // minors behind the 1.9.0 this module builds against, for a Painter this app does not want — it
            // draws the matrix itself.
            implementation(libs.qrcode.kotlin)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.datastore.preferences)
            // ComponentActivity for NfcTagScanner's activity provider (spec 7.1);
            // task 12 reuses it for the camera launchers.
            implementation(libs.androidx.activity.compose)
            // Dispatchers.Main: NfcTagScanner touches the NfcAdapter on the main thread.
            implementation(libs.kotlinx.coroutines.android)
            // The camera (task 12): CameraX preview, analysis and ImageCapture, zxing decoding on the device (no
            // Google ML Kit: nothing about a scan reaches Google), and the AndroidX ExifInterface
            // compressForUpload reads the capture's orientation with.
            implementation(libs.bundles.camerax)
            implementation(libs.zxing.core)
            implementation(libs.androidx.exifinterface)
        }
        iosMain.dependencies {
            // The engine `httpEngine()` answers with. NSURLSession under the hood, so it honours the
            // system proxy and App Transport Security the way the OkHttp actual honours Android's.
            implementation(libs.ktor.client.darwin)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            implementation(libs.ktor.client.mock)
        }
        androidUnitTest.dependencies {
            implementation(libs.junit)
            // QrMatrixTest decodes what the encoder produced with a DIFFERENT library, so neither side of the
            // test is checked against its own output.
            implementation(libs.zxing.core)
            implementation(libs.robolectric)
            implementation(libs.androidx.test.core.ktx)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

compose.resources {
    packageOfResClass = "com.taldro.app.brand.resources"
}

android {
    namespace = "com.taldro.app"
    compileSdk =
        libs.versions.android.compileSdk
            .get()
            .toInt()
    // compose 1.13 (androidx) declares minCompileSdk 37.1 in its AAR metadata.
    compileSdkMinor =
        libs.versions.android.compileSdkMinor
            .get()
            .toInt()
    defaultConfig {
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}
