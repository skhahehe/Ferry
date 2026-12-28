# Ferry test plan

Ordered from **already confirmed** to **most likely to break**. Work top to bottom: each level
relies on the one before it. Report every result, passes included, with the
[test report form](https://github.com/skhahehe/ferry/issues/new?template=test_report.yml), quoting the test number.

> Use **test accounts or fake data** (`scripts/fake-whatsapp.sh`) until level 5 has passed for your
> phone. Never post real chats, numbers or backup files.

## Level 0: Already confirmed by automated tests (~5 min)

| # | Test | How | Pass if |
|---|---|---|---|
| 0.1 | Android build | `./gradlew :app:assembleDebug` | Builds |
| 0.2 | Core logic and screenshots | `./gradlew :app:testDebugUnitTest` | All pass; images appear in `docs/android/` |
| 0.3 | iPhone engine | `cargo test --no-default-features --manifest-path core-rs/Cargo.toml` | All pass |

## Level 1: Should just work (one emulator or phone, no WhatsApp)

| # | Test | Pass if |
|---|---|---|
| 1.1 | Install, open, go through onboarding | No crash; swiping is smooth; Skip works |
| 1.2 | Settings › Look: Auto / Light / Dark | The whole app changes, status bar icons included |
| 1.3 | Glass strength slider, then Reduce transparency | Panels get clearer or frostier; the switch makes them solid |
| 1.4 | Tap the version 7 times | Developer options appear; Copy diagnostics copies readable text |
| 1.5 | Check for updates | A clear answer (e.g. "No releases published yet") |
| 1.6 | Reduce motion | Animations become simple fades |
| 1.7 | Back button on every screen | Always goes somewhere sensible |

## Level 2: Probably works (one device, Shizuku, fake WhatsApp data)

Setup: [TESTING.md](../TESTING.md) › Shizuku, then `scripts/fake-whatsapp.sh <serial> 300`.

| # | Test | Pass if |
|---|---|---|
| 2.1 | Shizuku setup screen | Steps tick off; Allow shows Shizuku's permission prompt |
| 2.2 | Home shows the size | About the size `fake-whatsapp.sh` reported |
| 2.3 | Save to a drive › Downloads | Folder has the `.tar`, `manifest.sha256`, `ferry.json`, `Ferry.apk`, guide |
| 2.4 | Notification during a save | "Saving to your drive" with a percentage |
| 2.5 | Delete the WhatsApp folder, Restore from that backup | `scripts/compare-whatsapp.sh` shows identical |
| 2.6 | Change one byte in the `.tar`, Restore | Refuses as damaged; WhatsApp folder untouched |
| 2.7 | Check details on Done | Sensible size, time, speed and a full fingerprint |

## Level 3: Unknown (two emulators: phone to phone)

Setup: [TESTING.md](../TESTING.md) › Phone-to-phone test.

| # | Test | Pass if |
|---|---|---|
| 3.1 | Receive screen | QR, typed code and "Copy pairing link"; notification "Waiting for your old phone" |
| 3.2 | Paste link on the other emulator, Connect | Both show "You're connected" with the same two words |
| 3.3 | Handoff animation | Pip leaves one screen, then arrives on the other about when it left |
| 3.4 | Start the move | Done on both; `compare-whatsapp.sh` identical |
| 3.5 | Developer › 1 connection, then 4 | Both work; note the speeds from Check details |
| 3.6 | Cancel halfway on the old phone | New phone shows an error; its WhatsApp folder unchanged |
| 3.7 | Kill the new phone's emulator mid-move | Old phone shows an error within ~30 s, no hang |
| 3.8 | Paste a link with one character changed | Fails cleanly ("code didn't match") |

## Level 4: Real hardware

| # | Test | Needs | Pass if |
|---|---|---|---|
| 4.1 | Smoothness (onboarding, Connected, Moving) in a **release** build | 1 phone | No visible stutter. Say which phone and chip |
| 4.2 | Camera QR scan, torch | 1 phone + any screen | Connects quickly |
| 4.3 | Save to a USB‑C drive (OTG); FAT32 with >4 GB | 1 phone + drive | Works; splits into parts on FAT32 |
| 4.4 | Typed code on the same Wi‑Fi | phone + emulator | Finds the other phone, connects |
| 4.5 | Wi‑Fi Direct | 2 phones | Connects with no popup; Check details says Wi‑Fi Direct |
| 4.6 | Speed: Wi‑Fi Direct vs same Wi‑Fi | 2 phones | Report MB/s for each |

## Level 5: Most likely to break (the real unknowns)

| # | Test | Why it's risky | Pass if |
|---|---|---|---|
| 5.1 | Real WhatsApp (test account) moved, then opened on the new phone | Files are written by Shizuku's user; WhatsApp must be able to read them | WhatsApp offers Restore; chats appear |
| 5.2 | WhatsApp already opened on the new phone | Detection unproven | Ferry blocks it and explains |
| 5.3 | Android 14 / 15 / 16 | Media-folder rules tighten each version | Levels 2–3 pass on each |
| 5.4 | Your phone brand (Samsung, Xiaomi, …) | Wi‑Fi Direct popups, background killing | The move survives the screen turning off |
| 5.5 | iPhone: desktop app backs up a real iPhone | First real use of the USB code | Backup appears in `~/Ferry/iPhone backups` |
| 5.6 | Unlock it and save WhatsApp | Real key stretching, real WhatsApp files | Unlocks in seconds; archive created |
| 5.7 | Put it on a second iPhone (same Apple ID, Find My off, WhatsApp installed, not opened) | The merged restore is the biggest unknown | iPhone restarts; WhatsApp asks for the number; chats are there |
