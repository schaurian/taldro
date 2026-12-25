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

    // Captured here rather than read inside the `exclude` lambdas, which run at execution time: the lambdas
    // then hold a `File` and not a `Project`.
    val projectRoot = projectDir

    configure<KtlintExtension> {
        version.set(ktlintVersion)
        ignoreFailures.set(false)
        filter {
            // Both excludes match the path RELATIVE to the project, and that is the whole point of this shape.
            // They read `it.file.path.contains("/build/")` — the ABSOLUTE path — until the build host started
            // keeping its worktrees under `/mnt/build/taldro-wt/<sha>/`. Every source file there contains
            // "/build/", so ktlint excluded the ENTIRE tree and every `ktlintCheck` source-set task ran as
            // SKIPPED. It failed silently and it failed in the one place it mattered: `mise run app:check` is
            // gated on w0, so nothing but CI — which checks out under /home/runner/work/ — linted anything.
            //
            // The generated exclude is anchored to a path SEGMENT. `contains("api/generated/")` -- what this
            // said when the excludes were first made relative -- is not the same test: it also matches a
            // directory named, say, `openapi/generated/`, whose files are hand-written and do want linting.
            // The absolute-path version this replaced had a leading slash that made it a segment test; both
            // halves below restore it, one for a path that starts with the directory and one for a path that
            // contains it (the real one is shared/src/commonMain/kotlin/com/taldro/app/api/generated/).
            // `build/` needs no such care and is left exactly as it was: relative to a project, that first
            // segment is only ever the project's own build directory.
            exclude {
                val path = it.file.relativeTo(projectRoot).invariantSeparatorsPath
                path.startsWith("build/") ||
                    path.startsWith("api/generated/") ||
                    path.contains("/api/generated/")
            }
        }
    }

    configure<DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.files("config/detekt/detekt.yml"))
        source.setFrom(files("src"))
    }

    tasks.withType<Detekt>().configureEach {
        // detekt 1.x defaults --jvm-target to the running JDK and rejects anything above 22, so
        // under JDK 25 it failed before analysing a file. 17 is what both modules compile to.
        jvmTarget = "17"
        exclude("**/build/**")
        exclude("**/api/generated/**")
    }
}
