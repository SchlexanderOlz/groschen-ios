#!/bin/bash
# Installs the simulator build, launches it once per screen, waits until the shared code reports
# the first frame, takes a screenshot and checks that the app is still running and left no crash
# report. Needs ci-build-simulator.sh first. Every wait has a time limit.
#
# Contract with the shared framework (debug launches only):
#   -groschenStartRoute <route>   opens a route of GroschenDestination
#   -groschenKeychainSelfCheck    prints GROSCHEN_KEYCHAIN_SELFCHECK OK | FAILED <status>
#   prints GROSCHEN_FIRST_FRAME once the first screen is on display
set -uo pipefail
# shellcheck source=ci-lib.sh
. "$(dirname "${BASH_SOURCE[0]}")/ci-lib.sh"

APP="$CI_OUT/derived-simulator/Build/Products/Debug-iphonesimulator/Groschen.app"
BUNDLE_ID="$("$IOS_APP_DIR/scripts/check-bundle-id.sh")"
SHOTS="$CI_OUT/screenshots"
LOGS="$CI_OUT/simulator-logs"
FIRST_FRAME_LIMIT=90
mkdir -p "$SHOTS" "$LOGS"

[ -d "$APP" ] || { echo "ERROR: $APP is missing; the build step failed." >&2; exit 1; }

# --- pick the newest iOS runtime and its first iPhone ---------------------------------------
UDID="$(xcrun simctl list devices available -j | python3 -c '
import json, sys
data = json.load(sys.stdin)["devices"]
def version(key):
    tail = key.rsplit(".", 1)[-1]          # iOS-26-5
    if not tail.startswith("iOS-"):
        return None
    return tuple(int(p) for p in tail[4:].split("-") if p.isdigit())
best = None
for key, devices in data.items():
    v = version(key)
    phones = [d for d in devices if d["name"].startswith("iPhone") and d.get("isAvailable", True)]
    if v is None or not phones:
        continue
    pro = [d for d in phones if d["name"] == "iPhone 17 Pro"]
    if best is None or v > best[0]:
        best = (v, (pro or phones)[0])
if best:
    print(best[1]["udid"])
')"
if [ -z "$UDID" ]; then
    echo "ERROR: no available iPhone simulator found:" >&2
    xcrun simctl list devices available >&2
    exit 1
fi
echo "simulator: $UDID"
xcrun simctl list devices | grep "$UDID" || true

cleanup() { xcrun simctl shutdown "$UDID" >/dev/null 2>&1 || true; }
trap cleanup EXIT

# --- boot, install ---------------------------------------------------------------------------
xcrun simctl boot "$UDID" 2>&1 || echo "(boot reported an error, maybe already booted)"
if ! run_limited 240 xcrun simctl bootstatus "$UDID" -b; then
    echo "ERROR: simulator did not finish booting." >&2
    xcrun simctl list devices | grep "$UDID" >&2 || true
    exit 1
fi
xcrun simctl install "$UDID" "$APP" || { echo "ERROR: install failed." >&2; exit 1; }

# --- helpers ---------------------------------------------------------------------------------
# The simulator's processes are ordinary processes of this Mac, so the pid that simctl prints can
# be probed with kill -0.
APP_PID=""
app_alive() {
    [ -n "$APP_PID" ] && kill -0 "$APP_PID" 2>/dev/null
}

marker="$CI_OUT/start-marker"
touch "$marker"

crash_reports() {
    # Crash reports of the host Mac for the app's process, written since the marker.
    find "$HOME/Library/Logs/DiagnosticReports" -maxdepth 2 \( -name 'Groschen*.ips' -o -name 'Groschen*.crash' \) \
        -newer "$marker" 2>/dev/null
}

dump_failure() {
    local name="$1"
    echo "---- stdout of the app ($name) ----"
    tail -n 80 "$LOGS/$name.out" 2>/dev/null || true
    echo "---- stderr of the app ($name) ----"
    tail -n 80 "$LOGS/$name.err" 2>/dev/null || true
    echo "---- simulator log of the process Groschen (last 5 minutes, newest 200 lines) ----"
    run_limited 90 bash -c "xcrun simctl spawn '$UDID' log show --last 5m --style compact --predicate 'process == \"Groschen\"' 2>&1 | tail -n 200" || true
    local report
    for report in $(crash_reports); do
        echo "---- crash report $report ----"
        head -c 8000 "$report"
        echo
        cp "$report" "$LOGS/" 2>/dev/null || true
    done
}

FAILED=""
fail() { FAILED="$FAILED
  $1"; echo "FAIL: $1"; }

run_screen() {
    local name="$1" route="$2" self_check="$3"
    echo "::group::screen $name (route $route)"
    local out="$LOGS/$name.out" err="$LOGS/$name.err"
    : >"$out"
    : >"$err"
    local extra=""
    [ "$self_check" = "yes" ] && extra="-groschenKeychainSelfCheck"

    local launch_out="$LOGS/$name.launch"
    APP_PID=""
    if ! run_limited 60 bash -c "xcrun simctl launch --terminate-running-process --stdout='$out' --stderr='$err' '$UDID' '$BUNDLE_ID' -groschenStartRoute '$route' $extra >'$launch_out' 2>&1"; then
        cat "$launch_out" 2>/dev/null
        fail "$name: simctl launch failed"
        dump_failure "$name"
        echo "::endgroup::"
        return
    fi
    cat "$launch_out"
    APP_PID="$(sed -n 's/^.*: *\([0-9][0-9]*\) *$/\1/p' "$launch_out" | head -n 1)"
    if [ -z "$APP_PID" ]; then
        echo "WARNING: no pid in the launch output; cannot probe whether the app is alive"
    fi

    local waited=0 seen=no
    while [ "$waited" -lt "$FIRST_FRAME_LIMIT" ]; do
        if grep -q "GROSCHEN_FIRST_FRAME" "$out" "$err" 2>/dev/null; then
            seen=yes
            break
        fi
        if [ -n "$APP_PID" ] && ! app_alive; then
            echo "the process ended after ${waited}s before the first frame"
            break
        fi
        sleep 1
        waited=$((waited + 1))
    done

    if [ "$seen" != "yes" ]; then
        fail "$name: no GROSCHEN_FIRST_FRAME within ${FIRST_FRAME_LIMIT}s (or the app ended)"
    else
        echo "first frame after about ${waited}s"
        sleep 3 # let the screen settle before the screenshot
    fi

    run_limited 60 xcrun simctl io "$UDID" screenshot --type=png "$SHOTS/$name.png" ||
        echo "WARNING: screenshot of $name failed"

    if [ -n "$APP_PID" ] && ! app_alive; then
        fail "$name: the app is not running any more"
    fi
    if [ -n "$(crash_reports)" ]; then
        fail "$name: crash report found"
    fi

    if [ "$self_check" = "yes" ]; then
        # The line comes right after the first frame; give it a moment.
        local w=0
        while [ "$w" -lt 20 ] && ! grep -qh "GROSCHEN_KEYCHAIN_SELFCHECK" "$out" "$err" 2>/dev/null; do
            sleep 1
            w=$((w + 1))
        done
        local line
        line="$(grep -h "GROSCHEN_KEYCHAIN_SELFCHECK" "$out" "$err" 2>/dev/null | head -n 1)"
        echo "keychain self-check: ${line:-<no line>}"
        case "$line" in
            *"GROSCHEN_KEYCHAIN_SELFCHECK OK"*) ;;
            *) fail "$name: Keychain self-check did not report OK (${line:-no line})" ;;
        esac
    fi

    if echo "$FAILED" | grep -q "^  $name:"; then
        dump_failure "$name"
    fi
    echo "::endgroup::"
}

# Routes are the ones of GroschenDestination: dashboard (Start), spar_code, savings, identity_settings.
run_screen start dashboard yes
run_screen spar-code spar_code no
run_screen savings savings no
run_screen settings identity_settings no

echo "screenshots:"
ls -l "$SHOTS" || true

if [ -n "$FAILED" ]; then
    echo "The simulator run failed:$FAILED"
    exit 1
fi
echo "All four screens came up, the app kept running, no crash report, Keychain self-check OK."
