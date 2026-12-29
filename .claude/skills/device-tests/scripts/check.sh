#!/usr/bin/env bash
# Usage: check.sh [unit | TestClass | TestClass#test]
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
ONLY=$1

if [ -z "$ONLY" ] || [ "$ONLY" = unit ]; then
  gradle_run :app:testDebugUnitTest :app:lintDebug || exit 1
  [ "$ONLY" = unit ] && { echo "CHECKS PASSED (unit tests and lint only)"; exit 0; }
fi
gradle_run :app:assembleDebug :app:assembleDebugAndroidTest || exit 1

emulator() { "$ADB" devices | awk '/^emulator-.*device/ {print $1; exit}'; }
if [ -z "$(emulator)" ]; then
  AVD=${AVD:-$("$(tool emulator/emulator)" -list-avds | tr -d '\r' | grep -v '^INFO' | head -1)}
  [ -n "$AVD" ] || { echo "No emulator is set up. Create one in Android Studio's Device Manager."; exit 1; }
  echo "Starting the emulator $AVD"
  nohup "$(tool emulator/emulator)" -avd "$AVD" -no-snapshot -no-boot-anim -no-window > "$LOGS/emulator.log" 2>&1 &
fi
for _ in $(seq 120); do
  DEVICE=$(emulator)
  [ -n "$DEVICE" ] && [ "$("$ADB" -s "$DEVICE" shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break
  sleep 1
done
# Uninstalling below would delete the user's data on a real device.
case "$DEVICE" in emulator-*) ;; *) echo "The emulator didn't start. See $LOGS/emulator.log"; exit 1 ;; esac

"$ADB" -s "$DEVICE" uninstall com.telegramtv > /dev/null 2>&1
"$ADB" -s "$DEVICE" install -r app/build/outputs/apk/debug/app-debug.apk | tail -1
"$ADB" -s "$DEVICE" install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | tail -1
FILTER=()
[ -n "$ONLY" ] && FILTER=(-e class "com.telegramtv.$ONLY")
"$ADB" -s "$DEVICE" shell am instrument -w "${FILTER[@]}" com.telegramtv.test/androidx.test.runner.AndroidJUnitRunner \
  | tr -d '\r' > "$LOGS/device-tests.log"
grep -vE '^\s+at (android|java|org.junit|androidx|kotlin)' "$LOGS/device-tests.log" | cut -c1-900 | head -60
grep -qE '^OK \([1-9]' "$LOGS/device-tests.log" || { echo "DEVICE TESTS FAILED. Full output: $LOGS/device-tests.log"; exit 1; }
echo "CHECKS PASSED${ONLY:+ (only $ONLY)}"
