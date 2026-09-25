#!/usr/bin/env bash
# Builds the iOS host app (iOS design, "Host app"). Runs on macOS only.
#   app/iosApp/build.sh [--simulator|--device] [--configuration Debug|Release]
# Links the Kotlin framework first, regenerates the Xcode project from project.yml, then xcodebuild.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
IOS_DIR="$ROOT/app/iosApp"
DESTINATION_KIND="simulator"
CONFIGURATION="Debug"

while [ $# -gt 0 ]; do
  case "$1" in
    --simulator) DESTINATION_KIND="simulator"; shift ;;
    --device) DESTINATION_KIND="device"; shift ;;
    --configuration) CONFIGURATION="$2"; shift 2 ;;
    -h|--help) sed -n '2,4p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 1 ;;
  esac
done

command -v xcodebuild >/dev/null || { echo "xcodebuild not found; this script needs macOS" >&2; exit 1; }
# Homebrew's bin is not on the PATH of a launchd-started GitHub runner, nor inside `mise exec --`,
# so the two standard prefixes are tried by hand rather than assumed.
XCODEGEN="$(command -v xcodegen || true)"
for candidate in /opt/homebrew/bin/xcodegen /usr/local/bin/xcodegen; do
  [ -n "$XCODEGEN" ] && break
  [ -x "$candidate" ] && XCODEGEN="$candidate"
done
[ -n "$XCODEGEN" ] || { echo "xcodegen not found on PATH or in Homebrew; brew install xcodegen" >&2; exit 1; }

# The version the Android APK would carry, from the one place it is pinned.
VERSION="$(sed -n 's/^taldro = "\([^"]*\)".*/\1/p' "$ROOT/app/gradle/libs.versions.toml")"
[ -n "$VERSION" ] || { echo "could not read libs.versions.taldro" >&2; exit 1; }
# 0.1.0 -> 1000, 1.2.3 -> 1002003: the same versionCodeOf the APK uses, so a TestFlight build number
# and an APK versionCode for the same tag are the same integer.
BUILD="$(printf '%s' "${VERSION%%-*}" | awk -F. '{print $1*1000000 + $2*1000 + $3}')"

if [ "$DESTINATION_KIND" = "device" ]; then
  GRADLE_TASK=":shared:linkReleaseFrameworkIosArm64"
  DESTINATION="generic/platform=iOS"
  # Nothing here signs a device build, so this is green on a machine with no certificate and no Apple
  # account. Signing lives in ipa.yml and runs on tags only.
  SIGNING=(CODE_SIGNING_ALLOWED=NO)
else
  GRADLE_TASK=":shared:linkDebugFrameworkIosSimulatorArm64"
  DESTINATION="generic/platform=iOS Simulator"
  # Signed "to run locally" (identity `-`): an ad-hoc signature, which needs no certificate and no Apple
  # account either. It is what embeds the entitlements -- `application-identifier` above all -- in a
  # simulator binary, and without them every Keychain write answers errSecMissingEntitlement and is dropped:
  # an unsigned build could never keep a session across a restart, whatever the app did (e2e flow 02,
  # run ios-b5, with the Keychain read already fixed).
  SIGNING=(CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- CODE_SIGN_STYLE=Manual)
fi

echo "[ios] linking $GRADLE_TASK"
(cd "$ROOT/app" && ./gradlew --no-daemon "$GRADLE_TASK")

echo "[ios] generating taldro.xcodeproj from project.yml"
(cd "$IOS_DIR" && "$XCODEGEN" generate --quiet)

echo "[ios] xcodebuild $CONFIGURATION for $DESTINATION (version $VERSION build $BUILD)"
# SIGNING: see above -- ad-hoc for the simulator, none for a device.
xcodebuild \
  -project "$IOS_DIR/taldro.xcodeproj" \
  -scheme taldro \
  -configuration "$CONFIGURATION" \
  -destination "$DESTINATION" \
  -derivedDataPath "$IOS_DIR/build" \
  MARKETING_VERSION="$VERSION" \
  CURRENT_PROJECT_VERSION="$BUILD" \
  "${SIGNING[@]}" \
  build
