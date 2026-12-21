# Contributing to Ferry

Thanks for helping. Ferry moves people's chat history, so **testing and careful review matter more
than new features** right now.

## Ways to help

| You have… | You can… |
|---|---|
| A Mac or PC | Run the emulator tests in [TESTING.md](TESTING.md) and file test reports |
| One Android phone | Check smoothness, the drive save/restore, the camera and the light/dark themes (test plan levels 1, 2 and 4) |
| Two Android phones | Test Wi‑Fi Direct and real phone-to-phone moves (levels 3–5) |
| An iPhone (or two) | Test the desktop app's backup, save and restore (level 5) |
| Security experience | Review `app/src/main/java/app/ferry/net/` and `core-rs/src/` (see [SECURITY.md](SECURITY.md)) |
| Kotlin / Rust skills | Pick an issue labelled `good first issue` or `help wanted` |

## Reporting a test result or a bug

Use the [test report](https://github.com/skhahehe/ferry/issues/new?template=test_report.yml) or
[bug report](https://github.com/skhahehe/ferry/issues/new?template=bug_report.yml) forms. The most useful reports include:

- **The test number** from [docs/TEST_PLAN.md](docs/TEST_PLAN.md) (e.g. "3.4").
- **Device, Android version and Ferry version** (Settings › tap the version 7 times › Developer › Copy diagnostics).
- **Screenshots or a screen recording.**
- **Logs** for anything that crashed or hung:
  ```bash
  adb logcat -c                    # clear, then reproduce the problem, then:
  adb logcat -d | grep -iE "ferry|shizuku|AndroidRuntime" | tail -300 > ferry-log.txt
  ```

**Never post real chats, phone numbers or backup files.** Use test accounts or
`scripts/fake-whatsapp.sh`, and check screenshots for personal details before uploading.

## Building

| What | Command | Needs |
|---|---|---|
| Android app | `./gradlew :app:assembleDebug` | JDK 17+, Android SDK (Android Studio) |
| Android tests and screenshots | `./gradlew :app:testDebugUnitTest` (images go to `docs/android/`) | same |
| iPhone engine tests | `cargo test --no-default-features --manifest-path core-rs/Cargo.toml` | Rust |
| Desktop app | `./gradlew :desktop:run` | Rust, JDK 17+ |
| Desktop screenshots | `./gradlew :desktop:test` (images go to `desktop/build/screenshots/`) | same |

Judge animation smoothness only on a **release** build on a real phone.

## Pull requests

1. Open an issue first for anything bigger than a small fix, so we can agree on the approach.
2. Keep PRs focused: one change per PR.
3. Add or update tests. Transfer and archive code needs tests for the failure cases too.
4. If you change a screen, run the screenshot tests and include before/after images in the PR.
5. Fill in the PR template, including **what you tested on which device**.

### Code style

- Kotlin: the official style (`kotlin.code.style=official`). Rust: `cargo fmt` and `cargo clippy` clean.
- UI text is plain and friendly: say what happens, not how ("Checking every file", not "Verifying SHA‑256 manifest").
  Technical details belong in **Check details** or Developer options.
- Status is shown with words and drawings, not decorative dots or badges.
- Animations change only layer transforms (`graphicsLayer`) and read animated values only in layer or
  draw lambdas, so mid-range phones stay smooth.
- Only the Shizuku service touches WhatsApp's folder. Anything new that reads or writes it goes there.

## License of contributions

Ferry is licensed under **GPL-3.0** (see [LICENSE](LICENSE)). By opening a pull request you agree that
your contribution is licensed under the same terms. Don't add code or libraries whose license isn't
compatible with GPL-3.0 (no closed-source SDKs).

## Who can merge

Pull requests need an approving review from a code owner (see [`.github/CODEOWNERS`](.github/CODEOWNERS))
before they can merge into `main`. Anyone is welcome to review and comment, and those reviews help,
but only code owners' approvals unlock the merge.

## Ground rules

Be kind and patient; many testers aren't developers. Ferry is only for moving **your own** data
between **your own** devices: contributions that help access other people's data won't be accepted.
