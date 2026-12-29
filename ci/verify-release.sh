#!/usr/bin/env bash
set -euo pipefail

APK_PATH="${1:-app/build/outputs/apk/release/app-release.apk}"
EXPECTED_SHA256="${VIGIL_RELEASE_CERT_SHA256:-}"
SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"

if [[ ! -f "$APK_PATH" ]]; then
  echo "Release gate: APK not found: $APK_PATH" >&2
  exit 1
fi
if [[ -z "$SDK_ROOT" || ! -d "$SDK_ROOT/build-tools" ]]; then
  echo "Release gate: Android SDK build-tools not found (ANDROID_SDK_ROOT/ANDROID_HOME)." >&2
  exit 1
fi
if [[ ! "$EXPECTED_SHA256" =~ ^([[:xdigit:]]{2}:?){32}$ ]]; then
  echo "Release gate: set VIGIL_RELEASE_CERT_SHA256 to the full SHA-256 fingerprint of the approved release certificate (64 hex digits, colons optional)." >&2
  exit 1
fi

APKSIGNER="$(find "$SDK_ROOT/build-tools" -type f -name apksigner -print | sort -V | tail -n 1)"
if [[ -z "$APKSIGNER" ]]; then
  echo "Release gate: apksigner was not found in Android SDK build-tools." >&2
  exit 1
fi

VERIFY_OUTPUT="$("$APKSIGNER" verify --verbose --print-certs "$APK_PATH" 2>&1)" || {
  echo "$VERIFY_OUTPUT" >&2
  echo "Release gate: APK signature verification failed." >&2
  exit 1
}
printf '%s\n' "$VERIFY_OUTPUT"
ACTUAL_SHA256="$(printf '%s\n' "$VERIFY_OUTPUT" | sed -nE 's/.*certificate SHA-256 digest: *([[:xdigit:]:]+).*/\1/p' | head -n 1 | tr -d ':' | tr '[:upper:]' '[:lower:]')"
EXPECTED_NORMALIZED="$(printf '%s' "$EXPECTED_SHA256" | tr -d ':' | tr '[:upper:]' '[:lower:]')"

if [[ ! "$ACTUAL_SHA256" =~ ^[0-9a-f]{64}$ ]]; then
  echo "Release gate: could not read a valid signer SHA-256 digest from apksigner output." >&2
  exit 1
fi
if [[ "$ACTUAL_SHA256" != "$EXPECTED_NORMALIZED" ]]; then
  echo "Release gate: signer fingerprint mismatch." >&2
  echo "Expected: $EXPECTED_NORMALIZED" >&2
  echo "Actual:   $ACTUAL_SHA256" >&2
  exit 1
fi

echo "Release gate passed: APK is signed by the approved Vigil release certificate."
