#!/bin/bash
# Renders icon/icon.svg to the 1024x1024 App Store icon without alpha channel.
# Needs rsvg-convert (librsvg) and Python with Pillow:  brew install librsvg && pip3 install pillow
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
out="$root/Groschen/Assets.xcassets/AppIcon.appiconset/icon-1024.png"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

rsvg-convert -w 1024 -h 1024 "$root/icon/icon.svg" -o "$tmp/icon.png"
python3 - "$tmp/icon.png" "$out" <<'PY'
import sys
from PIL import Image
src, dst = sys.argv[1:3]
im = Image.open(src).convert("RGB")  # drops the alpha channel
assert im.size == (1024, 1024)
im.save(dst, "PNG", optimize=True)
PY
echo "wrote $out"
