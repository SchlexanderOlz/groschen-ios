#!/bin/bash
# Shared helpers for the CI scripts. Sourced, not run. Written for the bash 3.2 that macOS ships.

# Where logs, screenshots and the archive go. Repo-relative, ignored by git (build/).
CI_OUT="${CI_OUT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)/build/ios-ci}"
IOS_APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCHEME="Groschen"
PROJECT="$IOS_APP_DIR/Groschen.xcodeproj"

mkdir -p "$CI_OUT"

# run_limited SECONDS command...   Runs the command; kills it after SECONDS and returns 124.
run_limited() {
    local limit="$1"
    shift
    "$@" &
    local pid=$!
    local waited=0
    while kill -0 "$pid" 2>/dev/null; do
        if [ "$waited" -ge "$limit" ]; then
            echo "TIMEOUT after ${limit}s: $*" >&2
            kill "$pid" 2>/dev/null || true
            sleep 2
            kill -9 "$pid" 2>/dev/null || true
            wait "$pid" 2>/dev/null || true
            return 124
        fi
        sleep 1
        waited=$((waited + 1))
    done
    local rc=0
    wait "$pid" || rc=$?
    return "$rc"
}

# group TITLE  -- collapsible section in the GitHub log, plain line elsewhere.
group() { echo "::group::$1"; }
endgroup() { echo "::endgroup::"; }
