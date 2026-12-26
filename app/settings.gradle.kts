// Maven Central is read through Google's mirror first. From the main-ha CI runners
// repo.maven.apache.org answers 429 Too Many Requests often enough to fail the app job
// (org.robolectric:nativeruntime-dist-compat, 2026-12-26). mavenCentral() stays as the fallback
// for anything the mirror does not have; scripts/robolectric-prefetch.sh uses the same mirror.
// (The URL is spelled out twice: pluginManagement {} is compiled apart and cannot read a script val.)

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        // The portal before the fallback: a plugin the mirror lacks (ktlint) must not ask repo.maven.apache.org first.
        gradlePluginPortal()
        mavenCentral()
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
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
    }
}

rootProject.name = "taldro"
include(":shared", ":androidApp")
