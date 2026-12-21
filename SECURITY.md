# Security

Ferry handles private chats, so security problems are taken seriously.

## Reporting a vulnerability

**Please don't open a public issue.** Use GitHub's private reporting instead:
**Security tab › Report a vulnerability** on this repository. Include steps to reproduce and the
impact. You'll get a reply as soon as possible, and credit in the fix if you'd like it.

## What to look at

The design hasn't been independently reviewed yet, and reviews are very welcome.

| Area | Where |
|---|---|
| Pairing: one-time secrets, J‑PAKE handshake, two-word check | `app/src/main/java/app/ferry/net/Pairing.kt`, `SecureChannel.kt` |
| Transfer encryption: AES‑256‑GCM per direction and per connection, data-connection binding | `SecureChannel.kt`, `Striping.kt` |
| Wi‑Fi Direct group credentials in the QR code | `WifiDirect.kt` |
| Archive extraction: path traversal, verification before commit | `core/TarExtractor.kt`, `core-rs/src/whatsapp.rs` |
| The Shizuku service (runs as the shell user) | `shizuku/BackupUserService.kt` |
| iPhone backup decryption and re-encryption | `core-rs/src/keybag.rs`, `backup.rs`, `crypto.rs` |

## Known limits

- The QR code contains the Wi‑Fi Direct password and the pairing secret. Someone who photographs it
  and connects first (while in Wi‑Fi range) would pair instead of your old phone. Your old phone then
  couldn't connect, and wouldn't show the two words, so it's noticeable. Nothing moves until someone
  taps Start on the sending phone. Treat the QR code like a password while it's on screen.
- Typed codes are 40 bits. Five wrong tries make a new code, so guessing has to happen live.
- Drive backups aren't encrypted by Ferry: WhatsApp's own database file is already encrypted, but
  photos and videos in the backup are readable by anyone holding the drive. Keep the drive safe.
