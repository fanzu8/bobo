#!/usr/bin/env bash
# Clean install bobo: uninstall current + legacy package first so ALL app data
# (including SharedPreferences and any old settings) is removed, then install fresh.
#
# Usage:
#   scripts/clean-install.sh [apk] [serial]
#   ANDROID_SERIAL=<serial> scripts/clean-install.sh [apk]
set -euo pipefail

cd "$(dirname "$0")/.."

APK="${1:-$(ls -t dist/bobo-*.apk 2>/dev/null | head -n 1 || true)}"
SERIAL="${2:-${ANDROID_SERIAL:-}}"

if [[ -z "$APK" || ! -f "$APK" ]]; then
  echo "APK not found. Usage: scripts/clean-install.sh [apk] [serial]" >&2
  exit 1
fi

ADB=(adb)
if [[ -n "$SERIAL" ]]; then
  ADB+=(-s "$SERIAL")
fi

# Remove both the bobo package and the legacy freq-dect package. Never use -k:
# keep would preserve data/preferences.
for pkg in com.bobo.app com.freqdect.app; do
  if "${ADB[@]}" shell pm path "$pkg" 2>/dev/null | grep -q '^package:'; then
    echo "Uninstalling $pkg (including all app data and settings)..."
    "${ADB[@]}" uninstall "$pkg" >/dev/null
  fi
done

# Defensive: remove app-specific external dirs left on shared storage.
"${ADB[@]}" shell 'rm -rf /sdcard/Android/data/com.bobo.app /sdcard/Android/data/com.freqdect.app' >/dev/null 2>&1 || true

# Verify uninstall really removed the packages.
for pkg in com.bobo.app com.freqdect.app; do
  if "${ADB[@]}" shell pm path "$pkg" 2>/dev/null | grep -q '^package:'; then
    echo "ERROR: $pkg is still installed" >&2
    exit 1
  fi
done

echo "Installing $APK ..."
"${ADB[@]}" install "$APK" | tail -n 1
"${ADB[@]}" shell pm grant com.bobo.app android.permission.RECORD_AUDIO
echo "Clean install complete: com.bobo.app (fresh defaults, all old data cleared)."
