//! End-to-end tests on generated iPhone backups, encrypted exactly the way iOS does it
//! (keybag, wrapped class keys, encrypted Manifest.db, per-file keys), so the whole
//! flow can be checked without an iPhone.

use crate::backup::{self, IosBackup, FLAG_DIR, FLAG_FILE};
use crate::crypto;
use crate::keybag::Keybag;
use crate::whatsapp::{self, WhatsAppApp};
use crate::FerryError;
use plist::{Dictionary, Uid, Value};
use rand::RngCore;
use rusqlite::Connection;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};

const SHARED: &str = "AppDomainGroup-group.net.whatsapp.WhatsApp.shared";
const APP: &str = "AppDomain-net.whatsapp.WhatsApp";

struct FakeFile {
    domain: &'static str,
    path: String,
    data: Vec<u8>,
    class: u32,
}

fn bytes(n: usize, seed: u8) -> Vec<u8> {
    (0..n).map(|i| (i as u8).wrapping_mul(31).wrapping_add(seed)).collect()
}

fn random32() -> [u8; 32] {
    let mut k = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut k);
    k
}

/// An MBFile record shaped like the ones iOS writes (NSKeyedArchiver, binary plist).
fn mbfile(size: u64, class: u32, key: Option<&[u8]>, rel: &str) -> Vec<u8> {
    let mut file = Dictionary::new();
    file.insert("$class".into(), Value::Uid(Uid::new(3)));
    file.insert("RelativePath".into(), Value::Uid(Uid::new(2)));
    file.insert("Size".into(), Value::Integer(size.into()));
    file.insert("ProtectionClass".into(), Value::Integer((class as u64).into()));
    file.insert("Mode".into(), Value::Integer(0o100644u64.into()));
    file.insert("LastModified".into(), Value::Integer(1_765_000_000u64.into()));
    let mut objects = vec![
        Value::String("$null".into()),
        Value::Dictionary(file),
        Value::String(rel.into()),
        Value::Dictionary(Dictionary::from_iter([
            ("$classname".to_string(), Value::String("MBFile".into())),
            ("$classes".to_string(), Value::Array(vec![Value::String("MBFile".into()), Value::String("NSObject".into())])),
        ])),
    ];
    if let Some(k) = key {
        objects.push(Value::Dictionary(Dictionary::from_iter([("NS.data".to_string(), Value::Data(k.to_vec()))])));
        if let Some(Value::Dictionary(f)) = objects.get_mut(1) {
            f.insert("EncryptionKey".into(), Value::Uid(Uid::new(4)));
        }
    }
    let root = Value::Dictionary(Dictionary::from_iter([
        ("$version".to_string(), Value::Integer(100000u64.into())),
        ("$archiver".to_string(), Value::String("NSKeyedArchiver".into())),
        ("$top".to_string(), Value::Dictionary(Dictionary::from_iter([("root".to_string(), Value::Uid(Uid::new(1)))]))),
        ("$objects".to_string(), Value::Array(objects)),
    ]));
    let mut out = Vec::new();
    root.to_writer_binary(&mut out).unwrap();
    out
}

/// Writes a complete backup folder. `password: None` makes an unencrypted backup.
fn make_backup(dir: &Path, password: Option<&str>, name: &str, files: &[FakeFile], dirs: &[(&str, &str)]) {
    fs::create_dir_all(dir).unwrap();
    let class_keys: Vec<(u32, [u8; 32])> = (1..=4).map(|c| (c, random32())).collect();
    let keys = |c: u32| class_keys.iter().find(|(k, _)| *k == c).unwrap().1;

    let db_path = dir.join("Manifest.plain.db");
    let db = Connection::open(&db_path).unwrap();
    db.execute_batch(
        "CREATE TABLE Files (fileID TEXT PRIMARY KEY, domain TEXT, relativePath TEXT, flags INTEGER, file BLOB);
         CREATE INDEX FilesDomainIdx ON Files(domain);
         CREATE TABLE Properties (key TEXT PRIMARY KEY, value BLOB);",
    )
    .unwrap();
    for (domain, rel) in dirs {
        db.execute(
            "INSERT INTO Files VALUES (?1, ?2, ?3, ?4, ?5)",
            rusqlite::params![backup::file_id(domain, rel), domain, rel, FLAG_DIR, mbfile(0, 0, None, rel)],
        )
        .unwrap();
    }
    for f in files {
        let fid = backup::file_id(f.domain, &f.path);
        let content_dir = dir.join(&fid[..2]);
        fs::create_dir_all(&content_dir).unwrap();
        let (stored, blob) = match password {
            Some(_) => {
                let fk = random32();
                let mut tagged = f.class.to_le_bytes().to_vec();
                tagged.extend(crypto::wrap_key(&keys(f.class), &fk));
                (crypto::encrypt_all(&fk, &f.data), mbfile(f.data.len() as u64, f.class, Some(&tagged), &f.path))
            }
            None => (f.data.clone(), mbfile(f.data.len() as u64, f.class, None, &f.path)),
        };
        fs::write(content_dir.join(&fid), stored).unwrap();
        db.execute("INSERT INTO Files VALUES (?1, ?2, ?3, ?4, ?5)", rusqlite::params![fid, f.domain, f.path, FLAG_FILE, blob])
            .unwrap();
    }
    drop(db);
    let plain_db = fs::read(&db_path).unwrap();
    fs::remove_file(&db_path).unwrap();

    let mut manifest = Dictionary::new();
    manifest.insert("Version".into(), Value::String("10.0".into()));
    manifest.insert("IsEncrypted".into(), Value::Boolean(password.is_some()));
    manifest.insert(
        "Lockdown".into(),
        Value::Dictionary(Dictionary::from_iter([
            ("ProductVersion".to_string(), Value::String("18.2".into())),
            ("DeviceName".to_string(), Value::String(name.into())),
            ("UniqueDeviceID".to_string(), Value::String(format!("udid-{name}"))),
        ])),
    );
    match password {
        Some(pw) => {
            // Tiny iteration counts keep tests fast; real backups use ~10 million.
            let bag = Keybag::build(pw, b"salt-salt-salt-1", 10, b"dpsl-dpsl-dpsl-1", 10, &class_keys);
            let mk = random32();
            let mut mk_tagged = 3u32.to_le_bytes().to_vec();
            mk_tagged.extend(crypto::wrap_key(&keys(3), &mk));
            manifest.insert("BackupKeyBag".into(), Value::Data(bag));
            manifest.insert("ManifestKey".into(), Value::Data(mk_tagged));
            fs::write(dir.join("Manifest.db"), crypto::encrypt_all(&mk, &plain_db)).unwrap();
        }
        None => fs::write(dir.join("Manifest.db"), plain_db).unwrap(),
    }
    Value::Dictionary(manifest).to_file_binary(dir.join("Manifest.plist")).unwrap();
    let info = Dictionary::from_iter([
        ("Device Name".to_string(), Value::String(name.into())),
        ("Product Version".to_string(), Value::String("18.2".into())),
        ("Unique Identifier".to_string(), Value::String(format!("udid-{name}"))),
    ]);
    Value::Dictionary(info).to_file_xml(dir.join("Info.plist")).unwrap();
}

fn source_files() -> Vec<FakeFile> {
    vec![
        FakeFile { domain: SHARED, path: "ChatStorage.sqlite".into(), data: bytes(150_000, 1), class: 3 },
        FakeFile { domain: SHARED, path: "Message/Media/1234@s.whatsapp.net/a/b/photo.jpg".into(), data: bytes(400_017, 2), class: 3 },
        FakeFile { domain: SHARED, path: "Message/Media/1234@s.whatsapp.net/c/voice note ü.opus".into(), data: bytes(9_999, 3), class: 2 },
        FakeFile { domain: SHARED, path: format!("Message/Media/{}/long.mp4", "x".repeat(140)), data: bytes(70_001, 4), class: 3 },
        FakeFile { domain: APP, path: "Library/Preferences/net.whatsapp.WhatsApp.plist".into(), data: bytes(1_200, 5), class: 4 },
        FakeFile { domain: APP, path: "Documents/empty.bin".into(), data: Vec::new(), class: 3 },
        // Not WhatsApp: must never be exported.
        FakeFile { domain: "HomeDomain", path: "Library/Preferences/com.apple.springboard.plist".into(), data: bytes(500, 6), class: 3 },
        FakeFile { domain: "AppDomain-net.whatsapp.WhatsAppSMB", path: "Library/business.plist".into(), data: bytes(500, 7), class: 3 },
    ]
}

fn source_dirs() -> Vec<(&'static str, &'static str)> {
    vec![(SHARED, "Message"), (SHARED, "Message/Media"), (APP, "Library")]
}

fn read_all(b: &IosBackup, domain: &str, path: &str) -> Option<Vec<u8>> {
    let rec = b.records(|d| d == domain).unwrap().into_iter().find(|r| r.relative_path == path)?;
    let (mut r, _) = b.open_file(&rec).unwrap();
    let mut out = Vec::new();
    r.read_to_end(&mut out).unwrap();
    Some(out)
}

fn tmp() -> tempfile::TempDir {
    tempfile::tempdir().unwrap()
}

#[test]
fn whatsapp_domains() {
    let m = WhatsAppApp::Messenger;
    assert!(m.owns(SHARED));
    assert!(m.owns(APP));
    assert!(m.owns("AppDomainPlugin-net.whatsapp.WhatsApp.ShareExtension"));
    assert!(!m.owns("AppDomain-net.whatsapp.WhatsAppSMB"));
    assert!(!m.owns("HomeDomain"));
    assert!(WhatsAppApp::Business.owns("AppDomainGroup-group.net.whatsapp.WhatsAppSMB.shared"));
    assert!(!WhatsAppApp::Business.owns(SHARED));
}

#[test]
fn unlock_needs_the_right_password() {
    let t = tmp();
    let dir = t.path().join("udid-old");
    make_backup(&dir, Some("correct horse"), "Old iPhone", &source_files(), &source_dirs());

    let summaries = backup::find_backups(t.path());
    assert_eq!(summaries.len(), 1);
    assert!(summaries[0].encrypted);
    assert_eq!(summaries[0].device_name, "Old iPhone");

    let mut b = IosBackup::open(&dir).unwrap();
    assert!(matches!(b.records(|_| true), Err(FerryError::Locked)));
    assert!(matches!(b.unlock("wrong"), Err(FerryError::WrongPassword)));
    b.unlock("correct horse").unwrap();
    assert_eq!(read_all(&b, SHARED, "ChatStorage.sqlite").unwrap(), bytes(150_000, 1));
}

/// Opens the archive's tar and returns (path → contents) for files.
fn untar(folder: &Path) -> std::collections::HashMap<String, Vec<u8>> {
    let info = whatsapp::read_info(folder).unwrap();
    let mut data = Vec::new();
    for p in &info.parts {
        data.extend(fs::read(folder.join(p)).unwrap());
    }
    let mut out = std::collections::HashMap::new();
    let mut a = tar::Archive::new(&data[..]);
    for e in a.entries().unwrap() {
        let mut e = e.unwrap();
        if e.header().entry_type().is_file() {
            let p = e.path().unwrap().to_string_lossy().into_owned();
            let mut buf = Vec::new();
            e.read_to_end(&mut buf).unwrap();
            out.insert(p, buf);
        }
    }
    out
}

fn export_from(t: &Path, password: Option<&str>) -> PathBuf {
    let dir = t.join("udid-old");
    make_backup(&dir, password, "Old iPhone", &source_files(), &source_dirs());
    let mut b = IosBackup::open(&dir).unwrap();
    if let Some(pw) = password {
        b.unlock(pw).unwrap();
    }
    let out = t.join("drive");
    fs::create_dir_all(&out).unwrap();
    let (folder, info) = whatsapp::export(&b, WhatsAppApp::Messenger, &out, &|_, _| {}).unwrap();
    assert_eq!(info.file_count, 6, "6 WhatsApp files, nothing else");
    folder
}

#[test]
fn export_contains_only_whatsapp_and_checks_out() {
    for pw in [Some("pw"), None] {
        let t = tmp();
        let folder = export_from(t.path(), pw);
        let files = untar(&folder);
        assert_eq!(files.get(&format!("WhatsApp-iOS/{SHARED}/ChatStorage.sqlite")).unwrap(), &bytes(150_000, 1));
        assert_eq!(files.get(&format!("WhatsApp-iOS/{APP}/Documents/empty.bin")).unwrap().len(), 0);
        assert!(files.keys().all(|k| !k.contains("HomeDomain") && !k.contains("WhatsAppSMB")));

        // The manifest (last entry) matches what's in the tar, with the Android app's root-hash rule.
        let m: whatsapp::VerificationManifest = serde_json::from_slice(files.get(whatsapp::MANIFEST_ENTRY).unwrap()).unwrap();
        let recomputed: Vec<whatsapp::FileHashRecord> = m
            .files
            .iter()
            .map(|f| {
                use sha2::Digest;
                let d = files.get(&f.path).unwrap();
                whatsapp::FileHashRecord { path: f.path.clone(), size: d.len() as u64, sha256: hex::encode(sha2::Sha256::digest(d)) }
            })
            .collect();
        assert_eq!(whatsapp::root_hash(&recomputed), m.root_hash);
        assert!(folder.join("manifest.sha256").exists() && folder.join("RESTORE_INSTRUCTIONS.txt").exists());
    }
}

fn target_backup(dir: &Path, password: Option<&str>) {
    let files = vec![
        FakeFile { domain: "HomeDomain", path: "Library/Preferences/com.apple.springboard.plist".into(), data: bytes(777, 9), class: 3 },
        FakeFile { domain: "CameraRollDomain", path: "Media/DCIM/100APPLE/IMG_0001.HEIC".into(), data: bytes(50_000, 10), class: 3 },
        // An empty WhatsApp that was set up on the new phone: must be replaced.
        FakeFile { domain: SHARED, path: "ChatStorage.sqlite".into(), data: bytes(10, 11), class: 3 },
        FakeFile { domain: SHARED, path: "old-only.db".into(), data: bytes(10, 12), class: 3 },
    ];
    make_backup(dir, password, "New iPhone", &files, &[]);
}

#[test]
fn graft_puts_whatsapp_into_another_iphones_backup() {
    // Every combination: encrypted or plain source, encrypted or plain target.
    for (src_pw, dst_pw) in [(Some("old pw"), Some("new pw")), (None, Some("new pw")), (Some("old pw"), None), (None, None)] {
        let t = tmp();
        let folder = export_from(t.path(), src_pw);
        let target_dir = t.path().join("udid-new");
        target_backup(&target_dir, dst_pw);

        let mut target = IosBackup::open(&target_dir).unwrap();
        if let Some(pw) = dst_pw {
            target.unlock(pw).unwrap();
        }
        let report = whatsapp::graft(&folder, &target, &|_, _| {}).unwrap();
        assert_eq!(report.files, 6);
        assert_eq!(report.removed_old_files, 1, "old-only.db is gone");
        drop(target);

        // Reopen from disk, as the iPhone would read it.
        let mut b = IosBackup::open(&target_dir).unwrap();
        if let Some(pw) = dst_pw {
            assert!(matches!(b.unlock("old pw"), Err(FerryError::WrongPassword)), "still the new phone's password");
            b.unlock(pw).unwrap();
        }
        // The new phone's own data is untouched…
        assert_eq!(read_all(&b, "HomeDomain", "Library/Preferences/com.apple.springboard.plist").unwrap(), bytes(777, 9));
        assert_eq!(read_all(&b, "CameraRollDomain", "Media/DCIM/100APPLE/IMG_0001.HEIC").unwrap(), bytes(50_000, 10));
        // …WhatsApp is the old phone's…
        for f in source_files().iter().filter(|f| WhatsAppApp::Messenger.owns(f.domain)) {
            assert_eq!(read_all(&b, f.domain, &f.path).unwrap(), f.data, "{}", f.path);
        }
        // …the leftover is gone, directories came along, and nothing else from the old phone did.
        assert!(read_all(&b, SHARED, "old-only.db").is_none());
        assert!(!target_dir.join(&backup::file_id(SHARED, "old-only.db")[..2]).join(backup::file_id(SHARED, "old-only.db")).exists());
        let recs = b.records(|_| true).unwrap();
        assert!(recs.iter().any(|r| r.domain == SHARED && r.relative_path == "Message/Media" && r.flags == FLAG_DIR));
        assert!(!recs.iter().any(|r| r.domain.contains("WhatsAppSMB")));
        assert_eq!(recs.iter().filter(|r| r.domain == "HomeDomain").count(), 1);
        // Protection classes are kept (the voice note was class 2).
        let voice = recs.iter().find(|r| r.relative_path.ends_with("voice note ü.opus")).unwrap();
        assert_eq!(backup::parse_meta(&voice.blob).unwrap().protection_class, 2);
    }
}

#[test]
fn damaged_archive_changes_nothing() {
    let t = tmp();
    let folder = export_from(t.path(), Some("old pw"));
    // Flip a byte inside ChatStorage.sqlite's data in the tar.
    let tar_path = folder.join("whatsapp_ios.tar");
    let mut data = fs::read(&tar_path).unwrap();
    let needle = bytes(64, 1);
    let at = data.windows(needle.len()).position(|w| w == needle.as_slice()).unwrap() + 1000;
    data[at] ^= 0x55;
    fs::write(&tar_path, data).unwrap();

    let target_dir = t.path().join("udid-new");
    target_backup(&target_dir, Some("new pw"));
    let before = fs::read(target_dir.join("Manifest.db")).unwrap();
    let mut target = IosBackup::open(&target_dir).unwrap();
    target.unlock("new pw").unwrap();
    let err = whatsapp::graft(&folder, &target, &|_, _| {}).unwrap_err();
    assert!(matches!(err, FerryError::Verification { .. }), "{err:?}");
    drop(target);
    assert_eq!(fs::read(target_dir.join("Manifest.db")).unwrap(), before, "index untouched");
    let mut b = IosBackup::open(&target_dir).unwrap();
    b.unlock("new pw").unwrap();
    assert_eq!(read_all(&b, SHARED, "ChatStorage.sqlite").unwrap(), bytes(10, 11), "old WhatsApp still there");
    assert_eq!(read_all(&b, SHARED, "old-only.db").unwrap(), bytes(10, 12));
}

#[test]
fn android_archive_is_refused() {
    let t = tmp();
    fs::write(t.path().join("ferry.json"), r#"{"format":1,"platform":"android","appPackage":"com.whatsapp","createdAtMillis":0,"totalBytes":0,"fileCount":0,"rootHash":"","gzip":false,"parts":[],"sourceDevice":"","sourceIos":""}"#).unwrap();
    assert!(matches!(whatsapp::read_info(t.path()), Err(FerryError::NotFound { .. })));
}
