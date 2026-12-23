#!/usr/bin/env bash
# Install an APK in a hidden Android emulator and save a screenshot of its first screen.
#
# Usage: scripts/screenshot.sh <app.apk> <package> <output.png>
#
# It starts its own read-only emulator on its own port and stops only that one,
# so it never touches a connected phone or an emulator opened in Android Studio.
# Settings (optional): AVD (emulator name), PORT (even number), ANDROID_HOME.
set -euo pipefail

if [ $# -ne 3 ]; then
  echo "Usage: $0 <app.apk> <package> <output.png>" >&2
  exit 2
fi
apk=$1 package=$2 out=$3

sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
avd=${AVD:-Medium_Phone_API_37.0}
port=${PORT:-5580}
serial=emulator-$port
adb=("$sdk/platform-tools/adb" -s "$serial")
log=$(mktemp)

[ -f "$apk" ] || { echo "No such APK: $apk" >&2; exit 1; }
if "$sdk/platform-tools/adb" devices | grep -q "^$serial"; then
  echo "Port $port is already in use by another emulator; set PORT to a free even number" >&2
  exit 1
fi

"$sdk/emulator/emulator" -avd "$avd" -port "$port" -read-only -no-window -no-audio \
  -no-boot-anim -no-snapshot-save -gpu swiftshader_indirect >"$log" 2>&1 &
emulator=$!

stop_emulator() {
  "${adb[@]}" emu kill >/dev/null 2>&1 || true
  wait "$emulator" 2>/dev/null || true
}
trap stop_emulator EXIT

# Wait up to 3 minutes for Android to finish starting.
for ((i = 0; i < 180; i++)); do
  kill -0 "$emulator" 2>/dev/null || { echo "The emulator stopped; log:" >&2; tail -20 "$log" >&2; exit 1; }
  [ "$("${adb[@]}" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
  sleep 1
done
[ "$i" -lt 180 ] || { echo "The emulator did not start in 3 minutes; log: $log" >&2; exit 1; }

"${adb[@]}" install -r "$apk" >/dev/null
activity=$("${adb[@]}" shell cmd package resolve-activity --brief "$package" | tail -1 | tr -d '\r')
"${adb[@]}" shell am start -W -n "$activity" >/dev/null
sleep 2

# Check the app is in front, so a crash or a system pop-up fails here instead of being saved.
# The dump is saved first: with pipefail, grep -q would close the pipe early and look like a failure.
windows=$("${adb[@]}" shell dumpsys window)
grep 'mCurrentFocus' <<<"$windows" | grep -q "$package/" ||
  { echo "$package is not in front:" >&2; grep 'mCurrentFocus' <<<"$windows" >&2; exit 1; }

mkdir -p "$(dirname "$out")"
"${adb[@]}" exec-out screencap -p >"$out"
[ -s "$out" ] || { echo "The screenshot is empty" >&2; exit 1; }
rm -f "$log"
echo "Saved $out"
