#!/usr/bin/env bash
# Smoke test for the preview (UI trial) build on the CI emulator:
# install it, launch it, make sure it stays alive, and screenshot it.
# A crash here fails CI, so it never reaches the owner's phone.
set -u

APK="$(ls app/build/outputs/apk/preview/*.apk 2>/dev/null | head -1)"
PKG="com.deeper.vigil.preview"
OUT="app/build/preview-smoke"
mkdir -p "$OUT"

if [ -z "$APK" ]; then
  echo "No preview APK found"
  exit 1
fi

echo "Installing $APK"
adb install -r "$APK" || exit 1

adb logcat -c || true
echo "Launching $PKG"
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 8

PID="$(adb shell pidof "$PKG" | tr -d '\r')"
adb exec-out screencap -p > "$OUT/preview-home.png" || true
adb logcat -d > "$OUT/logcat.txt" || true

if [ -z "$PID" ]; then
  echo "PREVIEW CRASHED: process not running after launch"
  grep -A 30 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -50 || true
  exit 1
fi

if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  echo "PREVIEW CRASHED: fatal exception in logcat"
  grep -A 30 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -50 || true
  exit 1
fi

echo "Preview smoke OK (pid $PID), screenshot saved"
