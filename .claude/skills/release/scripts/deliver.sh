#!/usr/bin/env bash
# Usage: deliver.sh [--dry-run]. Set PHONE to a device name if several phones are connected.
source "$(dirname "${BASH_SOURCE[0]}")/../../device-tests/scripts/common.sh"
CERTIFICATE=8444294c1498c335fb86437c8a274d4f40f438439fa2ecf0007db0728d2b591d

VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
[ -f keystore.properties ] || { echo "keystore.properties is missing, so the release can't be signed."; exit 1; }
gradle_run :app:assembleDebug :app:assembleRelease :app:bundleRelease || exit 1

APK=release/ChatTV-$VERSION.apk
BUILT=app/build/outputs/apk/release/app-release.apk
SIGNER=$(ls -d "$SDK"/build-tools/*/lib/apksigner.jar | sort -V | tail -1)
FOUND=$("$JAVA_HOME/bin/java" -jar "$SIGNER" verify --print-certs "$BUILT" | sed -n 's/.*certificate SHA-256 digest: //p' | tr -d '\r' | head -1)
[ "$FOUND" = "$CERTIFICATE" ] || { echo "Signed with a different key (${FOUND:-none}). The TV would refuse this update."; exit 1; }
mkdir -p release
cp "$BUILT" "$APK"
cp app/build/outputs/bundle/release/app-release.aab "release/ChatTV-$VERSION.aab"
echo "Signed and checked: $APK"

PHONES=$("$ADB" devices | tr -d '\r' | awk 'NR > 1 && $2 == "device" && $1 !~ /^emulator-/ {print $1}')
PHONE=${PHONE:-$PHONES}
if [ "$1" = --dry-run ]; then
  echo "Dry run. Phones connected: $(echo "$PHONES" | grep -c .)"
  exit 0
fi
[ -n "$PHONE" ] || { echo "PHONE NOT CONNECTED. The files are in release/."; exit 1; }
[ "$(echo "$PHONE" | wc -l)" = 1 ] || { echo "Several phones are connected. Set PHONE to one of them."; exit 1; }
phone() { "$ADB" -s "$PHONE" "$@"; }

TARGET=/sdcard/Download/apps/ChatTV-$VERSION.apk
phone shell mkdir -p /sdcard/Download/apps
phone push "$APK" "$TARGET" | tail -1
[ "$(sha256sum "$APK" | cut -c1-64)" = "$(phone shell sha256sum "$TARGET" | cut -c1-64)" ] || { echo "The copy on the phone is damaged."; exit 1; }

# Over the old one, never after an uninstall, so that the user stays signed in.
phone install --user 0 -r app/build/outputs/apk/debug/app-debug.apk 2>&1 | tail -1
phone shell dumpsys package com.telegramtv | tr -d '\r' | grep -q "versionName=$VERSION\$" || { echo "The phone doesn't have $VERSION."; exit 1; }
phone shell am start --user 0 -n com.telegramtv/.MainActivity > /dev/null
sleep 6
[ -n "$(phone shell pidof com.telegramtv)" ] || { echo "The app closed after starting. See: adb logcat -b crash -d"; exit 1; }
echo "DELIVERED $VERSION: installed on the phone, and copied to Download/apps"
