# Vigil security review

Status: active review on `feature/intruder-detection-engine`.
This document records verified code changes and remaining work. It is not a claim that the app is vulnerability-free.

## Changes made in this branch

- Telegram ownership is no longer assigned to whoever sends the bot the first message. The owner must enter their numeric Telegram user ID locally; only that account can bind the private alert chat. Non-private chats are rejected.
- Secret storage fails closed. If Android Keystore-backed encrypted preferences cannot be opened or read, the app refuses to persist credentials in plaintext, removes the legacy plaintext fallback preferences, disables SMS command authentication, and blocks entry to the protected app UI rather than treating a missing hash as an unlocked state.
- New SMS command secrets use 16 cryptographically random characters. SMS commands with future/expired timestamps are rejected, accepted message fingerprints are persisted to block replay, and command contents/arguments are redacted from security logs.
- Telegram alert delivery checks both HTTP status and the Bot API `ok` field. Evidence uploads classify Telegram client/API errors 4xx as permanent for that destination except retryable timeout/conflict/early/rate-limit responses (408, 409, 425, 429); server/network failures remain retryable. Scheduled polling does not perform a long poll on the broadcast receiver thread.
- SMTP settings and recipient addresses are validated before connecting; SMTP RCPT replies 250 and 251 are accepted, TLS hostname verification is explicitly enabled, and attachment filenames are restricted to safe characters. Attachment MIME types are validated against a strict token pattern to prevent header injection. Email evidence attachments are capped at 17 MiB raw to leave room for Base64 expansion under Gmail's message-size ceiling; larger evidence should use Telegram.
- Evidence multipart upload filenames are sanitized before being placed in HTTP headers.
- Evidence content is encrypted before it is written to the private evidence directory. AES-GCM authentication rejects altered files and associated data prevents moving a valid ciphertext to another evidence record. Decrypted delivery copies are removed after each attempt. Android instrumentation tests now exercise real Android Keystore key creation/retrieval, non-exportability, encryption/decryption, and tamper rejection on an API 34 emulator.
- Evidence index parsing now fails closed on malformed JSON or invalid record fields instead of silently returning an empty queue; this prevents a later write from overwriting metadata and orphaning otherwise recoverable encrypted evidence. Corrupt-index recovery and orphan-file reconciliation still require dedicated tests.
- Evidence delivery records success independently for each configured destination. A destination that has accepted a file is skipped on subsequent retries while transiently failed destinations are retried. Target-specific permanent failures are persisted separately. Oversized email attachments, invalid local email configuration, and explicit SMTP 5xx rejections are classified as permanent for that email target rather than retried forever; transient SMTP/network failures remain retryable. The evidence remains encrypted and retained, a user-visible event is logged, and newly configured destinations can still receive the same record. When all currently configured targets are resolved but at least one is permanently failed, the record enters `FAILED_PERMANENT` and is excluded from routine retry until a new unresolved destination is configured.
- The internal dead-mode close broadcast is protected by a signature-level app permission and registered with AndroidX receiver flags; the protected system `ACTION_CLOSE_SYSTEM_DIALOGS` broadcast is not sent.
- Remote ringing can be stopped with `/ring stop` or the lock-screen notification action; the same stop path restores the previous alarm volume and interruption filter.
- Battery optimization setup opens Android's general battery-optimization settings instead of requesting the restricted per-app exemption permission directly.
- Release APKs are never signed with the debug key. If release signing secrets are absent, the release artifact is unsigned and CI labels it accordingly; partial signing configuration fails the build.
- The evidence retry thread is stopped when its service is destroyed; Telegram polling workers are interruptible and process errors without logging command arguments. WorkManager provides a persisted network-constrained retry path across process death/reboot, with serialized evidence delivery to avoid competing service/worker uploads.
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
- Gmail attachment limits are lower than the evidence store's 50 MB per-file limit. A file larger than 17 MiB cannot be delivered by the email path; use Telegram or another supported destination. The app now stops retrying permanently rejected email targets, preserves the evidence, records a permanent delivery failure in the event log, and allows a newly configured destination to be attempted. Temporary SMTP/network failures continue to retry. The terminal record state and target identifiers are stored in the app-private, unencrypted evidence index.
- Per-destination delivery progress is persisted, so a destination that already succeeded is not resent after another destination fails. A process crash after a remote service accepts a file but before the local success marker is committed can still cause a duplicate; exactly-once delivery cannot be guaranteed by this client alone.
- A successful CI build does not replace device testing. Validate supported Android versions, Samsung background restrictions, permission denial, process death, reboot, offline retry, and real SMTP/Telegram delivery.

## Required validation before a production release

1. Run unit tests, Android Keystore instrumentation tests on an API 34 emulator, and both APK build variants on the latest branch head.
2. Test owner pairing with an unrelated Telegram account and verify it cannot claim or command the device.
3. Test SMS invalid sender, wrong secret, future timestamp, expired message, and replay.
4. Test Keystore unavailable/key invalidation and verify no secret is written to plaintext preferences.
5. Test partial destination failures, confirm successful destinations are not resent, verify oversized email and permanent Telegram 4xx targets become terminal without infinite retry, keep 408/409/425/429 and 5xx retryable, and verify adding a new destination retries a previously terminal record.
6. Test evidence size/type/path validation, email attachment limits and MIME header-injection rejection, cleanup after deletion, and stale decrypted-cache cleanup (including fresh/unrelated files).
7. Test release signing: signed only with the configured release keystore; otherwise unsigned.
8. Run static analysis/dependency checks and inspect the final PR diff before release.
9. On physical Android devices, verify Android Keystore key creation/retrieval, key invalidation behavior, legacy plaintext migration, tampered/truncated file rejection, process death during delivery, and cleanup of temporary decrypted cache files.
10. Run end-to-end tests with real owner Telegram and SMTP accounts, including offline/reboot retry and a deliberately failing one of multiple configured destinations.

## CI status snapshot

- [Build #207](https://github.com/Deeper1deep/Vigil/actions/runs/51836650618), on earlier head commit `12101afe6e45ae74abe87e7b4193a2226122091c`, completed successfully: unit tests, Android lint, debug APK, release APK, and all artifact uploads passed. Later changes add permanent Telegram failure handling and an Android Keystore instrumentation test; their CI runs must pass before release.
- Build #207 produced `vigil-release-signed`, `vigil-debug`, and `vigil-lint-report` artifacts. The release artifact is 1,274,187 bytes; the debug artifact is 10,704,553 bytes.
- The Build #207 lint report contains **0 errors and 13 warnings**: target SDK 34 is behind the newest platform target; six dependency-version notices; one redundant `mipmap-anydpi-v26` folder warning because minSdk is 26; and five launcher-icon shape warnings. These are not build failures. Do not raise target SDK or upgrade AndroidX dependencies without compatibility testing on supported devices.
- The PR remains open and draft. The feature branch is **0 commits behind and 183 commits ahead of `main`**; it is not merged.
- The owner has authorized merge into `main` and publication of a release once the project is fully complete and required validation passes. Do not merge or publish before that condition is met.
- CI labels the release artifact as signed when the configured keystore and store-password secrets are present. The actual release signing configuration must still be verified as part of final release validation.
