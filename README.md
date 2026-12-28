<div align="center">

<img src="docs/android/home-dark.png" width="220" alt="Ferry home screen, dark theme">
<img src="docs/android/moving-light.png" width="220" alt="Moving chats: Pip sails from one phone to the other">
<img src="docs/android/done-details-dark.png" width="220" alt="Done, with the details of the move">

# Ferry

**Move your WhatsApp chats to a new phone, without the cloud.**

Phone to phone over a private Wi‑Fi Direct link, or onto a USB drive to keep while you wait for the
new phone. Every file is fingerprinted and checked. Nothing goes through a server.

![Status: needs testers](https://img.shields.io/badge/status-needs%20testers-orange)
![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC97)
![Kotlin + Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF)
![Rust](https://img.shields.io/badge/Rust-UniFFI-DEA584)
![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)

</div>

> [!IMPORTANT]
> **Ferry is new and hasn't been tested on real phones yet.** Everything builds and the core logic
> is covered by tests, but nobody has moved a real WhatsApp account with it so far.
> Please try it with a **test account or fake data first** (see [how to help](#how-to-help)),
> and keep your normal WhatsApp backup until you've seen it work.

## What Ferry does

| | |
|---|---|
| **Phone to phone (Android)** | Scan a QR code on the new phone. The two phones make their own Wi‑Fi Direct link, check each other with two matching words, and move chats and media straight across, with no router or internet needed. Falls back to the same Wi‑Fi network. |
| **Save to a drive (Android)** | For when you wipe or sell the old phone before the new one arrives. Saves a self-contained backup to a USB drive, SD card or the phone's storage, including the Ferry app itself and a plain-text restore guide. |
| **Restore from a drive (Android)** | Puts that backup on the new phone and checks every file before anything is changed. |
| **Ferry for iPhone (desktop)** | A Mac/Windows/Linux app. Backs up an iPhone over a cable, saves WhatsApp out of it, and can put it on another iPhone signed in with the same Apple ID. iOS doesn't allow an iPhone app to do this. |

What Ferry **doesn't** do: move chats between Android and iPhone, or upload anything anywhere.

## Screens

<table>
<tr>
<td><img src="docs/android/home-light.png" width="200"></td>
<td><img src="docs/android/settings-dark.png" width="200"></td>
<td><img src="docs/android/settings-light.png" width="200"></td>
<td><img src="docs/android/done-details-light.png" width="200"></td>
</tr>
<tr>
<td colspan="2"><img src="docs/desktop/1-home.png" width="420"></td>
<td colspan="2"><img src="docs/desktop/6-restore-target.png" width="420"></td>
</tr>
</table>

These are rendered from the real code by screenshot tests (Android: Robolectric + Roborazzi;
desktop: Compose `ImageComposeScene`), not mockups.

## How it works

Android keeps WhatsApp's folder (`Android/media/com.whatsapp`) away from other apps. Ferry uses
[**Shizuku**](https://shizuku.rikka.app/), a free helper app, to run a tiny service with the same
access as `adb` (no root). That service is the only part that touches WhatsApp's files.

```
 Old phone                                                         New phone
┌──────────────────────┐   Wi‑Fi Direct (or same Wi‑Fi)    ┌──────────────────────┐
│ Shizuku service      │   1 control + N data connections  │ Shizuku service      │
│  reads WhatsApp/ ──► tar stream ──► AES‑256‑GCM ═══════► decrypt ──► staging     │
│  hashes every file   │   keys agreed with J‑PAKE         │  checks every file,  │
└──────────────────────┘   from the QR / typed code        │  then moves in place │
                                                           └──────────────────────┘
```

- **Pairing:** the QR code carries a 130-bit one-time secret (or you type an 8-character code). It's
  the password for a **J‑PAKE** handshake, so the secret never crosses the network and can't be
  guessed offline. Both phones then show the same **two words** so you can see nobody is in the middle.
- **Transfer:** AES‑256‑GCM, a separate key per direction and per connection. WhatsApp is closed
  first so its database is consistent.
- **Integrity:** SHA‑256 of every file plus a fingerprint of the whole set. The new phone extracts into
  a hidden staging folder and only moves it into place if **everything** matches. A damaged or
  interrupted move changes nothing.
- **Smooth on modest phones:** the background is rendered once and the glass samples a pre-blurred
  copy, and all motion is layer transforms. Built to stay smooth on chips like the Helio G99.

The security design hasn't been independently reviewed yet. Reviews are very welcome
(see [SECURITY.md](SECURITY.md)).

## Try it

**Android:** Android 9 or newer, plus [Shizuku](https://github.com/RikkaApps/Shizuku/releases) on both phones.
On the new phone, install WhatsApp but **don't open it** before restoring.

There are no published releases yet. Build it yourself:

```bash
git clone https://github.com/skhahehe/ferry && cd ferry
./gradlew :app:assembleRelease          # app/build/outputs/apk/release/app-release.apk
```

**iPhone (desktop):** needs [Rust](https://rustup.rs), JDK 17+, a cable, and on Windows the Apple Devices app.

```bash
./gradlew :desktop:run
```

Before putting chats on an iPhone, **turn off Find My** on it (Settings › your name › Find My). It must
be off during the restore. Turn it back on afterwards.

## How to help

The most useful thing right now is **testing on real devices and reporting what happens**, even
(especially) when it breaks.

1. Follow the **[test plan](docs/TEST_PLAN.md)**. It goes from "should definitely work" to "most likely to break".
   **No second phone?** [TESTING.md](TESTING.md) shows how to test with two emulators and fake WhatsApp data.
2. Report each result with the **[test report form](https://github.com/skhahehe/ferry/issues/new?template=test_report.yml)**:
   the test number, your phone and Android version, what happened, and a screenshot.
3. If something breaks, attach logs:
   ```bash
   adb logcat -d | grep -iE "ferry|AndroidRuntime" | tail -200 > ferry-log.txt
   ```
   and in Ferry: **Settings › tap the version 7 times › Developer › Copy diagnostics**.

Code contributions are welcome too: see **[CONTRIBUTING.md](CONTRIBUTING.md)**.

## Project layout

| Path | What |
|---|---|
| `app/` | Android app (Kotlin, Jetpack Compose) |
| `app/src/main/java/app/ferry/shizuku/` | The Shizuku service that reads and writes WhatsApp's folder |
| `app/src/main/java/app/ferry/net/` | Pairing, J‑PAKE handshake, encryption, Wi‑Fi Direct, parallel connections |
| `app/src/main/java/app/ferry/transfer/` | Phone-to-phone and drive transfers |
| `core-rs/` | Rust engine for iPhone backups (UniFFI) |
| `desktop/` | Ferry for iPhone, Compose for Desktop |
| `docs/` | Test plan and screenshots |

## Roadmap

- [ ] First real-device test reports (Android and iPhone)
- [ ] Published releases (signed APK, desktop installers)
- [ ] Independent security review of the pairing and transfer code
- [ ] QR scanning with ZXing instead of Google's ML Kit, so every part of Ferry is open source
- [ ] Moving chats when the two phones aren't together (internet relay)

## License

Ferry is free software under the **[GNU General Public License v3.0](LICENSE)**. You can use, study,
change and share it; if you share a changed version, you share its source under the same license.

## Disclaimer

Ferry isn't affiliated with, endorsed by or connected to WhatsApp or Meta. "WhatsApp" is used only
to say which app's data Ferry moves. Ferry only works with your own data on your own devices.
Always keep another backup until you've checked the result.
