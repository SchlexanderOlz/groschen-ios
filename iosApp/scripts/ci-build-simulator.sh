#!/bin/bash
# Builds the Debug app for the iOS simulator without a developer account (ad-hoc signature).
# The pre-build phase of the project runs Gradle and builds the GroschenShared framework.
# On failure it prints the errors and the tail of the xcodebuild log.
set -uo pipefail
# shellcheck source=ci-lib.sh
. "$(dirname "${BASH_SOURCE[0]}")/ci-lib.sh"

DERIVED="$CI_OUT/derived-simulator"
LOG="$CI_OUT/xcodebuild-simulator.log"

xcodebuild -version
echo "bundle id: $("$IOS_APP_DIR/scripts/check-bundle-id.sh")"

# ARCHS=arm64: the shared framework exists only for iosSimulatorArm64.
# CODE_SIGN_IDENTITY=-: ad-hoc signature (no certificate needed). A fully unsigned app can fail with
# Keychain error -34018 on the simulator, and the Keychain self-check would then show a false alarm.
set +e
xcodebuild build \
    -project "$PROJECT" \
    -scheme "$SCHEME" \
    -configuration Debug \
    -sdk iphonesimulator \
    -destination 'generic/platform=iOS Simulator' \
    -derivedDataPath "$DERIVED" \
    ARCHS=arm64 ONLY_ACTIVE_ARCH=NO EXCLUDED_ARCHS=x86_64 \
    CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO \
    >"$LOG" 2>&1
rc=$?
set -e

if [ "$rc" -ne 0 ]; then
    echo "xcodebuild failed with exit code $rc"
    echo "---- lines with errors ----"
    grep -nE "error:|\*\* BUILD FAILED|FAILURE:|What went wrong" "$LOG" | head -n 60
    echo "---- last 150 lines of the log ----"
    tail -n 150 "$LOG"
    exit "$rc"
fi
tail -n 5 "$LOG"

APP="$DERIVED/Build/Products/Debug-iphonesimulator/Groschen.app"
if [ ! -d "$APP" ]; then
    echo "ERROR: build succeeded but $APP does not exist." >&2
    find "$DERIVED/Build/Products" -maxdepth 2 | head -n 20 >&2
    exit 1
fi
echo "built $APP"
