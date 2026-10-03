import com.android.build.api.artifact.SingleArtifact
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Base64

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
    compileSdk =
        libs.versions.android.compileSdk
            .get()
            .toInt()

    defaultConfig {
        applicationId = "com.taldro.app"
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.android.targetSdk
                .get()
                .toInt()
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

    // The Compose screen tests run on the JVM under Robolectric (issue #230), in `testDebugUnitTest` beside the
    // plain unit tests; the emulator keeps only what needs a device. `sharedTest` holds the fixtures both halves
    // compose over. NATIVE graphics so `captureToImage()` and every pixel assertion see real rendering.
    sourceSets {
        getByName("androidTest").kotlin.srcDir("src/sharedTest/kotlin")
        getByName("testDebug").kotlin.srcDir("src/sharedTest/kotlin")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            // Each fork holds its own Robolectric runtime (~1 GB); two keeps the w0 build slice under its cap.
            it.maxParallelForks = 2
            it.maxHeapSize = "2g"
        }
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
    // The Robolectric screen tests (src/testDebug): debug only, because `ui-test-manifest` -- which declares the
    // ComponentActivity `createComposeRule()` launches -- is a debugImplementation.
    testDebugImplementation(libs.robolectric)
    testDebugImplementation(libs.androidx.compose.ui.test.junit4)
    testDebugImplementation(libs.androidx.test.core.ktx)
    testDebugImplementation(libs.navigation.compose)
    testDebugImplementation(libs.lifecycle.viewmodel.compose)
    // #377: the receipt samples in src/sharedTest build purchases and answers, whose dates are `LocalDate`s;
    // `:shared` takes kotlinx-datetime as `implementation`, so it is not on a consumer's compile classpath.
    testDebugImplementation(libs.kotlinx.datetime)
    androidTestImplementation(libs.kotlinx.datetime)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.core.ktx)
    // GraphScopeTest composes NavHosts whose destinations hold view models, the way TaldroApp's graph hosts do.
    androidTestImplementation(libs.navigation.compose)
    androidTestImplementation(libs.lifecycle.viewmodel.compose)
    // SmokeApi's canned engine: no earlier task puts ktor-client-mock on the instrumented configuration.
    androidTestImplementation(libs.ktor.client.mock)
    // MlKitAllFormatsTest ENCODES with zxing and decodes with ML Kit, so neither side of the test is
    // checked against its own output. The decoder itself has to be on this configuration too: `:shared`
    // takes ML Kit as `implementation`, so it is not on a consumer's compile classpath.
    androidTestImplementation(libs.zxing.core)
    androidTestImplementation(libs.mlkit.barcode.scanning)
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
