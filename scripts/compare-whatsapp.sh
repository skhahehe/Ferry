#!/usr/bin/env bash
# Checks that two devices have identical WhatsApp folders, file by file.
# Usage: scripts/compare-whatsapp.sh <old-serial> <new-serial>
set -euo pipefail
list() {
  adb -s "$1" shell 'cd /sdcard/Android/media/com.whatsapp && find WhatsApp -type f -exec md5sum {} +' | sort -k2
}
A=$(mktemp); B=$(mktemp)
list "$1" > "$A"; list "$2" > "$B"
if diff -q "$A" "$B" >/dev/null; then
  echo "Identical: $(wc -l < "$A" | tr -d ' ') files match."
else
  echo "Different:"; diff "$A" "$B" | head -40; exit 1
fi
