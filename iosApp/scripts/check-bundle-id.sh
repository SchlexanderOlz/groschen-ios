#!/bin/bash
# Fails if the bundle id could be taken for a SPAR app. Without an argument it reads the id
# from project.yml and prints it (used by CI and Codemagic).
set -euo pipefail

id="${1:-}"
if [ -z "$id" ]; then
    spec="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/project.yml"
    id="$(sed -n 's/^ *PRODUCT_BUNDLE_IDENTIFIER: *\([^ #]*\).*$/\1/p' "$spec" | head -n 1)"
fi
if [ -z "$id" ]; then
    echo "ERROR: no bundle id found." >&2
    exit 1
fi
case "$id" in
    at.spar* | *.spar.*)
        echo "ERROR: bundle id '$id' must be under an independent developer namespace and must never impersonate SPAR." >&2
        exit 1
        ;;
esac
echo "$id"
