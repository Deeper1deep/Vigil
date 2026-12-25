# Vigil security review

Status: active review on `feature/intruder-detection-engine`.
This document records verified code changes and remaining work. It is not a claim that the app is vulnerability-free.

## Changes made in this branch

- Telegram ownership is no longer assigned to whoever sends the bot the first message. The owner must enter their numeric Telegram user ID locally; only that account can bind the private alert chat. Non-private chats are rejected.
- Secret storage fails closed. If Android Keystore-backed encrypted preferences cannot be opened or read, the app refuses to persist credentials in plaintext, removes the legacy plaintext fallback preferences, disables SMS command authentication, and blocks entry to the protected app UI rather than treating a missing hash as an unlocked state.
- New SMS command secrets use 16 cryptographically random characters. SMS commands with future/expired timestamps are rejected, accepted message fingerprints are persisted to block replay, and command contents/arguments are redacted from security logs.
- Telegram alert delivery now checks both HTTP status and the Bot API `ok` field rather than treating every HTTP 200 as success. Scheduled polling no longer performs a 25-second long poll on the broadcast receiver thread.
- SMTP settings and recipient addresses are validated before connecting; SMTP RCPT replies 250 and 251 are accepted, TLS hostname verification is explicitly enabled, and attachment filenames are restricted to safe characters. Attachment MIME types are validated against a strict token pattern to prevent header injection, and email attachments are capped at 17 MB raw to leave room for Base64 expansion under Gmail's message-size ceiling; larger evidence should use Telegram.
- Evidence multipart upload filenames are sanitized before being placed in HTTP headers.
- Evidence content is encrypted before it is written to the private evidence directory. AES-GCM authentication rejects altered files and associated data prevents moving a valid ciphertext to another evidence record. Decrypted delivery copies are removed after each attempt.
- The internal dead-mode close broadcast is protected by a signature-level app permission and registered with AndroidX receiver flags; the protected system `ACTION_CLOSE_SYSTEM_DIALOGS` broadcast is not sent.
- Remote ringing can be stopped with `/ring stop` or the lock-screen notification action; the same stop path restores the previous alarm volume and interruption filter.
- Battery optimization setup opens Android's general battery-optimization settings instead of requesting the restricted per-app exemption permission directly.
- Release APKs are never signed with the debug key. If release signing secrets are absent, the release artifact is unsigned and CI labels it accordingly; partial signing configuration fails the build.
- The evidence retry thread is stopped when its service is destroyed; Telegram polling workers are interruptible and process errors without logging command arguments. WorkManager now provides a persisted network-constrained retry path across process death/reboot, with serialized evidence delivery to avoid competing service/worker uploads.
- Failed/invalid SMS and Telegram command contents are redacted from security logs; the custom lock screen no longer claims that five failed attempts lock the Android device itself.
- Existing protections retained: app components are non-exported where possible, exported system receivers are permission/protected-broadcast constrained, cleartext traffic is disabled, Android backup/device transfer are excluded, and evidence is stored in app-private storage.

## Remaining risks and platform limits

- **Automatic lock-screen media capture is not implemented.** Android does not grant a normal app a camera/microphone start permission from a DeviceAdmin password-failure callback. Evidence selection is owner initiated. Any future camera/microphone capture must be explicitly started by the owner with runtime permissions and a compliant foreground-service notification.
- New evidence imports are encrypted at rest with streaming AES-256-GCM. The non-exportable key is held in Android Keystore; each file has a random IV and authenticated version header, and associated data binds the ciphertext to its evidence ID, event ID, and media type.
- Legacy plaintext evidence from earlier versions is migrated lazily on first delivery access. If Keystore access or migration fails, delivery fails closed and the original file is preserved; until a successful migration, that legacy file remains plaintext in app-private, no-backup storage.
- Delivery decrypts to a short-lived app-private cache file and deletes it in a `finally` block after the upload attempt. A process crash during delivery can leave that temporary plaintext file; the next serialized delivery pass removes only `vigil-delivery-` files directly inside the app cache that are at least 60 minutes old. Fresh files, unrelated cache files, future-dated files, and paths resolving outside the cache directory are left untouched. Process-death behavior still needs device validation.
- The evidence index (IDs, event IDs, timestamps, source labels, and delivery status) remains in app-private SharedPreferences and is not separately encrypted.
- **The current SIM comparison uses carrier/operator name, not a guaranteed unique SIM identity.** Android restricts access to identifiers such as ICCID for ordinary apps. Same-carrier SIM swaps may not be detected reliably.
- **Silent background service mode is not reliable on modern Android.** Background execution limits and OEM battery management can stop it. The visible foreground-service mode is more dependable but must show an Android notification; scheduled work can be delayed.
- DeviceAdmin callbacks cover Android PIN/password/pattern authentication events exposed by the platform; biometric failures are not available through this API. Device Admin does not make a regular app uninstall-proof.
- Gmail attachment limits are lower than the evidence store's 50 MB per-file limit. Large files may need Telegram delivery or a separate supported storage destination.
- Ordinary alert retry now persists failures and removes queued items only after at least one configured destination accepts them. It is still not fully per-destination: if one destination succeeds while another fails, the failed destination is not retried; a process crash after remote acceptance but before local removal can cause a duplicate.
- A successful CI build does not replace device testing. Validate Android 8–15/16 behavior, Samsung background restrictions, permission denial, process death, reboot, offline retry, and real SMTP/Telegram delivery.

## Required validation before a production release

1. Run unit tests and both APK build variants on the latest branch head.
2. Test owner pairing with an unrelated Telegram account and verify it cannot claim or command the device.
3. Test SMS invalid sender, wrong secret, future timestamp, expired message, and replay.
4. Test Keystore unavailable/key invalidation and verify no secret is written to plaintext preferences.
5. Test partial destination failures and confirm successful destinations are not resent.
6. Test evidence size/type/path validation, email attachment limits and MIME header-injection rejection, cleanup after deletion, and stale decrypted-cache cleanup (including fresh/unrelated files).
7. Test release signing: signed only with the configured release keystore; otherwise unsigned.
8. Run static analysis/dependency checks and inspect the final merged diff before any release.
9. On physical Android devices, verify Android Keystore key creation/retrieval, key invalidation behavior, legacy plaintext migration, tampered/truncated file rejection, process death during delivery, and cleanup of temporary decrypted cache files.

## CI status snapshot

- [Build #175](https://github.com/Deeper1deep/Vigil/actions/runs/51701137738), on commit `e57ea272e23ed718744d1e5bda0e3efb3d6e7282`, completed successfully: unit tests, Android lint, debug APK, signed release APK, and artifact uploads all passed. This run includes the production AES-GCM evidence storage and record-bound associated data.
- [Build #176](https://github.com/Deeper1deep/Vigil/actions/runs/51701150351), on code commit `988dbf478b41b88779da6ef945b54b3bdabc9e4b`, completed successfully: unit tests, Android lint, debug APK, signed release APK, and both artifact uploads passed. The only code change after Build #175 was an additional associated-data mismatch test. The later `9329a3ff` commit updates this review document only.
- Latest lint report: 0 errors and 13 warnings. Remaining warnings concern target SDK 34, available dependency updates, the adaptive-icon resource qualifier, and launcher icon artwork; dependency and target-SDK upgrades are intentionally deferred for compatibility testing.
- The PR remains open and draft. The development branch is synchronized with `main` (0 commits behind) but is not merged. Do not merge or publish without explicit owner approval.
- Release signing remains fail-closed: if signing secrets are absent, the release APK is intentionally unsigned; Build #175 confirms the configured CI environment produced a signed artifact.
