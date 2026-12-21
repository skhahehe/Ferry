# Ferry

Move WhatsApp chats and media from an old Android phone to a new one over a private Wi‑Fi Direct link,
or save them to a USB drive and restore later. No cloud, no account. Kotlin + Jetpack Compose.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:testDebugUnitTest      # core tests: tar round trip, corruption, handshake, encryption
./gradlew :app:assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

The release APK is signed with the debug key so it installs for testing. Use your own key before publishing.
**Judge smoothness on the release build only.** Debug Compose builds are several times slower.

## Try it on two phones

1. Install WhatsApp on the new phone, but **don't open it**.
2. Install Ferry and [Shizuku](https://shizuku.rikka.app/) on both phones, start Shizuku (wireless debugging), and allow Ferry.
3. Turn on Wi‑Fi on both phones. They don't need to be on a network: scanning the QR code makes a
   direct link between them. Allow "Nearby devices" (Android 13+) or location (older) when asked;
   without it Ferry falls back to the same Wi‑Fi network.
4. New phone: **Receive**. Old phone: **Send**, then scan the code (or type the 8-character code).
5. Check both phones show the same two words, then tap **The words match, start**.
6. When it says *All moved*, open WhatsApp on the new phone, verify the same number and tap **Restore**.

## How it fits together

```
UI (Compose)  ──►  TransferEngine / DriveEngine  ──►  ShizukuGate ──Binder──►  BackupUserService (shell, UID 2000)
                          │                                                        │
                    SecureChannel (TCP)                                    TarStreamer / TarExtractor
                    J-PAKE + AES-256-GCM                                   reads/writes Android/media/<pkg>
                    1 control + 3 data connections
```

- **Connection:** the new phone creates its own Wi‑Fi Direct group (5 GHz when supported) with a random
  name and password that travel only inside the QR code, so the old phone joins with no dialog. No router,
  no hotspot to turn on, and both phones can stay on their home Wi‑Fi. Same‑Wi‑Fi (and typed codes) are the
  fallback.
- **Speed:** the tar stream is split over 3 parallel encrypted connections (chunk k on connection k mod 3,
  so nothing needs reordering), with 4 MB socket buffers and a 1 MB pipe to the Shizuku service. The new
  phone flushes storage once at the end instead of after each of thousands of files. Encryption isn't the
  bottleneck: about 570 MB/s over loopback on a 4-core server.

- **Only the Shizuku service touches WhatsApp's folder.** Data moves through pipes, so the same
  tar stream feeds a socket, a USB drive or a file, with nothing staged on disk.
- **Every file is hashed in flight.** The receiver extracts into a hidden staging folder and moves it
  into place only if every file and the root hash match. A failed or corrupted move changes nothing.
- **Drive backups** split into 3.9 GB parts when needed (FAT32), and include `manifest.sha256`,
  `ferry.json`, `Ferry.apk` and `RESTORE_INSTRUCTIONS.txt`.

## Pairing codes

The new phone makes fresh secrets each time Receive opens, using `SecureRandom`:

| | Format | Strength | Used for |
|---|---|---|---|
| QR code | `ferry://pair?v=2&p=<port>&s=<secret>&n=<group>&k=<group password>&h=<ip>` | 26 Crockford base32 chars ≈ 130 bits | Scanning |
| Typed code | 8 Crockford base32 chars, shown as `7Q4K · M2XP` | 40 bits | When the camera can't be used |
| Two words | e.g. `lantern · harbour` from a 256-word list | 16 bits | People check the phones match |

- The secret is the password for a **J-PAKE** handshake (BouncyCastle, NIST 3072-bit group). It never
  crosses the network, even hashed, so someone on the same Wi‑Fi can't capture and crack it offline.
- A wrong code fails the handshake. After **5 wrong typed codes** the new phone makes a new code.
  QR secrets are too large to guess.
- Typed codes are found on the network with mDNS (`_ferry._tcp`). The advertisement carries only a
  16-bit hint, never the code.
- Session keys come from HKDF over the J-PAKE result: one AES-256-GCM key per direction and per
  connection, with a counter nonce. Any change to a frame in transit is rejected. Data connections
  prove they belong to the session with a value derived from the same secret; a stranger who connects
  is turned away, and couldn't produce a frame that decrypts anyway.
- The Wi‑Fi Direct password in the QR code only gets someone onto the link. It doesn't replace the pairing secret.
- Codes live only in memory and stop working when the transfer finishes or Receive closes.
- The QR parser only accepts private-network IPv4 literals, so a crafted QR can't send Ferry to the internet.

## Smoothness on modest phones (e.g. Helio G99)

- The harbour background is drawn **once** into a bitmap. Glass panels sample a pre-blurred copy
  instead of blurring live, so each panel costs one textured quad per frame.
- All motion is `graphicsLayer` transforms (translate, scale, rotate, 3D). Animated values are read only in
  layer and draw lambdas, so animations never recompose or re-lay out.
- No animated blur or shadows, and no alpha on large layers, so nothing needs offscreen buffers.
- Paths (Pip, waves, icons, QR) are built once with `drawWithCache`.
- A baseline profile precompiles Ferry's code at install. The app asks for the screen's highest refresh rate.
- The handoff is timed by a message, not by clocks: the old phone sends "Pip is leaving" and the new phone
  starts its entry after the exit time minus half the measured round trip.

## Known limits

- Not yet run on real phones: built, unit-tested and linted only. Test a full move before trusting it.
- Wi‑Fi Direct needs Android 10+. Older phones, and typed codes, use the same Wi‑Fi. There's no internet relay.
- If a phone's home Wi‑Fi is on 2.4 GHz, some phones keep the direct link on the same channel, which is slower.
- If WhatsApp's end-to-end encrypted backups are on, restoring also needs that password or 64-digit key.
- Restored files are written by the shell user. Android normally lets WhatsApp read its own media folder
  regardless, but check this on your Android versions.

## Ferry for iPhone (desktop)

A Mac/Windows/Linux app that saves WhatsApp from an iPhone and puts it on another iPhone signed in
with the same Apple ID. iOS doesn't let apps reach WhatsApp's data, so this works through the same
backup-and-restore Finder uses, over a cable.

- `core-rs/`: the Rust engine (shared through UniFFI). It makes and restores iPhone backups over USB
  (`idevice`), unlocks encrypted backups, exports WhatsApp into Ferry's archive format and
  grafts an archive into another iPhone's backup, checking every file before anything is saved.
- `desktop/`: Compose for Desktop app with Ferry's look. Gradle builds the Rust engine with cargo,
  generates the Kotlin bindings and bundles the native library.

```bash
cargo test --no-default-features --manifest-path core-rs/Cargo.toml   # engine tests on generated encrypted backups
./gradlew :desktop:run                                                 # run the app (needs Rust installed)
./gradlew :desktop:test                                                # renders every screen to desktop/build/screenshots
./gradlew :desktop:packageDistributionForCurrentOS                     # .dmg / .msi / .deb
```

Putting chats on an iPhone: Ferry backs that iPhone up (and keeps the copy, so it can be undone),
adds WhatsApp to the backup re-encrypted with that iPhone's keys, then restores it. Find My must be
off during the restore, and WhatsApp will ask to verify the phone number. **Not yet tried on real
iPhones.**

Screens: see `docs/desktop/`.
