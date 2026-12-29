#!/usr/bin/env bash
# Runs connected instrumentation tests on the CI emulator and always
# collects diagnostics, preserving Gradle's exit code.
# Kept in a file because android-emulator-runner executes its inline
# script line by line, which breaks multi-line shell constructs.
set -u

DIAG_DIR="app/build/diagnostics"
PACKAGE="com.deeper.vigil"
TEST_STATUS=0

mkdir -p "$DIAG_DIR"

collect_diagnostics() {
  echo "=== ADB DEVICES ==="
  adb devices -l || true
  echo "=== BOOT STATUS ==="
  adb shell getprop sys.boot_completed || true
  echo "=== PACKAGE SERVICE ==="
  adb shell service check package || true
  echo "=== SYSTEM SERVICES ==="
  adb shell service list || true
  echo "=== PACKAGE STATE ==="
  adb shell dumpsys package "$PACKAGE" || true
  echo "=== PROCESS EXIT INFO ==="
  adb shell dumpsys activity exit-info "$PACKAGE" || true
  echo "=== DROPBOX ==="
  adb shell dumpsys dropbox --print || true
  echo "=== LOGCAT ==="
  adb logcat -b all -d -v threadtime || true
}

echo "=== WAIT FOR ADB ==="
if ! adb wait-for-device; then
  echo "ADB device did not become available."
  exit 1
fi

echo "=== WAIT FOR ANDROID BOOT ==="
BOOT_READY=0
for attempt in $(seq 1 120); do
  boot_state="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
  if [[ "$boot_state" == "1" ]] && adb shell cmd package list packages >/dev/null 2>&1; then
    BOOT_READY=1
    break
  fi
  sleep 2
done

if [[ "$BOOT_READY" != "1" ]]; then
  echo "Android framework/package manager did not become ready."
  collect_diagnostics > "$DIAG_DIR/emulator-boot-failure.txt" 2>&1 || true
  exit 1
fi

echo "=== CONFIGURE EMULATOR ==="
adb shell settings put global package_verifier_enable 0 || true
adb shell settings put global verifier_verify_adb_installs 0 || true

echo "=== RUN INSTRUMENTATION TESTS ==="
gradle :app:connectedDebugAndroidTest --no-daemon --stacktrace --info > "$DIAG_DIR/instrumentation-gradle.log" 2>&1
TEST_STATUS=$?

echo "=== GRADLE OUTPUT ==="
cat "$DIAG_DIR/instrumentation-gradle.log"

echo "=== COLLECT POST-TEST DIAGNOSTICS ==="
collect_diagnostics > "$DIAG_DIR/instrumentation-system-diagnostics.txt" 2>&1 || true
echo "connectedDebugAndroidTest_exit_code=$TEST_STATUS" > "$DIAG_DIR/test-status.txt"
echo "=== INSTRUMENTATION FINISHED: $TEST_STATUS ==="
exit "$TEST_STATUS"
