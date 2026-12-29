# Vigil

Anti-theft protection for Android, built to run on a normal, non-rooted phone with no computer.

Vigil is what it is on purpose: it does the things Android actually allows an app to do, and it says
so plainly where Android does not allow something.

## What it does

- Remote lock, ring and locate through Telegram, with SMS commands as a fallback for supported actions when there is no data. Remote wipe is Telegram-only and requires its separate wipe code.
- A lock screen of its own with the owner's number and a reward line, shown before anything else.
- Dead mode: a black screen that closes itself the moment the owner sends `/normal`, or when the
  owner's code is entered after five taps in the corner.
- Alerts to Telegram and email on wrong unlock attempts, SIM change, airplane mode and low battery.
  Email goes out over SMTP with an app password the owner enters once in Settings; the credential is
  stored encrypted on the device and never in the build. Email attachments are capped at 17 MB raw;
  use Telegram for larger evidence files.
- Alerts that are written while the phone has no connection are queued and sent when it comes back.
- Commands are accepted only from the owner, only in a private Telegram chat. Groups and channels
  are refused, because a reply there would show the phone's position to everyone in it.
- A log of everything that happened, with times.
- The launcher icon is enabled by default so the owner can open the app after installation. The owner can hide it in Settings after setting a lock code, then reopen Vigil from the dialer with `*#*#84445#*#*`. Hiding the launcher does not remove the app from Android Settings or make it uninstall-proof.
- Device admin, so lock and wipe work. It does not block an uninstall on a normal phone: Android only
  allows that for device-owner apps. What it does do is report the moment the admin is turned off.

## What it does not do, and will not

- It does not take pictures or record audio of whoever is holding the phone. That would mean
  recording people who do not know they are being recorded, and this project does not do that.
- It cannot read WhatsApp messages or detect biometric unlock failures (Android only exposes PIN/password/pattern failures to the configured device administrator), survive a
  factory reset from recovery, or hide its own notification completely. Those are Android limits,
  not missing features.
- The location command reports the last position the phone recorded, with how old it is. It is not a
  live fix, and the app says so rather than implying one.

## Status

In progress. Remote commands, the lock screen, dead mode, alerts, trusted contacts and the settings
screen are in place; the audit fixes and the release build are being finished. Nothing is published
yet.

The launcher mark and the in-app mark are the owner's own artwork.

SMS commands need the phone secret; remote wipe is Telegram-only and requires its separate wipe code.

The launcher icon is on after install; hiding it is a choice in Settings after a lock code is set.

Android 13+ blocks SMS for sideloaded apps until restricted settings are allowed; the app says so and links to its own page.

The Telegram card says which part is missing: no token, no network, token rejected, or waiting for the first message from the owner.

Ring plays a real sound now, falls back to a generated tone, and the reply reports the alarm volume and the DND state.

Settings shows a diagnostics report of every dependency, and /diag returns the same text.

Dead mode returns when the phone is taken away from it, and the code pad hides behind three taps on an inert lock icon.

/loc starts a live session (a fresh fix every 30 seconds for 15 minutes) and /loc stop ends it; /net posts the airplane-mode and mobile-data shortcuts because Android does not let an ordinary app flip them.
