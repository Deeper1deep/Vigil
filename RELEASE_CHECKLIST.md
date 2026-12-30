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


## Dual Camera Evidence validation

- [ ] Confirm owner explicitly enables DUAL CAMERA EVIDENCE; verify the default is disabled on a fresh install.
- [ ] Verify front and rear photos are stored encrypted and share one event ID.
- [ ] Verify front and rear videos are each 10 seconds on physical devices.
- [ ] Verify Telegram uses sendPhoto for eligible photos, sendVideo for MP4 videos, and document fallback for photos above Telegram's photo limit.
- [ ] Verify Telegram upload failures retry without resending already-delivered destinations.
- [ ] Verify one grouped email per capture event: Arabic subject («تنبيه Vigil: أدلة محاولة فتح — N ملفات»), inline photo/GIF previews render in Gmail, all files attached with readable names, no raw epoch/UUID in subject/body/filenames, and oversized events split into «جزء X من Y» parts while a single oversized file leaves evidence stored and the email target classified appropriately without blocking the rest of the event.
- [ ] Verify camera permission denial, camera unavailable, storage exhaustion, process interruption, reboot, and network restoration.
- [ ] Verify Android camera/microphone privacy indicators and foreground notification are visible throughout capture.
- [ ] Verify no camera capture is initiated while the owner has disabled the feature.
- [ ] Enable the feature and grant camera/microphone permissions; verify the armed foreground-service notification appears, lock the phone, enter the PIN/password wrong twice, and verify the sequence runs in order (front photo, back photo, front 10s video, back 10s video, 10s audio) without unlocking.
- [ ] Reboot, do not open Vigil, enter the PIN/password wrong twice, and verify the steps queue with a tap-to-capture notification; then open Vigil once and verify it re-arms (and runs any pending steps).
- [ ] Verify the armed notification Stop action disarms and no capture runs on later failed attempts until the feature is re-armed from the app.
- [ ] Validate sequential front/rear photo and 10-second video capture on representative physical hardware; this branch intentionally does not claim simultaneous front/rear capture.
- [ ] 1.0.13: verify Dead Mode masked entry + lockout after 5 wrong codes, correct code works after delay; trivial PIN rejected at set; wipe code equal to lock code rejected.
- [ ] 1.0.13: verify evidence email arrives only at the owner alert address, not trusted contacts; front photo reaches Telegram before the sequence ends; grouped email still arrives once with all files.
- [ ] 1.0.13: verify fresh install defaults to visible service mode; retry-failed button in log screen re-sends permanently failed evidence.
- [ ] 1.0.14: verify /photo /video /audio from Telegram and SMS; queued behind an active sequence; tap-to-capture reply when not armed.
- [ ] 1.0.14: verify /lost bundle and /msg set/clear; /history shows encrypted entries with maps links; clear works in Control.
- [ ] 1.0.14: export settings, import on a fresh install with correct passphrase; wrong passphrase and tampered file rejected with no partial apply.
- [ ] 1.0.14: verify capture arming and service-mode behavior match 1.0.11 (1.0.12 reverted); bot stays responsive screen-off in the owner's chosen mode.
- [ ] SMS fallback: airplane-mode critical alert (SIM/break-in) texts owner + phone contacts once; ordinary alert does not; 6th critical alert in a day does not text; toggle off and permission denied both stop SMS.
- [ ] SMS secret rotation: old secret command rejected, new secret works; secret not visible in Settings after the one-time dialog.
