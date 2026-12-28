# Testing Ferry without two Android phones

Two Android emulators on your Mac can stand in for an old phone and a new one. Debug builds
include three helpers for this:
- the new phone can **copy its pairing link**, and the old phone can **paste it** in place of scanning;
- the new phone always listens on **port 47000**, so one emulator can reach the other through your Mac;
- on an emulator, the pasted link is pointed at your Mac (`10.0.2.2`) automatically.

Release builds don't include any of this.

## Demo mode: two real phones, nothing but Ferry

The quickest way to see Ferry work and to measure real speed. No Shizuku, no WhatsApp and no
computer: dummy files move from one phone to the other through the real pairing, Wi‑Fi Direct,
encryption and file checks.

1. Install the debug APK on both phones.
2. **Both phones:** on the "Give Ferry the key" page tap **Use demo mode instead (test build)**,
   or turn on Settings › **Demo mode**.
3. **Old phone:** Settings › Demo mode › pick 250 MB, 1 GB or 4 GB, and wait for "ready to send".
4. **New phone:** Home › Receive. **Old phone:** Home › Send, scan the code, check the two words, start.
5. When both say *All moved*, open **Check details** for the time, average speed and connection used.

Good to know:
- Use 1 GB or more for speed tests: short moves are mostly start-up time.
- Tapping Receive clears the dummy chats on that phone, so you can run it again and again.
- Dummy data lives in Ferry's own folder. WhatsApp's folder is never read or written, and a phone in
  demo mode refuses to pair with one that isn't.
- With real chats the files also pass through Shizuku, which demo mode skips, so real moves may be
  a little slower.

**Why it was added:** a real test needed Shizuku and WhatsApp set up on both phones, which made
trying Ferry, or timing it on real hardware, slow to arrange.

## One-time setup

1. **Two emulators.** In Android Studio › Device Manager, create two virtual devices
   (for example Pixel 8, API 34, "Google APIs" image). Start both, then check their names:
   ```bash
   adb devices      # e.g. emulator-5554 and emulator-5556
   ```
   Below, **5554 is the new phone** and **5556 is the old phone**.

2. **Ferry on both** (debug build):
   ```bash
   ./gradlew :app:installDebug     # installs on every connected device
   ```

3. **Shizuku on both.** Download the APK from github.com/RikkaApps/Shizuku/releases, then:
   ```bash
   adb -s emulator-5554 install shizuku.apk
   adb -s emulator-5556 install shizuku.apk
   ```
   Open Shizuku on each emulator, tap **Start via ADB › View command**, and run that command from
   your Mac with `-s emulator-5554` / `-s emulator-5556` added after `adb`.

4. **Fake chats on the old phone.** No WhatsApp account needed:
   ```bash
   scripts/fake-whatsapp.sh emulator-5556 300     # about 300 MB of fake chats and media
   ```

5. **WhatsApp on the new phone, not opened.** Ferry checks it's installed. Download the APK from
   whatsapp.com/android, then `adb -s emulator-5554 install WhatsApp.apk`. Don't open it.

## Phone-to-phone test

1. Forward port 47000 on your Mac to the new phone:
   ```bash
   adb -s emulator-5554 emu redir add tcp:47000:47000
   ```
2. Open Ferry on both and finish onboarding (allow Ferry in Shizuku when asked).
3. **New phone:** Home › Receive › **Copy pairing link (test build)**. The emulator shares its clipboard with your Mac.
4. **Old phone:** Home › Send › **Type the code instead** › paste the link › Connect.
5. Watch the handoff, check both show the same two words, tap **The words match, start**.
6. When both say *All moved*, check every file arrived intact:
   ```bash
   scripts/compare-whatsapp.sh emulator-5556 emulator-5554
   ```

To test failures, close the old phone's emulator halfway through, or tap Cancel. The new phone
should show an error and its WhatsApp folder should be untouched.

## Drive save and restore (one emulator is enough)

1. Old phone: Home › **Save to a drive** › Choose › pick Downloads › Save.
2. Copy the backup folder to the new phone (or use the same emulator after deleting
   `/sdcard/Android/media/com.whatsapp/WhatsApp`):
   ```bash
   adb -s emulator-5556 pull /sdcard/Download/Ferry_Backup_<date> .
   adb -s emulator-5554 push Ferry_Backup_<date> /sdcard/Download/
   ```
3. New phone: Home › **Restore** › Find my backup › pick that folder › Restore my chats.
4. Compare with `scripts/compare-whatsapp.sh`.

## What emulators can't tell you

- **Wi‑Fi Direct** and **real transfer speed.** Emulators have no Wi‑Fi Direct, so they use the
  fallback path through your Mac.
- **Smoothness.** Emulators draw with your Mac's GPU. Judge animations on a real phone
  (one is enough: onboarding, the drive flow and every screen can be checked on a single phone).
- **The camera.** Pairing by scanning is replaced by pasting the link.

**One real phone plus an emulator** also works: make the real phone the *new* phone (it needs
Shizuku and WhatsApp installed, not opened), get its pairing link onto your Mac (any way you like),
and paste it into the emulator. Emulators can connect out to phones on your Wi‑Fi.

## Change notes

### Scanner text readable in the light theme

- **What changed:** on the scanner screen (Home › Send), "Point at the code on your new phone" and
  the hint under it are now always white (`ScanScreen` in `Pairing.kt`). A light-theme screenshot
  test, `scanLight`, was added next to `scanDark`.
- **Why:** the camera behind that text is dimmed in both themes, but the text used the theme's
  colours. In the light theme that put dark text on a dark background. Only the dark theme had a
  screenshot, so the tests didn't show it.
- **To check:** Settings › light theme, then Home › Send. Both lines should be easy to read.
