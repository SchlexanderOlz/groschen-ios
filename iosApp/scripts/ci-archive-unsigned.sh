#!/bin/bash
# Proves the device archive path without signing: Release archive for generic iOS devices with
# CODE_SIGNING_ALLOWED=NO, then checks what Apple and the app need to find in it.
set -uo pipefail
# shellcheck source=ci-lib.sh
. "$(dirname "${BASH_SOURCE[0]}")/ci-lib.sh"

ARCHIVE="$CI_OUT/Groschen.xcarchive"
LOG="$CI_OUT/xcodebuild-archive.log"
rm -rf "$ARCHIVE"

set +e
xcodebuild archive \
    -project "$PROJECT" \
    -scheme "$SCHEME" \
    -configuration Release \
    -destination 'generic/platform=iOS' \
    -archivePath "$ARCHIVE" \
    -derivedDataPath "$CI_OUT/derived-device" \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" \
    >"$LOG" 2>&1
rc=$?
set -e
if [ "$rc" -ne 0 ]; then
    echo "xcodebuild archive failed with exit code $rc"
    grep -nE "error:|\*\* ARCHIVE FAILED|FAILURE:|What went wrong" "$LOG" | head -n 60
    echo "---- last 150 lines of the log ----"
    tail -n 150 "$LOG"
    exit "$rc"
fi
tail -n 5 "$LOG"

APP="$ARCHIVE/Products/Applications/Groschen.app"
[ -d "$APP" ] || { echo "ERROR: $APP missing in the archive." >&2; find "$ARCHIVE" -maxdepth 4 | head -n 30 >&2; exit 1; }

PLIST="$APP/Info.plist"
status=0
check_key() {
    local key="$1" value
    if value="$(/usr/libexec/PlistBuddy -c "Print :$key" "$PLIST" 2>/dev/null)"; then
        echo "  $key = $value"
    else
        echo "  MISSING: $key" >&2
        status=1
    fi
}
echo "Info.plist of the archived app:"
for key in CFBundleIdentifier CFBundleDisplayName CFBundleShortVersionString CFBundleVersion \
    MinimumOSVersion CADisableMinimumFrameDurationOnPhone ITSAppUsesNonExemptEncryption \
    UILaunchScreen UIApplicationSceneManifest UISupportedInterfaceOrientations CFBundleDevelopmentRegion; do
    check_key "$key"
done
[ "$(/usr/libexec/PlistBuddy -c 'Print :CADisableMinimumFrameDurationOnPhone' "$PLIST" 2>/dev/null)" = "true" ] ||
    { echo "ERROR: CADisableMinimumFrameDurationOnPhone is not true; Compose would crash at start." >&2; status=1; }
[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$PLIST" 2>/dev/null)" = "$("$IOS_APP_DIR/scripts/check-bundle-id.sh")" ] ||
    { echo "ERROR: bundle id in the archive differs from project.yml." >&2; status=1; }
[ -f "$APP/PrivacyInfo.xcprivacy" ] || { echo "ERROR: PrivacyInfo.xcprivacy is not in the app bundle." >&2; status=1; }
[ -f "$APP/Assets.car" ] || { echo "ERROR: Assets.car (app icon) is not in the app bundle." >&2; status=1; }
if [ -f "$APP/Assets.car" ] && ! xcrun assetutil --info "$APP/Assets.car" 2>/dev/null | grep -q "AppIcon"; then
    echo "ERROR: no AppIcon in Assets.car." >&2
    status=1
fi

# The debug launch arguments must not exist in a release build.
if strings -a "$APP/Groschen" | grep -q -- "groschenStartRoute"; then
    echo "ERROR: the release binary contains the debug launch argument -groschenStartRoute." >&2
    status=1
fi
# The Swift side links GroschenShared statically: no embedded Frameworks folder expected.
ls "$APP/Frameworks" 2>/dev/null && echo "note: the app embeds frameworks (listed above)"
file "$APP/Groschen"
exit "$status"
