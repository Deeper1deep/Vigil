#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
SDK="$TMP/sdk"
mkdir -p "$SDK/build-tools/35.0.0"
printf 'placeholder apk\n' > "$TMP/app-release.apk"
EXPECTED='0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef'
cat > "$SDK/build-tools/35.0.0/apksigner" <<'MOCK'
#!/usr/bin/env bash
if [[ "${1:-}" == "verify" ]]; then
  echo 'Verifies'
  echo 'Signer #1 certificate SHA-256 digest: 01:23:45:67:89:ab:cd:ef:01:23:45:67:89:ab:cd:ef:01:23:45:67:89:ab:cd:ef:01:23:45:67:89:ab:cd:ef'
  exit 0
fi
exit 2
MOCK
chmod +x "$SDK/build-tools/35.0.0/apksigner"
ANDROID_SDK_ROOT="$SDK" VIGIL_RELEASE_CERT_SHA256="$EXPECTED" \
  bash "$ROOT/ci/verify-release.sh" "$TMP/app-release.apk" >/dev/null
if ANDROID_SDK_ROOT="$SDK" VIGIL_RELEASE_CERT_SHA256="${EXPECTED%f}0" \
  bash "$ROOT/ci/verify-release.sh" "$TMP/app-release.apk" >/dev/null 2>&1; then
  echo 'Release gate test failed: mismatched signer was accepted.' >&2
  exit 1
fi
if ANDROID_SDK_ROOT="$SDK" VIGIL_RELEASE_CERT_SHA256='' \
  bash "$ROOT/ci/verify-release.sh" "$TMP/app-release.apk" >/dev/null 2>&1; then
  echo 'Release gate test failed: missing certificate pin was accepted.' >&2
  exit 1
fi
echo 'Release gate tests passed.'
