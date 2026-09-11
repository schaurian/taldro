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

// `asProvider()`: the catalog has both `ktlint` and `ktlint-gradle`, so `libs.versions.ktlint` is the
// group accessor and the leaf version sits behind it.
val ktlintVersion: String =
    libs.versions.ktlint
        .asProvider()
        .get()

// `allprojects`, not `subprojects`: build.gradle.kts and settings.gradle.kts belong to the root
// project, and only ktlintKotlinScriptCheck there enforces `.editorconfig`'s max_line_length on them.
// The root has no `src`, so its detekt task is NO-SOURCE.
allprojects {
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
