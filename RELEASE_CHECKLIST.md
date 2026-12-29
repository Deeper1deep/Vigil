# Vigil release gate

The release APK is not eligible for distribution unless the CI release-signature step passes.

## Required GitHub Actions secrets

- `VIGIL_KEYSTORE_B64`: Base64-encoded production keystore.
- `VIGIL_KEYSTORE_PASSWORD`: production keystore/key password used by the Gradle signing config.
- `VIGIL_KEY_ALIAS`: production key alias (defaults to `vigil` in Gradle if omitted).
- `VIGIL_RELEASE_CERT_SHA256`: full 64-hex SHA-256 certificate fingerprint for the approved production signer. Colons are optional. Do not use a truncated fingerprint.

The workflow runs `ci/verify-release.sh` after assembling the release APK and before uploading it. The script verifies the APK signature with Android `apksigner` and fails if the signer does not match the pinned fingerprint. Therefore, configure the complete fingerprint secret before expecting the build job to pass.

## Local verification

```bash
export VIGIL_RELEASE_CERT_SHA256='FULL_64_HEX_CERTIFICATE_FINGERPRINT'
bash ci/verify-release.sh app/build/outputs/apk/release/app-release.apk
```

Never commit keystores, passwords, bot tokens, SMTP credentials, or the full fingerprint as a substitute for secret management.
