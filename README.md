# Vigil

Vigil is an Android anti-theft application with owner-authenticated remote controls, device protection actions, alerts, encrypted evidence storage, and Telegram/email delivery.

## Dual Camera Evidence

The optional DUAL CAMERA EVIDENCE workflow is controlled from Settings and is disabled by default. The owner must enable it and grant Android camera permission. The capture flow can save front/rear photographs and front/rear videos (10 seconds each) under one event ID. The current capture implementation runs cameras sequentially for compatibility; simultaneous front/rear operation is not claimed.

Evidence is imported into Vigil's app-private encrypted evidence store. Delivery reuses the existing Telegram and SMTP paths and durable WorkManager retry queue. Telegram uses photo upload for supported image sizes and video upload for MP4 video; large images may be sent as documents. Email sends one grouped message per capture event with inline previews (photos downscaled, videos as animated GIF previews, since mail clients strip <video>) and every file attached; events over the conservative 17 MiB ceiling are split into numbered parts, and a single oversized file fails for email only without blocking the rest. Evidence remains stored according to the existing evidence-store lifecycle until owner deletion or the established storage policy.

Android 14+ refuses to create a camera/microphone foreground service from the background, and a device admin (unlike a device owner) has no exemption, so capture cannot be created at the failed-unlock moment. Instead, enabling the feature, granting the permissions, or opening Vigil while it is enabled arms a visible camera|microphone foreground service that stays idle-ready; the second failed unlock then only triggers the already-running service, and the full sequence (front photo, back photo, front 10s video, back 10s video, 10s audio) runs on the lock screen. After a reboot the owner must open Vigil once to re-arm; until then a trigger queues the steps and posts a tap-to-capture notification. Vigil does not bypass runtime permissions, Android camera/microphone privacy indicators, or foreground-service notification requirements. Hardware and OEM behavior must be validated on physical devices.

## Build

Use Android Studio or the repository's GitHub Actions workflow. Release signing requires the documented GitHub Actions secrets in RELEASE_CHECKLIST.md. Do not commit keystores, Telegram tokens, SMTP passwords, or signing credentials.

## Security

Read SECURITY_REVIEW.md before testing or releasing. This project is not vulnerability-free; the review records verified protections, platform limitations, and outstanding validation.

## Audit fixes (1.0.13)

Dead Mode code entry is masked and shares the app lockout (5 tries, then doubling delay); trivial PINs are rejected when set and the wipe code must differ from the lock code. Evidence email goes to the owner's alert address only — trusted contacts receive plain alerts, never evidence, and cannot send commands. The front photo is sent to Telegram immediately during the capture sequence (grouped email still follows at the end), a capture journal re-queues remaining steps if the process is killed mid-sequence, and the evidence store evicts oldest delivered items instead of failing capture when full. Fresh installs default to the visible service mode. Permanently failed evidence can be retried from the log screen and auto-recovers when credentials change.

## Features (1.0.14)

Owner commands /photo, /video, /audio capture on demand (Telegram and SMS, same owner auth); /lost locks, rings, starts live location and takes a front photo; /msg sets the lock-screen owner message; /history shows the encrypted location history (recorded only when a fix is already obtained, 200 entries / 30 days, never plaintext); /update and a Settings button check GitHub releases manually (no polling, no auto-install). Settings export/import is passphrase-encrypted (PBKDF2 + AES-256-GCM) via the system file picker; the SMS command secret is not exported. Trusted contacts, owner phone/chat, alert email and location history now live in encrypted storage with one-time migration from plaintext. Corrupt evidence records are quarantined instead of blocking delivery. Boot alert and optional charger alerts (default off). The 1.0.12 changes (event-driven capture experiment, forced visible mode) were reverted to 1.0.11 behavior at the owner's request.

Critical alerts that cannot reach Telegram/email (no internet or delivery failure) fall back to SMS to the owner phone and trusted phone contacts (Settings toggle «تنبيهات SMS عند انقطاع النت», on by default once SEND_SMS is granted, max 5 SMS/day, critical alerts only, never evidence). Trusted contacts can now be added by phone number for these SMS alerts. The SMS command secret can be rotated in Settings («تغيير سر أوامر SMS»): the old secret stops immediately and the new one is shown once with a copy button; it is no longer displayed in Settings.

## UI structure (1.0.15)

Five tabs, each owning its content: الرئيسية (protection summary + quick actions), الموقع (last known location, explicit «اطلب الموقع دلوقتي» request button — opening the tab sends nothing — and the encrypted location history with clear), السجل (events + evidence actions), التحكم (Telegram bot status, commands list, trusted contacts, saved evidence), الإعدادات (grouped in order: الحماية والقفل, تصوير الأدلة, التنبيهات, طريقة الشغل, النسخ الاحتياطي والتحديثات, التشخيص وعن التطبيق).

## Audit fixes (1.0.16)

- الموقع tab moved into its own `LocationScreen` instead of inline in `MainActivity`: it no longer auto-sends an alert when opened, shows the last known fix, requests a fresh fix only when the owner taps «اطلب الموقع دلوقتي», supports live tracking, and reads the encrypted `LocationHistory` (link, source, accuracy, clear with confirmation).
- Settings split into `ui/settings/` sections (Security, Evidence, Notifications, Service mode, Backup & updates, Diagnostics) in the documented order, with a sticky save bar that appears when there are unsaved changes, errors, or a successful save.
- `charger_alerts` is now a first-class `VigilSettings.chargerAlerts` property used by Settings, export/import, and the service instead of raw SharedPreferences access; export/import restores it correctly.
- Leaving Vigil for a system picker/settings page, the device-admin dialog, or Vigil's own lock/dead-mode activity no longer ends the unlocked session early, so document-picker results (settings import/export, evidence picker) are delivered and the lock screen is not shown twice. Real backgrounding still relocks.
- Onboarding requests `POST_NOTIFICATIONS` with its own launcher instead of reusing the SMS permission callback.
- `LOCKED_BOOT_COMPLETED` removed from the manifest: Vigil's credential-encrypted settings are unreadable before first unlock, so the receiver could not act on it anyway.
- Home tab shows the newest event instead of a static placeholder; Log tab uses the shared button components; Control tab no longer duplicates the location history card.
