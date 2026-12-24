# Vigil

Anti-theft protection for Android, built to run on a normal, non-rooted phone with no computer.

Vigil is what it is on purpose: it does the things Android actually allows an app to do, and it says
so plainly where Android does not allow something.

## What it does

- Remote lock, ring, locate and wipe from Telegram, with SMS as the fallback when there is no data.
- A lock screen of its own with the owner's number and a reward line, shown before anything else.
- Dead mode: a black screen that does not open until the owner turns it off.
- Alerts to Telegram and email on wrong unlock attempts, SIM change, airplane mode, low battery.
- A log of everything that happened, with times.
- No launcher icon in release builds; the app opens from the dialer with *#*#84445#*#*.
- Device admin, so it cannot be uninstalled without the owner deactivating it first.

## What it does not do, and will not

- It does not take pictures or record audio of whoever is holding the phone. That would mean
  recording people who do not know they are being recorded, and this project does not do that.
- It cannot read WhatsApp messages, count wrong attempts on the system lock screen, survive a
  factory reset from recovery, or hide its own notification completely. Those are Android limits,
  not missing features.

## Security

- The lock code is stored only as a salted PBKDF2 hash, never in plain text.
- The bot token and alert email live in EncryptedSharedPreferences backed by the Android Keystore.
- allowBackup is off, and no backup rules let the preferences leave the device.
- Screenshots and the recents thumbnail are blocked on the lock screen, setup and settings.
- Release builds are minified with ProGuard, and every component that does not need to be exported
  is exported=false.

## Status

Early build: project skeleton, design system, first-run permission flow, home, log, settings and
control screens, lock screen, dead mode, device-admin actions, Telegram bot with trusted contacts,
SMS fallback, SIM watch and boot restart. Nothing is published yet.

## Build

```
gradle :app:assembleDebug
```

CI builds a debug APK on every push to `main`.

## Licence

GPL-3.0. See LICENSE.
