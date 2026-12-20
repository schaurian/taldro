#!/usr/bin/env bash
# Puts Robolectric's android-all-instrumented jars into ~/.m2/repository before the unit tests run.
#
# Why: at test time Robolectric's MavenArtifactFetcher downloads each SDK's android-all-instrumented
# jar (~200 MB) from repo1.maven.org with no retry. From the main-ha runners Maven Central answers
# those jars with HTTP 429 (Too Many Requests) while the small .pom/.sha512 files still get 200 --
# measured 2026-12-07 from a pod in ci-runners: 9-…-i7.jar 429, 15-…-i7.jar 429, 16-…-i7.jar 200.
# Every Robolectric test class then failed with "IOException at HttpURLConnection" (main CI red
# from 2026-12-06 23:50). Robolectric skips the download when the jar already exists locally, so
# this script fetches them first -- from Google's Maven Central mirror, which is not rate-limited
# for us, falling back to repo1 -- with retries and a SHA-512 check. The CI step caches the result.
#
# The versions are Robolectric's DefaultSdkProvider table for the release in
# app/gradle/libs.versions.toml (robolectric = "4.18.1"); a Robolectric bump or a new @Config(sdk)
# needs this list updated. In use: sdk 28 (@Config), 35 (robolectric.properties, @Config), 36
# (:shared, no robolectric.properties, so its targetSdk).
set -euo pipefail

versions=(
  9-robolectric-4913185-2-i7   # API 28
  15-robolectric-14663667-2-i7 # API 35 (Robolectric 4.18.1's DefaultSdkProvider)
  16-robolectric-13921718-2-i7 # API 36
  17-robolectric-16653203-i7   # API 37: compileSdk 37, so a test without @Config(sdk) may pick it
)
mirrors=(
  https://maven-central.storage-download.googleapis.com/maven2
  https://repo1.maven.org/maven2
)
path=org/robolectric/android-all-instrumented
dest="${HOME}/.m2/repository/${path}"

fetch() { # url out
  curl -fsS --retry 4 --retry-delay 15 --retry-all-errors -A 'taldro-ci' -o "$2" -w "%{http_code} %{size_download} $1\n" "$1"
}

for v in "${versions[@]}"; do
  dir="${dest}/${v}"
  name="android-all-instrumented-${v}"
  if [ -s "${dir}/${name}.jar" ]; then
    echo "cached: ${v}"
    continue
  fi
  mkdir -p "$dir"
  tmp=$(mktemp -d)
  ok=""
  for m in "${mirrors[@]}"; do
    base="${m}/${path}/${v}/${name}"
    if fetch "${base}.pom" "${tmp}/${name}.pom" &&
      fetch "${base}.pom.sha512" "${tmp}/${name}.pom.sha512" &&
      fetch "${base}.jar.sha512" "${tmp}/${name}.jar.sha512" &&
      fetch "${base}.jar" "${tmp}/${name}.jar" &&
      [ "$(sha512sum "${tmp}/${name}.jar" | cut -d' ' -f1)" = "$(tr -d '[:space:]' <"${tmp}/${name}.jar.sha512")" ] &&
      [ "$(sha512sum "${tmp}/${name}.pom" | cut -d' ' -f1)" = "$(tr -d '[:space:]' <"${tmp}/${name}.pom.sha512")" ]; then
      ok=1
      break
    fi
    echo "failed or checksum mismatch from ${m}, trying the next mirror"
  done
  if [ -z "$ok" ]; then
    echo "::error::could not fetch ${name} from any mirror"
    exit 1
  fi
  # The jar last: Robolectric treats an existing jar as a complete artifact.
  mv "${tmp}/${name}.pom" "${tmp}/${name}.pom.sha512" "${tmp}/${name}.jar.sha512" "$dir/"
  mv "${tmp}/${name}.jar" "$dir/"
  rmdir "$tmp"
  echo "fetched: ${v}"
done
