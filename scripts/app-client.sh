#!/usr/bin/env bash
# The committed Kotlin client (spec 6.1). api/openapi.json is the only source of request and response types.
#   scripts/app-client.sh generate   regenerate in place          (mise run app:client)
#   scripts/app-client.sh check      regenerate and diff, no writes (mise run app:client:check)
#
# Two amendments to spec 6.1's command (task 2, openapi-generator 7.15.0), both of them "or it does not compile":
#  - `serializationLibrary=kotlinx_serialization` is dropped. `--library multiplatform` already implies
#    kotlinx.serialization, and passing both makes every model carry `@Serializable@Serializable`
#    ("This annotation is not repeatable", 31 models).
#  - AnyType maps to JsonElement. ErrorBody's `details` is free-form on purpose (API section 8), so the generator
#    would type it `kotlin.Any?`, which kotlinx.serialization refuses ("Serializer has not been found for type
#    'Any?'"). JsonElement is both serializable and the honest type for it.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CATALOG="$ROOT/app/gradle/libs.versions.toml"
SPEC="$ROOT/api/openapi.json"
COMMITTED="$ROOT/app/shared/src/commonMain/kotlin/com/taldro/app/api/generated"
PACKAGE="com.taldro.app.api.generated"
VERSION="$(sed -n 's/^openapi-generator = "\([^"]*\)".*/\1/p' "$CATALOG")"
JAR_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/taldro/openapi-generator"
JAR="$JAR_DIR/openapi-generator-cli-$VERSION.jar"
MAVEN="https://repo1.maven.org/maven2/org/openapitools/openapi-generator-cli/$VERSION"

die() { printf 'app-client: %s\n' "$*" >&2; exit 1; }

[ -n "$VERSION" ] || die "no openapi-generator version in $CATALOG"
[ -f "$SPEC" ] || die "$SPEC is missing; run 'mise run api:openapi' and commit it"
command -v java >/dev/null || die "java is required (mise provides temurin 21)"

fetch_jar() {
  [ -f "$JAR" ] && return 0
  mkdir -p "$JAR_DIR"
  curl -fsSL "$MAVEN/openapi-generator-cli-$VERSION.jar" -o "$JAR.part"
  curl -fsSL "$MAVEN/openapi-generator-cli-$VERSION.jar.sha1" -o "$JAR.sha1"
  expected="$(tr -d ' \r\n' < "$JAR.sha1")"
  actual="$(sha1sum "$JAR.part" | cut -d' ' -f1)"
  [ "$expected" = "$actual" ] || die "checksum mismatch: $actual != $expected"
  mv "$JAR.part" "$JAR"
  rm -f "$JAR.sha1"
}

generate_into() {
  local out="$1"
  # The log sits beside $out, and on the first run in a fresh worktree app/shared/build does not exist yet:
  # without this mkdir the redirection below fails with "No such file or directory" before java ever starts.
  mkdir -p "$(dirname "$out")"
  rm -rf "$out"
  java -jar "$JAR" generate \
    -i "$SPEC" -g kotlin \
    --library multiplatform \
    --type-mappings AnyType=JsonElement \
    --import-mappings JsonElement=kotlinx.serialization.json.JsonElement \
    --additional-properties=packageName=$PACKAGE,dateLibrary=kotlinx-datetime,enumPropertyNaming=UPPERCASE,omitGradlePluginVersions=true \
    -o "$out" >"$out.log" 2>&1 || { cat "$out.log" >&2; die "the generator failed"; }
  [ -d "$out/src/commonMain/kotlin/com/taldro/app/api/generated" ] ||
    die "the generator produced no $PACKAGE sources under $out"
  rm -f "$out.log"
}

case "${1:-}" in
  generate)
    fetch_jar
    out="$ROOT/app/shared/build/openapi-tmp"
    generate_into "$out"
    rm -rf "$COMMITTED"
    mkdir -p "$(dirname "$COMMITTED")"
    cp -r "$out/src/commonMain/kotlin/com/taldro/app/api/generated" "$COMMITTED"
    # Everything else the generator emits (its Gradle files, README, docs) is thrown away.
    rm -rf "$out"
    printf 'app-client: regenerated %s files in %s\n' "$(find "$COMMITTED" -name '*.kt' | wc -l)" "${COMMITTED#"$ROOT"/}"
    ;;
  check)
    [ -d "$COMMITTED" ] || die "the committed client is missing; run 'mise run app:client'"
    fetch_jar
    tmp="$(mktemp -d)"
    trap 'rm -rf "$tmp"' EXIT
    generate_into "$tmp/out"
    if ! diff -ruN "$COMMITTED" "$tmp/out/src/commonMain/kotlin/com/taldro/app/api/generated"; then
      die "the committed client is stale: run 'mise run app:client' and commit the result"
    fi
    printf 'app-client: the committed client matches api/openapi.json\n'
    ;;
  *) die "usage: app-client.sh generate|check" ;;
esac
