#!/usr/bin/env bash
# Fills a device or emulator with a fake WhatsApp folder for testing Ferry.
# No WhatsApp account needed. Usage: scripts/fake-whatsapp.sh <adb-serial> [approx-MB]
set -euo pipefail
SERIAL=${1:?"Give the adb serial, e.g. emulator-5556 (see: adb devices)"}
MB=${2:-200}
TMP=$(mktemp -d)
ROOT="$TMP/WhatsApp"
mkdir -p "$ROOT/Databases" "$ROOT/Backups" "$ROOT/Media/WhatsApp Images/Sent" \
  "$ROOT/Media/WhatsApp Video" "$ROOT/Media/WhatsApp Voice Notes/202651" "$ROOT/Media/WhatsApp Documents"

rand() { head -c "$2" /dev/urandom > "$1"; }
rand "$ROOT/Databases/msgstore.db.crypt15" $((8 * 1024 * 1024))
rand "$ROOT/Backups/wa.db.crypt15" $((512 * 1024))
touch "$ROOT/.nomedia" "$ROOT/Media/WhatsApp Images/Sent/.nomedia"

# Roughly: 60% photos, 30% videos, the rest voice notes and documents.
photos=$(( MB * 60 / 100 * 1024 / 300 ))
videos=$(( MB * 30 / 100 / 12 + 1 ))
for i in $(seq 1 "$photos"); do rand "$ROOT/Media/WhatsApp Images/IMG-20261201-WA$(printf %04d "$i").jpg" $(( 200 * 1024 + RANDOM * 4 )); done
for i in $(seq 1 "$videos"); do rand "$ROOT/Media/WhatsApp Video/VID-20261201-WA$(printf %04d "$i").mp4" $(( 12 * 1024 * 1024 )); done
for i in $(seq 1 200); do rand "$ROOT/Media/WhatsApp Voice Notes/202651/PTT-20261201-WA$(printf %04d "$i").opus" $(( 20 * 1024 + RANDOM )); done
rand "$ROOT/Media/WhatsApp Documents/Ünïcödé file name with spaces.pdf" 300000

echo "Made $(find "$ROOT" -type f | wc -l | tr -d ' ') files, $(du -sh "$ROOT" | cut -f1). Pushing to $SERIAL…"
adb -s "$SERIAL" shell mkdir -p /sdcard/Android/media/com.whatsapp
adb -s "$SERIAL" push "$ROOT" /sdcard/Android/media/com.whatsapp/ >/dev/null
rm -rf "$TMP"
echo "Done: /sdcard/Android/media/com.whatsapp/WhatsApp on $SERIAL"
